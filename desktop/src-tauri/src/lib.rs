use serde::Serialize;
use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, RwLock, RwLockReadGuard, RwLockWriteGuard};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Emitter, Manager, State, WindowEvent};
use workstation_core::hindsight::{
    hindsight_url_origin, load_hindsight_config, probe_hindsight_endpoint,
    retain_session_memory_with_manifest, save_hindsight_config,
    validate_and_normalize_hindsight_url, validate_bank_id, HindsightConfig, HindsightProbeResult,
    HindsightStatus,
};
use workstation_core::hindsight_search::{
    query_hindsight_memories, HindsightSearchMode, HindsightSearchRequest, HindsightSearchResponse,
};
use workstation_core::metadata::{
    compute_file_sha256_hex, load_or_synthesize_audio_metadata, now_epoch_ms,
    persist_audio_metadata, AudioMetadataRecord, UploadedFileHint,
};
use workstation_core::llm::{
    extract_summary_to_txt, load_llm_config, probe_llm_endpoint, save_llm_config, url_origin,
    validate_and_normalize_base_url, LlmConfig, LlmProbeResult,
};
use workstation_core::models::{
    default_models_dir, ModelCatalogSnapshot, ModelManager, ModelProgressEvent, ModelProgressSink,
    ModelSelectionState,
};
use workstation_core::network::{detect_addresses, NetworkAddress};
use workstation_core::processor::{
    process_session, resolve_python_bin, resolve_verify_audio_script, ProcessResult,
    VerifyAudioCliRunner,
};
use workstation_core::receiver::{build_router, ReceiverState, DEFAULT_PORT};
use workstation_core::storage::{
    ensure_layout, find_phone_manifest_hint, is_safe_segment, list_sessions, load_or_create_token,
    load_phone_manifest, load_storage_root, merge_phone_manifest_with_sessions,
    read_session_audio_bytes, regenerate_token, resolve_session_dir, resolve_session_file,
    sanitize_segment, save_storage_root, PhoneRecordingView, SessionSummary, TransferRecord,
    ALLOWED_AUDIO_EXTS,
};
use workstation_core::sync_queue::SyncProgressSnapshot;
use workstation_core::tls::{load_or_create_tls_identity, rustls_server_config, serve_tls};
use workstation_core::updater::{
    current_platform_exts, download_verified_asset, preflight_install_target,
    spawn_detached_updater, UpdateInstallResult,
};

const ALLOWED_EXTERNAL_PREFIX: &str = "https://github.com/weiihengg/audio-lifelog";
const MAX_INSPECTOR_TEXT_BYTES: usize = 512 * 1024;
const MODEL_PROGRESS_EVENT: &str = "transcription-model-progress";
const PHONE_SYNC_PROGRESS_EVENT: &str = "phone-sync-progress";

struct TauriModelProgressSink {
    app: AppHandle,
}

impl ModelProgressSink for TauriModelProgressSink {
    fn emit(&self, event: ModelProgressEvent) {
        let _ = self.app.emit(MODEL_PROGRESS_EVENT, event);
    }
}

pub struct AppState {
    pub receiver: Arc<ReceiverState>,
    pub receiver_error: Arc<RwLock<Option<String>>>,
    pub active_jobs: Arc<Mutex<HashSet<String>>>,
    pub model_manager: Arc<ModelManager>,
    pub config_dir: PathBuf,
    pub port: u16,
    pub cert_sha256: String,
}

#[derive(Serialize)]
pub struct WorkstationStatus {
    pub port: u16,
    pub storage_root: String,
    pub token: String,
    pub cert_sha256: String,
    pub addresses: Vec<NetworkAddress>,
    pub version: String,
    pub receiver_error: Option<String>,
    pub active_uploads: usize,
    pub last_peer_seen_at_ms: Option<u64>,
    pub last_upload_at_ms: Option<u64>,
    pub last_upload_session_id: Option<String>,
}

#[derive(Serialize)]
pub struct LlmConfigView {
    pub base_url: String,
    pub model: String,
    pub has_api_key: bool,
    pub auto_extract: bool,
    pub timeout_secs: u64,
}

impl From<LlmConfig> for LlmConfigView {
    fn from(cfg: LlmConfig) -> Self {
        let has_api_key = cfg
            .api_key
            .as_deref()
            .map(str::trim)
            .map(|s| !s.is_empty())
            .unwrap_or(false);
        Self {
            base_url: cfg.base_url,
            model: cfg.model,
            has_api_key,
            auto_extract: cfg.auto_extract,
            timeout_secs: cfg.timeout_secs,
        }
    }
}

#[derive(Serialize)]
pub struct HindsightConfigView {
    pub enabled: bool,
    pub base_url: String,
    pub bank_id: String,
    pub has_api_key: bool,
    pub auto_retain: bool,
    pub include_transcript: bool,
    pub include_summary: bool,
    pub timeout_secs: u64,
}

impl From<HindsightConfig> for HindsightConfigView {
    fn from(cfg: HindsightConfig) -> Self {
        let has_api_key = cfg
            .api_key
            .as_deref()
            .map(str::trim)
            .map(|s| !s.is_empty())
            .unwrap_or(false);
        Self {
            enabled: cfg.enabled,
            base_url: cfg.base_url,
            bank_id: cfg.bank_id,
            has_api_key,
            auto_retain: cfg.auto_retain,
            include_transcript: cfg.include_transcript,
            include_summary: cfg.include_summary,
            timeout_secs: cfg.timeout_secs,
        }
    }
}

