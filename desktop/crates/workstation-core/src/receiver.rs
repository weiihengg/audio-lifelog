use crate::storage::{
    list_sessions, resolve_session_file, write_verified_session_file, SessionSummary,
    TransferRecord, WriteError,
};
use axum::extract::{DefaultBodyLimit, Multipart, Path, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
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

#[derive(Serialize)]
struct SessionsResponse {
    sessions: Vec<SessionSummary>,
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

async fn list_sessions_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    let root = state.storage_root.read().unwrap().clone();
    match list_sessions(&root) {
        Ok(sessions) => (StatusCode::OK, Json(SessionsResponse { sessions })).into_response(),
        Err(err) => (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(ErrorResponse {
                error: format!("Failed to list sessions: {err}"),
            }),
        )
            .into_response(),
    }
}

async fn download_session_file_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
    Path((session_id, filename)): Path<(String, String)>,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    let root = state.storage_root.read().unwrap().clone();
    let Some((safe_name, file_path)) = resolve_session_file(&root, &session_id, &filename) else {
        return (
            StatusCode::NOT_FOUND,
            Json(ErrorResponse {
                error: "Session file not found".to_string(),
            }),
        )
            .into_response();
    };

    let bytes = match tokio::fs::read(&file_path).await {
        Ok(b) => b,
        Err(err) => {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(ErrorResponse {
                    error: format!("Failed to read session file: {err}"),
                }),
            )
                .into_response();
        }
    };

    let content_type = if safe_name.ends_with(".json") {
        "application/json"
    } else if safe_name.ends_with(".ogg") || safe_name.ends_with(".opus") {
        "audio/ogg"
    } else if safe_name.ends_with(".m4a") {
        "audio/mp4"
    } else {
        "application/octet-stream"
    };

    let mut resp_headers = HeaderMap::new();
    resp_headers.insert(
        header::CONTENT_TYPE,
        HeaderValue::from_static(content_type),
    );
    if let Ok(disp) = HeaderValue::from_str(&format!("attachment; filename=\"{safe_name}\"")) {
        resp_headers.insert(header::CONTENT_DISPOSITION, disp);
    }
    (StatusCode::OK, resp_headers, bytes).into_response()
}

pub fn build_router(state: Arc<ReceiverState>) -> Router {
    Router::new()
        .route("/api/v1/health", get(health_handler))
        .route("/health", get(health_handler))
        .route("/api/v1/sessions/upload", post(upload_handler))
        .route("/api/v1/sessions", get(list_sessions_handler))
        .route(
            "/api/v1/sessions/:session_id/files/:filename",
            get(download_session_file_handler),
        )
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

    #[tokio::test]
    async fn list_and_download_session_files_requires_auth_and_prevents_traversal() {
        let dir = TempDir::new().unwrap();
        let (base, _state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        // Seed a verified session file in Incoming/
        let audio = b"OggS-fake-opus-payload";
        let sha = compute_sha256_hex(audio);
        crate::storage::write_verified_session_file(
            dir.path(),
            "2026-12-15_lecture_01",
            "audio.ogg",
            audio,
            Some(&sha),
        )
        .unwrap();

        // Unauthenticated list -> 401
        let unauth = client.get(format!("{base}/api/v1/sessions")).send().await.unwrap();
        assert_eq!(unauth.status(), 401);

        // Authenticated list -> 200 with session & file metadata
        let list_res = client
            .get(format!("{base}/api/v1/sessions"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(list_res.status(), 200);
        let list_json: serde_json::Value = list_res.json().await.unwrap();
        assert_eq!(list_json["sessions"][0]["session_id"], "2026-12-15_lecture_01");
        assert_eq!(list_json["sessions"][0]["stage"], "Incoming");
        assert_eq!(list_json["sessions"][0]["files"][0]["filename"], "audio.ogg");

        // Download existing file -> 200 with exact bytes and attachment header
        let dl_res = client
            .get(format!("{base}/api/v1/sessions/2026-12-15_lecture_01/files/audio.ogg"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(dl_res.status(), 200);
        let disp = dl_res
            .headers()
            .get("content-disposition")
            .unwrap()
            .to_str()
            .unwrap()
            .to_string();
        assert!(disp.contains("attachment"));
        assert!(disp.contains("audio.ogg"));
        assert_eq!(dl_res.bytes().await.unwrap().as_ref(), audio);

        // Missing file or traversal attempt -> 404
        let missing = client
            .get(format!("{base}/api/v1/sessions/2026-12-15_lecture_01/files/missing.ogg"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(missing.status(), 404);

        let traversal = client
            .get(format!("{base}/api/v1/sessions/..%2F..%2Fetc/files/passwd"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(traversal.status(), 404);
    }
}
