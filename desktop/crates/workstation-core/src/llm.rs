use crate::network::{is_tailscale_ipv4, is_tailscale_ipv6, is_ula_ipv6};
use crate::storage::write_atomic_bytes;
use serde::{Deserialize, Serialize};
use std::fmt;
use std::fs;
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

pub const DEFAULT_LLM_BASE_URL: &str = "http://127.0.0.1:11434/v1";
pub const DEFAULT_LLM_TIMEOUT_SECS: u64 = 120;
pub const SUMMARY_TXT_FILENAME: &str = "summary.txt";
const EXTRACTION_ERROR_FILENAME: &str = "extraction_error.txt";
const CONFIG_FILENAME: &str = "llm_config.json";
const MAX_ERROR_BODY_BYTES: usize = 8 * 1024;
const MAX_TRANSCRIPT_CHARS: usize = 200_000;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct LlmConfig {
    pub base_url: String,
    pub model: String,
    pub api_key: Option<String>,
    pub auto_extract: bool,
    #[serde(default = "default_timeout_secs")]
    pub timeout_secs: u64,
}

fn default_timeout_secs() -> u64 {
    DEFAULT_LLM_TIMEOUT_SECS
}

impl Default for LlmConfig {
    fn default() -> Self {
        Self {
            base_url: DEFAULT_LLM_BASE_URL.to_string(),
            model: String::new(),
            api_key: None,
            auto_extract: false,
            timeout_secs: DEFAULT_LLM_TIMEOUT_SECS,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct LlmProbeResult {
    pub reachable: bool,
    pub base_url: String,
    pub latency_ms: u64,
    pub models: Vec<String>,
    #[serde(default)]
    pub models_endpoint_unsupported: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LlmError {
    InvalidConfig(String),
    Unreachable(String),
    Unauthorized(String),
    HttpStatus { status: u16, body: String },
    InvalidResponse(String),
    Io(String),
}

impl fmt::Display for LlmError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            LlmError::InvalidConfig(msg) => write!(f, "Invalid LLM config: {msg}"),
            LlmError::Unreachable(msg) => write!(f, "LLM endpoint unreachable: {msg}"),
            LlmError::Unauthorized(msg) => write!(f, "LLM endpoint rejected credentials: {msg}"),
            LlmError::HttpStatus { status, body } => {
                write!(f, "LLM endpoint returned HTTP {status}: {body}")
            }
            LlmError::InvalidResponse(msg) => write!(f, "Invalid LLM response: {msg}"),
            LlmError::Io(msg) => write!(f, "LLM I/O error: {msg}"),
        }
    }
}

impl std::error::Error for LlmError {}

fn truncate_str(s: &str, max_bytes: usize) -> String {
    if s.len() <= max_bytes {
        return s.to_string();
    }
    let mut end = max_bytes;
    while !s.is_char_boundary(end) && end > 0 {
        end -= 1;
    }
    format!("{}… (truncated)", &s[..end])
}

pub fn is_local_or_private_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    let bare = lower.trim_start_matches('[').trim_end_matches(']');
    if bare == "localhost" || bare.ends_with(".local") || bare.ends_with(".ts.net") {
        return true;
    }
    match bare.parse::<IpAddr>() {
        Ok(IpAddr::V4(v4)) => v4.is_loopback() || v4.is_private() || is_tailscale_ipv4(v4),
        Ok(IpAddr::V6(v6)) => v6.is_loopback() || is_tailscale_ipv6(v6) || is_ula_ipv6(v6),
        Err(_) => false,
    }
}

fn split_authority_and_path(rest: &str) -> (&str, &str) {
    match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, ""),
    }
}

fn parse_port(port_part: &str) -> Result<u16, LlmError> {
    if port_part.is_empty() || !port_part.bytes().all(|b| b.is_ascii_digit()) {
        return Err(LlmError::InvalidConfig("Invalid port number".to_string()));
    }
    let port: u16 = port_part
        .parse()
        .map_err(|_| LlmError::InvalidConfig("Invalid port number".to_string()))?;
    if port == 0 {
        return Err(LlmError::InvalidConfig("Port must be between 1 and 65535".to_string()));
    }
    Ok(port)
}