fn inherit_hindsight_api_key_if_same_origin(
    existing: &HindsightConfig,
    target_base_url: &str,
) -> Option<String> {
    let existing_origin = hindsight_url_origin(&existing.base_url).ok()?;
    let target_origin = hindsight_url_origin(target_base_url).ok()?;
    if existing_origin == target_origin {
        existing.api_key.clone()
    } else {
        None
    }
}

struct ActiveJobGuard {
    set: Arc<Mutex<HashSet<String>>>,
    key: String,
}

impl ActiveJobGuard {
    fn try_acquire(set: &Arc<Mutex<HashSet<String>>>, key: String) -> Result<Self, String> {
        let mut guard = set
            .lock()
            .map_err(|_| "Internal job lock poisoned".to_string())?;
        if !guard.insert(key.clone()) {
            return Err(format!("A job is already running for session '{key}'"));
        }
        Ok(Self {
            set: set.clone(),
            key,
        })
    }
}

impl Drop for ActiveJobGuard {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.set.lock() {
            guard.remove(&self.key);
        }
    }
}

fn read_lock<'a, T>(lock: &'a RwLock<T>, name: &str) -> Result<RwLockReadGuard<'a, T>, String> {
    lock.read()
        .map_err(|_| format!("Internal state lock poisoned while reading {name}"))
}

fn write_lock<'a, T>(lock: &'a RwLock<T>, name: &str) -> Result<RwLockWriteGuard<'a, T>, String> {
    lock.write()
        .map_err(|_| format!("Internal state lock poisoned while writing {name}"))
}

fn inherit_api_key_if_same_origin(
    existing: &LlmConfig,
    target_base_url: &str,
) -> Option<String> {
    let existing_origin = url_origin(&existing.base_url).ok()?;
    let target_origin = url_origin(target_base_url).ok()?;
    if existing_origin == target_origin {
        existing.api_key.clone()
    } else {
        None
    }
}

#[tauri::command]
fn get_status(state: State<'_, AppState>) -> Result<WorkstationStatus, String> {
    let telemetry = state.receiver.connection_telemetry();
    Ok(WorkstationStatus {
        port: state.port,
        storage_root: read_lock(&state.receiver.storage_root, "storage_root")?
            .display()
            .to_string(),
        token: read_lock(&state.receiver.token, "token")?.clone(),
        cert_sha256: state.cert_sha256.clone(),
        addresses: detect_addresses(),
        version: env!("CARGO_PKG_VERSION").to_string(),
        receiver_error: read_lock(&state.receiver_error, "receiver_error")?.clone(),
        active_uploads: telemetry.active_uploads,
        last_peer_seen_at_ms: telemetry.last_peer_seen_at_ms,
        last_upload_at_ms: telemetry.last_upload_at_ms,
        last_upload_session_id: telemetry.last_upload_session_id,
    })
}

#[tauri::command]
fn get_transfers(state: State<'_, AppState>) -> Result<Vec<TransferRecord>, String> {
    Ok(read_lock(&state.receiver.transfers, "transfers")?
        .iter()
        .cloned()
        .collect())
}

#[tauri::command]
fn get_sessions(state: State<'_, AppState>) -> Result<Vec<SessionSummary>, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    list_sessions(&root).map_err(|e| format!("Failed to list sessions: {e}"))
}

#[tauri::command]
fn list_phone_recordings(state: State<'_, AppState>) -> Result<Vec<PhoneRecordingView>, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let known_shas: HashSet<String> = read_lock(&state.receiver.transfers, "transfers")?
        .iter()
        .map(|t| t.sha256.to_ascii_lowercase())
        .collect();
    let manifest = load_phone_manifest(&root)?;
    let local = list_sessions(&root).map_err(|e| format!("Failed to list sessions: {e}"))?;
    Ok(merge_phone_manifest_with_sessions(
        &manifest,
        &local,
        &known_shas,
    ))
}

#[tauri::command]
fn start_phone_sync(
    session_ids: Option<Vec<String>>,
    state: State<'_, AppState>,
) -> Result<SyncProgressSnapshot, String> {
    state.receiver.start_phone_sync(session_ids)
}

#[tauri::command]
fn cancel_phone_sync(state: State<'_, AppState>) -> Result<SyncProgressSnapshot, String> {
    Ok(state.receiver.cancel_phone_sync())
}

#[tauri::command]
fn get_phone_sync_status(state: State<'_, AppState>) -> Result<SyncProgressSnapshot, String> {
    Ok(state.receiver.phone_sync_status())
}

#[tauri::command]
fn get_session_file_text(
    session_id: String,
    filename: String,
    state: State<'_, AppState>,
) -> Result<String, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let (_, path) = resolve_session_file(&root, &session_id, &filename)
        .ok_or_else(|| "Session file not found".to_string())?;
    let bytes = std::fs::read(&path).map_err(|e| format!("Failed to read file: {e}"))?;
    let capped = if bytes.len() > MAX_INSPECTOR_TEXT_BYTES {
        &bytes[..MAX_INSPECTOR_TEXT_BYTES]
    } else {
        &bytes[..]
    };
    let mut text = String::from_utf8_lossy(capped).to_string();
    if bytes.len() > MAX_INSPECTOR_TEXT_BYTES {
        text.push_str("\n… (truncated for preview; save file to view full contents)");
    }
    Ok(text)
}

