use crate::storage::{ensure_layout, is_safe_segment, write_atomic_bytes};
use serde_json::Value;
use std::fmt;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::thread;
use std::time::{Duration, Instant};

const AUDIO_EXTENSIONS: [&str; 5] = ["ogg", "opus", "m4a", "wav", "mp3"];
const DEFAULT_TRANSCRIBE_TIMEOUT: Duration = Duration::from_secs(600);
const MAX_ERROR_BYTES: usize = 8 * 1024;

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

impl fmt::Display for ProcessError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ProcessError::InvalidSessionId(id) => write!(f, "Invalid session ID: {id}"),
            ProcessError::SessionNotFound(id) => write!(f, "Session not found: {id}"),
            ProcessError::NoAudioFile(id) => write!(f, "No audio file found in session {id}"),
            ProcessError::TranscriptionFailed(msg) => write!(f, "Transcription failed: {msg}"),
            ProcessError::Io(msg) => write!(f, "I/O error: {msg}"),
        }
    }
}

impl std::error::Error for ProcessError {}

pub trait TranscriberRunner {
    fn transcribe(&self, audio_path: &Path) -> Result<String, String>;
}

fn find_audio_files(dir: &Path) -> Vec<PathBuf> {
    let Ok(entries) = fs::read_dir(dir) else {
        return Vec::new();
    };
    let mut candidates: Vec<(u32, String, PathBuf)> = entries
        .flatten()
        .filter_map(|e| {
            let ft = e.file_type().ok()?;
            if !ft.is_file() || ft.is_symlink() {
                return None;
            }
            let p = e.path();
            let name = p.file_name()?.to_str()?.to_string();
            if name.starts_with('.') {
                return None;
            }
            let ext = p.extension()?.to_str()?.to_ascii_lowercase();
            if !AUDIO_EXTENSIONS.contains(&ext.as_str()) {
                return None;
            }
            let part = crate::metadata::parse_part_number_from_filename(&name).unwrap_or(u32::MAX);
            Some((part, name, p))
        })
        .collect();
    candidates.sort_by(|a, b| a.0.cmp(&b.0).then_with(|| a.1.cmp(&b.1)));
    candidates.into_iter().map(|(_, _, p)| p).collect()
}

fn value_as_positive_duration(val: Option<&Value>) -> Option<f64> {
    let v = val?;
    v.as_f64()
        .or_else(|| v.as_str().and_then(|s| s.trim().parse::<f64>().ok()))
        .filter(|d| d.is_finite() && *d > 0.0)
}

fn companion_duration_for_audio(session_dir: &Path, audio_filename: &str) -> Option<f64> {
    let stem = Path::new(audio_filename).file_stem()?.to_str()?;
    let companion = session_dir.join(format!("{stem}.json"));
    let raw = crate::metadata::read_bounded_string(&companion, 1024 * 1024).ok()?;
    let parsed: Value = serde_json::from_str(&raw).ok()?;
    value_as_positive_duration(parsed.get("duration"))
}

