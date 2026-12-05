use axum::{
    extract::{Multipart, State},
    http::{HeaderMap, StatusCode},
    response::{IntoResponse, Json},
    routing::{get, post},
    Router,
};
use qrcode::render::svg;
use qrcode::QrCode;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{
    fs,
    io::Write,
    net::{IpAddr, Ipv4Addr},
    path::{Component, Path, PathBuf},
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, RwLock,
    },
    time::{SystemTime, UNIX_EPOCH},
};
use uuid::Uuid;

pub const APP_VERSION: &str = "0.0.7";
pub const HEADER_TOKEN: &str = "X-Lifelog-Token";
pub const HEADER_SHA256: &str = "X-Lifelog-SHA256";
pub const HEADER_METADATA_SHA256: &str = "X-Lifelog-Metadata-SHA256";
pub const HEADER_SESSION_ID: &str = "X-Lifelog-Session-ID";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StorageLayout {
    pub root: PathBuf,
    pub incoming: PathBuf,
    pub processing: PathBuf,
    pub archive: PathBuf,
}

pub fn ensure_storage_layout(root: &Path) -> std::io::Result<StorageLayout> {
    let incoming = root.join("Incoming");
    let processing = root.join("Processing");
    let archive = root.join("Archive");
    fs::create_dir_all(&incoming)?;
    fs::create_dir_all(&processing)?;
    fs::create_dir_all(&archive)?;
    Ok(StorageLayout {
        root: root.to_path_buf(),
        incoming,
        processing,
        archive,
    })
}