fn extract_host_and_port(authority: &str) -> Result<(String, Option<u16>), LlmError> {
    if authority.is_empty() || authority.contains('@') {
        return Err(LlmError::InvalidConfig(
            "URL must contain a host without embedded credentials".to_string(),
        ));
    }
    if authority.starts_with('[') {
        let Some(end) = authority.find(']') else {
            return Err(LlmError::InvalidConfig("Unclosed IPv6 host".to_string()));
        };
        let inner = &authority[1..end];
        if inner.parse::<std::net::Ipv6Addr>().is_err() {
            return Err(LlmError::InvalidConfig("Invalid IPv6 host literal".to_string()));
        }
        let port = if let Some(port_part) = authority[end + 1..].strip_prefix(':') {
            Some(parse_port(port_part)?)
        } else if end + 1 != authority.len() {
            return Err(LlmError::InvalidConfig("Invalid IPv6 authority".to_string()));
        } else {
            None
        };
        return Ok((authority[..=end].to_ascii_lowercase(), port));
    }

    if authority.matches(':').count() > 1 {
        return Err(LlmError::InvalidConfig(
            "IPv6 hosts must be wrapped in brackets, e.g. http://[::1]:11434/v1".to_string(),
        ));
    }

    let (host, port) = if let Some((h, port_part)) = authority.split_once(':') {
        (h, Some(parse_port(port_part)?))
    } else {
        (authority, None)
    };
    if host.is_empty() {
        return Err(LlmError::InvalidConfig("URL host cannot be empty".to_string()));
    }
    Ok((host.to_ascii_lowercase(), port))
}

pub fn validate_and_normalize_base_url(raw: &str) -> Result<String, LlmError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(LlmError::InvalidConfig("Base URL cannot be empty".to_string()));
    }
    if trimmed.chars().any(char::is_whitespace) || trimmed.chars().any(char::is_control) {
        return Err(LlmError::InvalidConfig(
            "Base URL must not contain whitespace or control characters".to_string(),
        ));
    }
    if trimmed.contains('?') || trimmed.contains('#') || trimmed.contains('\\') {
        return Err(LlmError::InvalidConfig(
            "Base URL must not contain query strings, fragments, or backslashes".to_string(),
        ));
    }

    let Some((scheme_raw, rest)) = trimmed.split_once("://") else {
        return Err(LlmError::InvalidConfig(
            "Base URL must start with http:// or https://".to_string(),
        ));
    };
    let scheme = scheme_raw.to_ascii_lowercase();
    if scheme != "http" && scheme != "https" {
        return Err(LlmError::InvalidConfig(
            "Base URL must start with http:// or https://".to_string(),
        ));
    }

    let (authority, path) = split_authority_and_path(rest);
    if path.split('/').any(|seg| seg == "..") {
        return Err(LlmError::InvalidConfig(
            "Base URL path must not contain '..' segments".to_string(),
        ));
    }
    let (host, port) = extract_host_and_port(authority)?;

    if scheme == "http" && !is_local_or_private_host(&host) {
        return Err(LlmError::InvalidConfig(format!(
            "Cleartext http:// is blocked for public host '{host}'. Use https:// or a local/Tailscale address."
        )));
    }

    let trimmed_path = path.trim_end_matches('/');
    let normalized_path = if trimmed_path.is_empty() {
        "/v1"
    } else {
        trimmed_path
    };
    let auth_norm = match port {
        Some(p) => format!("{host}:{p}"),
        None => host,
    };

    Ok(format!("{scheme}://{auth_norm}{normalized_path}"))
}

/// Extract normalized origin (`scheme://host[:port]`) for credential-scoping comparisons.
pub fn url_origin(raw: &str) -> Result<String, LlmError> {
    let normalized = validate_and_normalize_base_url(raw)?;
    let (scheme, rest) = normalized
        .split_once("://")
        .ok_or_else(|| LlmError::InvalidConfig("Malformed URL".to_string()))?;
    let (authority, _) = split_authority_and_path(rest);
    Ok(format!("{scheme}://{authority}"))
}

