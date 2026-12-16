use crate::storage::{write_verified_session_file, TransferRecord, WriteError};
use axum::extract::{DefaultBodyLimit, Multipart, State};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use serde::Serialize;
use std::path::PathBuf;
use std::sync::{Arc, RwLock};
use tower_http::cors::CorsLayer;

pub const DEFAULT_PORT: u16 = 8765;

#[derive(Debug)]
pub struct ReceiverState {
    pub storage_root: RwLock<PathBuf>,
    pub token: RwLock<String>,
    pub transfers: RwLock<Vec<TransferRecord>>,
}

impl ReceiverState {
    pub fn new(storage_root: PathBuf, token: String) -> Self {
        Self {
            storage_root: RwLock::new(storage_root),
            token: RwLock::new(token),
            transfers: RwLock::new(Vec::new()),
        }
    }

    pub fn validate_token(&self, headers: &HeaderMap) -> bool {
        use subtle::ConstantTimeEq;

        let provided = headers
            .get("X-Lifelog-Token")
            .and_then(|v| v.to_str().ok())
            .map(str::trim)
            .unwrap_or("");
        let expected = self.token.read().unwrap();
        if expected.is_empty() || provided.len() != expected.len() {
            return false;
        }
        provided.as_bytes().ct_eq(expected.as_bytes()).into()
    }
}

#[derive(Serialize)]
struct HealthResponse {
    status: &'static str,
    version: &'static str,
    service: &'static str,
}

#[derive(Serialize)]
struct ErrorResponse {
    error: String,
}

#[derive(Serialize)]
struct UploadResponse {
    status: &'static str,
    session_id: String,
    files: Vec<TransferRecord>,
}

fn unauthorized() -> Response {
    (
        StatusCode::UNAUTHORIZED,
        Json(ErrorResponse {
            error: "Invalid or missing X-Lifelog-Token".to_string(),
        }),
    )
        .into_response()
}

async fn health_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    (
        StatusCode::OK,
        Json(HealthResponse {
            status: "ok",
            version: env!("CARGO_PKG_VERSION"),
            service: "audio-lifelog-workstation",
        }),
    )
        .into_response()
}

async fn upload_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
    mut multipart: Multipart,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }

    let session_id = headers
        .get("X-Lifelog-Session-ID")
        .and_then(|v| v.to_str().ok())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or("unknown-session")
        .to_string();

    let audio_sha = headers
        .get("X-Lifelog-SHA256")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_string());

    let metadata_sha = headers
        .get("X-Lifelog-Metadata-SHA256")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_string());

    let root = state.storage_root.read().unwrap().clone();
    let mut saved_files = Vec::new();

    while let Ok(Some(field)) = multipart.next_field().await {
        let field_name = field.name().unwrap_or("file").to_string();
        let filename = field
            .file_name()
            .map(str::to_string)
            .unwrap_or_else(|| format!("{field_name}.bin"));

        let bytes = match field.bytes().await {
            Ok(b) => b,
            Err(err) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(ErrorResponse {
                        error: format!("Failed to read multipart field: {err}"),
                    }),
                )
                    .into_response();
            }
        };

        let expected_sha = if field_name == "metadata" {
            metadata_sha.as_deref()
        } else {
            audio_sha.as_deref()
        };

        match write_verified_session_file(&root, &session_id, &filename, &bytes, expected_sha) {
            Ok(record) => saved_files.push(record),
            Err(WriteError::Sha256Mismatch { expected, actual }) => {
                return (
                    StatusCode::UNPROCESSABLE_ENTITY,
                    Json(ErrorResponse {
                        error: format!(
                            "SHA-256 mismatch for {filename}: expected {expected}, got {actual}"
                        ),
                    }),
                )
                    .into_response();
            }
            Err(WriteError::Io(err)) => {
                return (
                    StatusCode::INTERNAL_SERVER_ERROR,
                    Json(ErrorResponse {
                        error: format!("Failed to persist {filename}: {err}"),
                    }),
                )
                    .into_response();
            }
        }
    }

    if saved_files.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(ErrorResponse {
                error: "No files found in multipart upload".to_string(),
            }),
        )
            .into_response();
    }

    {
        let mut history = state.transfers.write().unwrap();
        for rec in &saved_files {
            history.insert(0, rec.clone());
        }
        history.truncate(200);
    }

    (
        StatusCode::OK,
        Json(UploadResponse {
            status: "ok",
            session_id,
            files: saved_files,
        }),
    )
        .into_response()
}

pub fn build_router(state: Arc<ReceiverState>) -> Router {
    Router::new()
        .route("/api/v1/health", get(health_handler))
        .route("/health", get(health_handler))
        .route("/api/v1/sessions/upload", post(upload_handler))
        .layer(DefaultBodyLimit::max(512 * 1024 * 1024)) // 512 MiB max part size
        .layer(CorsLayer::permissive())
        .with_state(state)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::storage::compute_sha256_hex;
    use tempfile::TempDir;

    async fn spawn_test_server(root: PathBuf, token: &str) -> (String, Arc<ReceiverState>) {
        let state = Arc::new(ReceiverState::new(root, token.to_string()));
        let app = build_router(state.clone());
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        tokio::spawn(async move {
            axum::serve(listener, app).await.unwrap();
        });
        (format!("http://{addr}"), state)
    }

    #[tokio::test]
    async fn health_requires_valid_token() {
        let dir = TempDir::new().unwrap();
        let (base, _) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let unauth = client.get(format!("{base}/api/v1/health")).send().await.unwrap();
        assert_eq!(unauth.status(), reqwest::StatusCode::UNAUTHORIZED);

        let wrong = client
            .get(format!("{base}/api/v1/health"))
            .header("X-Lifelog-Token", "wrong")
            .send()
            .await
            .unwrap();
        assert_eq!(wrong.status(), reqwest::StatusCode::UNAUTHORIZED);

        let ok = client
            .get(format!("{base}/api/v1/health"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(ok.status(), reqwest::StatusCode::OK);
        let body: serde_json::Value = ok.json().await.unwrap();
        assert_eq!(body["status"], "ok");
    }

    #[tokio::test]
    async fn upload_verifies_sha256_and_writes_to_incoming() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let payload = b"audio-bytes-here".to_vec();
        let sha = compute_sha256_hex(&payload);

        let form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(payload.clone()).file_name("part_001.m4a"),
        );

        let resp = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "sess-42")
            .header("X-Lifelog-SHA256", &sha)
            .multipart(form)
            .send()
            .await
            .unwrap();

        assert_eq!(resp.status(), reqwest::StatusCode::OK);
        let written = dir.path().join("Incoming/sess-42/part_001.m4a");
        assert!(written.exists());
        assert_eq!(std::fs::read(written).unwrap(), payload);
        assert!(dir.path().join("Processing").exists());
        assert!(dir.path().join("Archive").exists());
        assert_eq!(state.transfers.read().unwrap().len(), 1);
    }

    #[tokio::test]
    async fn upload_rejects_sha256_mismatch() {
        let dir = TempDir::new().unwrap();
        let (base, _) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(b"corrupted".to_vec()).file_name("part_001.m4a"),
        );

        let resp = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "sess-bad")
            .header("X-Lifelog-SHA256", "00000000000000000000000000000000")
            .multipart(form)
            .send()
            .await
            .unwrap();

        assert_eq!(resp.status(), reqwest::StatusCode::UNPROCESSABLE_ENTITY);
        assert!(!dir.path().join("Incoming/sess-bad/part_001.m4a").exists());
    }
}