#[tauri::command]
fn get_session_audio_bytes(
    session_id: String,
    filename: String,
    state: State<'_, AppState>,
) -> Result<tauri::ipc::Response, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let bytes = read_session_audio_bytes(&root, &session_id, &filename)?;
    Ok(tauri::ipc::Response::new(bytes))
}

#[tauri::command]
fn save_session_file_as(
    session_id: String,
    filename: String,
    destination: String,
    state: State<'_, AppState>,
) -> Result<String, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let (_, src_path) = resolve_session_file(&root, &session_id, &filename)
        .ok_or_else(|| "Session file not found".to_string())?;
    let dest = PathBuf::from(&destination);
    std::fs::copy(&src_path, &dest).map_err(|e| format!("Failed to save file: {e}"))?;
    Ok(dest.display().to_string())
}

#[tauri::command]
fn import_audio_file(
    source_path: String,
    session_id: Option<String>,
    state: State<'_, AppState>,
) -> Result<String, String> {
    let src = PathBuf::from(&source_path);
    if !src.is_file() {
        return Err("Selected audio file does not exist".to_string());
    }
    let ext = src
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.to_ascii_lowercase())
        .unwrap_or_default();
    if !ALLOWED_AUDIO_EXTS.contains(&ext.as_str()) {
        return Err(format!(
            "Unsupported audio format '.{ext}' (allowed: {})",
            ALLOWED_AUDIO_EXTS.join(", ")
        ));
    }
    let raw_name = src
        .file_name()
        .and_then(|n| n.to_str())
        .ok_or_else(|| "Invalid audio filename".to_string())?;
    let safe_name = sanitize_segment(raw_name);
    let safe_session = session_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(sanitize_segment)
        .unwrap_or_else(|| {
            let stem = src
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("imported");
            let ts = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_secs())
                .unwrap_or(0);
            sanitize_segment(&format!("import_{ts}_{stem}"))
        });

    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    ensure_layout(&root).map_err(|e| format!("Failed to initialize storage layout: {e}"))?;
    let target_dir = root.join("Incoming").join(&safe_session);
    if let Ok(meta) = std::fs::symlink_metadata(&target_dir) {
        if !meta.file_type().is_dir() || meta.file_type().is_symlink() {
            return Err("Target session folder is invalid".to_string());
        }
        // Fail loud before copying if existing metadata is corrupt.
        let _ = workstation_core::metadata::read_audio_metadata(&target_dir)?;
    }
    std::fs::create_dir_all(&target_dir)
        .map_err(|e| format!("Failed to create Incoming session directory: {e}"))?;
    let dest_path = target_dir.join(&safe_name);
    if let Ok(meta) = std::fs::symlink_metadata(&dest_path) {
        if meta.file_type().is_symlink() {
            return Err("Target audio file path cannot be a symlink".to_string());
        }
    }
    std::fs::copy(&src, &dest_path)
        .map_err(|e| format!("Failed to copy audio file: {e}"))?;
    let size_bytes = std::fs::metadata(&dest_path).map(|m| m.len()).unwrap_or(0);
    let sha256 = compute_file_sha256_hex(&dest_path)
        .map_err(|e| format!("Failed to compute audio checksum: {e}"))?;
    let hint = UploadedFileHint {
        filename: safe_name,
        sha256: sha256.clone(),
        size_bytes,
        verified: false,
        timestamp_ms: now_epoch_ms(),
    };
    let phone_hint = find_phone_manifest_hint(&root, &safe_session, Some(&sha256));
    persist_audio_metadata(
        &target_dir,
        &safe_session,
        "desktop_import",
        &[hint],
        phone_hint.as_ref(),
        None,
    )?;
    Ok(safe_session)
}

fn acquire_transcribing_guard_for_command(
    model_manager: &Arc<ModelManager>,
    resolved_model: Option<&str>,
) -> Vec<workstation_core::models::TranscribingGuard> {
    let mut guards = Vec::new();
    if let Some(id) = resolved_model.map(str::trim).filter(|s| !s.is_empty()) {
        guards.push(model_manager.acquire_transcribing_guard(id));
    }
    // Also guard the currently selected catalog model (if different) so delete-mid-transcription
    // is blocked consistently while the native engine transition is in progress.
    if let Some(selected) = model_manager.load_selection().selected_model_id {
        if resolved_model != Some(selected.as_str()) {
            guards.push(model_manager.acquire_transcribing_guard(&selected));
        }
    }
    guards
}