fn merge_part_transcripts(
    session_dir: &Path,
    outputs: Vec<(String, String)>,
) -> Result<String, String> {
    if outputs.len() == 1 {
        let (filename, raw_json) = &outputs[0];
        let mut parsed: Value = serde_json::from_str(raw_json)
            .map_err(|e| format!("Invalid transcript JSON for {filename}: {e}"))?;
        let part_duration = value_as_positive_duration(parsed.get("audio_duration_s"))
            .or_else(|| companion_duration_for_audio(session_dir, filename));
        if let Some(obj) = parsed.as_object_mut() {
            if let Some(segs) = obj.get_mut("segments").and_then(Value::as_array_mut) {
                for seg in segs {
                    if let Some(seg_obj) = seg.as_object_mut() {
                        seg_obj
                            .entry("part".to_string())
                            .or_insert_with(|| Value::from(filename.clone()));
                    }
                }
            }
            if let Some(dur) = part_duration {
                obj.entry("audio_duration_s".to_string())
                    .or_insert_with(|| Value::from(dur));
            }
            let mut offset_entry = serde_json::Map::new();
            offset_entry.insert("filename".to_string(), Value::from(filename.clone()));
            offset_entry.insert("start_offset_s".to_string(), Value::from(0.0));
            if let Some(dur) = part_duration {
                offset_entry.insert("duration_s".to_string(), Value::from(dur));
            }
            obj.insert(
                "part_offsets".to_string(),
                Value::Array(vec![Value::Object(offset_entry)]),
            );
        }
        return serde_json::to_string_pretty(&parsed)
            .map_err(|e| format!("Failed to serialize transcript: {e}"));
    }
    let mut merged_segments: Vec<Value> = Vec::new();
    let mut part_offsets: Vec<Value> = Vec::new();
    let mut total_duration = 0.0_f64;
    let mut offsets_contiguous = true;
    let mut language: Option<String> = None;
    let mut codec: Option<String> = None;
    let mut sample_rate_hz: Option<Value> = None;
    let mut channels: Option<Value> = None;

    for (filename, raw_json) in outputs {
        let parsed: Value = serde_json::from_str(raw_json.as_str())
            .map_err(|e| format!("Invalid transcript JSON for {filename}: {e}"))?;
        if language.is_none() {
            language = parsed
                .get("language")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string);
        }
        if codec.is_none() {
            codec = parsed
                .get("codec")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string);
        }
        if sample_rate_hz.is_none() {
            sample_rate_hz = parsed.get("sample_rate_hz").cloned();
        }
        if channels.is_none() {
            channels = parsed.get("channels").cloned();
        }
        let part_duration = value_as_positive_duration(parsed.get("audio_duration_s"))
            .or_else(|| companion_duration_for_audio(session_dir, &filename));
        let mut offset_entry = serde_json::Map::new();
        offset_entry.insert("filename".to_string(), Value::from(filename.clone()));
        if offsets_contiguous {
            offset_entry.insert("start_offset_s".to_string(), Value::from(total_duration));
        }
        if let Some(dur) = part_duration {
            offset_entry.insert("duration_s".to_string(), Value::from(dur));
        }
        part_offsets.push(Value::Object(offset_entry));
        if let Some(segs) = parsed.get("segments").and_then(Value::as_array) {
            for seg in segs {
                let mut cloned = seg.clone();
                if let Some(obj) = cloned.as_object_mut() {
                    if offsets_contiguous {
                        if let Some(start) = obj.get("start").and_then(Value::as_f64) {
                            obj.insert("start".to_string(), Value::from(start + total_duration));
                        }
                        if let Some(end) = obj.get("end").and_then(Value::as_f64) {
                            obj.insert("end".to_string(), Value::from(end + total_duration));
                        }
                    }
                    obj.insert("part".to_string(), Value::from(filename.clone()));
                }
                merged_segments.push(cloned);
            }
        }
        if let Some(dur) = part_duration {
            total_duration += dur;
        } else {
            offsets_contiguous = false;
        }
    }

    let mut merged = serde_json::Map::new();
    if offsets_contiguous {
        merged.insert("audio_duration_s".to_string(), Value::from(total_duration));
    }
    if let Some(lang) = language {
        merged.insert("language".to_string(), Value::from(lang));
    }
    if let Some(c) = codec {
        merged.insert("codec".to_string(), Value::from(c));
    }
    if let Some(sr) = sample_rate_hz {
        merged.insert("sample_rate_hz".to_string(), sr);
    }
    if let Some(ch) = channels {
        merged.insert("channels".to_string(), ch);
    }
    merged.insert("part_offsets".to_string(), Value::Array(part_offsets));
    merged.insert("segments".to_string(), Value::Array(merged_segments));
    serde_json::to_string_pretty(&Value::Object(merged))
        .map_err(|e| format!("Failed to merge transcripts: {e}"))
}

