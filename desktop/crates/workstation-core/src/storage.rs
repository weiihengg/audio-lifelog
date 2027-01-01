use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

pub const STAGES: [&str; 3] = ["Incoming", "Processing", "Archive"];
pub const ALLOWED_AUDIO_EXTS: [&str; 5] = ["ogg", "opus", "m4a", "wav", "mp3"];
pub const MAX_AUDIO_BYTES: u64 = 64 * 1024 * 1024;
pub const PHONE_MANIFEST_FILE: &str = "phone_manifest.json";
pub const MAX_PHONE_MANIFEST_ENTRIES: usize = 5000;
const MAX_DISPLAY_NAME_LEN: usize = 200;
const STORAGE_ROOT_SETTINGS_FILE: &str = "storage_root.txt";
const MAX_SEGMENT_LEN: usize = 128;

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

pub fn write_atomic_bytes(path: &Path, bytes: &[u8], secret_mode: bool) -> std::io::Result<()> {
    let parent = path.parent().ok_or_else(|| {
        std::io::Error::new(std::io::ErrorKind::InvalidInput, "path has no parent dir")
    })?;
    fs::create_dir_all(parent)?;
    let file_name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("file");
    let mut nonce = [0u8; 6];
    rand::thread_rng().fill_bytes(&mut nonce);
    let tmp_path = parent.join(format!(".{file_name}.{}.tmp", hex::encode(nonce)));

    let write_result = (|| -> std::io::Result<()> {
        #[cfg(unix)]
        let mut file = {
            use std::os::unix::fs::OpenOptionsExt;
            let mut opts = fs::OpenOptions::new();
            opts.write(true).create_new(true);
            if secret_mode {
                opts.mode(0o600);
            }
            opts.open(&tmp_path)?
        };
        #[cfg(not(unix))]
        let mut file = {
            let _ = secret_mode;
            fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&tmp_path)?
        };
        file.write_all(bytes)?;
        file.sync_all()?;
        drop(file);
        #[cfg(unix)]
        if secret_mode {
            use std::os::unix::fs::PermissionsExt;
            fs::set_permissions(&tmp_path, fs::Permissions::from_mode(0o600))?;
        }
        fs::rename(&tmp_path, path)?;
        Ok(())
    })();

    if write_result.is_err() {
        let _ = fs::remove_file(&tmp_path);
    }
    write_result
}

pub fn load_storage_root(config_dir: &Path) -> PathBuf {
    let path = config_dir.join(STORAGE_ROOT_SETTINGS_FILE);
    if let Ok(raw) = fs::read_to_string(&path) {
        let trimmed = raw.trim();
        if !trimmed.is_empty() {
            return PathBuf::from(trimmed);
        }
    }
    default_storage_root()
}

pub fn save_storage_root(config_dir: &Path, root: &Path) -> std::io::Result<()> {
    write_atomic_bytes(
        &config_dir.join(STORAGE_ROOT_SETTINGS_FILE),
        root.to_string_lossy().as_bytes(),
        false,
    )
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
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&token_path, fs::Permissions::from_mode(0o600));
        }
        let existing = fs::read_to_string(&token_path)?.trim().to_string();
        if !existing.is_empty() {
            return Ok(existing);
        }
    }
    let token = generate_token();
    write_atomic_bytes(&token_path, token.as_bytes(), true)?;
    Ok(token)
}

pub fn regenerate_token(config_dir: &Path) -> std::io::Result<String> {
    fs::create_dir_all(config_dir)?;
    let token = generate_token();
    write_atomic_bytes(&config_dir.join("ingestion_token"), token.as_bytes(), true)?;
    Ok(token)
}

pub fn compute_sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}

pub fn is_valid_sha256_hex(raw: &str) -> bool {
    raw.len() == 64 && raw.bytes().all(|b| b.is_ascii_hexdigit())
}

#[derive(Debug)]
pub enum WriteError {
    Sha256Mismatch { expected: String, actual: String },
    InvalidDigest(String),
    Io(std::io::Error),
}

impl From<std::io::Error> for WriteError {
    fn from(err: std::io::Error) -> Self {
        WriteError::Io(err)
    }
}