#[tauri::command]
async fn process_session_command(
    app: AppHandle,
    session_id: String,
    python_bin: Option<String>,
    whisper_model: Option<String>,
    state: State<'_, AppState>,
) -> Result<String, String> {
    if !is_safe_segment(&session_id) {
        return Err("Invalid session ID".to_string());
    }
    let validated_model = workstation_core::models::validate_legacy_whisper_model(
        whisper_model.as_deref(),
        state.model_manager.catalog(),
    )?;
    let _job = ActiveJobGuard::try_acquire(&state.active_jobs, session_id.clone())?;
    let _model_guards =
        acquire_transcribing_guard_for_command(&state.model_manager, validated_model.as_deref());
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let resource_dir = app
        .path()
        .resource_dir()
        .map_err(|e| format!("Failed to locate application resource directory: {e}"))?;
    let script_path = resolve_verify_audio_script(&resource_dir)?;
    let resolved_python = resolve_python_bin(python_bin.as_deref())?;
    let runner = VerifyAudioCliRunner::new(resolved_python, script_path, validated_model);
    let root_for_extract = root.clone();
    let session_id_for_extract = session_id.clone();
    let result: ProcessResult =
        tokio::task::spawn_blocking(move || process_session(&root, &session_id, &runner))
            .await
            .map_err(|e| format!("Processing task failed: {e}"))?
            .map_err(|e| e.to_string())?;

    let llm_cfg = load_llm_config(&state.config_dir)
        .map_err(|e| format!("Transcribed to Archive, but failed to load LLM config: {e}"))?;
    let archive_dir = root_for_extract
        .join("Archive")
        .join(sanitize_segment(&session_id_for_extract));
    if llm_cfg.auto_extract && !llm_cfg.model.trim().is_empty() {
        extract_summary_to_txt(&archive_dir, &session_id_for_extract, &llm_cfg)
            .await
            .map_err(|e| {
                format!(
                    "Transcribed to Archive, but summary.txt extraction failed (retry from session row): {e}"
                )
            })?;
        let phone_hint = find_phone_manifest_hint(&root_for_extract, &session_id_for_extract, None);
        if let Err(err) = persist_audio_metadata(
            &archive_dir,
            &session_id_for_extract,
            "processing",
            &[],
            phone_hint.as_ref(),
            None,
        ) {
            eprintln!("Warning: failed to refresh audio_metadata.json after summary: {err}");
        }
    }
    maybe_auto_retain(
        &state.active_jobs,
        &state.config_dir,
        &archive_dir,
        &session_id_for_extract,
    )
    .await;
    Ok(result.stage)
}

#[tauri::command]
fn get_llm_config(state: State<'_, AppState>) -> Result<LlmConfigView, String> {
    load_llm_config(&state.config_dir)
        .map(LlmConfigView::from)
        .map_err(|e| e.to_string())
}

#[tauri::command]
fn save_llm_config_command(
    base_url: String,
    model: String,
    api_key: Option<String>,
    clear_api_key: Option<bool>,
    auto_extract: bool,
    timeout_secs: Option<u64>,
    state: State<'_, AppState>,
) -> Result<LlmConfigView, String> {
    let existing = load_llm_config(&state.config_dir).unwrap_or_default();
    let normalized = validate_and_normalize_base_url(&base_url).map_err(|e| e.to_string())?;
    let resolved_key = if clear_api_key.unwrap_or(false) {
        None
    } else if let Some(raw) = api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(raw.to_string())
    } else {
        inherit_api_key_if_same_origin(&existing, &normalized)
    };
    let cfg = LlmConfig {
        base_url: normalized,
        model: model.trim().to_string(),
        api_key: resolved_key,
        auto_extract,
        timeout_secs: timeout_secs.unwrap_or(existing.timeout_secs),
    };
    let saved = save_llm_config(&state.config_dir, &cfg).map_err(|e| e.to_string())?;
    Ok(LlmConfigView::from(saved))
}

#[tauri::command]
async fn probe_llm_connection(
    base_url: String,
    model: String,
    api_key: Option<String>,
    state: State<'_, AppState>,
) -> Result<LlmProbeResult, String> {
    let existing = load_llm_config(&state.config_dir).unwrap_or_default();
    let normalized = validate_and_normalize_base_url(&base_url).map_err(|e| e.to_string())?;
    let resolved_key = api_key
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| inherit_api_key_if_same_origin(&existing, &normalized));
    let cfg = LlmConfig {
        base_url: normalized,
        model,
        api_key: resolved_key,
        auto_extract: existing.auto_extract,
        timeout_secs: existing.timeout_secs,
    };
    probe_llm_endpoint(&cfg).await.map_err(|e| e.to_string())
}

async fn maybe_auto_retain(
    active_jobs: &Arc<Mutex<HashSet<String>>>,
    config_dir: &Path,
    archive_dir: &Path,
    session_id: &str,
) {
    let cfg = match load_hindsight_config(config_dir) {
        Ok(c) => c,
        Err(err) => {
            eprintln!("Warning: failed to load Memory config during auto-retain: {err}");
            return;
        }
    };
    if !cfg.enabled || !cfg.auto_retain {
        return;
    }
    let Ok(_mem_job) = ActiveJobGuard::try_acquire(active_jobs, format!("memory:{session_id}"))
    else {
        return;
    };
    let phone_hint = archive_dir
        .parent()
        .and_then(Path::parent)
        .and_then(|root| find_phone_manifest_hint(root, session_id, None));
    if let Err(err) =
        retain_session_memory_with_manifest(archive_dir, session_id, &cfg, phone_hint.as_ref())
            .await
    {
        let safe_err = workstation_core::metadata::strip_control_and_cap(&err.to_string(), 240);
        eprintln!("Warning: auto-retain to Memory failed for '{session_id}': {safe_err}");
    }
}

#[tauri::command]
fn get_hindsight_config(state: State<'_, AppState>) -> Result<HindsightConfigView, String> {
    load_hindsight_config(&state.config_dir)
        .map(HindsightConfigView::from)
        .map_err(|e| e.to_string())
}

