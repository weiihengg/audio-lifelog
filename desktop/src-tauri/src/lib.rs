use serde::Serialize;
use std::path::PathBuf;
use std::sync::{Arc, RwLock, RwLockReadGuard, RwLockWriteGuard};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Manager, State, WindowEvent};
use workstation_core::network::{detect_addresses, NetworkAddress};
use workstation_core::processor::{
    process_session, resolve_python_bin, resolve_verify_audio_script, ProcessResult,
    VerifyAudioCliRunner,
};
use workstation_core::receiver::{build_router, ReceiverState, DEFAULT_PORT};
use workstation_core::storage::{
    default_storage_root, ensure_layout, generate_token, list_sessions, load_or_create_token,
    regenerate_token, resolve_session_file, SessionSummary, TransferRecord,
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
    let result: ProcessResult = tokio::task::spawn_blocking(move || {
        process_session(&root, &session_id, &runner)
    })
    .await
    .map_err(|e| format!("Processing task failed: {e}"))?
    .map_err(|e| format!("Processing error: {e:?}"))?;
    Ok(result.stage)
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
