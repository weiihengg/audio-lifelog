use serde::{Deserialize, Serialize};
use std::fmt;
use std::fs;
use std::io::Write;
use std::net::{IpAddr, Ipv4Addr};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

pub const DEFAULT_LLM_BASE_URL: &str = "http://127.0.0.1:11434/v1";
pub const DEFAULT_LLM_TIMEOUT_SECS: u64 = 120;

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

const CONFIG_FILENAME: &str = "llm_config.json";
const CONFIG_TMP_FILENAME: &str = ".llm_config.json.tmp";

fn is_tailscale_ipv4(ip: Ipv4Addr) -> bool {
    let octets = ip.octets();
    octets[0] == 100 && (64..=127).contains(&octets[1])
}

fn is_allowed_http_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    let bare = lower.trim_start_matches('[').trim_end_matches(']');
    if bare == "localhost" || bare.ends_with(".local") || bare.ends_with(".ts.net") {
        return true;
    }
    match bare.parse::<IpAddr>() {
        Ok(IpAddr::V4(v4)) => v4.is_loopback() || v4.is_private() || is_tailscale_ipv4(v4),
        Ok(IpAddr::V6(v6)) => v6.is_loopback(),
        Err(_) => false,
    }
}

fn split_authority_and_path(rest: &str) -> (&str, &str) {
    match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, ""),
    }
}

fn extract_host(authority: &str) -> Result<String, LlmError> {
    if authority.is_empty() || authority.contains('@') {
        return Err(LlmError::InvalidConfig(
            "URL must contain a host without embedded credentials".to_string(),
        ));
    }
    let host = if authority.starts_with('[') {
        let Some(end) = authority.find(']') else {
            return Err(LlmError::InvalidConfig("Unclosed IPv6 host".to_string()));
        };
        if let Some(port_part) = authority[end + 1..].strip_prefix(':') {
            if port_part.parse::<u16>().is_err() {
                return Err(LlmError::InvalidConfig("Invalid port number".to_string()));
            }
        } else if end + 1 != authority.len() {
            return Err(LlmError::InvalidConfig("Invalid IPv6 authority".to_string()));
        }
        &authority[..=end]
    } else if let Some((h, port_part)) = authority.rsplit_once(':') {
        if port_part.parse::<u16>().is_err() {
            return Err(LlmError::InvalidConfig("Invalid port number".to_string()));
        }
        h
    } else {
        authority
    };
    if host.is_empty() {
        return Err(LlmError::InvalidConfig("URL host cannot be empty".to_string()));
    }
    Ok(host.to_string())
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
    if trimmed.contains('?') || trimmed.contains('#') {
        return Err(LlmError::InvalidConfig(
            "Base URL must not contain query strings or fragments".to_string(),
        ));
    }

    let (scheme, rest) = if let Some(after) = trimmed.strip_prefix("https://") {
        ("https", after)
    } else if let Some(after) = trimmed.strip_prefix("http://") {
        ("http", after)
    } else {
        return Err(LlmError::InvalidConfig(
            "Base URL must start with http:// or https://".to_string(),
        ));
    };

    let (authority, path) = split_authority_and_path(rest);
    let host = extract_host(authority)?;

    if scheme == "http" && !is_allowed_http_host(&host) {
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

    Ok(format!("{scheme}://{authority}{normalized_path}"))
}

pub fn load_llm_config(config_dir: &Path) -> Result<LlmConfig, LlmError> {
    let path = config_dir.join(CONFIG_FILENAME);
    if !path.is_file() {
        return Ok(LlmConfig::default());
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

pub fn save_llm_config(config_dir: &Path, config: &LlmConfig) -> Result<(), LlmError> {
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
    fs::create_dir_all(config_dir)
        .map_err(|e| LlmError::Io(format!("Failed to create config dir: {e}")))?;
    let json = serde_json::to_string_pretty(&sanitized)
        .map_err(|e| LlmError::Io(format!("Failed to serialize LLM config: {e}")))?;
    let tmp_path = config_dir.join(CONFIG_TMP_FILENAME);
    let target_path = config_dir.join(CONFIG_FILENAME);
    {
        let mut f = fs::File::create(&tmp_path)
            .map_err(|e| LlmError::Io(format!("Failed to create temp config: {e}")))?;
        f.write_all(json.as_bytes())
            .map_err(|e| LlmError::Io(format!("Failed to write temp config: {e}")))?;
        f.sync_all()
            .map_err(|e| LlmError::Io(format!("Failed to sync temp config: {e}")))?;
    }
    fs::rename(&tmp_path, &target_path)
        .map_err(|e| LlmError::Io(format!("Failed to commit LLM config: {e}")))?;
    Ok(())
}

fn build_http_client(timeout_secs: u64) -> Result<reqwest::Client, LlmError> {
    reqwest::Client::builder()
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
        let body = resp.text().await.unwrap_or_default();
        return Err(LlmError::Unauthorized(format!("HTTP {}: {}", status.as_u16(), body)));
    }
    if !status.is_success() {
        let body = resp.text().await.unwrap_or_default();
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
    })
}

pub const SUMMARY_TXT_FILENAME: &str = "summary.txt";
const SUMMARY_TXT_TMP_FILENAME: &str = ".summary.txt.tmp";
const EXTRACTION_ERROR_FILENAME: &str = "extraction_error.txt";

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
    content: String,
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
        let body = resp.text().await.unwrap_or_default();
        return Err(LlmError::Unauthorized(format!("HTTP {}: {}", status.as_u16(), body)));
    }
    if !status.is_success() {
        let body = resp.text().await.unwrap_or_default();
        return Err(LlmError::HttpStatus {
            status: status.as_u16(),
            body,
        });
    }

    let parsed: ChatCompletionResponse = resp
        .json()
        .await
        .map_err(|e| LlmError::InvalidResponse(format!("Expected OpenAI chat JSON: {e}")))?;
    let content = parsed
        .choices
        .into_iter()
        .next()
        .map(|c| c.message.content.trim().to_string())
        .filter(|s| !s.is_empty())
        .ok_or_else(|| LlmError::InvalidResponse("Model returned empty content".to_string()))?;

    Ok(content)
}