#[allow(clippy::too_many_arguments)]
fn save_hindsight_config_in_dir(
    config_dir: &Path,
    enabled: bool,
    base_url: String,
    bank_id: String,
    api_key: Option<String>,
    clear_api_key: Option<bool>,
    auto_retain: bool,
    include_transcript: bool,
    include_summary: bool,
    timeout_secs: Option<u64>,
) -> Result<HindsightConfigView, String> {
    let existing = load_hindsight_config(config_dir).map_err(|e| e.to_string())?;
    let normalized = validate_and_normalize_hindsight_url(&base_url).map_err(|e| e.to_string())?;
    let normalized_bank = validate_bank_id(&bank_id).map_err(|e| e.to_string())?;
    let resolved_key = if clear_api_key.unwrap_or(false) {
        None
    } else if let Some(raw) = api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(raw.to_string())
    } else {
        inherit_hindsight_api_key_if_same_origin(&existing, &normalized)
    };
    let cfg = HindsightConfig {
        enabled,
        base_url: normalized,
        bank_id: normalized_bank,
        api_key: resolved_key,
        auto_retain,
        include_transcript,
        include_summary,
        timeout_secs: timeout_secs.unwrap_or(existing.timeout_secs),
    };
    let saved = save_hindsight_config(config_dir, &cfg).map_err(|e| e.to_string())?;
    Ok(HindsightConfigView::from(saved))
}

fn build_hindsight_probe_config(
    config_dir: &Path,
    base_url: String,
    bank_id: String,
    api_key: Option<String>,
) -> Result<HindsightConfig, String> {
    let existing = load_hindsight_config(config_dir).map_err(|e| e.to_string())?;
    let normalized = validate_and_normalize_hindsight_url(&base_url).map_err(|e| e.to_string())?;
    let normalized_bank = validate_bank_id(&bank_id).map_err(|e| e.to_string())?;
    let resolved_key = api_key
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or_else(|| inherit_hindsight_api_key_if_same_origin(&existing, &normalized));
    Ok(HindsightConfig {
        enabled: true,
        base_url: normalized,
        bank_id: normalized_bank,
        api_key: resolved_key,
        auto_retain: existing.auto_retain,
        include_transcript: existing.include_transcript,
        include_summary: existing.include_summary,
        timeout_secs: existing.timeout_secs,
    })
}

#[allow(clippy::too_many_arguments)]
#[tauri::command]
fn save_hindsight_config_command(
    enabled: bool,
    base_url: String,
    bank_id: String,
    api_key: Option<String>,
    clear_api_key: Option<bool>,
    auto_retain: bool,
    include_transcript: bool,
    include_summary: bool,
    timeout_secs: Option<u64>,
    state: State<'_, AppState>,
) -> Result<HindsightConfigView, String> {
    save_hindsight_config_in_dir(
        &state.config_dir,
        enabled,
        base_url,
        bank_id,
        api_key,
        clear_api_key,
        auto_retain,
        include_transcript,
        include_summary,
        timeout_secs,
    )
}