fn truncate_msg(s: &str, max_bytes: usize) -> String {
    if s.len() <= max_bytes {
        return s.to_string();
    }
    let mut end = max_bytes;
    while !s.is_char_boundary(end) && end > 0 {
        end -= 1;
    }
    format!("{}… (truncated)", &s[..end])
}

pub fn process_session(
    root: &Path,
    session_id: &str,
    runner: &dyn TranscriberRunner,
) -> Result<ProcessResult, ProcessError> {
    if !is_safe_segment(session_id) {
        return Err(ProcessError::InvalidSessionId(session_id.to_string()));
    }

    ensure_layout(root).map_err(|e| ProcessError::Io(e.to_string()))?;

    let incoming_dir = root.join("Incoming").join(session_id);
    let processing_dir = root.join("Processing").join(session_id);
    let archive_dir = root.join("Archive").join(session_id);

    if archive_dir.exists() {
        return Err(ProcessError::Io(format!(
            "Archive already contains session {session_id}"
        )));
    }

    // Validate audio presence BEFORE moving Incoming/ -> Processing/.
    if incoming_dir.is_dir() {
        if find_audio_files(&incoming_dir).is_empty() {
            let msg = format!("No audio file found in session {session_id}");
            let _ = write_atomic_bytes(
                &incoming_dir.join("processing_error.txt"),
                msg.as_bytes(),
                false,
            );
            return Err(ProcessError::NoAudioFile(session_id.to_string()));
        }
        if processing_dir.exists() {
            return Err(ProcessError::Io(format!(
                "Processing already contains session {session_id}"
            )));
        }
        fs::rename(&incoming_dir, &processing_dir).map_err(|e| ProcessError::Io(e.to_string()))?;
    } else if !processing_dir.is_dir() {
        return Err(ProcessError::SessionNotFound(session_id.to_string()));
    }

    let audio_files = find_audio_files(&processing_dir);
    if audio_files.is_empty() {
        let msg = format!("No audio file found in session {session_id}");
        let _ = write_atomic_bytes(
            &processing_dir.join("processing_error.txt"),
            msg.as_bytes(),
            false,
        );
        return Err(ProcessError::NoAudioFile(session_id.to_string()));
    }

    let mut part_outputs: Vec<(String, String)> = Vec::with_capacity(audio_files.len());
    for audio_path in audio_files {
        let filename = audio_path
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("audio")
            .to_string();
        match runner.transcribe(&audio_path) {
            Ok(json_output) => part_outputs.push((filename, json_output)),
            Err(err_msg) => {
                let bounded = truncate_msg(&err_msg, MAX_ERROR_BYTES);
                let _ = write_atomic_bytes(
                    &processing_dir.join("processing_error.txt"),
                    bounded.as_bytes(),
                    false,
                );
                return Err(ProcessError::TranscriptionFailed(bounded));
            }
        }
    }

    let combined_json = match merge_part_transcripts(&processing_dir, part_outputs) {
        Ok(json) => json,
        Err(err_msg) => {
            let bounded = truncate_msg(&err_msg, MAX_ERROR_BYTES);
            let _ = write_atomic_bytes(
                &processing_dir.join("processing_error.txt"),
                bounded.as_bytes(),
                false,
            );
            return Err(ProcessError::TranscriptionFailed(bounded));
        }
    };

    let transcript_target = processing_dir.join("transcript.json");
    write_atomic_bytes(&transcript_target, combined_json.as_bytes(), false)
        .map_err(|e| ProcessError::Io(e.to_string()))?;

    let phone_hint = crate::storage::find_phone_manifest_hint(root, session_id, None);
    if let Err(err_msg) = crate::metadata::persist_audio_metadata(
        &processing_dir,
        session_id,
        "processing",
        &[],
        phone_hint.as_ref(),
        Some(crate::metadata::now_epoch_ms()),
    ) {
        let bounded = truncate_msg(&err_msg, MAX_ERROR_BYTES);
        let _ = write_atomic_bytes(
            &processing_dir.join("processing_error.txt"),
            bounded.as_bytes(),
            false,
        );
        return Err(ProcessError::Io(bounded));
    }

    let _ = fs::remove_file(processing_dir.join("processing_error.txt"));
    fs::rename(&processing_dir, &archive_dir).map_err(|e| ProcessError::Io(e.to_string()))?;

    Ok(ProcessResult {
        session_id: session_id.to_string(),
        stage: "Archive".to_string(),
        transcript_path: archive_dir.join("transcript.json"),
    })
}