pub fn load_llm_config(config_dir: &Path) -> Result<LlmConfig, LlmError> {
    let path = config_dir.join(CONFIG_FILENAME);
    if !path.is_file() {
        return Ok(LlmConfig::default());
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(&path, fs::Permissions::from_mode(0o600));
    }
    let content = fs::read_to_string(&path)
        .map_err(|e| LlmError::Io(format!("Failed to read {}: {e}", path.display())))?;
    let mut cfg: LlmConfig = serde_json::from_str(&content)
        .map_err(|e| LlmError::InvalidConfig(format!("Corrupt LLM config JSON: {e}")))?;
    cfg.base_url = validate_and_normalize_base_url(&cfg.base_url)?;
    if cfg.timeout_secs == 0 {
        cfg.timeout_secs = DEFAULT_LLM_TIMEOUT_SECS;
    }
    Ok(cfg)
}

pub fn save_llm_config(config_dir: &Path, config: &LlmConfig) -> Result<LlmConfig, LlmError> {
    let normalized_url = validate_and_normalize_base_url(&config.base_url)?;
    let sanitized = LlmConfig {
        base_url: normalized_url,
        model: config.model.trim().to_string(),
        api_key: config
            .api_key
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string),
        auto_extract: config.auto_extract,
        timeout_secs: if config.timeout_secs == 0 {
            DEFAULT_LLM_TIMEOUT_SECS
        } else {
            config.timeout_secs
        },
    };
    let json = serde_json::to_string_pretty(&sanitized)
        .map_err(|e| LlmError::Io(format!("Failed to serialize LLM config: {e}")))?;
    write_atomic_bytes(&config_dir.join(CONFIG_FILENAME), json.as_bytes(), true)
        .map_err(|e| LlmError::Io(format!("Failed to save LLM config: {e}")))?;
    Ok(sanitized)
}

fn build_http_client(timeout_secs: u64) -> Result<reqwest::Client, LlmError> {
    reqwest::Client::builder()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(Duration::from_secs(timeout_secs.max(1)))
        .build()
        .map_err(|e| LlmError::InvalidConfig(format!("Failed to build HTTP client: {e}")))
}

#[derive(Deserialize)]
struct ModelsListResponse {
    data: Vec<ModelEntry>,
}

#[derive(Deserialize)]
struct ModelEntry {
    id: String,
}

pub async fn probe_llm_endpoint(config: &LlmConfig) -> Result<LlmProbeResult, LlmError> {
    let base_url = validate_and_normalize_base_url(&config.base_url)?;
    let client = build_http_client(config.timeout_secs.min(15))?;
    let url = format!("{base_url}/models");

    let mut req = client.get(&url);
    if let Some(key) = config.api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        req = req.bearer_auth(key);
    }

    let started = Instant::now();
    let resp = req
        .send()
        .await
        .map_err(|e| LlmError::Unreachable(format!("{url}: {e}")))?;
    let latency_ms = started.elapsed().as_millis() as u64;
    let status = resp.status();

    if status == reqwest::StatusCode::UNAUTHORIZED || status == reqwest::StatusCode::FORBIDDEN {
        let body = truncate_str(&resp.text().await.unwrap_or_default(), MAX_ERROR_BODY_BYTES);
        return Err(LlmError::Unauthorized(format!("HTTP {}: {}", status.as_u16(), body)));
    }
    if status == reqwest::StatusCode::NOT_FOUND
        || status == reqwest::StatusCode::METHOD_NOT_ALLOWED
    {
        return Ok(LlmProbeResult {
            reachable: true,
            base_url,
            latency_ms,
            models: Vec::new(),
            models_endpoint_unsupported: true,
        });
    }
    if status.is_redirection() {
        return Err(LlmError::InvalidConfig(format!(
            "Endpoint redirected (HTTP {}); enter the final URL directly.",
            status.as_u16()
        )));
    }
    if !status.is_success() {
        let body = truncate_str(&resp.text().await.unwrap_or_default(), MAX_ERROR_BODY_BYTES);
        return Err(LlmError::HttpStatus {
            status: status.as_u16(),
            body,
        });
    }

    let parsed: ModelsListResponse = resp
        .json()
        .await
        .map_err(|e| LlmError::InvalidResponse(format!("Expected OpenAI /models JSON: {e}")))?;
    let mut models: Vec<String> = parsed.data.into_iter().map(|m| m.id).collect();
    models.sort();

    Ok(LlmProbeResult {
        reachable: true,
        base_url,
        latency_ms,
        models,
        models_endpoint_unsupported: false,
    })
}

