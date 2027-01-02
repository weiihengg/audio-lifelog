use crate::storage::{
    compute_sha256_hex, ensure_layout, is_safe_segment, is_valid_sha256_hex, list_sessions,
    load_phone_manifest, merge_phone_manifest_with_sessions, resolve_session_file,
    sanitize_segment, save_phone_manifest_merged, write_atomic_bytes, PhoneManifestError,
    PhoneManifestSaveOptions, PhoneRecordingMeta, PhoneRecordingView, SessionSummary,
    TransferRecord,
};
use crate::sync_queue::{
    SyncCommand, SyncProgressSnapshot, SyncQueue, DEFAULT_ITEM_IDLE_TIMEOUT_MS,
};
use axum::extract::{DefaultBodyLimit, Multipart, Path, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet, VecDeque};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, RwLock, RwLockReadGuard, RwLockWriteGuard};
use std::time::{SystemTime, UNIX_EPOCH};

pub const DEFAULT_PORT: u16 = 8765;
const MAX_TRANSFER_HISTORY: usize = 200;
const MAX_PHONE_MANIFEST_BODY_BYTES: usize = 8 * 1024 * 1024; // 8 MiB metadata limit

const IMPORTED_SHA_MARKER_FILE: &str = ".lifelog-imported-sha256";

fn read_persisted_imported_sha(session_dir: &std::path::Path) -> Option<String> {
    let raw = std::fs::read_to_string(session_dir.join(IMPORTED_SHA_MARKER_FILE)).ok()?;
    let trimmed = raw.trim().to_ascii_lowercase();
    if is_valid_sha256_hex(&trimmed) {
        Some(trimmed)
    } else {
        None
    }
}

fn write_persisted_imported_sha(session_dir: &std::path::Path, sha256_hex: &str) -> std::io::Result<()> {
    write_atomic_bytes(
        &session_dir.join(IMPORTED_SHA_MARKER_FILE),
        sha256_hex.trim().to_ascii_lowercase().as_bytes(),
        false,
    )
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct ConnectionTelemetry {
    pub active_uploads: usize,
    pub last_peer_seen_at_ms: Option<u64>,
    pub last_upload_at_ms: Option<u64>,
    pub last_upload_session_id: Option<String>,
}

pub type SyncProgressListener = Arc<dyn Fn(SyncProgressSnapshot) + Send + Sync>;

pub struct ReceiverState {
    pub storage_root: RwLock<PathBuf>,
    pub token: RwLock<String>,
    pub transfers: RwLock<VecDeque<TransferRecord>>,
    pub sync_queue: RwLock<SyncQueue>,
    sync_listener: RwLock<Option<SyncProgressListener>>,
    session_locks: RwLock<HashMap<String, Arc<tokio::sync::Mutex<()>>>>,
    active_uploads: AtomicUsize,
    last_peer_seen_at_ms: AtomicU64,
    last_upload: RwLock<Option<(u64, String)>>,
    manifest_write_lock: Arc<Mutex<()>>,
}

struct SyncUploadDropGuard {
    state: Arc<ReceiverState>,
    session_id: String,
    disarmed: bool,
}

impl SyncUploadDropGuard {
    fn new(state: Arc<ReceiverState>, session_id: String) -> Self {
        Self {
            state,
            session_id,
            disarmed: false,
        }
    }

    fn disarm(&mut self) {
        self.disarmed = true;
    }
}

impl Drop for SyncUploadDropGuard {
    fn drop(&mut self) {
        if !self.disarmed {
            self.state.report_sync_item_failed(
                &self.session_id,
                "Upload interrupted before completion.".to_string(),
            );
        }
    }
}

struct ActiveUploadGuard<'a> {
    counter: &'a AtomicUsize,
}

impl<'a> ActiveUploadGuard<'a> {
    fn enter(counter: &'a AtomicUsize) -> Self {
        counter.fetch_add(1, Ordering::SeqCst);
        Self { counter }
    }
}

impl Drop for ActiveUploadGuard<'_> {
    fn drop(&mut self) {
        self.counter.fetch_sub(1, Ordering::SeqCst);
    }
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn read_recover<T>(lock: &RwLock<T>) -> RwLockReadGuard<'_, T> {
    lock.read().unwrap_or_else(|e| e.into_inner())
}

fn write_recover<T>(lock: &RwLock<T>) -> RwLockWriteGuard<'_, T> {
    lock.write().unwrap_or_else(|e| e.into_inner())
}

impl ReceiverState {
    pub fn new(storage_root: PathBuf, token: String) -> Self {
        Self {
            storage_root: RwLock::new(storage_root),
            token: RwLock::new(token),
            transfers: RwLock::new(VecDeque::new()),
            sync_queue: RwLock::new(SyncQueue::new()),
            sync_listener: RwLock::new(None),
            session_locks: RwLock::new(HashMap::new()),
            active_uploads: AtomicUsize::new(0),
            last_peer_seen_at_ms: AtomicU64::new(0),
            last_upload: RwLock::new(None),
            manifest_write_lock: Arc::new(Mutex::new(())),
        }
    }

    fn session_lock(&self, session_id: &str) -> Arc<tokio::sync::Mutex<()>> {
        if let Some(lock) = read_recover(&self.session_locks).get(session_id) {
            return lock.clone();
        }
        let mut map = write_recover(&self.session_locks);
        map.entry(session_id.to_string())
            .or_insert_with(|| Arc::new(tokio::sync::Mutex::new(())))
            .clone()
    }

    pub fn set_sync_progress_listener(&self, listener: SyncProgressListener) {
        *write_recover(&self.sync_listener) = Some(listener);
    }

    pub fn emit_sync_progress(&self, snapshot: SyncProgressSnapshot) {
        let listener = read_recover(&self.sync_listener).clone();
        if let Some(cb) = listener {
            cb(snapshot);
        }
    }

    pub fn phone_sync_status(&self) -> SyncProgressSnapshot {
        let now = now_epoch_ms();
        let expired = write_recover(&self.sync_queue)
            .expire_stale_downloads(now, DEFAULT_ITEM_IDLE_TIMEOUT_MS);
        if let Some(snap) = expired {
            self.emit_sync_progress(snap.clone());
            return snap;
        }
        read_recover(&self.sync_queue).snapshot(now)
    }

    pub fn pending_sync_command(&self) -> SyncCommand {
        read_recover(&self.sync_queue).pending_command()
    }

    pub fn start_phone_sync(
        &self,
        session_ids: Option<Vec<String>>,
    ) -> Result<SyncProgressSnapshot, String> {
        let root = read_recover(&self.storage_root).clone();
        let known_shas: HashSet<String> = read_recover(&self.transfers)
            .iter()
            .map(|t| t.sha256.to_ascii_lowercase())
            .collect();
        let manifest = load_phone_manifest(&root)?;
        let local = list_sessions(&root).map_err(|e| format!("Failed to list sessions: {e}"))?;
        let merged = merge_phone_manifest_with_sessions(&manifest, &local, &known_shas);
        let now = now_epoch_ms();
        let snap = write_recover(&self.sync_queue).start(&merged, session_ids.as_deref(), now)?;
        self.emit_sync_progress(snap.clone());
        Ok(snap)
    }

    pub fn cancel_phone_sync(&self) -> SyncProgressSnapshot {
        let now = now_epoch_ms();
        let snap = write_recover(&self.sync_queue).cancel(now);
        self.emit_sync_progress(snap.clone());
        snap
    }