pub struct VerifyAudioCliRunner {
    pub python_bin: String,
    pub script_path: PathBuf,
    pub model: Option<String>,
    pub timeout: Duration,
}

impl VerifyAudioCliRunner {
    pub fn new(python_bin: String, script_path: PathBuf, model: Option<String>) -> Self {
        Self {
            python_bin,
            script_path,
            model,
            timeout: DEFAULT_TRANSCRIBE_TIMEOUT,
        }
    }
}

pub fn resolve_verify_audio_script(resource_dir: &Path) -> Result<PathBuf, String> {
    let direct = resource_dir.join("verify_audio.py");
    if direct.is_file() {
        return Ok(direct);
    }
    Err(format!(
        "Bundled verify_audio.py was not found in resource directory (checked {})",
        direct.display()
    ))
}

pub fn python_candidates() -> Vec<&'static str> {
    #[cfg(target_os = "macos")]
    {
        vec![
            "/opt/homebrew/bin/python3",
            "/usr/local/bin/python3",
            "/usr/bin/python3",
            "python3",
        ]
    }
    #[cfg(target_os = "windows")]
    {
        vec!["python", "py", "python3"]
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        vec!["/usr/bin/python3", "/usr/local/bin/python3", "python3"]
    }
}

pub fn build_enriched_path(current: Option<&str>) -> String {
    #[cfg(unix)]
    {
        let mut parts: Vec<String> = Vec::new();
        for dir in ["/opt/homebrew/bin", "/usr/local/bin"] {
            if !parts.iter().any(|p| p == dir) {
                parts.push(dir.to_string());
            }
        }
        if let Some(existing) = current {
            for entry in existing.split(':').filter(|s| !s.is_empty()) {
                if !parts.iter().any(|p| p == entry) {
                    parts.push(entry.to_string());
                }
            }
        }
        parts.join(":")
    }
    #[cfg(windows)]
    {
        current.unwrap_or_default().to_string()
    }
}

fn candidate_exists_and_runs(bin: &str, path_env: &str) -> bool {
    let candidate_path = Path::new(bin);
    if candidate_path.is_absolute() && !candidate_path.is_file() {
        return false;
    }
    Command::new(bin)
        .env("PATH", path_env)
        .arg("--version")
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false)
}

pub fn resolve_python_bin(override_bin: Option<&str>) -> Result<String, String> {
    let current_path = std::env::var("PATH").ok();
    let enriched = build_enriched_path(current_path.as_deref());

    if let Some(explicit) = override_bin.map(str::trim).filter(|s| !s.is_empty()) {
        if candidate_exists_and_runs(explicit, &enriched) {
            return Ok(explicit.to_string());
        }
        return Err(format!(
            "Configured Python interpreter '{explicit}' is not runnable"
        ));
    }

    if let Ok(env_bin) = std::env::var("PYTHON_BIN") {
        let trimmed = env_bin.trim();
        if !trimmed.is_empty() {
            if candidate_exists_and_runs(trimmed, &enriched) {
                return Ok(trimmed.to_string());
            }
            return Err(format!(
                "PYTHON_BIN interpreter '{trimmed}' is not runnable"
            ));
        }
    }

    let candidates = python_candidates();
    for candidate in &candidates {
        if candidate_exists_and_runs(candidate, &enriched) {
            return Ok((*candidate).to_string());
        }
    }

    Err(format!(
        "No working Python 3 interpreter found (tried: {}). Install Python 3 with faster-whisper and ffprobe, or set PYTHON_BIN.",
        candidates.join(", ")
    ))
}