#[tauri::command]
async fn probe_hindsight_connection(
    base_url: String,
    bank_id: String,
    api_key: Option<String>,
    state: State<'_, AppState>,
) -> Result<HindsightProbeResult, String> {
    let cfg = build_hindsight_probe_config(&state.config_dir, base_url, bank_id, api_key)?;
    probe_hindsight_endpoint(&cfg)
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
async fn retain_session_memory_command(
    session_id: String,
    state: State<'_, AppState>,
) -> Result<HindsightStatus, String> {
    if !is_safe_segment(&session_id) {
        return Err("Invalid session ID".to_string());
    }
    let _job = ActiveJobGuard::try_acquire(&state.active_jobs, format!("memory:{session_id}"))?;
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let (stage, archive_dir) = resolve_session_dir(&root, &session_id)
        .filter(|(st, _)| st == "Archive")
        .ok_or_else(|| format!("Archived session '{session_id}' not found"))?;
    debug_assert_eq!(stage, "Archive");
    let cfg = load_hindsight_config(&state.config_dir).map_err(|e| e.to_string())?;
    let phone_hint = find_phone_manifest_hint(&root, &session_id, None);
    retain_session_memory_with_manifest(&archive_dir, &session_id, &cfg, phone_hint.as_ref())
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
fn get_session_metadata(
    session_id: String,
    state: State<'_, AppState>,
) -> Result<AudioMetadataRecord, String> {
    if !is_safe_segment(&session_id) {
        return Err("Invalid session ID".to_string());
    }
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let (_, session_dir) = resolve_session_dir(&root, &session_id)
        .ok_or_else(|| format!("Session '{session_id}' not found"))?;
    let phone_hint = find_phone_manifest_hint(&root, &session_id, None);
    load_or_synthesize_audio_metadata(&session_dir, &session_id, phone_hint.as_ref())
}

#[allow(clippy::too_many_arguments)]
#[tauri::command]
async fn query_hindsight_command(
    query: String,
    mode: Option<String>,
    budget: Option<String>,
    max_tokens: Option<u32>,
    network_filter: Option<String>,
    tags: Option<Vec<String>>,
    session_id: Option<String>,
    state: State<'_, AppState>,
) -> Result<HindsightSearchResponse, String> {
    let parsed_mode = match mode.as_deref().map(|s| s.trim().to_ascii_lowercase()).as_deref() {
        None | Some("") | Some("recall") => HindsightSearchMode::Recall,
        Some("reflect") => HindsightSearchMode::Reflect,
        Some(_) => {
            return Err("Unsupported memory search mode (use recall or reflect)".to_string());
        }
    };
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let cfg = load_hindsight_config(&state.config_dir).map_err(|e| e.to_string())?;
    let req = HindsightSearchRequest {
        query,
        mode: parsed_mode,
        budget: budget.unwrap_or_else(|| "mid".to_string()),
        max_tokens,
        network_filter,
        tags: tags.unwrap_or_default(),
        session_id,
    };
    query_hindsight_memories(&root, &cfg, &req)
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
async fn extract_session_summary_command(
    session_id: String,
    state: State<'_, AppState>,
) -> Result<String, String> {
    if !is_safe_segment(&session_id) {
        return Err("Invalid session ID".to_string());
    }
    let _job = ActiveJobGuard::try_acquire(&state.active_jobs, session_id.clone())?;
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let (_, archive_dir) = resolve_session_dir(&root, &session_id)
        .filter(|(st, _)| st == "Archive")
        .ok_or_else(|| format!("Archived session '{session_id}' not found"))?;
    let cfg = load_llm_config(&state.config_dir).map_err(|e| e.to_string())?;
    let out_path = extract_summary_to_txt(&archive_dir, &session_id, &cfg)
        .await
        .map_err(|e| e.to_string())?;
    let phone_hint = find_phone_manifest_hint(&root, &session_id, None);
    if let Err(err) = persist_audio_metadata(
        &archive_dir,
        &session_id,
        "processing",
        &[],
        phone_hint.as_ref(),
        None,
    ) {
        eprintln!("Warning: failed to refresh audio_metadata.json after summary: {err}");
    }
    maybe_auto_retain(&state.active_jobs, &state.config_dir, &archive_dir, &session_id).await;
    Ok(out_path.display().to_string())
}

#[tauri::command]
fn set_storage_root(path: String, state: State<'_, AppState>) -> Result<String, String> {
    let pb = PathBuf::from(&path);
    ensure_layout(&pb).map_err(|e| format!("Failed to initialize storage layout: {e}"))?;
    save_storage_root(&state.config_dir, &pb)
        .map_err(|e| format!("Failed to save storage root preference: {e}"))?;
    *write_lock(&state.receiver.storage_root, "storage_root")? = pb.clone();
    Ok(pb.display().to_string())
}

#[tauri::command]
fn rotate_token(state: State<'_, AppState>) -> Result<String, String> {
    let new_token =
        regenerate_token(&state.config_dir).map_err(|e| format!("Failed to rotate token: {e}"))?;
    *write_lock(&state.receiver.token, "token")? = new_token.clone();
    Ok(new_token)
}

fn spawn_os_opener(target: &str) -> Result<(), String> {
    #[cfg(target_os = "macos")]
    let cmd = "open";
    #[cfg(target_os = "windows")]
    let cmd = "explorer";
    #[cfg(all(unix, not(target_os = "macos")))]
    let cmd = "xdg-open";

    std::process::Command::new(cmd)
        .arg(target)
        .spawn()
        .map_err(|e| format!("Failed to launch {cmd}: {e}"))?;
    Ok(())
}

#[tauri::command]
fn reveal_in_finder(
    session_id: Option<String>,
    state: State<'_, AppState>,
) -> Result<(), String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let target = if let Some(raw_id) = session_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        if !is_safe_segment(raw_id) {
            return Err("Invalid session ID".to_string());
        }
        let found = ["Archive", "Processing", "Incoming"]
            .into_iter()
            .map(|stage| root.join(stage).join(raw_id))
            .find(|p| p.is_dir());
        found.unwrap_or(root)
    } else {
        root
    };
    if !Path::new(&target).exists() {
        return Err(format!("Folder does not exist: {}", target.display()));
    }
    spawn_os_opener(&target.to_string_lossy())
}

#[tauri::command]
fn list_transcription_models(state: State<'_, AppState>) -> Result<ModelCatalogSnapshot, String> {
    state.model_manager.list_models()
}

#[tauri::command]
fn select_transcription_model(
    model_id: String,
    state: State<'_, AppState>,
) -> Result<ModelSelectionState, String> {
    state.model_manager.select_model(&model_id)
}

#[tauri::command]
async fn download_transcription_model(
    app: AppHandle,
    model_id: String,
    state: State<'_, AppState>,
) -> Result<ModelCatalogSnapshot, String> {
    let sink: Arc<dyn ModelProgressSink> = Arc::new(TauriModelProgressSink { app });
    state.model_manager.download_model(&model_id, sink).await?;
    state.model_manager.list_models()
}

#[tauri::command]
fn cancel_transcription_model_download(
    model_id: String,
    state: State<'_, AppState>,
) -> Result<(), String> {
    state.model_manager.cancel_download(&model_id)
}

#[tauri::command]
fn delete_transcription_model(
    model_id: String,
    state: State<'_, AppState>,
) -> Result<ModelCatalogSnapshot, String> {
    state.model_manager.delete_model(&model_id)
}

#[tauri::command]
fn verify_transcription_model(
    model_id: String,
    state: State<'_, AppState>,
) -> Result<bool, String> {
    state.model_manager.verify_installed_model(&model_id)
}

#[tauri::command]
fn open_external_url(url: String) -> Result<(), String> {
    let trimmed = url.trim();
    let allowed = trimmed == ALLOWED_EXTERNAL_PREFIX
        || trimmed.starts_with(&format!("{ALLOWED_EXTERNAL_PREFIX}/"));
    if !allowed {
        return Err("External links are restricted to the official GitHub repository".to_string());
    }
    spawn_os_opener(trimmed)
}

#[tauri::command]
async fn install_desktop_update(
    app: AppHandle,
    download_url: String,
    asset_name: Option<String>,
    channel: Option<String>,
    expected_sha256: Option<String>,
    state: State<'_, AppState>,
) -> Result<UpdateInstallResult, String> {
    let _job = ActiveJobGuard::try_acquire(&state.active_jobs, "__desktop_updater__".to_string())?;
    preflight_install_target()?;

    let (staging_dir, installer_path) = download_verified_asset(
        &download_url,
        asset_name.as_deref(),
        expected_sha256.as_deref(),
        current_platform_exts(),
    )
    .await?;

    let resolved_channel = channel.unwrap_or_else(|| "stable".to_string());
    let result = match spawn_detached_updater(
        std::process::id(),
        &staging_dir,
        &installer_path,
        &resolved_channel,
        &state.config_dir,
    ) {
        Ok(res) => res,
        Err(err) => {
            let _ = std::fs::remove_dir_all(&staging_dir);
            return Err(err);
        }
    };

    // Give the IPC reply time to reach the UI before exiting so the detached helper can swap the app.
    let app_for_exit = app.clone();
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(std::time::Duration::from_millis(400)).await;
        app_for_exit.exit(0);
    });

    Ok(result)
}