fn is_windows_reserved_name(name: &str) -> bool {
    let stem = name.split('.').next().unwrap_or(name).to_ascii_uppercase();
    matches!(
        stem.as_str(),
        "CON" | "PRN" | "AUX" | "NUL"
            | "COM1" | "COM2" | "COM3" | "COM4" | "COM5" | "COM6" | "COM7" | "COM8" | "COM9"
            | "LPT1" | "LPT2" | "LPT3" | "LPT4" | "LPT5" | "LPT6" | "LPT7" | "LPT8" | "LPT9"
    )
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
    let trimmed = cleaned.trim_matches('.').replace("..", "_");
    let capped: String = trimmed.chars().take(MAX_SEGMENT_LEN).collect();
    let trimmed_capped = capped.trim_matches('.');
    if trimmed_capped.is_empty() {
        "session".to_string()
    } else if is_windows_reserved_name(trimmed_capped) {
        format!("_{trimmed_capped}")
    } else {
        trimmed_capped.to_string()
    }
}

pub fn is_safe_segment(input: &str) -> bool {
    !input.is_empty()
        && !input.contains("..")
        && !input.starts_with('.')
        && sanitize_segment(input) == input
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
    let mut verified = false;
    if let Some(expected) = expected_sha256 {
        let expected_norm = expected.trim().to_ascii_lowercase();
        if !expected_norm.is_empty() {
            if !is_valid_sha256_hex(&expected_norm) {
                return Err(WriteError::InvalidDigest(expected_norm));
            }
            if expected_norm != actual_sha {
                return Err(WriteError::Sha256Mismatch {
                    expected: expected_norm,
                    actual: actual_sha,
                });
            }
            verified = true;
        }
    }

    let safe_session = sanitize_segment(session_id);
    let safe_file = sanitize_segment(filename);
    let session_dir = root.join("Incoming").join(&safe_session);
    fs::create_dir_all(&session_dir)?;
    let target_path = session_dir.join(&safe_file);
    write_atomic_bytes(&target_path, bytes, false)?;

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
        verified,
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
    pub has_processing_error: bool,
    pub has_extraction_error: bool,
    pub error_preview: Option<String>,
    #[serde(default)]
    pub hindsight_status: Option<String>,
    #[serde(default)]
    pub hindsight_error: Option<String>,
    #[serde(default)]
    pub has_hindsight_error: bool,
}

fn read_hindsight_summary(path: &Path) -> (Option<String>, Option<String>, bool) {
    let Ok(raw) = fs::read_to_string(path) else {
        return (None, None, false);
    };
    let Ok(val) = serde_json::from_str::<serde_json::Value>(&raw) else {
        return (
            Some("failed".to_string()),
            Some("Corrupt hindsight_status.json".to_string()),
            true,
        );
    };
    let state = val
        .get("state")
        .and_then(|v| v.as_str())
        .map(str::to_string);
    let err = val
        .get("last_error")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| s.chars().take(240).collect());
    let has_err = state.as_deref() == Some("failed");
    (state, err, has_err)
}

