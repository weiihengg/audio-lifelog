use crate::storage::{ensure_layout, sanitize_segment};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::Command;

const AUDIO_EXTENSIONS: [&str; 5] = ["ogg", "opus", "m4a", "wav", "mp3"];

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProcessResult {
    pub session_id: String,
    pub stage: String,
    pub transcript_path: PathBuf,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ProcessError {
    InvalidSessionId(String),
    SessionNotFound(String),
    NoAudioFile(String),
    TranscriptionFailed(String),
    Io(String),
}

pub trait TranscriberRunner {
    fn transcribe(&self, audio_path: &Path) -> Result<String, String>;
}

pub fn process_session(
    root: &Path,
    session_id: &str,
    runner: &dyn TranscriberRunner,
) -> Result<ProcessResult, ProcessError> {
    if session_id.contains("..") || session_id.starts_with('.') {
        return Err(ProcessError::InvalidSessionId(session_id.to_string()));
    }
    let safe_id = sanitize_segment(session_id);
    if safe_id != session_id {
        return Err(ProcessError::InvalidSessionId(session_id.to_string()));
    }

    ensure_layout(root).map_err(|e| ProcessError::Io(e.to_string()))?;

    let incoming_dir = root.join("Incoming").join(&safe_id);
    let processing_dir = root.join("Processing").join(&safe_id);
    let archive_dir = root.join("Archive").join(&safe_id);

    if archive_dir.exists() {
        return Err(ProcessError::Io(format!(
            "Archive already contains session {safe_id}"
        )));
    }

    // Allow retrying a session that previously failed in Processing/
    if incoming_dir.is_dir() {
        if processing_dir.exists() {
            return Err(ProcessError::Io(format!(
                "Processing already contains session {safe_id}"
            )));
        }
        fs::rename(&incoming_dir, &processing_dir).map_err(|e| ProcessError::Io(e.to_string()))?;
    } else if !processing_dir.is_dir() {
        return Err(ProcessError::SessionNotFound(safe_id));
    }

    let audio_path = find_audio_file(&processing_dir)
        .ok_or_else(|| ProcessError::NoAudioFile(safe_id.clone()))?;

    match runner.transcribe(&audio_path) {
        Ok(json_output) => {
            let transcript_tmp = processing_dir.join(".transcript.json.tmp");
            let transcript_target = processing_dir.join("transcript.json");
            {
                let mut f =
                    fs::File::create(&transcript_tmp).map_err(|e| ProcessError::Io(e.to_string()))?;
                f.write_all(json_output.as_bytes())
                    .map_err(|e| ProcessError::Io(e.to_string()))?;
                f.sync_all().map_err(|e| ProcessError::Io(e.to_string()))?;
            }
            fs::rename(&transcript_tmp, &transcript_target)
                .map_err(|e| ProcessError::Io(e.to_string()))?;

            // Remove any prior processing_error.txt on successful retry
            let _ = fs::remove_file(processing_dir.join("processing_error.txt"));
            fs::rename(&processing_dir, &archive_dir)
                .map_err(|e| ProcessError::Io(e.to_string()))?;

            Ok(ProcessResult {
                session_id: safe_id,
                stage: "Archive".to_string(),
                transcript_path: archive_dir.join("transcript.json"),
            })
        }
        Err(err_msg) => {
            let _ = fs::write(processing_dir.join("processing_error.txt"), &err_msg);
            Err(ProcessError::TranscriptionFailed(err_msg))
        }
    }
}

fn find_audio_file(dir: &Path) -> Option<PathBuf> {
    let mut candidates: Vec<PathBuf> = fs::read_dir(dir)
        .ok()?
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.is_file()
                && p.file_name()
                    .and_then(|n| n.to_str())
                    .map(|n| !n.starts_with('.'))
                    .unwrap_or(false)
                && p.extension()
                    .and_then(|ext| ext.to_str())
                    .map(|ext| {
                        let lower = ext.to_ascii_lowercase();
                        AUDIO_EXTENSIONS.contains(&lower.as_str())
                    })
                    .unwrap_or(false)
        })
        .collect();
    candidates.sort();
    candidates.into_iter().next()
}

pub struct VerifyAudioCliRunner {
    pub python_bin: String,
    pub script_path: PathBuf,
}