    fn report_sync_item_completed(&self, session_id: &str, bytes_received: u64, now_ms: u64) {
        let now = if now_ms > 0 { now_ms } else { now_epoch_ms() };
        let changed = {
            let mut q = write_recover(&self.sync_queue);
            if q.mark_item_completed(session_id, bytes_received, now) {
                Some(q.snapshot(now))
            } else {
                None
            }
        };
        if let Some(snap) = changed {
            self.emit_sync_progress(snap);
        }
    }

    fn report_sync_item_failed(&self, session_id: &str, error: String) {
        let now = now_epoch_ms();
        let changed = {
            let mut q = write_recover(&self.sync_queue);
            if q.mark_item_failed(session_id, error, now) {
                Some(q.snapshot(now))
            } else {
                None
            }
        };
        if let Some(snap) = changed {
            self.emit_sync_progress(snap);
        }
    }

    pub fn record_peer_seen(&self) {
        self.last_peer_seen_at_ms
            .fetch_max(now_epoch_ms(), Ordering::SeqCst);
    }

    fn record_upload_completed(&self, session_id: &str, timestamp_ms: u64) {
        let ts = if timestamp_ms > 0 {
            timestamp_ms
        } else {
            now_epoch_ms()
        };
        self.last_peer_seen_at_ms.fetch_max(ts, Ordering::SeqCst);
        *write_recover(&self.last_upload) = Some((ts, session_id.to_string()));
    }

    pub fn connection_telemetry(&self) -> ConnectionTelemetry {
        let seen = self.last_peer_seen_at_ms.load(Ordering::SeqCst);
        let upload = read_recover(&self.last_upload).clone();
        let (last_upload_at_ms, last_upload_session_id) = match upload {
            Some((ts, sid)) if ts > 0 => (Some(ts), Some(sid)),
            _ => (None, None),
        };
        ConnectionTelemetry {
            active_uploads: self.active_uploads.load(Ordering::SeqCst),
            last_peer_seen_at_ms: (seen > 0).then_some(seen),
            last_upload_at_ms,
            last_upload_session_id,
        }
    }

    pub fn validate_token(&self, headers: &HeaderMap) -> bool {
        use subtle::ConstantTimeEq;

        let provided = headers
            .get("X-Lifelog-Token")
            .and_then(|v| v.to_str().ok())
            .map(str::trim)
            .unwrap_or("");
        let expected = read_recover(&self.token);
        if expected.is_empty() {
            return false;
        }
        // Hash both sides to fixed 32-byte digests so comparison never leaks token length.
        let provided_hash = Sha256::digest(provided.as_bytes());
        let expected_hash = Sha256::digest(expected.as_bytes());
        provided_hash.as_slice().ct_eq(expected_hash.as_slice()).into()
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
    #[serde(skip_serializing_if = "Option::is_none")]
    sha256: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    metadata_sha256: Option<String>,
    files: Vec<TransferRecord>,
}

#[derive(Serialize)]
struct SessionsResponse {
    sessions: Vec<SessionSummary>,
}

#[derive(Deserialize)]
struct PhoneManifestRequest {
    #[serde(default)]
    device_id: Option<String>,
    #[serde(default)]
    updated_at_ms: Option<u64>,
    #[serde(default)]
    manifest_version: Option<u64>,
    #[serde(default)]
    replace: bool,
    recordings: Vec<PhoneRecordingMeta>,
}

#[derive(Serialize)]
struct PhoneManifestPostResponse {
    status: &'static str,
    count: usize,
    updated_at_ms: u64,
    manifest_version: u64,
}

#[derive(Serialize)]
struct PhoneManifestGetResponse {
    recordings: Vec<PhoneRecordingView>,
    count: usize,
    updated_at_ms: u64,
    manifest_version: u64,
}

fn json_error(status: StatusCode, msg: impl Into<String>) -> Response {
    (status, Json(ErrorResponse { error: msg.into() })).into_response()
}

fn unauthorized() -> Response {
    json_error(StatusCode::UNAUTHORIZED, "Invalid or missing X-Lifelog-Token")
}

fn parse_optional_digest_header(
    headers: &HeaderMap,
    name: &str,
) -> Result<Option<String>, Response> {
    let Some(raw_val) = headers.get(name) else {
        return Ok(None);
    };
    let text = raw_val
        .to_str()
        .map_err(|_| json_error(StatusCode::BAD_REQUEST, format!("{name} must be valid ASCII/UTF-8")))?
        .trim()
        .to_ascii_lowercase();
    if text.is_empty() {
        return Ok(None);
    }
    if !is_valid_sha256_hex(&text) {
        return Err(json_error(
            StatusCode::BAD_REQUEST,
            format!("{name} must be a 64-character hex SHA-256 digest"),
        ));
    }
    Ok(Some(text))
}

struct StagedUploadPart {
    filename: String,
    bytes: Vec<u8>,
    sha256: String,
    verified: bool,
}

async fn health_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    state.record_peer_seen();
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
    state.record_peer_seen();
    let _active_upload_guard = ActiveUploadGuard::enter(&state.active_uploads);

    let Some(session_id_raw) = headers.get("X-Lifelog-Session-ID") else {
        return json_error(StatusCode::BAD_REQUEST, "Missing X-Lifelog-Session-ID header");
    };
    let Ok(session_id_text) = session_id_raw.to_str() else {
        return json_error(
            StatusCode::BAD_REQUEST,
            "X-Lifelog-Session-ID must be valid UTF-8",
        );
    };
    let session_id = session_id_text.trim().to_string();
    if !is_safe_segment(&session_id) {
        return json_error(StatusCode::BAD_REQUEST, "Invalid X-Lifelog-Session-ID header");
    }

    // Serialize concurrent/retried uploads for the same session ID.
    let session_mutex = state.session_lock(&session_id);
    let _session_guard = session_mutex.lock().await;

    // Authoritative cancel enforcement under the sync queue lock before reading/writing payload.
    {
        let mut q = write_recover(&state.sync_queue);
        if let Err(msg) = q.check_upload_allowed(&session_id) {
            return json_error(StatusCode::CONFLICT, msg);
        }
        let now = now_epoch_ms();
        if q.mark_item_started(&session_id, now) {
            let snap = q.snapshot(now);
            drop(q);
            state.emit_sync_progress(snap);
        }
    }
    let mut drop_guard = SyncUploadDropGuard::new(state.clone(), session_id.clone());