#[derive(Deserialize)]
struct TranscriptDocument {
    #[serde(default)]
    segments: Vec<TranscriptSegment>,
}

#[derive(Deserialize)]
struct TranscriptSegment {
    #[serde(default)]
    text: String,
}

pub fn extract_transcript_text(transcript_json: &str) -> Result<String, LlmError> {
    let doc: TranscriptDocument = serde_json::from_str(transcript_json)
        .map_err(|e| LlmError::InvalidResponse(format!("Invalid transcript JSON: {e}")))?;
    let lines: Vec<&str> = doc
        .segments
        .iter()
        .map(|s| s.text.trim())
        .filter(|t| !t.is_empty())
        .collect();
    if lines.is_empty() {
        return Err(LlmError::InvalidResponse(
            "Transcript contains no non-empty speech segments".to_string(),
        ));
    }
    Ok(lines.join("\n"))
}

pub fn strip_think_blocks(raw: &str) -> String {
    let mut out = raw.to_string();
    while let Some(start) = out.find("<think>") {
        if let Some(rel_end) = out[start..].find("</think>") {
            let end = start + rel_end + "</think>".len();
            out.replace_range(start..end, "");
        } else {
            out.truncate(start);
            break;
        }
    }
    out.trim().to_string()
}

#[derive(Serialize)]
struct ChatCompletionRequest<'a> {
    model: &'a str,
    messages: [ChatMessage<'a>; 2],
    temperature: f32,
}

#[derive(Serialize)]
struct ChatMessage<'a> {
    role: &'a str,
    content: &'a str,
}

#[derive(Deserialize)]
struct ChatCompletionResponse {
    choices: Vec<ChatChoice>,
}

#[derive(Deserialize)]
struct ChatChoice {
    message: ChatChoiceMessage,
}

#[derive(Deserialize)]
struct ChatChoiceMessage {
    content: serde_json::Value,
}

fn extract_message_text(value: serde_json::Value) -> Option<String> {
    match value {
        serde_json::Value::String(s) => Some(s),
        serde_json::Value::Array(parts) => {
            let joined: Vec<String> = parts
                .into_iter()
                .filter_map(|part| {
                    part.get("text")
                        .and_then(|v| v.as_str())
                        .map(str::to_string)
                })
                .collect();
            if joined.is_empty() {
                None
            } else {
                Some(joined.join("\n"))
            }
        }
        _ => None,
    }
}

