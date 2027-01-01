use crate::http_policy::{
    truncate_str, url_origin as shared_url_origin, validate_base_url, MAX_ERROR_BODY_BYTES,
};
use crate::storage::{is_safe_segment, write_atomic_bytes};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fmt;
use std::fs;
use std::future::Future;
use std::path::Path;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

pub const DEFAULT_HINDSIGHT_BASE_URL: &str = "http://127.0.0.1:8888";
pub const DEFAULT_HINDSIGHT_BANK_ID: &str = "lifelog";
pub const DEFAULT_HINDSIGHT_TIMEOUT_SECS: u64 = 30;
pub const HINDSIGHT_STATUS_FILENAME: &str = "hindsight_status.json";
const CONFIG_FILENAME: &str = "hindsight_config.json";
const MAX_BANK_ID_LEN: usize = 64;
const MAX_MEMORY_CONTENT_CHARS: usize = 200_000;
const MAX_SUCCESS_BODY_BYTES: usize = 256 * 1024;

fn default_base_url() -> String {
    DEFAULT_HINDSIGHT_BASE_URL.to_string()
}

fn default_bank_id() -> String {
    DEFAULT_HINDSIGHT_BANK_ID.to_string()
}

fn default_true() -> bool {
    true
}

fn default_timeout_secs() -> u64 {
    DEFAULT_HINDSIGHT_TIMEOUT_SECS
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct HindsightConfig {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default = "default_base_url")]
    pub base_url: String,
    #[serde(default = "default_bank_id")]
    pub bank_id: String,
    #[serde(default)]
    pub api_key: Option<String>,
    #[serde(default)]
    pub auto_retain: bool,
    #[serde(default = "default_true")]
    pub include_transcript: bool,
    #[serde(default = "default_true")]
    pub include_summary: bool,
    #[serde(default = "default_timeout_secs")]
    pub timeout_secs: u64,
}