    let audio_sha = match parse_optional_digest_header(&headers, "X-Lifelog-SHA256") {
        Ok(v) => v,
        Err(resp) => {
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, "Invalid audio checksum header.".to_string());
            return resp;
        }
    };
    let metadata_sha = match parse_optional_digest_header(&headers, "X-Lifelog-Metadata-SHA256") {
        Ok(v) => v,
        Err(resp) => {
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, "Invalid metadata checksum header.".to_string());
            return resp;
        }
    };

    let mut staged: Vec<StagedUploadPart> = Vec::new();
    let mut seen_filenames: Vec<String> = Vec::new();

    loop {
        let field = match multipart.next_field().await {
            Ok(Some(f)) => f,
            Ok(None) => break,
            Err(err) => {
                let msg = err.to_string();
                let status = if msg.to_ascii_lowercase().contains("length limit") {
                    StatusCode::PAYLOAD_TOO_LARGE
                } else {
                    StatusCode::BAD_REQUEST
                };
                drop_guard.disarm();
                state.report_sync_item_failed(&session_id, format!("Malformed multipart upload: {msg}"));
                return json_error(status, format!("Malformed multipart upload: {msg}"));
            }
        };

        let field_name = field.name().unwrap_or("file").to_string();
        let raw_filename = field
            .file_name()
            .map(str::to_string)
            .unwrap_or_else(|| format!("{field_name}.bin"));
        let safe_filename = sanitize_segment(&raw_filename);
        if crate::storage::is_reserved_session_artifact(&safe_filename) {
            let err_msg = format!("Reserved filename cannot be uploaded: {safe_filename}");
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, err_msg.clone());
            return json_error(StatusCode::BAD_REQUEST, err_msg);
        }
        if seen_filenames.contains(&safe_filename) {
            let err_msg = format!("Duplicate filename in upload: {safe_filename}");
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, err_msg.clone());
            return json_error(StatusCode::BAD_REQUEST, err_msg);
        }
        seen_filenames.push(safe_filename.clone());

        let bytes = match field.bytes().await {
            Ok(b) => b.to_vec(),
            Err(err) => {
                let msg = err.to_string();
                let status = if msg.to_ascii_lowercase().contains("length limit") {
                    StatusCode::PAYLOAD_TOO_LARGE
                } else {
                    StatusCode::BAD_REQUEST
                };
                let err_msg = format!("Failed to read multipart field: {msg}");
                drop_guard.disarm();
                state.report_sync_item_failed(&session_id, err_msg.clone());
                return json_error(status, err_msg);
            }
        };

        let actual_sha = compute_sha256_hex(&bytes);
        let expected_sha = if field_name == "metadata" {
            metadata_sha.as_deref()
        } else {
            audio_sha.as_deref()
        };

        let mut verified = false;
        if let Some(expected) = expected_sha {
            if expected != actual_sha {
                let err_msg = format!(
                    "SHA-256 mismatch for {safe_filename}: expected {expected}, got {actual_sha}"
                );
                drop_guard.disarm();
                state.report_sync_item_failed(&session_id, err_msg.clone());
                return json_error(StatusCode::UNPROCESSABLE_ENTITY, err_msg);
            }
            verified = true;
        }

        staged.push(StagedUploadPart {
            filename: safe_filename,
            bytes,
            sha256: actual_sha,
            verified,
        });
    }

    if staged.is_empty() {
        drop_guard.disarm();
        state.report_sync_item_failed(&session_id, "No files found in upload.".to_string());
        return json_error(StatusCode::BAD_REQUEST, "No files found in multipart upload");
    }

    // Idempotency guard: never overwrite an already-completed import on duplicate/retried upload.
    {
        let root_check = read_recover(&state.storage_root).clone();
        let incoming_dir = root_check.join("Incoming").join(&session_id);
        let is_json_name = |name: &str| name.to_ascii_lowercase().ends_with(".json");
        let uploaded_audio_sha = staged
            .iter()
            .find(|p| !is_json_name(&p.filename))
            .map(|p| p.sha256.as_str());
        let already_completed_with_same_sha = uploaded_audio_sha.is_some_and(|sha| {
            read_recover(&state.transfers).iter().any(|t| {
                t.session_id == session_id
                    && !is_json_name(&t.filename)
                    && t.sha256.eq_ignore_ascii_case(sha)
            })
        });
        let queue_already_completed = read_recover(&state.sync_queue)
            .snapshot(now_epoch_ms())
            .items
            .iter()
            .any(|i| {
                i.session_id == session_id
                    && i.status == crate::sync_queue::SyncItemStatus::Completed
            });
        let already_completed_on_disk = read_persisted_imported_sha(&incoming_dir).is_some();
        if (already_completed_with_same_sha && incoming_dir.is_dir())
            || (already_completed_on_disk && incoming_dir.is_dir())
            || (queue_already_completed && incoming_dir.is_dir())
        {
            let err_msg = "Session already imported; duplicate upload rejected.";
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, err_msg.to_string());
            return json_error(StatusCode::CONFLICT, err_msg);
        }
    }

    let root = read_recover(&state.storage_root).clone();
    let session_id_for_write = session_id.clone();

    let saved_files = match tokio::task::spawn_blocking(move || -> Result<Vec<TransferRecord>, std::io::Error> {
        ensure_layout(&root)?;
        let session_dir = root.join("Incoming").join(&session_id_for_write);
        std::fs::create_dir_all(&session_dir)?;

        let timestamp_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);

        let mut records = Vec::with_capacity(staged.len());
        for part in staged {
            let target = session_dir.join(&part.filename);
            write_atomic_bytes(&target, &part.bytes, false)?;
            records.push(TransferRecord {
                session_id: session_id_for_write.clone(),
                filename: part.filename,
                sha256: part.sha256,
                size_bytes: part.bytes.len() as u64,
                timestamp_ms,
                verified: part.verified,
            });
        }
        let upload_hints: Vec<crate::metadata::UploadedFileHint> = records
            .iter()
            .map(|r| crate::metadata::UploadedFileHint {
                filename: r.filename.clone(),
                sha256: r.sha256.clone(),
                size_bytes: r.size_bytes,
                verified: r.verified,
                timestamp_ms: r.timestamp_ms,
            })
            .collect();
        let top_sha = records
            .iter()
            .find(|r| !r.filename.to_ascii_lowercase().ends_with(".json"))
            .map(|r| r.sha256.as_str());
        let phone_hint =
            crate::storage::find_phone_manifest_hint(&root, &session_id_for_write, top_sha);
        // Write audio_metadata.json BEFORE the imported-SHA marker so a metadata failure never poisons retries with HTTP 409.
        crate::metadata::persist_audio_metadata(
            &session_dir,
            &session_id_for_write,
            "phone_upload",
            &upload_hints,
            phone_hint.as_ref(),
            None,
        )
        .map_err(std::io::Error::other)?;
        if let Some(audio_sha) = top_sha {
            write_persisted_imported_sha(&session_dir, audio_sha)?;
        }
        Ok(records)
    })
    .await
    {
        Ok(Ok(records)) => records,
        Ok(Err(err)) => {
            let err_msg = format!("Failed to persist upload: {err}");
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, err_msg.clone());
            return json_error(StatusCode::INTERNAL_SERVER_ERROR, err_msg);
        }
        Err(err) => {
            let err_msg = format!("Upload persistence task failed: {err}");
            drop_guard.disarm();
            state.report_sync_item_failed(&session_id, err_msg.clone());
            return json_error(StatusCode::INTERNAL_SERVER_ERROR, err_msg);
        }
    };

    let all_verified = !saved_files.is_empty() && saved_files.iter().all(|f| f.verified);
    let top_audio_sha = saved_files
        .iter()
        .find(|f| !f.filename.ends_with(".json"))
        .map(|f| f.sha256.clone());
    let top_meta_sha = saved_files
        .iter()
        .find(|f| f.filename.ends_with(".json"))
        .map(|f| f.sha256.clone());

    let upload_ts = saved_files.first().map(|f| f.timestamp_ms).unwrap_or(0);
    // Manifest size_bytes is audio-only; report audio bytes so multi-part uploads with metadata match honestly.
    let audio_uploaded_bytes: u64 = saved_files
        .iter()
        .filter(|f| !f.filename.ends_with(".json"))
        .map(|f| f.size_bytes)
        .sum();
    state.record_upload_completed(&session_id, upload_ts);
    drop_guard.disarm();
    state.report_sync_item_completed(&session_id, audio_uploaded_bytes, upload_ts);

    {
        let mut history = write_recover(&state.transfers);
        for rec in &saved_files {
            history.push_front(rec.clone());
        }
        history.truncate(MAX_TRANSFER_HISTORY);
    }

    (
        StatusCode::OK,
        Json(UploadResponse {
            status: if all_verified { "verified" } else { "ok" },
            session_id,
            sha256: top_audio_sha,
            metadata_sha256: top_meta_sha,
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
    state.record_peer_seen();
    let root = read_recover(&state.storage_root).clone();
    match tokio::task::spawn_blocking(move || list_sessions(&root)).await {
        Ok(Ok(sessions)) => (StatusCode::OK, Json(SessionsResponse { sessions })).into_response(),
        Ok(Err(err)) => json_error(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Failed to list sessions: {err}"),
        ),
        Err(err) => json_error(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("List sessions task failed: {err}"),
        ),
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
    state.record_peer_seen();
    let root = read_recover(&state.storage_root).clone();
    let Some((safe_name, file_path)) = resolve_session_file(&root, &session_id, &filename) else {
        return json_error(StatusCode::NOT_FOUND, "Session file not found");
    };

    let bytes = match tokio::fs::read(&file_path).await {
        Ok(b) => b,
        Err(err) if err.kind() == std::io::ErrorKind::NotFound => {
            return json_error(StatusCode::NOT_FOUND, "Session file not found");
        }
        Err(err) => {
            return json_error(
                StatusCode::INTERNAL_SERVER_ERROR,
                format!("Failed to read session file: {err}"),
            );
        }
    };

    let lower = safe_name.to_ascii_lowercase();
    let content_type = if lower.ends_with(".json") {
        "application/json"
    } else if lower.ends_with(".txt") {
        "text/plain; charset=utf-8"
    } else if lower.ends_with(".ogg") || lower.ends_with(".opus") {
        "audio/ogg"
    } else if lower.ends_with(".m4a") {
        "audio/mp4"
    } else if lower.ends_with(".wav") {
        "audio/wav"
    } else if lower.ends_with(".mp3") {
        "audio/mpeg"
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

async fn post_phone_manifest_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
    payload: Result<Json<PhoneManifestRequest>, axum::extract::rejection::JsonRejection>,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    state.record_peer_seen();
    let Json(req) = match payload {
        Ok(p) => p,
        Err(err) => {
            let status = if err.status() == StatusCode::PAYLOAD_TOO_LARGE {
                StatusCode::PAYLOAD_TOO_LARGE
            } else {
                StatusCode::BAD_REQUEST
            };
            return json_error(status, format!("Invalid phone manifest payload: {err}"));
        }
    };
    let root = read_recover(&state.storage_root).clone();
    let opts = PhoneManifestSaveOptions {
        device_id: req.device_id,
        updated_at_ms: req.updated_at_ms,
        manifest_version: req.manifest_version,
        replace: req.replace,
    };
    let manifest_lock = Arc::clone(&state.manifest_write_lock);
    match tokio::task::spawn_blocking(move || {
        let _guard = manifest_lock.lock().unwrap_or_else(|e| e.into_inner());
        save_phone_manifest_merged(&root, &req.recordings, &opts)
    })
    .await
    {
        Ok(Ok(saved)) => (
            StatusCode::OK,
            Json(PhoneManifestPostResponse {
                status: "ok",
                count: saved.recordings.len(),
                updated_at_ms: saved.updated_at_ms,
                manifest_version: saved.manifest_version,
            }),
        )
            .into_response(),
        Ok(Err(PhoneManifestError::Invalid(err))) => json_error(StatusCode::BAD_REQUEST, err),
        Ok(Err(PhoneManifestError::Stale(err))) => json_error(StatusCode::CONFLICT, err),
        Ok(Err(PhoneManifestError::Storage(err))) => {
            json_error(StatusCode::INTERNAL_SERVER_ERROR, err)
        }
        Err(err) => json_error(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Phone manifest persistence task failed: {err}"),
        ),
    }
}

async fn get_phone_manifest_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    state.record_peer_seen();
    let root = read_recover(&state.storage_root).clone();
    let known_shas: HashSet<String> = read_recover(&state.transfers)
        .iter()
        .map(|t| t.sha256.to_ascii_lowercase())
        .collect();
    match tokio::task::spawn_blocking(move || -> Result<(u64, u64, Vec<PhoneRecordingView>), String> {
        let manifest = load_phone_manifest(&root)?;
        let local = list_sessions(&root).map_err(|e| format!("Failed to list sessions: {e}"))?;
        let merged = merge_phone_manifest_with_sessions(&manifest, &local, &known_shas);
        Ok((manifest.updated_at_ms, manifest.manifest_version, merged))
    })
    .await
    {
        Ok(Ok((updated_at_ms, manifest_version, recordings))) => {
            let count = recordings.len();
            (
                StatusCode::OK,
                Json(PhoneManifestGetResponse {
                    recordings,
                    count,
                    updated_at_ms,
                    manifest_version,
                }),
            )
                .into_response()
        }
        Ok(Err(err)) => json_error(StatusCode::INTERNAL_SERVER_ERROR, err),
        Err(err) => json_error(
            StatusCode::INTERNAL_SERVER_ERROR,
            format!("Phone manifest load task failed: {err}"),
        ),
    }
}

async fn get_phone_sync_command_handler(
    State(state): State<Arc<ReceiverState>>,
    headers: HeaderMap,
) -> Response {
    if !state.validate_token(&headers) {
        return unauthorized();
    }
    state.record_peer_seen();
    let cmd = state.pending_sync_command();
    (StatusCode::OK, Json(cmd)).into_response()
}

pub fn build_router(state: Arc<ReceiverState>) -> Router {
    let manifest_route = Router::new()
        .route(
            "/api/v1/phone/manifest",
            post(post_phone_manifest_handler).get(get_phone_manifest_handler),
        )
        .layer(DefaultBodyLimit::max(MAX_PHONE_MANIFEST_BODY_BYTES));

    let upload_routes = Router::new()
        .route("/api/v1/health", get(health_handler))
        .route("/health", get(health_handler))
        .route("/api/v1/sessions/upload", post(upload_handler))
        .route("/api/v1/sessions", get(list_sessions_handler))
        .route(
            "/api/v1/phone/sync-command",
            get(get_phone_sync_command_handler),
        )
        .route(
            "/api/v1/sessions/:session_id/files/:filename",
            get(download_session_file_handler),
        )
        .layer(DefaultBodyLimit::max(512 * 1024 * 1024)); // 512 MiB max part size

    Router::new()
        .merge(manifest_route)
        .merge(upload_routes)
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
    async fn upload_verifies_sha256_and_returns_android_compatible_response() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let payload = b"audio-bytes-here".to_vec();
        let sha = compute_sha256_hex(&payload);
        let meta = br#"{"session_id":"sess-42"}"#.to_vec();
        let meta_sha = compute_sha256_hex(&meta);

        let form = reqwest::multipart::Form::new()
            .part(
                "audio",
                reqwest::multipart::Part::bytes(payload.clone()).file_name("part_001.m4a"),
            )
            .part(
                "metadata",
                reqwest::multipart::Part::bytes(meta).file_name("part_001.json"),
            );

        let resp = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "sess-42")
            .header("X-Lifelog-SHA256", &sha)
            .header("X-Lifelog-Metadata-SHA256", &meta_sha)
            .multipart(form)
            .send()
            .await
            .unwrap();

        assert_eq!(resp.status(), reqwest::StatusCode::OK);
        let json: serde_json::Value = resp.json().await.unwrap();
        assert_eq!(json["status"], "verified");
        assert_eq!(json["sha256"], sha);
        assert_eq!(json["metadata_sha256"], meta_sha);
        assert_eq!(json["files"].as_array().unwrap().len(), 2);
        assert!(dir.path().join("Incoming/sess-42/part_001.m4a").exists());
        assert_eq!(state.transfers.read().unwrap().len(), 2);
    }

    #[tokio::test]
    async fn upload_is_atomic_on_later_part_sha_mismatch_and_rejects_missing_session_id() {
        let dir = TempDir::new().unwrap();
        let (base, _) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let missing_id = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .multipart(reqwest::multipart::Form::new().part(
                "audio",
                reqwest::multipart::Part::bytes(b"abc".to_vec()).file_name("a.m4a"),
            ))
            .send()
            .await
            .unwrap();
        assert_eq!(missing_id.status(), reqwest::StatusCode::BAD_REQUEST);

        let good_audio = b"good-audio".to_vec();
        let good_sha = compute_sha256_hex(&good_audio);
        let bad_meta_sha = "0".repeat(64);
        let form = reqwest::multipart::Form::new()
            .part(
                "audio",
                reqwest::multipart::Part::bytes(good_audio).file_name("part_001.m4a"),
            )
            .part(
                "metadata",
                reqwest::multipart::Part::bytes(b"{}".to_vec()).file_name("part_001.json"),
            );

        let resp = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "sess-atomic")
            .header("X-Lifelog-SHA256", &good_sha)
            .header("X-Lifelog-Metadata-SHA256", &bad_meta_sha)
            .multipart(form)
            .send()
            .await
            .unwrap();

        assert_eq!(resp.status(), reqwest::StatusCode::UNPROCESSABLE_ENTITY);
        assert!(!dir.path().join("Incoming/sess-atomic/part_001.m4a").exists());
        assert!(!dir.path().join("Incoming/sess-atomic/part_001.json").exists());
    }

    #[tokio::test]
    async fn list_and_download_session_files_requires_auth_and_prevents_traversal() {
        let dir = TempDir::new().unwrap();
        let (base, _state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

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

        let unauth = client.get(format!("{base}/api/v1/sessions")).send().await.unwrap();
        assert_eq!(unauth.status(), 401);

        let list_res = client
            .get(format!("{base}/api/v1/sessions"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(list_res.status(), 200);
        let list_json: serde_json::Value = list_res.json().await.unwrap();
        assert_eq!(list_json["sessions"][0]["session_id"], "2026-12-15_lecture_01");

        let dl_res = client
            .get(format!("{base}/api/v1/sessions/2026-12-15_lecture_01/files/audio.ogg"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(dl_res.status(), 200);
        assert_eq!(dl_res.bytes().await.unwrap().as_ref(), audio);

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

    #[tokio::test]
    async fn connection_telemetry_tracks_only_authenticated_peer_activity_and_clears_active_uploads() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let initial = state.connection_telemetry();
        assert_eq!(initial.active_uploads, 0);
        assert_eq!(initial.last_peer_seen_at_ms, None);
        assert_eq!(initial.last_upload_at_ms, None);
        assert_eq!(initial.last_upload_session_id, None);

        // Unauthenticated requests must never mark a phone as seen.
        let unauth = client.get(format!("{base}/health")).send().await.unwrap();
        assert_eq!(unauth.status(), reqwest::StatusCode::UNAUTHORIZED);
        assert_eq!(state.connection_telemetry().last_peer_seen_at_ms, None);

        // Authenticated health probe marks peer seen without recording an upload.
        let health = client
            .get(format!("{base}/health"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(health.status(), reqwest::StatusCode::OK);
        let after_health = state.connection_telemetry();
        assert!(after_health.last_peer_seen_at_ms.is_some());
        assert_eq!(after_health.last_upload_at_ms, None);
        assert_eq!(after_health.active_uploads, 0);

        // Failed authenticated upload must not leave active_uploads stuck > 0.
        let bad_upload = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .multipart(reqwest::multipart::Form::new().part(
                "audio",
                reqwest::multipart::Part::bytes(b"abc".to_vec()).file_name("a.m4a"),
            ))
            .send()
            .await
            .unwrap();
        assert_eq!(bad_upload.status(), reqwest::StatusCode::BAD_REQUEST);
        assert_eq!(state.connection_telemetry().active_uploads, 0);
        assert_eq!(state.connection_telemetry().last_upload_at_ms, None);

        // Verified upload records last_upload_at_ms and session id.
        let audio = b"telemetry-audio".to_vec();
        let sha = compute_sha256_hex(&audio);
        let ok_upload = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "sess-telemetry")
            .header("X-Lifelog-SHA256", &sha)
            .multipart(reqwest::multipart::Form::new().part(
                "audio",
                reqwest::multipart::Part::bytes(audio).file_name("part_001.m4a"),
            ))
            .send()
            .await
            .unwrap();
        assert_eq!(ok_upload.status(), reqwest::StatusCode::OK);
        let after_upload = state.connection_telemetry();
        assert_eq!(after_upload.active_uploads, 0);
        assert!(after_upload.last_peer_seen_at_ms.is_some());
        assert!(after_upload.last_upload_at_ms.is_some());
        assert_eq!(
            after_upload.last_upload_session_id.as_deref(),
            Some("sess-telemetry")
        );
    }

    #[tokio::test]
    async fn phone_manifest_endpoints_require_auth_validate_and_merge_with_local_sessions() {
        let dir = TempDir::new().unwrap();
        let (base, _state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        // Create one local session to verify imported deduplication.
        crate::storage::write_verified_session_file(
            dir.path(),
            "2026-12-29_already_here",
            "part_001.ogg",
            b"audio",
            None,
        )
        .unwrap();

        let payload = serde_json::json!({
            "recordings": [
                {
                    "session_id": "2026-12-30_on_phone",
                    "display_name": "Lecture 12",
                    "recorded_at_ms": 1_798_600_000_000u64,
                    "duration_ms": 600_000u64,
                    "size_bytes": 4_200_000u64,
                    "sha256": "c".repeat(64)
                },
                {
                    "session_id": "2026-12-29_already_here",
                    "display_name": "Already Imported",
                    "recorded_at_ms": 1_798_500_000_000u64,
                    "duration_ms": 120_000u64,
                    "size_bytes": 800_000u64
                }
            ]
        });

        // Unauthenticated requests are rejected.
        let unauth_post = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .json(&payload)
            .send()
            .await
            .unwrap();
        assert_eq!(unauth_post.status(), reqwest::StatusCode::UNAUTHORIZED);

        let unauth_get = client
            .get(format!("{base}/api/v1/phone/manifest"))
            .send()
            .await
            .unwrap();
        assert_eq!(unauth_get.status(), reqwest::StatusCode::UNAUTHORIZED);

        // Invalid entry fails loudly with 400 and does not write manifest.
        let bad_payload = serde_json::json!({
            "recordings": [
                {
                    "session_id": "../bad",
                    "display_name": "Evil",
                    "recorded_at_ms": 1_798_600_000_000u64,
                    "size_bytes": 100u64
                }
            ]
        });
        let bad_post = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&bad_payload)
            .send()
            .await
            .unwrap();
        assert_eq!(bad_post.status(), reqwest::StatusCode::BAD_REQUEST);
        assert!(!dir.path().join(crate::storage::PHONE_MANIFEST_FILE).exists());

        // Valid manifest persists atomically and returns count.
        let ok_post = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&payload)
            .send()
            .await
            .unwrap();
        assert_eq!(ok_post.status(), reqwest::StatusCode::OK);
        let post_json: serde_json::Value = ok_post.json().await.unwrap();
        assert_eq!(post_json["count"], 2);
        assert!(dir.path().join(crate::storage::PHONE_MANIFEST_FILE).exists());

        // GET returns merged list with on_phone vs imported.
        let ok_get = client
            .get(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(ok_get.status(), reqwest::StatusCode::OK);
        let get_json: serde_json::Value = ok_get.json().await.unwrap();
        assert_eq!(get_json["count"], 2);
        assert_eq!(get_json["recordings"][0]["session_id"], "2026-12-30_on_phone");
        assert_eq!(get_json["recordings"][0]["sync_status"], "on_phone");
        assert_eq!(get_json["recordings"][1]["session_id"], "2026-12-29_already_here");
        assert_eq!(get_json["recordings"][1]["sync_status"], "imported");
        assert_eq!(get_json["recordings"][1]["stage"], "Incoming");

        // GET /api/v1/sessions remains backward-compatible.
        let sessions_res = client
            .get(format!("{base}/api/v1/sessions"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(sessions_res.status(), reqwest::StatusCode::OK);
        let sessions_json: serde_json::Value = sessions_res.json().await.unwrap();
        assert_eq!(sessions_json["sessions"].as_array().unwrap().len(), 1);
    }

    #[tokio::test]
    async fn phone_sync_command_requires_token_and_tracks_upload_progress() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        // Unauthenticated GET is rejected.
        let unauth = client
            .get(format!("{base}/api/v1/phone/sync-command"))
            .send()
            .await
            .unwrap();
        assert_eq!(unauth.status(), reqwest::StatusCode::UNAUTHORIZED);

        // Idle returns action: "none".
        let idle: serde_json::Value = client
            .get(format!("{base}/api/v1/phone/sync-command"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(idle["action"], "none");
        assert_eq!(idle["session_ids"].as_array().unwrap().len(), 0);

        // Seed manifest and start sync.
        let manifest = serde_json::json!({
            "recordings": [
                {
                    "session_id": "2026-12-30_older",
                    "display_name": "Older",
                    "recorded_at_ms": 1_798_500_000_000u64,
                    "size_bytes": 12
                },
                {
                    "session_id": "2026-12-30_newer",
                    "display_name": "Newer",
                    "recorded_at_ms": 1_798_600_000_000u64,
                    "size_bytes": 10
                }
            ]
        });
        client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&manifest)
            .send()
            .await
            .unwrap();

        let emitted = Arc::new(RwLock::new(Vec::<crate::sync_queue::SyncProgressSnapshot>::new()));
        let emitted_clone = emitted.clone();
        state.set_sync_progress_listener(Arc::new(move |snap| {
            emitted_clone.write().unwrap().push(snap);
        }));

        let started = state.start_phone_sync(None).unwrap();
        assert_eq!(started.state, crate::sync_queue::SyncJobState::WaitingForPhone);
        assert_eq!(started.total_count, 2);

        let cmd: serde_json::Value = client
            .get(format!("{base}/api/v1/phone/sync-command"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(cmd["action"], "upload");
        assert_eq!(
            cmd["session_ids"],
            serde_json::json!(["2026-12-30_newer", "2026-12-30_older"])
        );

        // Upload newer successfully.
        let payload = b"0123456789".to_vec();
        let sha = compute_sha256_hex(&payload);
        let form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(payload).file_name("part_001.m4a"),
        );
        let up = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "2026-12-30_newer")
            .header("X-Lifelog-SHA256", &sha)
            .multipart(form)
            .send()
            .await
            .unwrap();
        assert_eq!(up.status(), reqwest::StatusCode::OK);

        let mid = state.phone_sync_status();
        assert_eq!(mid.state, crate::sync_queue::SyncJobState::Syncing);
        assert_eq!(mid.completed_count, 1);

        // Upload older with wrong SHA-256 -> marks failed -> partial completion.
        let bad_form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(b"bad-bytes".to_vec()).file_name("part_001.m4a"),
        );
        let bad_up = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "2026-12-30_older")
            .header("X-Lifelog-SHA256", "0".repeat(64))
            .multipart(bad_form)
            .send()
            .await
            .unwrap();
        assert_eq!(bad_up.status(), reqwest::StatusCode::UNPROCESSABLE_ENTITY);

        let end = state.phone_sync_status();
        assert_eq!(end.state, crate::sync_queue::SyncJobState::Partial);
        assert_eq!(end.completed_count, 1);
        assert_eq!(end.failed_count, 1);
        assert!(emitted.read().unwrap().len() >= 3);
    }

    #[tokio::test]
    async fn phone_manifest_handles_empty_stale_multi_device_cap_and_corrupt_file() {
        let dir = TempDir::new().unwrap();
        let (base, _state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        // Initial POST from phone-a with duplicate session_id (keeps newest)
        let res = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "device_id": "phone-a",
                "updated_at_ms": 2_000,
                "manifest_version": 2,
                "recordings": [
                    { "session_id": "rec_a", "display_name": "Old", "recorded_at_ms": 1_000, "size_bytes": 10 },
                    { "session_id": "rec_a", "display_name": "New", "recorded_at_ms": 2_000, "size_bytes": 20 }
                ]
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(res.status(), reqwest::StatusCode::OK);
        let body: serde_json::Value = res.json().await.unwrap();
        assert_eq!(body["count"], 1);

        // Empty manifest POST in default merge mode does NOT wipe existing entries
        let empty_res = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "device_id": "phone-a",
                "updated_at_ms": 2_100,
                "manifest_version": 3,
                "recordings": []
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(empty_res.status(), reqwest::StatusCode::OK);
        assert_eq!(empty_res.json::<serde_json::Value>().await.unwrap()["count"], 1);

        // Stale POST returns 409 Conflict
        let stale_res = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "device_id": "phone-a",
                "updated_at_ms": 1_500,
                "manifest_version": 4,
                "recordings": []
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(stale_res.status(), reqwest::StatusCode::CONFLICT);

        // Second phone merges without clobbering phone-a
        let phone_b = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "device_id": "phone-b",
                "updated_at_ms": 500,
                "manifest_version": 1,
                "recordings": [
                    { "session_id": "rec_b", "display_name": "B", "recorded_at_ms": 3_000, "size_bytes": 30 }
                ]
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(phone_b.status(), reqwest::StatusCode::OK);
        assert_eq!(phone_b.json::<serde_json::Value>().await.unwrap()["count"], 2);

        // 5001 entries rejected with 400 Bad Request
        let too_many: Vec<serde_json::Value> = (0..=crate::storage::MAX_PHONE_MANIFEST_ENTRIES)
            .map(|i| serde_json::json!({
                "session_id": format!("s_{i}"),
                "display_name": "x",
                "recorded_at_ms": 1_000 + i as u64,
                "size_bytes": 1
            }))
            .collect();
        let cap_res = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({ "recordings": too_many }))
            .send()
            .await
            .unwrap();
        assert_eq!(cap_res.status(), reqwest::StatusCode::BAD_REQUEST);

        // Corrupt manifest file causes GET to return 500 Internal Server Error
        let corrupt_bytes = b"{not-json";
        std::fs::write(dir.path().join(crate::storage::PHONE_MANIFEST_FILE), corrupt_bytes).unwrap();
        let corrupt_get = client
            .get(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(corrupt_get.status(), reqwest::StatusCode::INTERNAL_SERVER_ERROR);

        // Corrupt manifest file causes POST to return 500 without overwriting corrupt file
        let corrupt_post = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "device_id": "phone-a",
                "recordings": [
                    { "session_id": "rec_after_corrupt", "display_name": "X", "recorded_at_ms": 5_000, "size_bytes": 10 }
                ]
            }))
            .send()
            .await
            .unwrap();
        assert_eq!(corrupt_post.status(), reqwest::StatusCode::INTERNAL_SERVER_ERROR);
        assert_eq!(
            std::fs::read(dir.path().join(crate::storage::PHONE_MANIFEST_FILE)).unwrap(),
            corrupt_bytes,
            "corrupt manifest must not be silently overwritten on failed POST"
        );
    }

    #[tokio::test]
    async fn phone_manifest_enforces_body_limit_exact_cap_cross_device_dup_and_concurrency() {
        let dir = TempDir::new().unwrap();
        let (base, _state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        // 1. Oversized request body (> 8 MiB) returns 413 Payload Too Large (or 400 with axum rejection)
        let big_body = vec![b' '; MAX_PHONE_MANIFEST_BODY_BYTES + 1024];
        let big_res = client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .header("Content-Type", "application/json")
            .body(big_body)
            .send()
            .await
            .unwrap();
        assert_eq!(big_res.status(), reqwest::StatusCode::PAYLOAD_TOO_LARGE);

        // 2. Cross-device duplicate session_id keeps both entries separately
        for (dev, name) in [("phone-a", "From A"), ("phone-b", "From B")] {
            let res = client
                .post(format!("{base}/api/v1/phone/manifest"))
                .header("X-Lifelog-Token", "secret-token")
                .json(&serde_json::json!({
                    "device_id": dev,
                    "recordings": [
                        { "session_id": "shared_id", "display_name": name, "recorded_at_ms": 10_000, "size_bytes": 42 }
                    ]
                }))
                .send()
                .await
                .unwrap();
            assert_eq!(res.status(), reqwest::StatusCode::OK);
        }
        let get_dup: serde_json::Value = client
            .get(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(get_dup["count"], 2, "same session_id on different devices must coexist");

        // 3. Concurrent POSTs from multiple tasks must not lose updates
        let mut handles = Vec::new();
        for i in 0..10u64 {
            let c = client.clone();
            let url = format!("{base}/api/v1/phone/manifest");
            handles.push(tokio::spawn(async move {
                let res = c
                    .post(&url)
                    .header("X-Lifelog-Token", "secret-token")
                    .json(&serde_json::json!({
                        "device_id": format!("dev-{i}"),
                        "recordings": [
                            { "session_id": format!("conc_{i}"), "display_name": "c", "recorded_at_ms": 20_000 + i, "size_bytes": 10 }
                        ]
                    }))
                    .send()
                    .await
                    .unwrap();
                assert_eq!(res.status(), reqwest::StatusCode::OK);
            }));
        }
        for h in handles {
            h.await.unwrap();
        }
        let after_conc: serde_json::Value = client
            .get(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap()
            .json()
            .await
            .unwrap();
        assert_eq!(after_conc["count"], 12, "2 cross-device + 10 concurrent entries must all persist");

        // 4. Exactly MAX_PHONE_MANIFEST_ENTRIES (5000) is accepted (200 OK)
        let exact_dir = TempDir::new().unwrap();
        let (exact_base, _exact_state) = spawn_test_server(exact_dir.path().to_path_buf(), "secret-token").await;
        let exact: Vec<serde_json::Value> = (0..crate::storage::MAX_PHONE_MANIFEST_ENTRIES)
            .map(|i| {
                serde_json::json!({
                    "session_id": format!("e_{i}"),
                    "display_name": "m",
                    "recorded_at_ms": 1_000 + i as u64,
                    "size_bytes": 1
                })
            })
            .collect();
        let exact_res = client
            .post(format!("{exact_base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({ "recordings": exact }))
            .send()
            .await
            .unwrap();
        assert_eq!(exact_res.status(), reqwest::StatusCode::OK);
        assert_eq!(
            exact_res.json::<serde_json::Value>().await.unwrap()["count"],
            crate::storage::MAX_PHONE_MANIFEST_ENTRIES
        );
    }

    #[tokio::test]
    async fn upload_after_cancel_returns_conflict_and_writes_no_file() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "recordings": [
                    { "session_id": "rec_cancel", "display_name": "Cancel Me", "recorded_at_ms": 1_000, "size_bytes": 5 }
                ]
            }))
            .send()
            .await
            .unwrap();

        state.start_phone_sync(None).unwrap();
        let c1 = state.cancel_phone_sync();
        assert_eq!(c1.state, crate::sync_queue::SyncJobState::Idle);
        assert_eq!(c1.cancelled_count, 1);

        // Double cancel is idempotent.
        let c2 = state.cancel_phone_sync();
        assert_eq!(c2.state, crate::sync_queue::SyncJobState::Idle);
        assert_eq!(c2.cancelled_count, 1);

        let payload = b"hello".to_vec();
        let sha = compute_sha256_hex(&payload);
        let form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(payload).file_name("part_001.m4a"),
        );
        let res = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_cancel")
            .header("X-Lifelog-SHA256", &sha)
            .multipart(form)
            .send()
            .await
            .unwrap();
        assert_eq!(res.status(), reqwest::StatusCode::CONFLICT);
        assert!(!dir.path().join("Incoming").join("rec_cancel").exists());
    }

    #[tokio::test]
    async fn audio_plus_metadata_upload_tracks_audio_only_bytes_and_rejects_duplicate() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let audio = b"0123456789".to_vec(); // 10 bytes
        let meta = b"{\"duration_ms\":1000}".to_vec(); // 20 bytes
        let audio_sha = compute_sha256_hex(&audio);
        let meta_sha = compute_sha256_hex(&meta);

        client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "recordings": [
                    { "session_id": "rec_meta", "display_name": "With Meta", "recorded_at_ms": 2_000, "size_bytes": audio.len() as u64 }
                ]
            }))
            .send()
            .await
            .unwrap();

        state.start_phone_sync(None).unwrap();

        let form = reqwest::multipart::Form::new()
            .part("audio", reqwest::multipart::Part::bytes(audio.clone()).file_name("part_001.m4a"))
            .part("metadata", reqwest::multipart::Part::bytes(meta).file_name("part_001.json"));
        let res = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_meta")
            .header("X-Lifelog-SHA256", &audio_sha)
            .header("X-Lifelog-Metadata-SHA256", &meta_sha)
            .multipart(form)
            .send()
            .await
            .unwrap();
        assert_eq!(res.status(), reqwest::StatusCode::OK);

        let snap = state.phone_sync_status();
        assert_eq!(snap.state, crate::sync_queue::SyncJobState::Completed);
        assert_eq!(snap.bytes_received, audio.len() as u64);
        assert_eq!(snap.total_bytes, audio.len() as u64);

        // Retried/duplicate upload for the same completed session returns 409 and preserves original audio.
        let dup_audio = b"corrupted!".to_vec();
        let dup_sha = compute_sha256_hex(&dup_audio);
        let dup_form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(dup_audio).file_name("part_001.m4a"),
        );
        let dup_res = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_meta")
            .header("X-Lifelog-SHA256", &dup_sha)
            .multipart(dup_form)
            .send()
            .await
            .unwrap();
        assert_eq!(dup_res.status(), reqwest::StatusCode::CONFLICT);
        let persisted = std::fs::read(
            dir.path().join("Incoming").join("rec_meta").join("part_001.m4a"),
        )
        .unwrap();
        assert_eq!(persisted, audio);
    }

    #[tokio::test]
    async fn truncated_multipart_marks_item_failed_and_finalizes_queue() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        client
            .post(format!("{base}/api/v1/phone/manifest"))
            .header("X-Lifelog-Token", "secret-token")
            .json(&serde_json::json!({
                "recordings": [
                    { "session_id": "rec_trunc", "display_name": "Truncated", "recorded_at_ms": 3_000, "size_bytes": 100 }
                ]
            }))
            .send()
            .await
            .unwrap();

        state.start_phone_sync(None).unwrap();

        // Send a multipart body missing its closing boundary to simulate mid-stream truncation.
        let truncated_body = "--BOUNDARY\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"part_001.m4a\"\r\nContent-Type: application/octet-stream\r\n\r\npartial-bytes";
        let res = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_trunc")
            .header("Content-Type", "multipart/form-data; boundary=BOUNDARY")
            .body(truncated_body)
            .send()
            .await
            .unwrap();
        assert!(res.status().is_client_error());

        let snap = state.phone_sync_status();
        assert_eq!(snap.state, crate::sync_queue::SyncJobState::Failed);
        assert_eq!(snap.failed_count, 1);

        // Cancel after failure is a clean no-op, not stuck in Cancelling.
        let after_cancel = state.cancel_phone_sync();
        assert_eq!(after_cancel.state, crate::sync_queue::SyncJobState::Failed);
    }

    #[tokio::test]
    async fn queued_duplicate_upload_returns_409_and_does_not_hang_in_downloading() {
        let dir = TempDir::new().unwrap();
        let (base, state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let audio = b"original-audio-bytes".to_vec();
        let audio_sha = compute_sha256_hex(&audio);

        // First upload succeeds without any queue item (simulates prior push upload).
        let first_form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(audio.clone()).file_name("part_001.m4a"),
        );
        let first_res = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_dup_q")
            .header("X-Lifelog-SHA256", &audio_sha)
            .multipart(first_form)
            .send()
            .await
            .unwrap();
        assert_eq!(first_res.status(), reqwest::StatusCode::OK);

        // Directly seed a Queued item for the same session (e.g., race or stale manifest).
        {
            let view = PhoneRecordingView {
                session_id: "rec_dup_q".to_string(),
                display_name: "Queued Dup".to_string(),
                recorded_at_ms: 4_000,
                duration_ms: None,
                size_bytes: audio.len() as u64,
                sha256: None,
                sync_status: "on_phone".to_string(),
                stage: None,
                device_id: Some("phone-a".to_string()),
            };
            let mut q = write_recover(&state.sync_queue);
            q.start(&[view], None, 4_000).unwrap();
        }

        // Duplicate upload enters Downloading, hits 409 guard, and must finalize to Failed (not hang).
        let dup_form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(audio.clone()).file_name("part_001.m4a"),
        );
        let dup_res = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_dup_q")
            .header("X-Lifelog-SHA256", &audio_sha)
            .multipart(dup_form)
            .send()
            .await
            .unwrap();
        assert_eq!(dup_res.status(), reqwest::StatusCode::CONFLICT);

        let snap = state.phone_sync_status();
        assert_eq!(snap.state, crate::sync_queue::SyncJobState::Failed);
        assert_eq!(snap.failed_count, 1);
        assert_eq!(
            snap.items[0].status,
            crate::sync_queue::SyncItemStatus::Failed
        );
        assert!(snap.items[0]
            .error
            .as_deref()
            .unwrap_or("")
            .contains("already imported"));
    }

    #[tokio::test]
    async fn duplicate_upload_rejected_after_restart_using_persisted_marker() {
        let dir = TempDir::new().unwrap();
        let (base1, _state1) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let audio = b"persisted-audio-content".to_vec();
        let audio_sha = compute_sha256_hex(&audio);

        let first_form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(audio.clone()).file_name("part_001.m4a"),
        );
        let first_res = client
            .post(format!("{base1}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_persist")
            .header("X-Lifelog-SHA256", &audio_sha)
            .multipart(first_form)
            .send()
            .await
            .unwrap();
        assert_eq!(first_res.status(), reqwest::StatusCode::OK);

        // Simulate a desktop restart (brand new ReceiverState with empty in-memory transfers & queue).
        let (base2, _state2) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;

        let retry_form = reqwest::multipart::Form::new().part(
            "audio",
            reqwest::multipart::Part::bytes(audio.clone()).file_name("part_001.m4a"),
        );
        let retry_res = client
            .post(format!("{base2}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "rec_persist")
            .header("X-Lifelog-SHA256", &audio_sha)
            .multipart(retry_form)
            .send()
            .await
            .unwrap();
        assert_eq!(retry_res.status(), reqwest::StatusCode::CONFLICT);
    }

    #[tokio::test]
    async fn upload_persists_audio_metadata_and_exposes_it_in_sessions_list() {
        let dir = TempDir::new().unwrap();
        let (base, _state) = spawn_test_server(dir.path().to_path_buf(), "secret-token").await;
        let client = reqwest::Client::new();

        let audio = b"opus-upload-bytes".to_vec();
        let audio_sha = compute_sha256_hex(&audio);
        let companion = br#"{"start":"2026-12-20T09:15:00Z","duration":75,"part":1,"codec":"opus","sampleRateHz":16000,"networkName":"Office_5G","orientationMode":"FACE_UP"}"#.to_vec();
        let meta_sha = compute_sha256_hex(&companion);

        let form = reqwest::multipart::Form::new()
            .part(
                "audio",
                reqwest::multipart::Part::bytes(audio).file_name("part_001.opus"),
            )
            .part(
                "metadata",
                reqwest::multipart::Part::bytes(companion).file_name("part_001.json"),
            );
        let up = client
            .post(format!("{base}/api/v1/sessions/upload"))
            .header("X-Lifelog-Token", "secret-token")
            .header("X-Lifelog-Session-ID", "2026-12-20_standup")
            .header("X-Lifelog-SHA256", &audio_sha)
            .header("X-Lifelog-Metadata-SHA256", &meta_sha)
            .multipart(form)
            .send()
            .await
            .unwrap();
        assert_eq!(up.status(), reqwest::StatusCode::OK);

        let saved = crate::metadata::read_audio_metadata(
            &dir.path().join("Incoming/2026-12-20_standup"),
        )
        .unwrap()
        .unwrap();
        assert_eq!(saved.source, "phone_upload");
        assert_eq!(saved.network_name.as_deref(), Some("Office_5G"));
        assert_eq!(saved.audio_files[0].sha256.as_deref(), Some(audio_sha.as_str()));
        assert!(saved.audio_files[0].sha256_verified);

        let list = client
            .get(format!("{base}/api/v1/sessions"))
            .header("X-Lifelog-Token", "secret-token")
            .send()
            .await
            .unwrap();
        assert_eq!(list.status(), reqwest::StatusCode::OK);
        let json: serde_json::Value = list.json().await.unwrap();
        assert_eq!(
            json["sessions"][0]["metadata"]["network_name"],
            "Office_5G"
        );
        assert_eq!(
            json["sessions"][0]["metadata"]["hindsight_document_id"],
            "audio-lifelog:2026-12-20_standup"
        );

        // Reserved metadata files must be rejected without writing files or poison markers.
        for bad_name in ["audio_metadata.json", "AUDIO_METADATA.JSON", "hindsight_status.json", "transcript.json"] {
            let bad_form = reqwest::multipart::Form::new().part(
                "metadata",
                reqwest::multipart::Part::bytes(b"{}".to_vec()).file_name(bad_name),
            );
            let bad_res = client
                .post(format!("{base}/api/v1/sessions/upload"))
                .header("X-Lifelog-Token", "secret-token")
                .header("X-Lifelog-Session-ID", "sess_spoof_attempt")
                .multipart(bad_form)
                .send()
                .await
                .unwrap();
            assert_eq!(bad_res.status(), reqwest::StatusCode::BAD_REQUEST, "expected 400 for {bad_name}");
            assert!(!dir.path().join("Incoming/sess_spoof_attempt").exists());
        }
    }
}