pub fn generate_ingestion_token() -> String {
    Uuid::new_v4().simple().to_string()
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum EndpointKind {
    Tailscale,
    Lan,
    Other,
}

pub fn classify_ipv4(ip: Ipv4Addr) -> EndpointKind {
    let octets = ip.octets();
    if octets[0] == 100 && (64..=127).contains(&octets[1]) {
        return EndpointKind::Tailscale;
    }
    if octets[0] == 10
        || (octets[0] == 172 && (16..=31).contains(&octets[1]))
        || (octets[0] == 192 && octets[1] == 168)
    {
        return EndpointKind::Lan;
    }
    EndpointKind::Other
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DetectedEndpoints {
    pub tailscale_url: Option<String>,
    pub lan_url: Option<String>,
    pub all_urls: Vec<String>,
}

pub fn detect_endpoints(port: u16) -> DetectedEndpoints {
    let mut tailscale_url = None;
    let mut lan_url = None;
    let mut all_urls = Vec::new();
    if let Ok(ifaces) = if_addrs::get_if_addrs() {
        for iface in ifaces {
            if iface.is_loopback() {
                continue;
            }
            if let IpAddr::V4(v4) = iface.ip() {
                let url = format!("http://{v4}:{port}");
                match classify_ipv4(v4) {
                    EndpointKind::Tailscale => {
                        if tailscale_url.is_none() {
                            tailscale_url = Some(url.clone());
                        }
                        all_urls.push(url);
                    }
                    EndpointKind::Lan => {
                        if lan_url.is_none() {
                            lan_url = Some(url.clone());
                        }
                        all_urls.push(url);
                    }
                    EndpointKind::Other => {}
                }
            }
        }
    }
    DetectedEndpoints {
        tailscale_url,
        lan_url,
        all_urls,
    }
}

pub fn load_or_create_token(config_dir: &Path) -> std::io::Result<String> {
    fs::create_dir_all(config_dir)?;
    let token_path = config_dir.join("ingestion_token");
    if let Ok(existing) = fs::read_to_string(&token_path) {
        let trimmed = existing.trim().to_string();
        if !trimmed.is_empty() {
            return Ok(trimmed);
        }
    }
    let token = generate_ingestion_token();
    fs::write(&token_path, format!("{token}\n"))?;
    Ok(token)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PairingPayload {
    pub url: String,
    pub token: String,
}

pub fn render_pairing_qr_svg(payload: &PairingPayload) -> Result<String, String> {
    let json = serde_json::to_string(payload).map_err(|e| e.to_string())?;
    let code = QrCode::new(json.as_bytes()).map_err(|e| e.to_string())?;
    Ok(code
        .render::<svg::Color>()
        .min_dimensions(200, 200)
        .dark_color(svg::Color("#111111"))
        .light_color(svg::Color("#ffffff"))
        .build())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ReceiverConfig {
    pub storage_root: PathBuf,
    pub ingestion_token: String,
    pub require_token: bool,
}

impl ReceiverConfig {
    pub fn new(storage_root: PathBuf, ingestion_token: String, require_token: bool) -> Self {
        Self {
            storage_root,
            ingestion_token,
            require_token,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TransferRecord {
    pub session_id: String,
    pub audio_filename: String,
    pub audio_sha256: String,
    pub metadata_sha256: String,
    pub part_count: usize,
    pub received_unix_ms: u128,
    pub session_dir: PathBuf,
}

#[derive(Clone)]
pub struct ReceiverState {
    config: Arc<RwLock<ReceiverConfig>>,
    layout: Arc<RwLock<StorageLayout>>,
    paused: Arc<AtomicBool>,
    transfers: Arc<RwLock<Vec<TransferRecord>>>,
}

impl ReceiverState {
    pub fn new(config: ReceiverConfig) -> std::io::Result<Self> {
        let layout = ensure_storage_layout(&config.storage_root)?;
        Ok(Self {
            config: Arc::new(RwLock::new(config)),
            layout: Arc::new(RwLock::new(layout)),
            paused: Arc::new(AtomicBool::new(false)),
            transfers: Arc::new(RwLock::new(Vec::new())),
        })
    }

    pub fn config(&self) -> ReceiverConfig {
        self.config.read().expect("config lock").clone()
    }

    pub fn layout(&self) -> StorageLayout {
        self.layout.read().expect("layout lock").clone()
    }

    pub fn set_require_token(&self, require_token: bool) {
        self.config.write().expect("config lock").require_token = require_token;
    }

    pub fn set_storage_root(&self, new_root: PathBuf) -> std::io::Result<StorageLayout> {
        let new_layout = ensure_storage_layout(&new_root)?;
        self.config.write().expect("config lock").storage_root = new_root;
        *self.layout.write().expect("layout lock") = new_layout.clone();
        Ok(new_layout)
    }

    pub fn is_paused(&self) -> bool {
        self.paused.load(Ordering::SeqCst)
    }

    pub fn set_paused(&self, paused: bool) {
        self.paused.store(paused, Ordering::SeqCst);
    }

    pub fn toggle_paused(&self) -> bool {
        let was_paused = self.paused.fetch_xor(true, Ordering::SeqCst);
        !was_paused
    }

    pub fn transfers(&self) -> Vec<TransferRecord> {
        self.transfers.read().expect("transfers lock").clone()
    }

    fn record_transfer(&self, record: TransferRecord) {
        self.transfers.write().expect("transfers lock").push(record);
    }
}

pub fn build_router(state: ReceiverState) -> Router {
    Router::new()
        .route("/health", get(handle_health))
        .route("/api/v1/sessions/upload", post(handle_upload))
        .route("/upload", post(handle_upload))
        .with_state(state)
}

fn check_token(headers: &HeaderMap, config: &ReceiverConfig) -> Result<(), StatusCode> {
    if !config.require_token {
        return Ok(());
    }
    let provided = headers
        .get(HEADER_TOKEN)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("");
    if provided.is_empty() || provided != config.ingestion_token {
        return Err(StatusCode::UNAUTHORIZED);
    }
    Ok(())
}

async fn handle_health(
    State(state): State<ReceiverState>,
    headers: HeaderMap,
) -> impl IntoResponse {
    if state.is_paused() {
        return (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(serde_json::json!({ "status": "paused", "version": APP_VERSION })),
        );
    }
    let config = state.config();
    if let Err(code) = check_token(&headers, &config) {
        return (
            code,
            Json(serde_json::json!({ "status": "unauthorized" })),
        );
    }
    (
        StatusCode::OK,
        Json(serde_json::json!({ "status": "ok", "version": APP_VERSION })),
    )
}

async fn handle_upload(
    State(state): State<ReceiverState>,
    headers: HeaderMap,
    mut multipart: Multipart,
) -> impl IntoResponse {
    if state.is_paused() {
        return (
            StatusCode::SERVICE_UNAVAILABLE,
            Json(serde_json::json!({ "error": "receiver paused" })),
        );
    }
    let config = state.config();
    if let Err(code) = check_token(&headers, &config) {
        return (
            code,
            Json(serde_json::json!({ "error": "unauthorized" })),
        );
    }

    let expected_audio_sha = header_str(&headers, HEADER_SHA256);
    let expected_meta_sha = header_str(&headers, HEADER_METADATA_SHA256);
    if expected_audio_sha.is_empty() || expected_meta_sha.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(serde_json::json!({ "error": "missing sha256 headers" })),
        );
    }

    let raw_session_id = header_str(&headers, HEADER_SESSION_ID);
    let session_id = match sanitize_segment(&raw_session_id) {
        Some(s) => s,
        None => {
            return (
                StatusCode::BAD_REQUEST,
                Json(serde_json::json!({ "error": "invalid session id" })),
            )
        }
    };

    let mut audio_name = String::from("part_001.opus");
    let mut audio_bytes: Option<Vec<u8>> = None;
    let mut meta_name = String::from("part_001.json");
    let mut meta_bytes: Option<Vec<u8>> = None;

    while let Ok(Some(field)) = multipart.next_field().await {
        let name = field.name().unwrap_or("").to_string();
        let filename = field
            .file_name()
            .and_then(sanitize_segment)
            .unwrap_or_default();
        let data = match field.bytes().await {
            Ok(b) => b.to_vec(),
            Err(_) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(serde_json::json!({ "error": "failed reading multipart field" })),
                )
            }
        };
        match name.as_str() {
            "audio" => {
                if !filename.is_empty() {
                    audio_name = filename;
                }
                audio_bytes = Some(data);
            }
            "metadata" => {
                if !filename.is_empty() {
                    meta_name = filename;
                }
                meta_bytes = Some(data);
            }
            _ => {}
        }
    }

    let (Some(audio), Some(meta)) = (audio_bytes, meta_bytes) else {
        return (
            StatusCode::BAD_REQUEST,
            Json(serde_json::json!({ "error": "missing audio or metadata part" })),
        );
    };

    let actual_audio_sha = sha256_hex(&audio);
    let actual_meta_sha = sha256_hex(&meta);
    if !actual_audio_sha.eq_ignore_ascii_case(&expected_audio_sha)
        || !actual_meta_sha.eq_ignore_ascii_case(&expected_meta_sha)
    {
        return (
            StatusCode::UNPROCESSABLE_ENTITY,
            Json(serde_json::json!({ "error": "sha256 mismatch" })),
        );
    }

    let layout = state.layout();
    if let Err(err) = write_atomic_pair(&layout.incoming, &session_id, &audio_name, &audio, &meta_name, &meta) {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(serde_json::json!({ "error": format!("storage write failed: {err}") })),
        );
    }

    let session_dir = layout.incoming.join(&session_id);
    let part_count = fs::read_dir(&session_dir)
        .map(|entries| {
            entries
                .filter_map(Result::ok)
                .filter(|e| {
                    e.path()
                        .extension()
                        .and_then(|s| s.to_str())
                        .map(|ext| ext != "json")
                        .unwrap_or(false)
                })
                .count()
        })
        .unwrap_or(1);

    let now_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(0);
    state.record_transfer(TransferRecord {
        session_id,
        audio_filename: audio_name,
        audio_sha256: actual_audio_sha.clone(),
        metadata_sha256: actual_meta_sha.clone(),
        part_count,
        received_unix_ms: now_ms,
        session_dir,
    });

    (
        StatusCode::OK,
        Json(serde_json::json!({
            "status": "verified",
            "sha256": actual_audio_sha,
            "metadata_sha256": actual_meta_sha
        })),
    )
}

fn write_atomic_pair(
    incoming_dir: &Path,
    session_id: &str,
    audio_name: &str,
    audio: &[u8],
    meta_name: &str,
    meta: &[u8],
) -> std::io::Result<()> {
    let stage_dir = incoming_dir.join(format!(".tmp-{}", Uuid::new_v4().simple()));
    fs::create_dir_all(&stage_dir)?;
    let staged_audio = stage_dir.join(audio_name);
    let staged_meta = stage_dir.join(meta_name);
    {
        let mut f = fs::File::create(&staged_audio)?;
        f.write_all(audio)?;
        f.sync_all()?;
    }
    {
        let mut f = fs::File::create(&staged_meta)?;
        f.write_all(meta)?;
        f.sync_all()?;
    }
    let final_dir = incoming_dir.join(session_id);
    fs::create_dir_all(&final_dir)?;
    fs::rename(&staged_audio, final_dir.join(audio_name))?;
    fs::rename(&staged_meta, final_dir.join(meta_name))?;
    let _ = fs::remove_dir_all(&stage_dir);
    Ok(())
}

fn header_str(headers: &HeaderMap, key: &str) -> String {
    headers
        .get(key)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim().to_string())
        .unwrap_or_default()
}

fn sanitize_segment(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let mut comps = Path::new(trimmed).components();
    match (comps.next(), comps.next()) {
        (Some(Component::Normal(seg)), None) => {
            let s = seg.to_string_lossy().to_string();
            if s.contains('/') || s.contains('\\') || s.starts_with('.') {
                None
            } else {
                Some(s)
            }
        }
        _ => None,
    }
}

fn sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}