fn setup_tray(app: &AppHandle) -> tauri::Result<()> {
    let show = MenuItem::with_id(app, "show", "Show Workstation", true, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show, &quit])?;

    let mut builder = TrayIconBuilder::new()
        .tooltip("Audio-Lifelog Workstation")
        .menu(&menu)
        .on_menu_event(|app, event| match event.id.as_ref() {
            "show" => {
                if let Some(window) = app.get_webview_window("main") {
                    let _ = window.show();
                    let _ = window.set_focus();
                }
            }
            "quit" => app.exit(0),
            _ => {}
        });

    if let Some(icon) = app.default_window_icon() {
        builder = builder.icon(icon.clone());
    }

    builder.build(app)?;
    Ok(())
}

pub fn run() {
    let config_dir = dirs::config_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("audio-lifelog-workstation");
    let root = load_storage_root(&config_dir);
    if let Err(err) = ensure_layout(&root) {
        eprintln!("Warning: failed to initialize storage root {}: {err}", root.display());
    }
    let token = match load_or_create_token(&config_dir) {
        Ok(t) => t,
        Err(err) => {
            eprintln!("Fatal: failed to load or create ingestion token: {err}");
            std::process::exit(1);
        }
    };
    let san_hosts: Vec<String> = detect_addresses().into_iter().map(|a| a.ip).collect();
    let tls_identity = match load_or_create_tls_identity(&config_dir, &san_hosts) {
        Ok(id) => id,
        Err(err) => {
            eprintln!("Fatal: failed to initialize workstation TLS identity: {err}");
            std::process::exit(1);
        }
    };
    let cert_sha256 = tls_identity.cert_sha256.clone();
    let tls_config = match rustls_server_config(&tls_identity) {
        Ok(cfg) => cfg,
        Err(err) => {
            eprintln!("Fatal: failed to build workstation rustls config: {err}");
            std::process::exit(1);
        }
    };
    let receiver = Arc::new(ReceiverState::new(root, token));
    let receiver_error: Arc<RwLock<Option<String>>> = Arc::new(RwLock::new(None));
    let active_jobs: Arc<Mutex<HashSet<String>>> = Arc::new(Mutex::new(HashSet::new()));
    let app_data_dir = dirs::data_local_dir()
        .unwrap_or_else(|| config_dir.clone())
        .join("audio-lifelog-workstation");
    let models_dir = default_models_dir(&app_data_dir);
    let model_manager = match ModelManager::new(models_dir, config_dir.clone()) {
        Ok(mgr) => {
            mgr.cleanup_stale_temp_dirs();
            Arc::new(mgr)
        }
        Err(err) => {
            eprintln!("Fatal: failed to initialize transcription model manager: {err}");
            std::process::exit(1);
        }
    };

    let server_state = receiver.clone();
    let server_error_slot = receiver_error.clone();
    tauri::async_runtime::spawn(async move {
        let app = build_router(server_state);
        match tokio::net::TcpListener::bind(format!("0.0.0.0:{DEFAULT_PORT}")).await {
            Ok(listener) => {
                if let Err(err) = serve_tls(listener, app, tls_config).await {
                    let msg = format!("Workstation TLS receiver stopped with error: {err}");
                    eprintln!("{msg}");
                    if let Ok(mut slot) = server_error_slot.write() {
                        *slot = Some(msg);
                    }
                }
            }
            Err(err) => {
                let msg = format!("Failed to bind receiver on 0.0.0.0:{DEFAULT_PORT}: {err}");
                eprintln!("{msg}");
                if let Ok(mut slot) = server_error_slot.write() {
                    *slot = Some(msg);
                }
            }
        }
    });

    if let Err(err) = tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .manage(AppState {
            receiver,
            receiver_error,
            active_jobs,
            model_manager,
            config_dir,
            port: DEFAULT_PORT,
            cert_sha256,
        })
        .setup(|app| {
            let handle = app.handle().clone();
            let receiver_state = app.state::<AppState>().receiver.clone();
            receiver_state.set_sync_progress_listener(Arc::new(move |snapshot| {
                let _ = handle.emit(PHONE_SYNC_PROGRESS_EVENT, &snapshot);
            }));
            setup_tray(app.handle())?;
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                let _ = window.hide();
                api.prevent_close();
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_status,
            get_transfers,
            get_sessions,
            list_phone_recordings,
            start_phone_sync,
            cancel_phone_sync,
            get_phone_sync_status,
            get_session_file_text,
            get_session_metadata,
            get_session_audio_bytes,
            save_session_file_as,
            import_audio_file,
            process_session_command,
            get_llm_config,
            save_llm_config_command,
            probe_llm_connection,
            get_hindsight_config,
            save_hindsight_config_command,
            probe_hindsight_connection,
            retain_session_memory_command,
            query_hindsight_command,
            extract_session_summary_command,
            set_storage_root,
            rotate_token,
            reveal_in_finder,
            open_external_url,
            install_desktop_update,
            list_transcription_models,
            select_transcription_model,
            download_transcription_model,
            cancel_transcription_model_download,
            delete_transcription_model,
            verify_transcription_model,
        ])
        .run(tauri::generate_context!())
    {
        eprintln!("Fatal: error while running tauri application: {err}");
        std::process::exit(1);
    }
}