impl TranscriberRunner for VerifyAudioCliRunner {
    fn transcribe(&self, audio_path: &Path) -> Result<String, String> {
        let current_path = std::env::var("PATH").ok();
        let enriched_path = build_enriched_path(current_path.as_deref());
        let mut cmd = Command::new(&self.python_bin);
        cmd.env("PATH", &enriched_path)
            .arg(&self.script_path)
            .arg("--json");
        if let Some(model) = self.model.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            cmd.arg("--model").arg(model);
        }
        let mut child = cmd
            .arg(audio_path)
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()
            .map_err(|e| format!("failed to spawn {}: {e}", self.python_bin))?;

        let stdout_handle = child.stdout.take().map(|mut pipe| {
            thread::spawn(move || {
                let mut buf = Vec::new();
                let _ = pipe.read_to_end(&mut buf);
                buf
            })
        });
        let stderr_handle = child.stderr.take().map(|mut pipe| {
            thread::spawn(move || {
                let mut buf = Vec::new();
                let _ = pipe.read_to_end(&mut buf);
                buf
            })
        });

        let started = Instant::now();
        let status = loop {
            match child.try_wait() {
                Ok(Some(st)) => break st,
                Ok(None) => {
                    if started.elapsed() >= self.timeout {
                        let _ = child.kill();
                        let _ = child.wait();
                        return Err(format!(
                            "verify_audio timed out after {} seconds",
                            self.timeout.as_secs()
                        ));
                    }
                    thread::sleep(Duration::from_millis(50));
                }
                Err(e) => return Err(format!("failed waiting on verify_audio: {e}")),
            }
        };

        let stdout_bytes = stdout_handle
            .and_then(|h| h.join().ok())
            .unwrap_or_default();
        let stderr_bytes = stderr_handle
            .and_then(|h| h.join().ok())
            .unwrap_or_default();

        if !status.success() {
            let stderr = truncate_msg(
                String::from_utf8_lossy(&stderr_bytes).trim(),
                MAX_ERROR_BYTES,
            );
            let code = status
                .code()
                .map(|c| c.to_string())
                .unwrap_or_else(|| "signal".to_string());
            return Err(if stderr.is_empty() {
                format!("verify_audio exited with code {code}")
            } else {
                format!("verify_audio exited with code {code}: {stderr}")
            });
        }