impl Default for HindsightConfig {
    fn default() -> Self {
        Self {
            enabled: false,
            base_url: DEFAULT_HINDSIGHT_BASE_URL.to_string(),
            bank_id: DEFAULT_HINDSIGHT_BANK_ID.to_string(),
            api_key: None,
            auto_retain: false,
            include_transcript: true,
            include_summary: true,
            timeout_secs: DEFAULT_HINDSIGHT_TIMEOUT_SECS,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct HindsightProbeResult {
    pub reachable: bool,
    pub base_url: String,
    pub bank_id: String,
    pub latency_ms: u64,
    pub status_code: u16,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct HindsightHealth {
    pub ok: bool,
    pub status_code: u16,
    pub latency_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SessionMemoryDoc {
    pub session_id: String,
    pub bank_id: String,
    pub content: String,
    pub payload_sha256: String,
    pub has_transcript: bool,
    pub has_summary: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct RetainReceipt {
    pub remote_id: Option<String>,
    pub status_code: u16,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum HindsightSyncState {
    Indexed,
    Pending,
    Failed,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct HindsightStatus {
    pub state: HindsightSyncState,
    pub bank_id: String,
    pub base_url_origin: String,
    pub payload_sha256: String,
    pub remote_id: Option<String>,
    pub last_attempt_at_ms: u64,
    pub indexed_at_ms: Option<u64>,
    pub attempt_count: u32,
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HindsightError {
    InvalidConfig(String),
    NotEnabled,
    Unreachable(String),
    Unauthorized(String),
    HttpStatus { status: u16, body: String },
    InvalidResponse(String),
    Io(String),
}

impl fmt::Display for HindsightError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            HindsightError::InvalidConfig(msg) => write!(f, "Invalid Memory config: {msg}"),
            HindsightError::NotEnabled => write!(f, "Memory sync is disabled in Settings"),
            HindsightError::Unreachable(msg) => write!(f, "Memory server unreachable: {msg}"),
            HindsightError::Unauthorized(msg) => {
                write!(f, "Memory server rejected credentials: {msg}")
            }
            HindsightError::HttpStatus { status, body } => {
                write!(f, "Memory server returned HTTP {status}: {body}")
            }
            HindsightError::InvalidResponse(msg) => write!(f, "Invalid Memory response: {msg}"),
            HindsightError::Io(msg) => write!(f, "Memory I/O error: {msg}"),
        }
    }
}

impl std::error::Error for HindsightError {}

/// Narrow async seam for long-term memory providers (native RPITIT — zero extra crates).
pub trait MemoryProvider: Send + Sync {
    fn health(&self) -> impl Future<Output = Result<HindsightHealth, HindsightError>> + Send;
    fn retain(
        &self,
        doc: &SessionMemoryDoc,
    ) -> impl Future<Output = Result<RetainReceipt, HindsightError>> + Send;
}

pub fn validate_and_normalize_hindsight_url(raw: &str) -> Result<String, HindsightError> {
    validate_base_url(raw, None).map_err(HindsightError::InvalidConfig)
}

pub fn hindsight_url_origin(raw: &str) -> Result<String, HindsightError> {
    shared_url_origin(raw, None).map_err(HindsightError::InvalidConfig)
}

/// Strictly validates `bank_id` as a safe single path segment (alphanumeric, `-`, `_`).
pub fn validate_bank_id(raw: &str) -> Result<String, HindsightError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(HindsightError::InvalidConfig(
            "Memory bank name cannot be empty".to_string(),
        ));
    }
    if trimmed.len() > MAX_BANK_ID_LEN {
        return Err(HindsightError::InvalidConfig(format!(
            "Memory bank name must be at most {MAX_BANK_ID_LEN} characters"
        )));
    }
    if !trimmed
        .bytes()
        .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return Err(HindsightError::InvalidConfig(
            "Memory bank name may only contain letters, numbers, '-' and '_'".to_string(),
        ));
    }
    Ok(trimmed.to_string())
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn sanitize_optional_key(raw: Option<&str>) -> Option<String> {
    raw.map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
}

pub fn load_hindsight_config(config_dir: &Path) -> Result<HindsightConfig, HindsightError> {
    let path = config_dir.join(CONFIG_FILENAME);
    if !path.is_file() {
        return Ok(HindsightConfig::default());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(&path, fs::Permissions::from_mode(0o600));
    }
    let content = fs::read_to_string(&path)
        .map_err(|e| HindsightError::Io(format!("Failed to read {}: {e}", path.display())))?;
    let mut cfg: HindsightConfig = serde_json::from_str(&content)
        .map_err(|e| HindsightError::InvalidConfig(format!("Corrupt Memory config JSON: {e}")))?;
    cfg.base_url = validate_and_normalize_hindsight_url(&cfg.base_url)?;
    cfg.bank_id = validate_bank_id(&cfg.bank_id)?;
    cfg.api_key = sanitize_optional_key(cfg.api_key.as_deref());
    if cfg.timeout_secs == 0 {
        cfg.timeout_secs = DEFAULT_HINDSIGHT_TIMEOUT_SECS;
    }
    Ok(cfg)
}

pub fn save_hindsight_config(
    config_dir: &Path,
    config: &HindsightConfig,
) -> Result<HindsightConfig, HindsightError> {
    let normalized_url = validate_and_normalize_hindsight_url(&config.base_url)?;
    let normalized_bank = validate_bank_id(&config.bank_id)?;
    let sanitized = HindsightConfig {
        enabled: config.enabled,
        base_url: normalized_url,
        bank_id: normalized_bank,
        api_key: sanitize_optional_key(config.api_key.as_deref()),
        auto_retain: config.auto_retain,
        include_transcript: config.include_transcript,
        include_summary: config.include_summary,
        timeout_secs: if config.timeout_secs == 0 {
            DEFAULT_HINDSIGHT_TIMEOUT_SECS
        } else {
            config.timeout_secs
        },
    };
    let json = serde_json::to_vec_pretty(&sanitized)
        .map_err(|e| HindsightError::Io(format!("Failed to serialize Memory config: {e}")))?;
    write_atomic_bytes(&config_dir.join(CONFIG_FILENAME), &json, true)
        .map_err(|e| HindsightError::Io(format!("Failed to write Memory config: {e}")))?;
    Ok(sanitized)
}

pub fn read_hindsight_status(archive_dir: &Path) -> Result<Option<HindsightStatus>, HindsightError> {
    let path = archive_dir.join(HINDSIGHT_STATUS_FILENAME);
    if !path.is_file() {
        return Ok(None);
    }
    let raw = fs::read_to_string(&path)
        .map_err(|e| HindsightError::Io(format!("Failed to read {}: {e}", path.display())))?;
    let status: HindsightStatus = serde_json::from_str(&raw).map_err(|e| {
        HindsightError::InvalidResponse(format!("Corrupt {HINDSIGHT_STATUS_FILENAME}: {e}"))
    })?;
    Ok(Some(status))
}

pub fn write_hindsight_status(
    archive_dir: &Path,
    status: &HindsightStatus,
) -> Result<(), HindsightError> {
    let json = serde_json::to_vec_pretty(status)
        .map_err(|e| HindsightError::Io(format!("Failed to serialize status: {e}")))?;
    write_atomic_bytes(&archive_dir.join(HINDSIGHT_STATUS_FILENAME), &json, false)
        .map_err(|e| HindsightError::Io(format!("Failed to write status: {e}")))
}

fn format_transcript_text(raw: &str) -> String {
    if let Ok(doc) = serde_json::from_str::<serde_json::Value>(raw) {
        if let Some(segments) = doc.get("segments").and_then(|v| v.as_array()) {
            let lines: Vec<String> = segments
                .iter()
                .filter_map(|seg| {
                    let text = seg.get("text").and_then(|t| t.as_str())?.trim();
                    if text.is_empty() {
                        return None;
                    }
                    if let Some(start) = seg.get("start").and_then(|s| s.as_f64()) {
                        let secs = start.max(0.0).floor() as u64;
                        Some(format!("[{:02}:{:02}] {text}", secs / 60, secs % 60))
                    } else {
                        Some(text.to_string())
                    }
                })
                .collect();
            if !lines.is_empty() {
                return lines.join("\n");
            }
        }
    }
    raw.trim().to_string()
}

fn truncate_chars(s: &str, max_chars: usize) -> String {
    if s.chars().count() <= max_chars {
        return s.to_string();
    }
    let truncated: String = s.chars().take(max_chars).collect();
    format!("{truncated}\n… (truncated)")
}

/// Builds a deterministic memory payload + SHA-256 fingerprint from `Archive/<session_id>/`.
pub fn extract_session_memory(
    archive_dir: &Path,
    session_id: &str,
    config: &HindsightConfig,
) -> Result<SessionMemoryDoc, HindsightError> {
    let bank_id = validate_bank_id(&config.bank_id)?;
    if !is_safe_segment(session_id) {
        return Err(HindsightError::InvalidConfig(
            "Invalid session ID".to_string(),
        ));
    }
    let mut parts = Vec::new();
    let mut has_transcript = false;
    let mut has_summary = false;

    if config.include_summary {
        let summary_path = archive_dir.join("summary.txt");
        if summary_path.is_file() {
            let raw = fs::read_to_string(&summary_path).map_err(|e| {
                HindsightError::Io(format!("Failed to read summary.txt: {e}"))
            })?;
            let trimmed = raw.trim();
            if !trimmed.is_empty() {
                has_summary = true;
                parts.push(format!("## Summary\n{trimmed}"));
            }
        }
    }

    if config.include_transcript {
        let transcript_path = archive_dir.join("transcript.json");
        if transcript_path.is_file() {
            let raw = fs::read_to_string(&transcript_path).map_err(|e| {
                HindsightError::Io(format!("Failed to read transcript.json: {e}"))
            })?;
            let formatted = format_transcript_text(&raw);
            if !formatted.is_empty() {
                has_transcript = true;
                parts.push(format!("## Transcript\n{formatted}"));
            }
        }
    }

    if parts.is_empty() {
        return Err(HindsightError::InvalidConfig(
            "No transcript or summary content available to index for this recording".to_string(),
        ));
    }

    let header = format!("# Recording: {session_id}");
    let combined = format!("{header}\n\n{}", parts.join("\n\n"));
    let content = truncate_chars(&combined, MAX_MEMORY_CONTENT_CHARS);

    let mut hasher = Sha256::new();
    hasher.update(bank_id.as_bytes());
    hasher.update(b"\n");
    hasher.update(session_id.as_bytes());
    hasher.update(b"\n");
    hasher.update(content.as_bytes());
    let payload_sha256 = hex::encode(hasher.finalize());

    Ok(SessionMemoryDoc {
        session_id: session_id.to_string(),
        bank_id,
        content,
        payload_sha256,
        has_transcript,
        has_summary,
    })
}

pub struct HindsightClient {
    http: reqwest::Client,
    base_url: String,
    bank_id: String,
    api_key: Option<String>,
}

impl HindsightClient {
    pub fn new(config: &HindsightConfig) -> Result<Self, HindsightError> {
        let base_url = validate_and_normalize_hindsight_url(&config.base_url)?;
        let bank_id = validate_bank_id(&config.bank_id)?;
        let timeout_secs = if config.timeout_secs == 0 {
            DEFAULT_HINDSIGHT_TIMEOUT_SECS
        } else {
            config.timeout_secs
        };
        let http = reqwest::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(Duration::from_secs(timeout_secs))
            .build()
            .map_err(|e| HindsightError::Io(format!("Failed to build HTTP client: {e}")))?;
        Ok(Self {
            http,
            base_url,
            bank_id,
            api_key: sanitize_optional_key(config.api_key.as_deref()),
        })
    }

    fn apply_auth(&self, req: reqwest::RequestBuilder) -> reqwest::RequestBuilder {
        match &self.api_key {
            Some(key) => req.bearer_auth(key),
            None => req,
        }
    }
}

fn redact_secret(text: &str, api_key: Option<&str>) -> String {
    match api_key.filter(|k| !k.is_empty()) {
        Some(secret) => text.replace(secret, "[REDACTED]"),
        None => text.to_string(),
    }
}

async fn read_capped_body(
    mut resp: reqwest::Response,
    max_bytes: usize,
) -> Result<String, HindsightError> {
    let mut buf = Vec::with_capacity(max_bytes.min(4096));
    let mut truncated = false;
    loop {
        match resp.chunk().await {
            Ok(Some(chunk)) => {
                let remaining = max_bytes.saturating_sub(buf.len());
                if remaining == 0 {
                    truncated = true;
                    break;
                }
                if chunk.len() > remaining {
                    buf.extend_from_slice(&chunk[..remaining]);
                    truncated = true;
                    break;
                }
                buf.extend_from_slice(&chunk);
            }
            Ok(None) => break,
            Err(err) => {
                return Err(HindsightError::Unreachable(format!(
                    "Incomplete response body: {err}"
                )));
            }
        }
    }
    let text = String::from_utf8_lossy(&buf);
    let trimmed = text.trim();
    if truncated {
        Ok(format!("{trimmed}… (truncated)"))
    } else {
        Ok(trimmed.to_string())
    }
}

impl MemoryProvider for HindsightClient {
    async fn health(&self) -> Result<HindsightHealth, HindsightError> {
        let url = format!("{}/health", self.base_url);
        let started = Instant::now();
        let req = self.apply_auth(self.http.get(&url));
        let resp = req
            .send()
            .await
            .map_err(|e| HindsightError::Unreachable(redact_secret(&e.to_string(), self.api_key.as_deref())))?;
        let latency_ms = started.elapsed().as_millis() as u64;
        let status = resp.status();
        let code = status.as_u16();
        if code == 401 || code == 403 {
            let body = read_capped_body(resp, MAX_ERROR_BODY_BYTES)
                .await
                .unwrap_or_else(|e| e.to_string());
            return Err(HindsightError::Unauthorized(redact_secret(
                &body,
                self.api_key.as_deref(),
            )));
        }
        if status.is_redirection() {
            return Err(HindsightError::HttpStatus {
                status: code,
                body: "Unexpected redirect refused to protect credentials".to_string(),
            });
        }
        if !status.is_success() {
            let body = read_capped_body(resp, MAX_ERROR_BODY_BYTES)
                .await
                .unwrap_or_else(|e| e.to_string());
            return Err(HindsightError::HttpStatus {
                status: code,
                body: redact_secret(&body, self.api_key.as_deref()),
            });
        }
        Ok(HindsightHealth {
            ok: true,
            status_code: code,
            latency_ms,
        })
    }

    async fn retain(&self, doc: &SessionMemoryDoc) -> Result<RetainReceipt, HindsightError> {
        let bank = validate_bank_id(&doc.bank_id)?;
        if bank != self.bank_id {
            return Err(HindsightError::InvalidConfig(
                "Document bank_id does not match client bank_id".to_string(),
            ));
        }
        let url = format!("{}/v1/default/banks/{bank}/memories", self.base_url);
        let payload = serde_json::json!({
            "items": [
                {
                    "content": doc.content,
                    "context": format!("audio-lifelog:{}", doc.session_id),
                    "metadata": {
                        "source": "audio-lifelog",
                        "session_id": doc.session_id,
                        "payload_sha256": doc.payload_sha256,
                        "has_transcript": doc.has_transcript,
                        "has_summary": doc.has_summary,
                    }
                }
            ]
        });
        let req = self.apply_auth(self.http.post(&url).json(&payload));
        let resp = req
            .send()
            .await
            .map_err(|e| HindsightError::Unreachable(redact_secret(&e.to_string(), self.api_key.as_deref())))?;
        let status = resp.status();
        let code = status.as_u16();
        if code == 401 || code == 403 {
            let body = read_capped_body(resp, MAX_ERROR_BODY_BYTES)
                .await
                .unwrap_or_else(|e| e.to_string());
            return Err(HindsightError::Unauthorized(redact_secret(
                &body,
                self.api_key.as_deref(),
            )));
        }
        if status.is_redirection() {
            return Err(HindsightError::HttpStatus {
                status: code,
                body: "Unexpected redirect refused to protect credentials".to_string(),
            });
        }
        if !status.is_success() {
            let body = read_capped_body(resp, MAX_ERROR_BODY_BYTES)
                .await
                .unwrap_or_else(|e| e.to_string());
            return Err(HindsightError::HttpStatus {
                status: code,
                body: redact_secret(&body, self.api_key.as_deref()),
            });
        }
        let raw = read_capped_body(resp, MAX_SUCCESS_BODY_BYTES)
            .await
            .map_err(|e| {
                HindsightError::Unreachable(redact_secret(&e.to_string(), self.api_key.as_deref()))
            })?;
        let remote_id = if raw.is_empty() {
            None
        } else {
            serde_json::from_str::<serde_json::Value>(&raw)
                .ok()
                .and_then(|v| {
                    v.get("id")
                        .or_else(|| v.get("operation_id"))
                        .and_then(|id| id.as_str())
                        .map(str::to_string)
                })
        };
        Ok(RetainReceipt {
            remote_id,
            status_code: code,
        })
    }
}

pub async fn probe_hindsight_endpoint(
    config: &HindsightConfig,
) -> Result<HindsightProbeResult, HindsightError> {
    let client = HindsightClient::new(config)?;
    let health = client.health().await?;
    Ok(HindsightProbeResult {
        reachable: health.ok,
        base_url: client.base_url,
        bank_id: client.bank_id,
        latency_ms: health.latency_ms,
        status_code: health.status_code,
    })
}

/// Idempotently retains `Archive/<session_id>/` into Hindsight and persists `hindsight_status.json`.
/// Never modifies or deletes audio, transcript, or summary files; persists failures explicitly.
pub async fn retain_session_memory(
    archive_dir: &Path,
    session_id: &str,
    config: &HindsightConfig,
) -> Result<HindsightStatus, HindsightError> {
    if !config.enabled {
        return Err(HindsightError::NotEnabled);
    }
    let client = HindsightClient::new(config)?;
    let origin = hindsight_url_origin(&client.base_url)?;
    let doc = extract_session_memory(archive_dir, session_id, config)?;
    let existing = read_hindsight_status(archive_dir).ok().flatten();

    if let Some(ref prev) = existing {
        if prev.state == HindsightSyncState::Indexed
            && prev.payload_sha256 == doc.payload_sha256
            && prev.bank_id == doc.bank_id
            && prev.base_url_origin == origin
        {
            return Ok(prev.clone());
        }
    }

    let attempt_count = existing
        .as_ref()
        .map(|p| p.attempt_count.saturating_add(1))
        .unwrap_or(1);
    let now_ms = now_epoch_ms();

    match client.retain(&doc).await {
        Ok(receipt) => {
            let status = HindsightStatus {
                state: HindsightSyncState::Indexed,
                bank_id: doc.bank_id,
                base_url_origin: origin,
                payload_sha256: doc.payload_sha256,
                remote_id: receipt.remote_id,
                last_attempt_at_ms: now_ms,
                indexed_at_ms: Some(now_ms),
                attempt_count,
                last_error: None,
            };
            write_hindsight_status(archive_dir, &status)?;
            Ok(status)
        }
        Err(err) => {
            let redacted = redact_secret(&err.to_string(), client.api_key.as_deref());
            let status = HindsightStatus {
                state: HindsightSyncState::Failed,
                bank_id: doc.bank_id,
                base_url_origin: origin,
                payload_sha256: doc.payload_sha256,
                remote_id: existing.and_then(|p| p.remote_id),
                last_attempt_at_ms: now_ms,
                indexed_at_ms: None,
                attempt_count,
                last_error: Some(truncate_str(&redacted, 512)),
            };
            write_hindsight_status(archive_dir, &status)?;
            Err(err)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::extract::State;
    use axum::http::{HeaderMap, StatusCode};
    use axum::routing::{get, post};
    use axum::{Json, Router};
    use std::sync::{Arc, Mutex};
    use tempfile::tempdir;
    use tokio::net::TcpListener;

    #[derive(Clone, Default)]
    struct MockState {
        auth_seen: Arc<Mutex<Vec<Option<String>>>>,
        retain_calls: Arc<Mutex<usize>>,
        health_status: u16,
        retain_status: u16,
        redirect_to: Option<String>,
    }

    async fn spawn_mock(state: MockState) -> String {
        let health_state = state.clone();
        let retain_state = state.clone();
        let app = Router::new()
            .route(
                "/health",
                get(move |headers: HeaderMap, State(_s): State<MockState>| {
                    let st = health_state.clone();
                    async move {
                        let auth = headers
                            .get("authorization")
                            .and_then(|v| v.to_str().ok())
                            .map(str::to_string);
                        st.auth_seen.lock().unwrap().push(auth);
                        if let Some(loc) = st.redirect_to {
                            return (
                                StatusCode::FOUND,
                                [("location", loc)],
                                Json(serde_json::json!({})),
                            );
                        }
                        let code = StatusCode::from_u16(st.health_status).unwrap();
                        (code, [("location", String::new())], Json(serde_json::json!({"ok": code.is_success()})))
                    }
                }),
            )
            .route(
                "/v1/default/banks/:bank_id/memories",
                post(move |headers: HeaderMap, State(_s): State<MockState>| {
                    let st = retain_state.clone();
                    async move {
                        let auth = headers
                            .get("authorization")
                            .and_then(|v| v.to_str().ok())
                            .map(str::to_string);
                        st.auth_seen.lock().unwrap().push(auth);
                        *st.retain_calls.lock().unwrap() += 1;
                        let code = StatusCode::from_u16(st.retain_status).unwrap();
                        (code, Json(serde_json::json!({"id": "mem_123"})))
                    }
                }),
            )
            .with_state(state);

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });
        format!("http://{addr}")
    }

    #[test]
    fn validates_url_and_bank_id_fail_closed() {
        assert_eq!(
            validate_and_normalize_hindsight_url("http://127.0.0.1:8888/").unwrap(),
            "http://127.0.0.1:8888"
        );
        assert!(validate_and_normalize_hindsight_url("http://example.com:8888").is_err());
        assert_eq!(
            validate_and_normalize_hindsight_url("https://memory.example.com/").unwrap(),
            "https://memory.example.com"
        );
        assert_eq!(validate_bank_id("lifelog_2026-main").unwrap(), "lifelog_2026-main");
        assert!(validate_bank_id("../escape").is_err());
        assert!(validate_bank_id("a/b").is_err());
        assert!(validate_bank_id("").is_err());
    }

    #[test]
    fn saves_loads_config_atomically_and_rejects_corrupt_json() {
        let dir = tempdir().unwrap();
        let cfg = HindsightConfig {
            enabled: true,
            base_url: "http://127.0.0.1:8888/".to_string(),
            bank_id: "my-bank".to_string(),
            api_key: Some("  secret-token  ".to_string()),
            auto_retain: true,
            include_transcript: true,
            include_summary: true,
            timeout_secs: 15,
        };
        let saved = save_hindsight_config(dir.path(), &cfg).unwrap();
        assert_eq!(saved.base_url, "http://127.0.0.1:8888");
        assert_eq!(saved.api_key.as_deref(), Some("secret-token"));
        let loaded = load_hindsight_config(dir.path()).unwrap();
        assert_eq!(loaded, saved);

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let mode = fs::metadata(dir.path().join(CONFIG_FILENAME))
                .unwrap()
                .permissions()
                .mode()
                & 0o777;
            assert_eq!(mode, 0o600);
        }

        fs::write(dir.path().join(CONFIG_FILENAME), "{bad json").unwrap();
        assert!(matches!(
            load_hindsight_config(dir.path()),
            Err(HindsightError::InvalidConfig(_))
        ));
    }

    #[test]
    fn extract_session_memory_hashes_deterministically() {
        let dir = tempdir().unwrap();
        fs::write(
            dir.path().join("transcript.json"),
            r#"{"segments":[{"start":12.3,"text":"Hello world"}]}"#,
        )
        .unwrap();
        fs::write(dir.path().join("summary.txt"), "Brief meeting recap.").unwrap();

        let cfg = HindsightConfig::default();
        let a = extract_session_memory(dir.path(), "s1", &cfg).unwrap();
        let b = extract_session_memory(dir.path(), "s1", &cfg).unwrap();
        assert_eq!(a.payload_sha256, b.payload_sha256);
        assert!(a.has_transcript && a.has_summary);
        assert!(a.content.contains("Brief meeting recap."));
        assert!(a.content.contains("[00:12] Hello world"));
    }

    #[tokio::test]
    async fn health_probe_checks_auth_and_refuses_redirects() {
        let ok_state = MockState {
            health_status: 200,
            retain_status: 200,
            ..Default::default()
        };
        let base_url = spawn_mock(ok_state.clone()).await;
        let cfg = HindsightConfig {
            enabled: true,
            base_url: base_url.clone(),
            api_key: Some("tok-123".to_string()),
            ..Default::default()
        };
        let probe = probe_hindsight_endpoint(&cfg).await.unwrap();
        assert!(probe.reachable);
        assert_eq!(
            ok_state.auth_seen.lock().unwrap()[0].as_deref(),
            Some("Bearer tok-123")
        );

        let redirect_state = MockState {
            health_status: 302,
            retain_status: 200,
            redirect_to: Some("http://127.0.0.1:9999/leak".to_string()),
            ..Default::default()
        };
        let redir_url = spawn_mock(redirect_state).await;
        let err = probe_hindsight_endpoint(&HindsightConfig {
            enabled: true,
            base_url: redir_url,
            api_key: Some("tok-secret".to_string()),
            ..Default::default()
        })
        .await
        .unwrap_err();
        assert!(matches!(err, HindsightError::HttpStatus { status: 302, .. }));
    }

    #[tokio::test]
    async fn retain_is_idempotent_persists_failure_and_recovers_on_retry() {
        let dir = tempdir().unwrap();
        fs::write(dir.path().join("summary.txt"), "Notes here").unwrap();

        let failing = MockState {
            health_status: 200,
            retain_status: 500,
            ..Default::default()
        };
        let fail_url = spawn_mock(failing).await;
        let fail_cfg = HindsightConfig {
            enabled: true,
            base_url: fail_url,
            ..Default::default()
        };
        assert!(retain_session_memory(dir.path(), "s_retry", &fail_cfg)
            .await
            .is_err());
        let failed_status = read_hindsight_status(dir.path()).unwrap().unwrap();
        assert_eq!(failed_status.state, HindsightSyncState::Failed);
        assert_eq!(failed_status.attempt_count, 1);
        assert!(dir.path().join("summary.txt").is_file());

        let ok_state = MockState {
            health_status: 200,
            retain_status: 200,
            ..Default::default()
        };
        let ok_url = spawn_mock(ok_state.clone()).await;
        let ok_cfg = HindsightConfig {
            enabled: true,
            base_url: ok_url,
            ..Default::default()
        };
        let indexed = retain_session_memory(dir.path(), "s_retry", &ok_cfg)
            .await
            .unwrap();
        assert_eq!(indexed.state, HindsightSyncState::Indexed);
        assert_eq!(indexed.remote_id.as_deref(), Some("mem_123"));
        assert_eq!(indexed.attempt_count, 2);

        // Second call with identical payload + bank + origin skips HTTP upload.
        let skipped = retain_session_memory(dir.path(), "s_retry", &ok_cfg)
            .await
            .unwrap();
        assert_eq!(skipped.attempt_count, 2);
        assert_eq!(*ok_state.retain_calls.lock().unwrap(), 1);
    }

    #[test]
    fn extract_session_memory_rejects_unsafe_session_ids() {
        let dir = tempdir().unwrap();
        fs::write(dir.path().join("summary.txt"), "Notes").unwrap();
        let cfg = HindsightConfig::default();
        for bad in ["", " ", "..", "a/b", "a\\b", "s1\n# injected", "s1\r\nheader"] {
            assert!(
                matches!(
                    extract_session_memory(dir.path(), bad, &cfg),
                    Err(HindsightError::InvalidConfig(_))
                ),
                "expected InvalidConfig for session_id={bad:?}"
            );
        }
    }

    #[tokio::test]
    async fn retain_redacts_api_key_in_persisted_error_body() {
        let dir = tempdir().unwrap();
        fs::write(dir.path().join("summary.txt"), "Notes").unwrap();
        let secret = "sk-super-secret-token-999";
        let app = Router::new().route(
            "/v1/default/banks/:bank_id/memories",
            post(move || async move {
                (
                    StatusCode::BAD_GATEWAY,
                    format!("upstream rejected key {secret} verbatim"),
                )
            }),
        );
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let cfg = HindsightConfig {
            enabled: true,
            base_url: format!("http://{addr}"),
            api_key: Some(secret.to_string()),
            ..Default::default()
        };
        let err = retain_session_memory(dir.path(), "s_redact", &cfg)
            .await
            .unwrap_err();
        assert!(!err.to_string().contains(secret));
        let status = read_hindsight_status(dir.path()).unwrap().unwrap();
        let saved_err = status.last_error.unwrap_or_default();
        assert!(!saved_err.contains(secret));
        assert!(saved_err.contains("[REDACTED]"));
    }

    #[tokio::test]
    async fn read_capped_body_errors_on_truncated_chunk_stream() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            if let Ok((mut sock, _)) = listener.accept().await {
                let mut req_buf = [0u8; 1024];
                let _ = sock.read(&mut req_buf).await;
                // Advertise Content-Length: 200, send only partial JSON, then abort TCP.
                let _ = sock
                    .write_all(
                        b"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 200\r\n\r\n{\"id\":\"part",
                    )
                    .await;
                let _ = sock.flush().await;
                drop(sock);
            }
        });

        let dir = tempdir().unwrap();
        fs::write(dir.path().join("summary.txt"), "Notes").unwrap();
        let cfg = HindsightConfig {
            enabled: true,
            base_url: format!("http://{addr}"),
            ..Default::default()
        };
        let res = retain_session_memory(dir.path(), "s_trunc", &cfg).await;
        assert!(res.is_err(), "expected error on aborted 2xx response body");
        let status = read_hindsight_status(dir.path()).unwrap().unwrap();
        assert_eq!(status.state, HindsightSyncState::Failed);
    }
}
