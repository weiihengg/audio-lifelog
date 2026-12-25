use serde::Serialize;
use std::path::PathBuf;
use std::sync::{Arc, RwLock, RwLockReadGuard, RwLockWriteGuard};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Manager, State, WindowEvent};
use workstation_core::llm::{
    extract_summary_to_txt, load_llm_config, probe_llm_endpoint, save_llm_config,
    validate_and_normalize_base_url, LlmConfig, LlmProbeResult,
};
use workstation_core::network::{detect_addresses, NetworkAddress};
use workstation_core::processor::{
    process_session, resolve_python_bin, resolve_verify_audio_script, ProcessResult,
    VerifyAudioCliRunner,
};
use workstation_core::receiver::{build_router, ReceiverState, DEFAULT_PORT};
use workstation_core::storage::{
    default_storage_root, ensure_layout, generate_token, list_sessions, load_or_create_token,
    regenerate_token, resolve_session_file, sanitize_segment, SessionSummary, TransferRecord,
};
use workstation_core::tls::{load_or_create_tls_identity, rustls_server_config, serve_tls};

pub struct AppState {
    pub receiver: Arc<ReceiverState>,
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

fn read_lock<'a, T>(lock: &'a RwLock<T>, name: &str) -> Result<RwLockReadGuard<'a, T>, String> {
    lock.read()
        .map_err(|_| format!("Internal state lock poisoned while reading {name}"))
}

fn write_lock<'a, T>(lock: &'a RwLock<T>, name: &str) -> Result<RwLockWriteGuard<'a, T>, String> {
    lock.write()
        .map_err(|_| format!("Internal state lock poisoned while writing {name}"))
}

#[tauri::command]
fn get_status(state: State<'_, AppState>) -> Result<WorkstationStatus, String> {
    Ok(WorkstationStatus {
        port: state.port,
        storage_root: read_lock(&state.receiver.storage_root, "storage_root")?
            .display()
            .to_string(),
        token: read_lock(&state.receiver.token, "token")?.clone(),
        cert_sha256: state.cert_sha256.clone(),
        addresses: detect_addresses(),
        version: env!("CARGO_PKG_VERSION").to_string(),
    })
}

#[tauri::command]
fn get_transfers(state: State<'_, AppState>) -> Result<Vec<TransferRecord>, String> {
    Ok(read_lock(&state.receiver.transfers, "transfers")?.clone())
}

#[tauri::command]
fn get_sessions(state: State<'_, AppState>) -> Result<Vec<SessionSummary>, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    list_sessions(&root).map_err(|e| format!("Failed to list sessions: {e}"))
}

#[tauri::command]
fn get_session_file_bytes(
    session_id: String,
    filename: String,
    state: State<'_, AppState>,
) -> Result<Vec<u8>, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let (_, path) = resolve_session_file(&root, &session_id, &filename)
        .ok_or_else(|| "Session file not found".to_string())?;
    std::fs::read(path).map_err(|e| format!("Failed to read file: {e}"))
}

#[tauri::command]
async fn process_session_command(
    app: AppHandle,
    session_id: String,
    python_bin: Option<String>,
    state: State<'_, AppState>,
) -> Result<String, String> {
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let resource_dir = app
        .path()
        .resource_dir()
        .map_err(|e| format!("Failed to locate application resource directory: {e}"))?;
    let script_path = resolve_verify_audio_script(&resource_dir)?;
    let resolved_python = resolve_python_bin(python_bin.as_deref())?;
    let runner = VerifyAudioCliRunner {
        python_bin: resolved_python,
        script_path,
    };
    let root_for_extract = root.clone();
    let session_id_for_extract = session_id.clone();
    let result: ProcessResult = tokio::task::spawn_blocking(move || {
        process_session(&root, &session_id, &runner)
    })
    .await
    .map_err(|e| format!("Processing task failed: {e}"))?
    .map_err(|e| format!("Processing error: {e:?}"))?;

    let llm_cfg = load_llm_config(&state.config_dir)
        .map_err(|e| format!("Transcribed to Archive, but failed to load LLM config: {e}"))?;
    if llm_cfg.auto_extract && !llm_cfg.model.trim().is_empty() {
        let archive_dir = root_for_extract
            .join("Archive")
            .join(sanitize_segment(&session_id_for_extract));
        extract_summary_to_txt(&archive_dir, &session_id_for_extract, &llm_cfg)
            .await
            .map_err(|e| {
                format!(
                    "Transcribed to Archive, but summary.txt extraction failed (retry from session row): {e}"
                )
            })?;
    }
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
    let resolved_key = if clear_api_key.unwrap_or(false) {
        None
    } else if let Some(raw) = api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(raw.to_string())
    } else {
        existing.api_key
    };
    let normalized = validate_and_normalize_base_url(&base_url).map_err(|e| e.to_string())?;
    let cfg = LlmConfig {
        base_url: normalized,
        model: model.trim().to_string(),
        api_key: resolved_key,
        auto_extract,
        timeout_secs: timeout_secs.unwrap_or(existing.timeout_secs),
    };
    save_llm_config(&state.config_dir, &cfg).map_err(|e| e.to_string())?;
    Ok(LlmConfigView::from(cfg))
}