pub async fn extract_with_openai_compat(
    config: &LlmConfig,
    session_id: &str,
    transcript_text: &str,
) -> Result<String, LlmError> {
    let base_url = validate_and_normalize_base_url(&config.base_url)?;
    let model = config.model.trim();
    if model.is_empty() {
        return Err(LlmError::InvalidConfig(
            "Model name is required before extracting a summary".to_string(),
        ));
    }
    if transcript_text.chars().count() > MAX_TRANSCRIPT_CHARS {
        return Err(LlmError::InvalidConfig(format!(
            "Transcript exceeds the {} character single-pass limit; split the session or use a smaller chunk",
            MAX_TRANSCRIPT_CHARS
        )));
    }

    let client = build_http_client(config.timeout_secs)?;
    let url = format!("{base_url}/chat/completions");
    let user_prompt = format!(
        "Session: {session_id}\n\nExtract clear plain text notes from this transcript with sections for Summary, Action Items, and Key Facts. Return plain text only.\n\nTranscript:\n{transcript_text}"
    );
    let payload = ChatCompletionRequest {
        model,
        messages: [
            ChatMessage {
                role: "system",
                content: "You turn raw audio transcripts into concise, accurate plain-text notes.",
            },
            ChatMessage {
                role: "user",
                content: &user_prompt,
            },
        ],
        temperature: 0.2,
    };

    let mut req = client.post(&url).json(&payload);
    if let Some(key) = config.api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        req = req.bearer_auth(key);
    }

    let resp = req
        .send()
        .await
        .map_err(|e| LlmError::Unreachable(format!("{url}: {e}")))?;
    let status = resp.status();

    if status == reqwest::StatusCode::UNAUTHORIZED || status == reqwest::StatusCode::FORBIDDEN {
        let body = truncate_str(&resp.text().await.unwrap_or_default(), MAX_ERROR_BODY_BYTES);
        return Err(LlmError::Unauthorized(format!("HTTP {}: {}", status.as_u16(), body)));
    }
    if status.is_redirection() {
        return Err(LlmError::InvalidConfig(format!(
            "Endpoint redirected (HTTP {}); enter the final URL directly.",
            status.as_u16()
        )));
    }
    if !status.is_success() {
        let body = truncate_str(&resp.text().await.unwrap_or_default(), MAX_ERROR_BODY_BYTES);
        return Err(LlmError::HttpStatus {
            status: status.as_u16(),
            body,
        });
    }

    let parsed: ChatCompletionResponse = resp
        .json()
        .await
        .map_err(|e| LlmError::InvalidResponse(format!("Expected OpenAI chat JSON: {e}")))?;
    let raw_content = parsed
        .choices
        .into_iter()
        .next()
        .and_then(|c| extract_message_text(c.message.content))
        .ok_or_else(|| LlmError::InvalidResponse("Model returned empty content".to_string()))?;
    let cleaned = strip_think_blocks(&raw_content);
    if cleaned.is_empty() {
        return Err(LlmError::InvalidResponse("Model returned empty content".to_string()));
    }

    Ok(cleaned)
}