#[cfg(test)]
mod hindsight_command_tests {
    use super::*;
    use std::fs;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn unique_temp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("audio-lifelog-hs-{label}-{nanos}"));
        let _ = fs::create_dir_all(&dir);
        dir
    }

    #[test]
    fn corrupt_config_fails_loud_on_save_and_probe_without_overwriting() {
        let dir = unique_temp_dir("corrupt");
        let cfg_path = dir.join("hindsight_config.json");
        let raw = r#"{"api_key":"secret-keep","bank_id":"bad/bank"}"#;
        fs::write(&cfg_path, raw).expect("write corrupt config");

        let save_res = save_hindsight_config_in_dir(
            &dir,
            true,
            "http://127.0.0.1:8888".to_string(),
            "lifelog".to_string(),
            None,
            Some(false),
            false,
            true,
            true,
            None,
        );
        assert!(save_res.is_err(), "save must fail loud on corrupt config");
        assert_eq!(
            fs::read_to_string(&cfg_path).expect("read config"),
            raw,
            "corrupt config must not be overwritten"
        );

        let probe_res = build_hindsight_probe_config(
            &dir,
            "http://127.0.0.1:8888".to_string(),
            "lifelog".to_string(),
            None,
        );
        assert!(probe_res.is_err(), "probe must fail loud on corrupt config");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn auto_retain_respects_manual_memory_job_guard_and_corrupt_config() {
        let config_dir = unique_temp_dir("guard-cfg");
        let archive_dir = unique_temp_dir("guard-arch");
        fs::write(archive_dir.join("summary.txt"), "Notes").expect("write summary");

        let cfg = HindsightConfig {
            enabled: true,
            base_url: "http://127.0.0.1:9".to_string(),
            bank_id: "lifelog".to_string(),
            auto_retain: true,
            ..Default::default()
        };
        save_hindsight_config(&config_dir, &cfg).expect("save config");

        let jobs: Arc<Mutex<HashSet<String>>> = Arc::new(Mutex::new(HashSet::new()));
        let manual_guard = ActiveJobGuard::try_acquire(&jobs, "memory:s1".to_string())
            .expect("acquire manual guard");

        let rt = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .expect("runtime");
        rt.block_on(maybe_auto_retain(&jobs, &config_dir, &archive_dir, "s1"));
        assert!(
            !archive_dir.join("hindsight_status.json").exists(),
            "auto-retain must skip when manual memory:s1 guard is active"
        );
        drop(manual_guard);

        // Corrupt config must return early without writing status.
        fs::write(config_dir.join("hindsight_config.json"), "{bad json").expect("write bad json");
        rt.block_on(maybe_auto_retain(&jobs, &config_dir, &archive_dir, "s1"));
        assert!(
            !archive_dir.join("hindsight_status.json").exists(),
            "auto-retain must not run on corrupt config"
        );

        let _ = fs::remove_dir_all(&config_dir);
        let _ = fs::remove_dir_all(&archive_dir);
    }

    #[test]
    fn transcribing_guard_blocks_delete_mid_transcription_and_rejects_catalog_id() {
        let dir = unique_temp_dir("model-guard");
        let models_dir = dir.join("models");
        let config_dir = dir.join("config");
        let manager = Arc::new(
            ModelManager::new(models_dir.clone(), config_dir.clone()).expect("model manager"),
        );

        // Select a curated catalog model and verify delete is blocked while a transcription guard is held.
        manager
            .select_model("whisper-base")
            .expect("select whisper-base");
        let guards = acquire_transcribing_guard_for_command(&manager, Some("base"));
        assert!(
            manager.is_transcribing("base"),
            "legacy profile id must be guarded"
        );
        assert!(
            manager.is_transcribing("whisper-base"),
            "selected catalog model must be guarded while transcribing"
        );
        let err = manager
            .delete_model("whisper-base")
            .expect_err("delete must fail while transcribing guard is held");
        assert!(err.contains("actively transcribing"), "unexpected err: {err}");

        drop(guards);
        assert!(!manager.is_transcribing("whisper-base"));
        manager
            .delete_model("whisper-base")
            .expect("delete succeeds once transcribing guard drops");

        // Incompatible GGML catalog IDs must be rejected before invoking verify_audio.py.
        let rejected = workstation_core::models::validate_legacy_whisper_model(
            Some("whisper-large-v3-q5_0"),
            manager.catalog(),
        );
        assert!(rejected.is_err());

        let _ = fs::remove_dir_all(&dir);
    }
}