fn read_error_preview(path: &Path) -> Option<String> {
    let raw = fs::read_to_string(path).ok()?;
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let preview: String = trimmed.chars().take(240).collect();
    Some(preview)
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
            let Ok(ft) = entry.file_type() else {
                continue;
            };
            if !ft.is_dir() || ft.is_symlink() {
                continue;
            }
            let path = entry.path();
            let Some(session_id) = entry.file_name().to_str().map(str::to_string) else {
                continue;
            };
            if session_id.starts_with('.') {
                continue;
            }
            let mut files = Vec::new();
            let mut has_transcript = false;
            let mut has_summary_txt = false;
            let mut has_processing_error = false;
            let mut has_extraction_error = false;
            let mut error_preview = None;
            let mut hindsight_status = None;
            let mut hindsight_error = None;
            let mut has_hindsight_error = false;
            if let Ok(file_entries) = fs::read_dir(&path) {
                for f in file_entries.flatten() {
                    let Ok(fft) = f.file_type() else {
                        continue;
                    };
                    if !fft.is_file() || fft.is_symlink() {
                        continue;
                    }
                    let Some(filename) = f.file_name().to_str().map(str::to_string) else {
                        continue;
                    };
                    if filename.starts_with('.') {
                        continue;
                    }
                    match filename.as_str() {
                        "transcript.json" => has_transcript = true,
                        "summary.txt" => has_summary_txt = true,
                        "processing_error.txt" => {
                            has_processing_error = true;
                            error_preview = read_error_preview(&f.path()).or(error_preview);
                        }
                        "extraction_error.txt" => {
                            has_extraction_error = true;
                            error_preview = read_error_preview(&f.path()).or(error_preview);
                        }
                        "hindsight_status.json" => {
                            let (st, err, has_err) = read_hindsight_summary(&f.path());
                            hindsight_status = st;
                            hindsight_error = err;
                            has_hindsight_error = has_err;
                        }
                        _ => {}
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
                has_processing_error,
                has_extraction_error,
                error_preview,
                hindsight_status,
                hindsight_error,
                has_hindsight_error,
            });
        }
    }

    // Newest-first by session ID (timestamped prefixes)
    sessions.sort_by(|a, b| b.session_id.cmp(&a.session_id));
    Ok(sessions)
}

pub fn resolve_session_file(root: &Path, session_id: &str, filename: &str) -> Option<(String, PathBuf)> {
    if !is_safe_segment(session_id) || !is_safe_segment(filename) {
        return None;
    }
    let canonical_root = fs::canonicalize(root).ok()?;
    for stage in ["Archive", "Processing", "Incoming"] {
        let candidate = root.join(stage).join(session_id).join(filename);
        let Ok(meta) = fs::symlink_metadata(&candidate) else {
            continue;
        };
        if !meta.file_type().is_file() || meta.file_type().is_symlink() {
            continue;
        }
        let Ok(canonical_candidate) = fs::canonicalize(&candidate) else {
            continue;
        };
        if canonical_candidate.starts_with(&canonical_root) {
            return Some((filename.to_string(), canonical_candidate));
        }
    }
    None
}

pub fn is_allowed_audio_filename(filename: &str) -> bool {
    let ext = Path::new(filename)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default();
    ALLOWED_AUDIO_EXTS.contains(&ext.as_str())
}

pub fn audio_mime_type(filename: &str) -> &'static str {
    let ext = Path::new(filename)
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default();
    match ext.as_str() {
        "ogg" | "opus" => "audio/ogg",
        "m4a" => "audio/mp4",
        "wav" => "audio/wav",
        "mp3" => "audio/mpeg",
        _ => "application/octet-stream",
    }
}

pub fn read_session_audio_bytes(
    root: &Path,
    session_id: &str,
    filename: &str,
) -> Result<Vec<u8>, String> {
    read_session_audio_bytes_with_limit(root, session_id, filename, MAX_AUDIO_BYTES)
}

