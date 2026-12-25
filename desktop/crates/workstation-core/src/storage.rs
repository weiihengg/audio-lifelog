use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

pub const STAGES: [&str; 3] = ["Incoming", "Processing", "Archive"];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TransferRecord {
    pub session_id: String,
    pub filename: String,
    pub sha256: String,
    pub size_bytes: u64,
    pub timestamp_ms: u64,
    pub verified: bool,
}

pub fn default_storage_root() -> PathBuf {
    dirs::home_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("Lifelog")
}

pub fn ensure_layout(root: &Path) -> std::io::Result<()> {
    fs::create_dir_all(root)?;
    for stage in STAGES {
        fs::create_dir_all(root.join(stage))?;
    }
    Ok(())
}

pub fn generate_token() -> String {
    let mut bytes = [0u8; 24];
    rand::thread_rng().fill_bytes(&mut bytes);
    hex::encode(bytes)
}

pub fn load_or_create_token(config_dir: &Path) -> std::io::Result<String> {
    fs::create_dir_all(config_dir)?;
    let token_path = config_dir.join("ingestion_token");
    if token_path.exists() {
        let existing = fs::read_to_string(&token_path)?.trim().to_string();
        if !existing.is_empty() {
            return Ok(existing);
        }
    }
    let token = generate_token();
    fs::write(&token_path, &token)?;
    Ok(token)
}

pub fn regenerate_token(config_dir: &Path) -> std::io::Result<String> {
    fs::create_dir_all(config_dir)?;
    let token = generate_token();
    fs::write(config_dir.join("ingestion_token"), &token)?;
    Ok(token)
}

pub fn compute_sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}

#[derive(Debug)]
pub enum WriteError {
    Sha256Mismatch { expected: String, actual: String },
    Io(std::io::Error),
}

impl From<std::io::Error> for WriteError {
    fn from(err: std::io::Error) -> Self {
        WriteError::Io(err)
    }
}

pub fn sanitize_segment(input: &str) -> String {
    let cleaned: String = input
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.' {
                c
            } else {
                '_'
            }
        })
        .collect();
    let trimmed = cleaned.trim_matches('.');
    if trimmed.is_empty() {
        "session".to_string()
    } else {
        trimmed.to_string()
    }
}

pub fn write_verified_session_file(
    root: &Path,
    session_id: &str,
    filename: &str,
    bytes: &[u8],
    expected_sha256: Option<&str>,
) -> Result<TransferRecord, WriteError> {
    ensure_layout(root)?;
    let actual_sha = compute_sha256_hex(bytes);
    if let Some(expected) = expected_sha256 {
        let expected_norm = expected.trim().to_ascii_lowercase();
        if !expected_norm.is_empty() && expected_norm != actual_sha {
            return Err(WriteError::Sha256Mismatch {
                expected: expected_norm,
                actual: actual_sha,
            });
        }
    }

    let safe_session = sanitize_segment(session_id);
    let safe_file = sanitize_segment(filename);
    let session_dir = root.join("Incoming").join(&safe_session);
    fs::create_dir_all(&session_dir)?;

    let target_path = session_dir.join(&safe_file);
    let tmp_path = session_dir.join(format!(".{}.tmp", safe_file));
    {
        let mut file = fs::File::create(&tmp_path)?;
        file.write_all(bytes)?;
        file.sync_all()?;
    }
    fs::rename(&tmp_path, &target_path)?;

    let timestamp_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);

    Ok(TransferRecord {
        session_id: safe_session,
        filename: safe_file,
        sha256: actual_sha,
        size_bytes: bytes.len() as u64,
        timestamp_ms,
        verified: true,
    })
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SessionFileInfo {
    pub filename: String,
    pub size_bytes: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SessionSummary {
    pub session_id: String,
    pub stage: String,
    pub files: Vec<SessionFileInfo>,
    pub has_transcript: bool,
    pub has_summary_txt: bool,
}

pub fn list_sessions(root: &Path) -> std::io::Result<Vec<SessionSummary>> {
    ensure_layout(root)?;
    let mut sessions = Vec::new();

    for stage in STAGES {
        let stage_dir = root.join(stage);
        let Ok(entries) = fs::read_dir(&stage_dir) else {
            continue;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if !path.is_dir() {
                continue;
            }
            let Some(session_id) = entry.file_name().to_str().map(str::to_string) else {
                continue;
            };
            if session_id.starts_with('.') {
                continue;
            }
            let mut files = Vec::new();
            let mut has_transcript = false;
            let mut has_summary_txt = false;
            if let Ok(file_entries) = fs::read_dir(&path) {
                for f in file_entries.flatten() {
                    let f_path = f.path();
                    if !f_path.is_file() {
                        continue;
                    }
                    let Some(filename) = f.file_name().to_str().map(str::to_string) else {
                        continue;
                    };
                    if filename.starts_with('.') {
                        continue;
                    }
                    if filename == "transcript.json" {
                        has_transcript = true;
                    }
                    if filename == "summary.txt" {
                        has_summary_txt = true;
                    }
                    let size_bytes = f.metadata().map(|m| m.len()).unwrap_or(0);
                    files.push(SessionFileInfo {
                        filename,
                        size_bytes,
                    });
                }
            }
            files.sort_by(|a, b| a.filename.cmp(&b.filename));
            sessions.push(SessionSummary {
                session_id,
                stage: stage.to_string(),
                files,
                has_transcript,
                has_summary_txt,
            });
        }
    }

    sessions.sort_by(|a, b| a.session_id.cmp(&b.session_id));
    Ok(sessions)
}

pub fn resolve_session_file(root: &Path, session_id: &str, filename: &str) -> Option<(String, PathBuf)> {
    if session_id.contains("..") || filename.contains("..") || filename.starts_with('.') {
        return None;
    }
    let safe_session = sanitize_segment(session_id);
    let safe_file = sanitize_segment(filename);
    if safe_session != session_id || safe_file != filename {
        return None;
    }
    for stage in STAGES {
        let candidate = root.join(stage).join(&safe_session).join(&safe_file);
        if candidate.is_file() {
            return Some((safe_file, candidate));
        }
    }
    None
}