        let stdout = String::from_utf8(stdout_bytes)
            .map_err(|e| format!("verify_audio output was not valid UTF-8: {e}"))?;
        let parsed: Value = serde_json::from_str(&stdout)
            .map_err(|e| format!("verify_audio output was not valid JSON: {e}"))?;
        if parsed.get("segments").and_then(Value::as_array).is_none() {
            return Err("verify_audio JSON output is missing the 'segments' array".to_string());
        }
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
    fn process_session_merges_multiple_audio_parts_with_offset() {
        let dir = TempDir::new().unwrap();
        write_verified_session_file(dir.path(), "sess-multi", "part_001.ogg", b"a", None).unwrap();
        write_verified_session_file(dir.path(), "sess-multi", "part_002.ogg", b"b", None).unwrap();

        struct MultiRunner;
        impl TranscriberRunner for MultiRunner {
            fn transcribe(&self, path: &Path) -> Result<String, String> {
                let name = path.file_name().unwrap().to_str().unwrap();
                if name.contains("001") {
                    Ok(r#"{"audio_duration_s":10.0,"segments":[{"start":0.0,"end":5.0,"text":"first"}]}"#.to_string())
                } else {
                    Ok(r#"{"audio_duration_s":8.0,"segments":[{"start":1.0,"end":4.0,"text":"second"}]}"#.to_string())
                }
            }
        }

        process_session(dir.path(), "sess-multi", &MultiRunner).unwrap();
        let saved: Value = serde_json::from_str(
            &std::fs::read_to_string(dir.path().join("Archive/sess-multi/transcript.json")).unwrap(),
        )
        .unwrap();
        assert_eq!(saved["audio_duration_s"], 18.0);
        assert_eq!(saved["segments"].as_array().unwrap().len(), 2);
        assert_eq!(saved["segments"][1]["start"], 11.0);
        assert_eq!(saved["segments"][0]["part"], "part_001.ogg");
        assert_eq!(saved["segments"][1]["part"], "part_002.ogg");
        assert_eq!(saved["part_offsets"][1]["start_offset_s"], 10.0);

        let meta = crate::metadata::read_audio_metadata(&dir.path().join("Archive/sess-multi"))
            .unwrap()
            .unwrap();
        assert_eq!(meta.audio_files.len(), 2);
        assert_eq!(meta.audio_files[0].start_offset_s, Some(0.0));
        assert_eq!(meta.audio_files[1].start_offset_s, Some(10.0));
        assert!(meta.transcript_sha256.is_some());
        assert!(meta.processed_at_ms.is_some());
    }

    #[test]
    fn process_session_leaves_empty_session_in_incoming_with_error() {
        let dir = TempDir::new().unwrap();
        fs::create_dir_all(dir.path().join("Incoming/empty-sess")).unwrap();
        let runner = StubRunner {
            result: Ok(r#"{"segments":[]}"#.to_string()),
        };
        let err = process_session(dir.path(), "empty-sess", &runner).unwrap_err();
        assert_eq!(err, ProcessError::NoAudioFile("empty-sess".to_string()));
        assert!(dir.path().join("Incoming/empty-sess").is_dir());
        assert!(dir.path().join("Incoming/empty-sess/processing_error.txt").is_file());
        assert!(!dir.path().join("Processing/empty-sess").exists());
    }

    #[test]
    fn verify_audio_cli_runner_parses_json_and_times_out() {
        let dir = TempDir::new().unwrap();
        let ok_script = dir.path().join("ok_verify.py");
        std::fs::write(
            &ok_script,
            "import json, sys; print(json.dumps({'segments': [], 'args': sys.argv[1:]}))\n",
        )
        .unwrap();
        let audio_file = dir.path().join("sample.ogg");
        std::fs::write(&audio_file, b"OggS").unwrap();

        let ok_runner =
            VerifyAudioCliRunner::new("python3".to_string(), ok_script, Some("small".to_string()));
        let out = ok_runner.transcribe(&audio_file).unwrap();
        let parsed: Value = serde_json::from_str(&out).unwrap();
        assert_eq!(parsed["args"][0], "--json");
        assert_eq!(parsed["args"][1], "--model");
        assert_eq!(parsed["args"][2], "small");

        let slow_script = dir.path().join("slow_verify.py");
        std::fs::write(&slow_script, "import time; time.sleep(5)\n").unwrap();
        let mut slow_runner = VerifyAudioCliRunner::new("python3".to_string(), slow_script, None);
        slow_runner.timeout = Duration::from_millis(200);
        let err = slow_runner.transcribe(&audio_file).unwrap_err();
        assert!(err.contains("timed out"));
    }

    #[test]
    fn resolve_verify_audio_script_finds_bundled_file_and_fails_loudly_when_missing() {
        let dir = TempDir::new().unwrap();
        assert!(resolve_verify_audio_script(dir.path()).is_err());
        let script = dir.path().join("verify_audio.py");
        std::fs::write(&script, "print('ok')\n").unwrap();
        assert_eq!(resolve_verify_audio_script(dir.path()).unwrap(), script);
    }

    #[test]
    fn resolve_python_bin_validates_explicit_override_and_finds_default() {
        let err = resolve_python_bin(Some("/nonexistent/audio-lifelog-python-bin")).unwrap_err();
        assert!(err.contains("not runnable"));
        assert!(!resolve_python_bin(None).unwrap().is_empty());
    }
}