pub fn read_session_audio_bytes_with_limit(
    root: &Path,
    session_id: &str,
    filename: &str,
    max_bytes: u64,
) -> Result<Vec<u8>, String> {
    if !is_allowed_audio_filename(filename) {
        return Err("Unsupported audio file type".to_string());
    }
    let (_, path) = resolve_session_file(root, session_id, filename)
        .ok_or_else(|| "Audio file not found".to_string())?;
    let meta = fs::metadata(&path).map_err(|e| format!("Failed to inspect audio file: {e}"))?;
    if meta.len() > max_bytes {
        return Err(format!(
            "Audio file exceeds inline playback limit ({} MB)",
            (max_bytes / (1024 * 1024)).max(1)
        ));
    }
    fs::read(&path).map_err(|e| format!("Failed to read audio file: {e}"))
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PhoneRecordingMeta {
    pub session_id: String,
    pub display_name: String,
    pub recorded_at_ms: u64,
    #[serde(default)]
    pub duration_ms: Option<u64>,
    pub size_bytes: u64,
    #[serde(default)]
    pub sha256: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
pub struct PhoneManifest {
    #[serde(default)]
    pub updated_at_ms: u64,
    #[serde(default)]
    pub recordings: Vec<PhoneRecordingMeta>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct PhoneRecordingView {
    pub session_id: String,
    pub display_name: String,
    pub recorded_at_ms: u64,
    pub duration_ms: Option<u64>,
    pub size_bytes: u64,
    pub sha256: Option<String>,
    /// Either `"on_phone"` or `"imported"`.
    pub sync_status: String,
    pub stage: Option<String>,
}

fn sanitize_display_name(raw: &str, fallback: &str) -> String {
    let cleaned: String = raw
        .chars()
        .filter(|c| !c.is_control())
        .collect::<String>()
        .trim()
        .chars()
        .take(MAX_DISPLAY_NAME_LEN)
        .collect();
    if cleaned.is_empty() {
        fallback.to_string()
    } else {
        cleaned
    }
}

pub fn validate_phone_manifest_entry(
    entry: &PhoneRecordingMeta,
) -> Result<PhoneRecordingMeta, String> {
    let session_id = entry.session_id.trim();
    if !is_safe_segment(session_id) {
        return Err(format!("Invalid phone manifest session_id: '{session_id}'"));
    }
    if entry.recorded_at_ms == 0 {
        return Err(format!(
            "Phone manifest entry '{session_id}' must have recorded_at_ms > 0"
        ));
    }
    let sha256 = match entry.sha256.as_deref() {
        None => None,
        Some(raw) => {
            let norm = raw.trim().to_ascii_lowercase();
            if norm.is_empty() {
                None
            } else if is_valid_sha256_hex(&norm) {
                Some(norm)
            } else {
                return Err(format!(
                    "Invalid SHA-256 digest for phone manifest entry '{session_id}'"
                ));
            }
        }
    };
    Ok(PhoneRecordingMeta {
        session_id: session_id.to_string(),
        display_name: sanitize_display_name(&entry.display_name, session_id),
        recorded_at_ms: entry.recorded_at_ms,
        duration_ms: entry.duration_ms,
        size_bytes: entry.size_bytes,
        sha256,
    })
}

pub fn save_phone_manifest(
    root: &Path,
    entries: &[PhoneRecordingMeta],
) -> Result<PhoneManifest, String> {
    if entries.len() > MAX_PHONE_MANIFEST_ENTRIES {
        return Err(format!(
            "Phone manifest exceeds max entry count ({MAX_PHONE_MANIFEST_ENTRIES})"
        ));
    }
    ensure_layout(root).map_err(|e| format!("Failed to initialize storage layout: {e}"))?;

    let mut by_id = std::collections::BTreeMap::<String, PhoneRecordingMeta>::new();
    for entry in entries {
        let valid = validate_phone_manifest_entry(entry)?;
        let replace = by_id
            .get(&valid.session_id)
            .map(|existing| valid.recorded_at_ms >= existing.recorded_at_ms)
            .unwrap_or(true);
        if replace {
            by_id.insert(valid.session_id.clone(), valid);
        }
    }

    let mut recordings: Vec<PhoneRecordingMeta> = by_id.into_values().collect();
    recordings.sort_by(|a, b| {
        b.recorded_at_ms
            .cmp(&a.recorded_at_ms)
            .then_with(|| b.session_id.cmp(&a.session_id))
    });

    let updated_at_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);
    let manifest = PhoneManifest {
        updated_at_ms,
        recordings,
    };
    let bytes = serde_json::to_vec_pretty(&manifest)
        .map_err(|e| format!("Failed to serialize phone manifest: {e}"))?;
    write_atomic_bytes(&root.join(PHONE_MANIFEST_FILE), &bytes, false)
        .map_err(|e| format!("Failed to write phone manifest: {e}"))?;
    Ok(manifest)
}

pub fn load_phone_manifest(root: &Path) -> Result<PhoneManifest, String> {
    let path = root.join(PHONE_MANIFEST_FILE);
    if !path.exists() {
        return Ok(PhoneManifest::default());
    }
    let raw = fs::read_to_string(&path)
        .map_err(|e| format!("Failed to read phone manifest: {e}"))?;
    serde_json::from_str::<PhoneManifest>(&raw)
        .map_err(|e| format!("Corrupt phone_manifest.json: {e}"))
}

pub fn merge_phone_manifest_with_sessions(
    manifest: &PhoneManifest,
    local_sessions: &[SessionSummary],
    known_sha256s: &std::collections::HashSet<String>,
) -> Vec<PhoneRecordingView> {
    let local_by_id: std::collections::HashMap<&str, &SessionSummary> = local_sessions
        .iter()
        .map(|s| (s.session_id.as_str(), s))
        .collect();

    let mut merged: Vec<PhoneRecordingView> = manifest
        .recordings
        .iter()
        .map(|entry| {
            let local_match = local_by_id.get(entry.session_id.as_str()).copied();
            let sha_match = entry
                .sha256
                .as_deref()
                .map(|h| known_sha256s.contains(&h.to_ascii_lowercase()))
                .unwrap_or(false);
            let is_imported = local_match.is_some() || sha_match;
            PhoneRecordingView {
                session_id: entry.session_id.clone(),
                display_name: entry.display_name.clone(),
                recorded_at_ms: entry.recorded_at_ms,
                duration_ms: entry.duration_ms,
                size_bytes: entry.size_bytes,
                sha256: entry.sha256.clone(),
                sync_status: if is_imported {
                    "imported".to_string()
                } else {
                    "on_phone".to_string()
                },
                stage: local_match.map(|s| s.stage.clone()),
            }
        })
        .collect();

    merged.sort_by(|a, b| {
        b.recorded_at_ms
            .cmp(&a.recorded_at_ms)
            .then_with(|| b.session_id.cmp(&a.session_id))
    });
    merged
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn storage_root_persists_across_reloads() {
        let cfg = TempDir::new().unwrap();
        let custom = cfg.path().join("my-lifelog");
        save_storage_root(cfg.path(), &custom).unwrap();
        assert_eq!(load_storage_root(cfg.path()), custom);
    }

    #[test]
    fn write_verified_sets_verified_false_when_digest_omitted_and_rejects_invalid_digest() {
        let dir = TempDir::new().unwrap();
        let rec = write_verified_session_file(dir.path(), "s1", "a.m4a", b"bytes", None).unwrap();
        assert!(!rec.verified);

        let err =
            write_verified_session_file(dir.path(), "s1", "b.m4a", b"bytes", Some("not-hex"))
                .unwrap_err();
        assert!(matches!(err, WriteError::InvalidDigest(_)));
    }

    #[test]
    fn sanitize_segment_handles_windows_reserved_and_length_cap() {
        assert!(sanitize_segment("CON").starts_with('_'));
        assert!(sanitize_segment("nul.txt").starts_with('_'));
        assert_eq!(sanitize_segment(&"a".repeat(200)).len(), MAX_SEGMENT_LEN);
        assert!(!is_safe_segment("../etc"));
        assert!(!is_safe_segment(".hidden"));
    }

    #[cfg(unix)]
    #[test]
    fn resolve_session_file_rejects_symlinks() {
        let dir = TempDir::new().unwrap();
        let outside = dir.path().join("secret.txt");
        fs::write(&outside, b"nope").unwrap();
        let session_dir = dir.path().join("Archive/sess-1");
        fs::create_dir_all(&session_dir).unwrap();
        std::os::unix::fs::symlink(&outside, session_dir.join("link.txt")).unwrap();
        assert!(resolve_session_file(dir.path(), "sess-1", "link.txt").is_none());
    }

    #[test]
    fn audio_helpers_validate_extensions_mime_and_size_limit() {
        assert!(is_allowed_audio_filename("part_001.OGG"));
        assert!(is_allowed_audio_filename("clip.opus"));
        assert!(!is_allowed_audio_filename("summary.txt"));
        assert_eq!(audio_mime_type("part.opus"), "audio/ogg");
        assert_eq!(audio_mime_type("part.m4a"), "audio/mp4");
        assert_eq!(audio_mime_type("part.wav"), "audio/wav");
        assert_eq!(audio_mime_type("part.mp3"), "audio/mpeg");

        let dir = TempDir::new().unwrap();
        let session_dir = dir.path().join("Archive/sess-audio");
        fs::create_dir_all(&session_dir).unwrap();
        fs::write(session_dir.join("part_001.ogg"), b"OggS123456").unwrap();
        fs::write(session_dir.join("summary.txt"), b"notes").unwrap();

        let bytes = read_session_audio_bytes_with_limit(dir.path(), "sess-audio", "part_001.ogg", 64)
            .unwrap();
        assert_eq!(bytes, b"OggS123456");

        assert!(read_session_audio_bytes_with_limit(dir.path(), "sess-audio", "summary.txt", 64)
            .is_err());
        assert!(read_session_audio_bytes_with_limit(dir.path(), "sess-audio", "part_001.ogg", 4)
            .is_err());
        assert!(read_session_audio_bytes_with_limit(dir.path(), "../sess-audio", "part_001.ogg", 64)
            .is_err());
    }

    #[test]
    fn phone_manifest_validates_persists_atomically_and_dedups_against_local_sessions() {
        let dir = TempDir::new().unwrap();
        let sha_imported = "a".repeat(64);
        let sha_phone = "b".repeat(64);

        let entries = vec![
            PhoneRecordingMeta {
                session_id: "2026-12-30_morning".to_string(),
                display_name: "Morning standup\n".to_string(),
                recorded_at_ms: 1_798_600_000_000,
                duration_ms: Some(125_000),
                size_bytes: 1_024_000,
                sha256: Some(sha_phone.clone()),
            },
            PhoneRecordingMeta {
                session_id: "2026-12-29_review".to_string(),
                display_name: "  ".to_string(),
                recorded_at_ms: 1_798_500_000_000,
                duration_ms: None,
                size_bytes: 512_000,
                sha256: Some(sha_imported.to_ascii_uppercase()),
            },
        ];

        let saved = save_phone_manifest(dir.path(), &entries).unwrap();
        assert_eq!(saved.recordings.len(), 2);
        assert_eq!(saved.recordings[0].display_name, "Morning standup");
        assert_eq!(saved.recordings[1].display_name, "2026-12-29_review");
        assert_eq!(
            saved.recordings[1].sha256.as_deref(),
            Some(sha_imported.as_str())
        );

        let reloaded = load_phone_manifest(dir.path()).unwrap();
        assert_eq!(reloaded.recordings.len(), 2);

        let local_sessions = vec![SessionSummary {
            session_id: "different_local_name".to_string(),
            stage: "Archive".to_string(),
            files: vec![],
            has_transcript: true,
            has_summary_txt: false,
            has_processing_error: false,
            has_extraction_error: false,
            error_preview: None,
            hindsight_status: None,
            hindsight_error: None,
            has_hindsight_error: false,
        }];
        let mut known_shas = std::collections::HashSet::new();
        known_shas.insert(sha_imported);

        let merged = merge_phone_manifest_with_sessions(&reloaded, &local_sessions, &known_shas);
        assert_eq!(merged.len(), 2);
        assert_eq!(merged[0].sync_status, "on_phone");
        assert_eq!(merged[0].stage, None);
        assert_eq!(merged[1].sync_status, "imported");

        // Rejects invalid session_id, zero timestamp, and bad SHA-256
        assert!(validate_phone_manifest_entry(&PhoneRecordingMeta {
            session_id: "../escape".to_string(),
            display_name: "bad".to_string(),
            recorded_at_ms: 1000,
            duration_ms: None,
            size_bytes: 1,
            sha256: None,
        })
        .is_err());
        assert!(validate_phone_manifest_entry(&PhoneRecordingMeta {
            session_id: "ok-id".to_string(),
            display_name: "ok".to_string(),
            recorded_at_ms: 0,
            duration_ms: None,
            size_bytes: 1,
            sha256: None,
        })
        .is_err());
        assert!(validate_phone_manifest_entry(&PhoneRecordingMeta {
            session_id: "ok-id".to_string(),
            display_name: "ok".to_string(),
            recorded_at_ms: 1000,
            duration_ms: None,
            size_bytes: 1,
            sha256: Some("not-a-sha".to_string()),
        })
        .is_err());
    }
}
