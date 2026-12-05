use axum::body::Body;
use axum::http::{Request, StatusCode};
use http_body_util::BodyExt;
use lifelog_receiver::{build_router, ensure_storage_layout, ReceiverConfig, ReceiverState};
use sha2::{Digest, Sha256};
use tempfile::TempDir;
use tower::ServiceExt;

fn sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}

fn multipart_body(boundary: &str, audio: &[u8], metadata: &[u8]) -> Vec<u8> {
    let mut body = Vec::new();
    body.extend_from_slice(format!("--{boundary}\r\n").as_bytes());
    body.extend_from_slice(
        b"Content-Disposition: form-data; name=\"audio\"; filename=\"part_001.opus\"\r\n",
    );
    body.extend_from_slice(b"Content-Type: application/octet-stream\r\n\r\n");
    body.extend_from_slice(audio);
    body.extend_from_slice(b"\r\n");
    body.extend_from_slice(format!("--{boundary}\r\n").as_bytes());
    body.extend_from_slice(
        b"Content-Disposition: form-data; name=\"metadata\"; filename=\"part_001.json\"\r\n",
    );
    body.extend_from_slice(b"Content-Type: application/json\r\n\r\n");
    body.extend_from_slice(metadata);
    body.extend_from_slice(b"\r\n");
    body.extend_from_slice(format!("--{boundary}--\r\n").as_bytes());
    body
}

#[tokio::test]
async fn storage_layout_creates_three_stages() {
    let dir = TempDir::new().unwrap();
    let layout = ensure_storage_layout(dir.path()).unwrap();
    assert!(layout.incoming.is_dir());
    assert!(layout.processing.is_dir());
    assert!(layout.archive.is_dir());
}

#[tokio::test]
async fn health_enforces_token_and_returns_version() {
    let dir = TempDir::new().unwrap();
    let state = ReceiverState::new(ReceiverConfig::new(dir.path().to_path_buf(), "tok-secret".into(), true)).unwrap();
    let app = build_router(state);

    let unauth = app
        .clone()
        .oneshot(Request::builder().uri("/health").body(Body::empty()).unwrap())
        .await
        .unwrap();
    assert_eq!(unauth.status(), StatusCode::UNAUTHORIZED);

    let ok = app
        .oneshot(
            Request::builder()
                .uri("/health")
                .header("X-Lifelog-Token", "tok-secret")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(ok.status(), StatusCode::OK);
    let bytes = ok.into_body().collect().await.unwrap().to_bytes();
    let json: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(json["status"], "ok");
    assert_eq!(json["version"], "0.0.7");
}

#[tokio::test]
async fn upload_verifies_sha256_and_writes_atomically_to_incoming() {
    let dir = TempDir::new().unwrap();
    let state = ReceiverState::new(ReceiverConfig::new(dir.path().to_path_buf(), "tok-secret".into(), true)).unwrap();
    let app = build_router(state);

    let audio = b"opus-audio-bytes";
    let metadata = br#"{"session_id":"sess-42"}"#;
    let audio_sha = sha256_hex(audio);
    let meta_sha = sha256_hex(metadata);
    let boundary = "TESTBOUNDARY";
    let body = multipart_body(boundary, audio, metadata);

    let resp = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/upload")
                .header("Content-Type", format!("multipart/form-data; boundary={boundary}"))
                .header("X-Lifelog-Token", "tok-secret")
                .header("X-Lifelog-SHA256", &audio_sha)
                .header("X-Lifelog-Metadata-SHA256", &meta_sha)
                .header("X-Lifelog-Session-ID", "sess-42")
                .body(Body::from(body))
                .unwrap(),
        )
        .await
        .unwrap();

    assert_eq!(resp.status(), StatusCode::OK);
    let bytes = resp.into_body().collect().await.unwrap().to_bytes();
    let json: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
    assert_eq!(json["status"], "verified");
    assert_eq!(json["sha256"], audio_sha);
    assert_eq!(json["metadata_sha256"], meta_sha);

    let session_dir = dir.path().join("Incoming").join("sess-42");
    assert!(session_dir.join("part_001.opus").is_file());
    assert!(session_dir.join("part_001.json").is_file());
}

#[tokio::test]
async fn upload_rejects_sha256_mismatch_without_leaving_files() {
    let dir = TempDir::new().unwrap();
    let state = ReceiverState::new(ReceiverConfig::new(dir.path().to_path_buf(), "tok-secret".into(), true)).unwrap();
    let app = build_router(state);

    let audio = b"opus-audio-bytes";
    let metadata = br#"{"session_id":"sess-bad"}"#;
    let boundary = "TESTBOUNDARY";
    let body = multipart_body(boundary, audio, metadata);

    let resp = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/api/v1/sessions/upload")
                .header("Content-Type", format!("multipart/form-data; boundary={boundary}"))
                .header("X-Lifelog-Token", "tok-secret")
                .header("X-Lifelog-SHA256", "0000000000000000")
                .header("X-Lifelog-Metadata-SHA256", sha256_hex(metadata))
                .header("X-Lifelog-Session-ID", "sess-bad")
                .body(Body::from(body))
                .unwrap(),
        )
        .await
        .unwrap();

    assert_eq!(resp.status(), StatusCode::UNPROCESSABLE_ENTITY);
    assert!(!dir.path().join("Incoming").join("sess-bad").exists());
}

#[tokio::test]
async fn receiver_pause_and_resume_gates_health_and_uploads() {
    let dir = TempDir::new().unwrap();
    let state = ReceiverState::new(ReceiverConfig::new(dir.path().to_path_buf(), "tok-secret".into(), true)).unwrap();
    let app = build_router(state.clone());

    assert!(state.toggle_paused());
    let paused_health = app
        .clone()
        .oneshot(
            Request::builder()
                .uri("/health")
                .header("X-Lifelog-Token", "tok-secret")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(paused_health.status(), StatusCode::SERVICE_UNAVAILABLE);

    assert!(!state.toggle_paused());
    let resumed_health = app
        .oneshot(
            Request::builder()
                .uri("/health")
                .header("X-Lifelog-Token", "tok-secret")
                .body(Body::empty())
                .unwrap(),
        )
        .await
        .unwrap();
    assert_eq!(resumed_health.status(), StatusCode::OK);
}