impl TranscriberRunner for VerifyAudioCliRunner {
    fn transcribe(&self, audio_path: &Path) -> Result<String, String> {
        let output = Command::new(&self.python_bin)
            .arg(&self.script_path)
            .arg("--json")
            .arg(audio_path)
            .output()
            .map_err(|e| format!("failed to spawn {}: {e}", self.python_bin))?;

        if !output.status.success() {
            let stderr = String::from_utf8_lossy(&output.stderr).trim().to_string();
            let code = output
                .status
                .code()
                .map(|c| c.to_string())
                .unwrap_or_else(|| "signal".to_string());
            return Err(if stderr.is_empty() {
                format!("verify_audio exited with code {code}")
            } else {
                format!("verify_audio exited with code {code}: {stderr}")
            });
        }

        let stdout = String::from_utf8(output.stdout)
            .map_err(|e| format!("verify_audio output was not valid UTF-8: {e}"))?;
        serde_json::from_str::<serde_json::Value>(&stdout)
            .map_err(|e| format!("verify_audio output was not valid JSON: {e}"))?;
        Ok(stdout)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::storage::{compute_sha256_hex, write_verified_session_file};
    use tempfile::TempDir;

    struct StubRunner {
        result: Result<String, String>,
    }

    impl TranscriberRunner for StubRunner {
        fn transcribe(&self, _audio_path: &Path) -> Result<String, String> {
            self.result.clone()
        }
    }

    #[test]
    fn process_session_moves_incoming_to_archive_and_writes_transcript() {
        let dir = TempDir::new().unwrap();
        let audio = b"OggS-fake-opus";
        let sha = compute_sha256_hex(audio);
        write_verified_session_file(dir.path(), "sess-01", "audio.ogg", audio, Some(&sha)).unwrap();

        let runner = StubRunner {
            result: Ok(r#"{"segments":[{"text":"hello world"}]}"#.to_string()),
        };

        let res = process_session(dir.path(), "sess-01", &runner).unwrap();
        assert_eq!(res.session_id, "sess-01");
        assert_eq!(res.stage, "Archive");
        assert!(!dir.path().join("Incoming/sess-01").exists());
        assert!(!dir.path().join("Processing/sess-01").exists());
        assert!(dir.path().join("Archive/sess-01/audio.ogg").exists());
        let transcript = std::fs::read_to_string(dir.path().join("Archive/sess-01/transcript.json"))
            .unwrap();
        assert!(transcript.contains("hello world"));
    }

    #[test]
    fn process_session_preserves_session_and_error_in_processing_on_failure() {
        let dir = TempDir::new().unwrap();
        let audio = b"OggS-fake-opus";
        let sha = compute_sha256_hex(audio);
        write_verified_session_file(dir.path(), "sess-err", "audio.ogg", audio, Some(&sha))
            .unwrap();

        let runner = StubRunner {
            result: Err("ffprobe exited with code 3".to_string()),
        };

        let err = process_session(dir.path(), "sess-err", &runner).unwrap_err();
        assert_eq!(
            err,
            ProcessError::TranscriptionFailed("ffprobe exited with code 3".to_string())
        );
        assert!(!dir.path().join("Incoming/sess-err").exists());
        assert!(dir.path().join("Processing/sess-err/audio.ogg").exists());
        let err_txt =
            std::fs::read_to_string(dir.path().join("Processing/sess-err/processing_error.txt"))
                .unwrap();
        assert!(err_txt.contains("ffprobe exited with code 3"));
    }

    #[test]
    fn verify_audio_cli_runner_parses_json_and_maps_nonzero_exit() {
        let dir = TempDir::new().unwrap();
        let ok_script = dir.path().join("ok_verify.py");
        std::fs::write(
            &ok_script,
            "import json, sys; print(json.dumps({'args': sys.argv[1:]}))\n",
        )
        .unwrap();

        let audio_file = dir.path().join("sample.ogg");
        std::fs::write(&audio_file, b"OggS").unwrap();

        let ok_runner = VerifyAudioCliRunner {
            python_bin: "python3".to_string(),
            script_path: ok_script,
        };
        let out = ok_runner.transcribe(&audio_file).unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&out).unwrap();
        assert_eq!(parsed["args"][0], "--json");

        let fail_script = dir.path().join("fail_verify.py");
        std::fs::write(
            &fail_script,
            "import sys; sys.stderr.write('bad audio'); sys.exit(3)\n",
        )
        .unwrap();
        let fail_runner = VerifyAudioCliRunner {
            python_bin: "python3".to_string(),
            script_path: fail_script,
        };
        let err = fail_runner.transcribe(&audio_file).unwrap_err();
        assert!(err.contains("code 3"));
        assert!(err.contains("bad audio"));
    }
}