pub async fn extract_summary_to_txt(
    session_dir: &Path,
    session_id: &str,
    config: &LlmConfig,
) -> Result<PathBuf, LlmError> {
    let error_path = session_dir.join(EXTRACTION_ERROR_FILENAME);
    let transcript_path = session_dir.join("transcript.json");
    let result: Result<PathBuf, LlmError> = async {
        let raw_json = fs::read_to_string(&transcript_path).map_err(|e| {
            LlmError::Io(format!("Failed to read {}: {e}", transcript_path.display()))
        })?;
        let transcript_text = extract_transcript_text(&raw_json)?;
        let summary = extract_with_openai_compat(config, session_id, &transcript_text).await?;
        let target_path = session_dir.join(SUMMARY_TXT_FILENAME);
        let content = format!("{summary}\n");
        write_atomic_bytes(&target_path, content.as_bytes(), false)
            .map_err(|e| LlmError::Io(format!("Failed to commit summary.txt: {e}")))?;
        Ok(target_path)
    }
    .await;

    match result {
        Ok(target_path) => {
            let _ = fs::remove_file(&error_path);
            Ok(target_path)
        }
        Err(err) => {
            let msg = truncate_str(&err.to_string(), MAX_ERROR_BODY_BYTES);
            let _ = write_atomic_bytes(&error_path, msg.as_bytes(), false);
            Err(err)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::{HeaderMap, StatusCode};
    use axum::routing::{get, post};
    use axum::{Json, Router};
    use serde_json::json;
    use tempfile::TempDir;

    #[test]
    fn validate_url_allows_local_and_tailscale_http_and_normalizes_v1() {
        assert_eq!(
            validate_and_normalize_base_url("http://127.0.0.1:11434").unwrap(),
            "http://127.0.0.1:11434/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("HTTP://localhost:1234/v1/").unwrap(),
            "http://localhost:1234/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("http://192.168.1.42:8000/v1").unwrap(),
            "http://192.168.1.42:8000/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("http://100.88.12.34:11434/v1").unwrap(),
            "http://100.88.12.34:11434/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("http://[fd7a:115c:a1e0::1]:11434/v1").unwrap(),
            "http://[fd7a:115c:a1e0::1]:11434/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("http://gpu-box.tail1234.ts.net:8000/v1").unwrap(),
            "http://gpu-box.tail1234.ts.net:8000/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("http://workstation.local:11434/v1").unwrap(),
            "http://workstation.local:11434/v1"
        );
    }

    #[test]
    fn validate_url_rejects_public_http_port_zero_and_malformed_hosts() {
        assert_eq!(
            validate_and_normalize_base_url("HTTPS://llm.example.com/v1/").unwrap(),
            "https://llm.example.com/v1"
        );
        for bad in [
            "http://llm.example.com/v1",
            "http://8.8.8.8:8000/v1",
            "http://127.0.0.1:0/v1",
            "http://127.0.0.1:+8080/v1",
            "http://[localhost]/v1",
            "https://::1/v1",
            "http://127.0.0.1:11434/v1/../admin",
            "ftp://127.0.0.1:21/v1",
            "   ",
        ] {
            assert!(
                validate_and_normalize_base_url(bad).is_err(),
                "expected error for {bad}"
            );
        }
    }

    #[test]
    fn url_origin_scopes_api_keys_by_scheme_host_and_port() {
        assert_eq!(
            url_origin("http://127.0.0.1:11434/v1").unwrap(),
            "http://127.0.0.1:11434"
        );
        assert_ne!(
            url_origin("http://127.0.0.1:11434/v1").unwrap(),
            url_origin("http://127.0.0.1:1234/v1").unwrap()
        );
    }

    #[test]
    fn strip_think_blocks_removes_reasoning_traces() {
        assert_eq!(
            strip_think_blocks("<think>hidden reasoning</think>\nSummary:\nClean note."),
            "Summary:\nClean note."
        );
        assert_eq!(strip_think_blocks("No tags here."), "No tags here.");
    }

    #[test]
    fn load_and_save_llm_config_persists_atomically_and_returns_sanitized() {
        let dir = TempDir::new().unwrap();
        let default_cfg = load_llm_config(dir.path()).unwrap();
        assert_eq!(default_cfg.base_url, DEFAULT_LLM_BASE_URL);
        assert!(!default_cfg.auto_extract);

        let cfg = LlmConfig {
            base_url: "http://127.0.0.1:1234/".to_string(),
            model: "qwen2.5:7b".to_string(),
            api_key: Some("secret-token".to_string()),
            auto_extract: true,
            timeout_secs: 0,
        };
        let saved = save_llm_config(dir.path(), &cfg).unwrap();
        assert_eq!(saved.timeout_secs, DEFAULT_LLM_TIMEOUT_SECS);
        let reloaded = load_llm_config(dir.path()).unwrap();
        assert_eq!(reloaded, saved);
    }

    #[tokio::test]
    async fn probe_llm_endpoint_returns_models_latency_and_maps_auth_and_unreachable() {
        let app = Router::new().route(
            "/v1/models",
            get(|headers: HeaderMap| async move {
                let auth = headers
                    .get("authorization")
                    .and_then(|v| v.to_str().ok())
                    .unwrap_or("");
                if auth != "Bearer test-key" {
                    return (
                        StatusCode::UNAUTHORIZED,
                        Json(json!({"error": "bad token"})),
                    );
                }
                (
                    StatusCode::OK,
                    Json(json!({
                        "data": [
                            {"id": "llama3.2:3b"},
                            {"id": "qwen2.5:7b"}
                        ]
                    })),
                )
            }),
        );

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let ok_cfg = LlmConfig {
            base_url: format!("http://{addr}/v1"),
            model: "qwen2.5:7b".to_string(),
            api_key: Some("test-key".to_string()),
            auto_extract: true,
            timeout_secs: 5,
        };
        let probed = probe_llm_endpoint(&ok_cfg).await.unwrap();
        assert!(probed.reachable);
        assert_eq!(probed.models, vec!["llama3.2:3b", "qwen2.5:7b"]);
        assert!(!probed.models_endpoint_unsupported);

        let bad_auth = LlmConfig {
            api_key: Some("wrong-key".to_string()),
            ..ok_cfg.clone()
        };
        assert!(matches!(
            probe_llm_endpoint(&bad_auth).await.unwrap_err(),
            LlmError::Unauthorized(_)
        ));

        let closed_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let closed_addr = closed_listener.local_addr().unwrap();
        drop(closed_listener);
        let unreachable_cfg = LlmConfig {
            base_url: format!("http://{closed_addr}/v1"),
            timeout_secs: 2,
            ..ok_cfg
        };
        assert!(matches!(
            probe_llm_endpoint(&unreachable_cfg).await.unwrap_err(),
            LlmError::Unreachable(_)
        ));
    }

    #[test]
    fn extract_transcript_text_joins_segments_and_rejects_invalid_or_empty() {
        let valid = r#"{
            "segments": [
                {"start": 0.0, "end": 1.5, "text": " Review chapter four "},
                {"start": 1.5, "end": 3.0, "text": "by Thursday morning."}
            ]
        }"#;
        assert_eq!(
            extract_transcript_text(valid).unwrap(),
            "Review chapter four\nby Thursday morning."
        );
        assert!(matches!(
            extract_transcript_text(r#"{"segments": []}"#).unwrap_err(),
            LlmError::InvalidResponse(_)
        ));
        assert!(matches!(
            extract_transcript_text("not-json").unwrap_err(),
            LlmError::InvalidResponse(_)
        ));
    }

    #[tokio::test]
    async fn extract_summary_to_txt_strips_think_and_writes_error_on_bad_transcript() {
        let app = Router::new().route(
            "/v1/chat/completions",
            post(|headers: HeaderMap, Json(body): Json<serde_json::Value>| async move {
                let auth = headers
                    .get("authorization")
                    .and_then(|v| v.to_str().ok())
                    .unwrap_or("");
                if auth != "Bearer local-key" {
                    return (
                        StatusCode::UNAUTHORIZED,
                        Json(json!({"error": "unauthorized"})),
                    );
                }
                if body["model"].as_str() != Some("qwen2.5:7b") {
                    return (
                        StatusCode::BAD_REQUEST,
                        Json(json!({"error": "unexpected model"})),
                    );
                }
                (
                    StatusCode::OK,
                    Json(json!({
                        "choices": [
                            {
                                "message": {
                                    "content": "<think>internal</think>\nSummary:\nHeat transfer lecture."
                                }
                            }
                        ]
                    })),
                )
            }),
        );

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            let _ = axum::serve(listener, app).await;
        });

        let dir = TempDir::new().unwrap();
        let session_dir = dir.path().join("sess-42");
        fs::create_dir_all(&session_dir).unwrap();
        fs::write(
            session_dir.join("transcript.json"),
            r#"{"segments":[{"text":"Check the biot number examples before Friday."}]}"#,
        )
        .unwrap();

        let cfg = LlmConfig {
            base_url: format!("http://{addr}/v1"),
            model: "qwen2.5:7b".to_string(),
            api_key: Some("local-key".to_string()),
            auto_extract: true,
            timeout_secs: 5,
        };

        let out_path = extract_summary_to_txt(&session_dir, "sess-42", &cfg)
            .await
            .unwrap();
        let saved = fs::read_to_string(&out_path).unwrap();
        assert!(saved.contains("Heat transfer lecture."));
        assert!(!saved.contains("<think>"));

        let empty_dir = dir.path().join("sess-empty");
        fs::create_dir_all(&empty_dir).unwrap();
        fs::write(empty_dir.join("transcript.json"), r#"{"segments":[]}"#).unwrap();
        assert!(extract_summary_to_txt(&empty_dir, "sess-empty", &cfg)
            .await
            .is_err());
        assert!(empty_dir.join("extraction_error.txt").is_file());
    }
}