#[tauri::command]
async fn probe_llm_connection(
    base_url: String,
    model: String,
    api_key: Option<String>,
    state: State<'_, AppState>,
) -> Result<LlmProbeResult, String> {
    let existing = load_llm_config(&state.config_dir).unwrap_or_default();
    let resolved_key = api_key
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .or(existing.api_key);
    let cfg = LlmConfig {
        base_url,
        model,
        api_key: resolved_key,
        auto_extract: existing.auto_extract,
        timeout_secs: existing.timeout_secs,
    };
    probe_llm_endpoint(&cfg).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn extract_session_summary_command(
    session_id: String,
    state: State<'_, AppState>,
) -> Result<String, String> {
    if session_id.contains("..") || session_id.starts_with('.') {
        return Err("Invalid session ID".to_string());
    }
    let safe_id = sanitize_segment(&session_id);
    if safe_id != session_id {
        return Err("Invalid session ID".to_string());
    }
    let root = read_lock(&state.receiver.storage_root, "storage_root")?.clone();
    let archive_dir = root.join("Archive").join(&safe_id);
    if !archive_dir.is_dir() {
        return Err(format!("Archived session '{safe_id}' not found"));
    }
    let cfg = load_llm_config(&state.config_dir).map_err(|e| e.to_string())?;
    let out_path = extract_summary_to_txt(&archive_dir, &safe_id, &cfg)
        .await
        .map_err(|e| e.to_string())?;
    Ok(out_path.display().to_string())
}

#[tauri::command]
fn set_storage_root(path: String, state: State<'_, AppState>) -> Result<String, String> {
    let pb = PathBuf::from(&path);
    ensure_layout(&pb).map_err(|e| format!("Failed to initialize storage layout: {e}"))?;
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

#[tauri::command]
fn reveal_in_finder(path: String) -> Result<(), String> {
    #[cfg(target_os = "macos")]
    let cmd = ("open", vec![path]);
    #[cfg(target_os = "windows")]
    let cmd = ("explorer", vec![path]);
    #[cfg(all(unix, not(target_os = "macos")))]
    let cmd = ("xdg-open", vec![path]);

    std::process::Command::new(cmd.0)
        .args(&cmd.1)
        .spawn()
        .map_err(|e| format!("Failed to open path: {e}"))?;
    Ok(())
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
    let root = default_storage_root();
    if let Err(err) = ensure_layout(&root) {
        eprintln!("Warning: failed to initialize storage root {}: {err}", root.display());
    }
    let config_dir = dirs::config_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("audio-lifelog-workstation");
    let token = load_or_create_token(&config_dir).unwrap_or_else(|_| generate_token());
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

    let server_state = receiver.clone();
    tauri::async_runtime::spawn(async move {
        let app = build_router(server_state);
        match tokio::net::TcpListener::bind(format!("0.0.0.0:{DEFAULT_PORT}")).await {
            Ok(listener) => {
                if let Err(err) = serve_tls(listener, app, tls_config).await {
                    eprintln!("Workstation TLS receiver stopped with error: {err}");
                }
            }
            Err(err) => {
                eprintln!("Fatal: failed to bind workstation receiver on 0.0.0.0:{DEFAULT_PORT}: {err}");
            }
        }
    });

    if let Err(err) = tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .manage(AppState {
            receiver,
            config_dir,
            port: DEFAULT_PORT,
            cert_sha256,
        })
        .setup(|app| {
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
            get_session_file_bytes,
            process_session_command,
            get_llm_config,
            save_llm_config_command,
            probe_llm_connection,
            extract_session_summary_command,
            set_storage_root,
            rotate_token,
            reveal_in_finder,
        ])
        .run(tauri::generate_context!())
    {
        eprintln!("Fatal: error while running tauri application: {err}");
        std::process::exit(1);
    }
}