pub async fn extract_summary_to_txt(
    session_dir: &Path,
    session_id: &str,
    config: &LlmConfig,
) -> Result<PathBuf, LlmError> {
    let transcript_path = session_dir.join("transcript.json");
    let raw_json = fs::read_to_string(&transcript_path).map_err(|e| {
        LlmError::Io(format!(
            "Failed to read {}: {e}",
            transcript_path.display()
        ))
    })?;
    let transcript_text = extract_transcript_text(&raw_json)?;

    match extract_with_openai_compat(config, session_id, &transcript_text).await {
        Ok(summary) => {
            let tmp_path = session_dir.join(SUMMARY_TXT_TMP_FILENAME);
            let target_path = session_dir.join(SUMMARY_TXT_FILENAME);
            {
                let mut f = fs::File::create(&tmp_path)
                    .map_err(|e| LlmError::Io(format!("Failed to create temp summary: {e}")))?;
                f.write_all(summary.as_bytes())
                    .map_err(|e| LlmError::Io(format!("Failed to write temp summary: {e}")))?;
                f.write_all(b"\n")
                    .map_err(|e| LlmError::Io(format!("Failed to finish temp summary: {e}")))?;
                f.sync_all()
                    .map_err(|e| LlmError::Io(format!("Failed to sync temp summary: {e}")))?;
            }
            fs::rename(&tmp_path, &target_path)
                .map_err(|e| LlmError::Io(format!("Failed to commit summary.txt: {e}")))?;
            let _ = fs::remove_file(session_dir.join(EXTRACTION_ERROR_FILENAME));
            Ok(target_path)
        }
        Err(err) => {
            let _ = fs::write(session_dir.join(EXTRACTION_ERROR_FILENAME), err.to_string());
            Err(err)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::http::{HeaderMap, StatusCode};
    use axum::routing::get;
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
            validate_and_normalize_base_url("http://localhost:1234/v1/").unwrap(),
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
            validate_and_normalize_base_url("http://gpu-box.tail1234.ts.net:8000/v1").unwrap(),
            "http://gpu-box.tail1234.ts.net:8000/v1"
        );
        assert_eq!(
            validate_and_normalize_base_url("http://workstation.local:11434/v1").unwrap(),
            "http://workstation.local:11434/v1"
        );
    }

    #[test]
    fn validate_url_allows_public_https_and_rejects_public_cleartext_http() {
        assert_eq!(
            validate_and_normalize_base_url("https://llm.example.com/v1/").unwrap(),
            "https://llm.example.com/v1"
        );
        let err = validate_and_normalize_base_url("http://llm.example.com/v1").unwrap_err();
        assert!(matches!(err, LlmError::InvalidConfig(_)));
        let err_ip = validate_and_normalize_base_url("http://8.8.8.8:8000/v1").unwrap_err();
        assert!(matches!(err_ip, LlmError::InvalidConfig(_)));
        let err_scheme = validate_and_normalize_base_url("ftp://127.0.0.1:21/v1").unwrap_err();
        assert!(matches!(err_scheme, LlmError::InvalidConfig(_)));
        let err_empty = validate_and_normalize_base_url("   ").unwrap_err();
        assert!(matches!(err_empty, LlmError::InvalidConfig(_)));
    }

    #[test]
    fn load_and_save_llm_config_persists_atomically_and_defaults_when_missing() {
        let dir = TempDir::new().unwrap();
        let default_cfg = load_llm_config(dir.path()).unwrap();
        assert_eq!(default_cfg.base_url, DEFAULT_LLM_BASE_URL);
        assert!(!default_cfg.auto_extract);

        let cfg = LlmConfig {
            base_url: "http://127.0.0.1:1234/".to_string(),
            model: "qwen2.5:7b".to_string(),
            api_key: Some("secret-token".to_string()),
            auto_extract: true,
            timeout_secs: 90,
        };
        save_llm_config(dir.path(), &cfg).unwrap();
        assert!(!dir.path().join(".llm_config.json.tmp").exists());

        let reloaded = load_llm_config(dir.path()).unwrap();
        assert_eq!(reloaded.base_url, "http://127.0.0.1:1234/v1");
        assert_eq!(reloaded.model, "qwen2.5:7b");
        assert_eq!(reloaded.api_key.as_deref(), Some("secret-token"));
        assert!(reloaded.auto_extract);
        assert_eq!(reloaded.timeout_secs, 90);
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
        assert_eq!(probed.base_url, format!("http://{addr}/v1"));

        let bad_auth = LlmConfig {
            api_key: Some("wrong-key".to_string()),
            ..ok_cfg.clone()
        };
        let auth_err = probe_llm_endpoint(&bad_auth).await.unwrap_err();
        assert!(matches!(auth_err, LlmError::Unauthorized(_)));

        let closed_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let closed_addr = closed_listener.local_addr().unwrap();
        drop(closed_listener);
        let unreachable_cfg = LlmConfig {
            base_url: format!("http://{closed_addr}/v1"),
            timeout_secs: 2,
            ..ok_cfg
        };
        let reach_err = probe_llm_endpoint(&unreachable_cfg).await.unwrap_err();
        assert!(matches!(reach_err, LlmError::Unreachable(_)));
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

        let empty = r#"{"segments": []}"#;
        assert!(matches!(
            extract_transcript_text(empty).unwrap_err(),
            LlmError::InvalidResponse(_)
        ));
        assert!(matches!(
            extract_transcript_text("not-json").unwrap_err(),
            LlmError::InvalidResponse(_)
        ));
    }

    #[tokio::test]
    async fn extract_summary_to_txt_calls_openai_compat_and_writes_summary_atomically() {
        use axum::routing::post;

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
                let model = body["model"].as_str().unwrap_or("");
                let prompt = body["messages"][1]["content"].as_str().unwrap_or("");
                if model != "qwen2.5:7b" || !prompt.contains("biot number") {
                    return (
                        StatusCode::BAD_REQUEST,
                        Json(json!({"error": "unexpected payload"})),
                    );
                }
                (
                    StatusCode::OK,
                    Json(json!({
                        "choices": [
                            {
                                "message": {
                                    "content": "Summary:\nHeat transfer lecture.\n\nAction Items:\n- Review biot number examples."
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
        assert_eq!(out_path, session_dir.join("summary.txt"));
        assert!(!session_dir.join(".summary.txt.tmp").exists());
        let saved = fs::read_to_string(&out_path).unwrap();
        assert!(saved.contains("Heat transfer lecture."));
        assert!(saved.contains("Review biot number examples."));
        assert!(session_dir.join("transcript.json").is_file());

        // Failure writes extraction_error.txt and leaves transcript.json intact.
        let bad_cfg = LlmConfig {
            api_key: Some("wrong".to_string()),
            ..cfg
        };
        let err = extract_summary_to_txt(&session_dir, "sess-42", &bad_cfg)
            .await
            .unwrap_err();
        assert!(matches!(err, LlmError::Unauthorized(_)));
        assert!(session_dir.join("extraction_error.txt").is_file());
        assert!(session_dir.join("transcript.json").is_file());
    }
}
