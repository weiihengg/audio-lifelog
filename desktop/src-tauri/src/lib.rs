use serde::Serialize;
use std::path::PathBuf;
use std::sync::Arc;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Manager, State, WindowEvent};
use workstation_core::network::{detect_addresses, NetworkAddress};
use workstation_core::receiver::{build_router, ReceiverState, DEFAULT_PORT};
use workstation_core::storage::{
    default_storage_root, ensure_layout, generate_token, load_or_create_token, regenerate_token,
    TransferRecord,
};

pub struct AppState {
    pub receiver: Arc<ReceiverState>,
    pub config_dir: PathBuf,
    pub port: u16,
}

#[derive(Serialize)]
pub struct WorkstationStatus {
    pub port: u16,
    pub storage_root: String,
    pub token: String,
    pub addresses: Vec<NetworkAddress>,
    pub version: String,
}

#[tauri::command]
fn get_status(state: State<'_, AppState>) -> WorkstationStatus {
    WorkstationStatus {
        port: state.port,
        storage_root: state.receiver.storage_root.read().unwrap().display().to_string(),
        token: state.receiver.token.read().unwrap().clone(),
        addresses: detect_addresses(),
        version: env!("CARGO_PKG_VERSION").to_string(),
    }
}

#[tauri::command]
fn get_transfers(state: State<'_, AppState>) -> Vec<TransferRecord> {
    state.receiver.transfers.read().unwrap().clone()
}

#[tauri::command]
fn set_storage_root(path: String, state: State<'_, AppState>) -> Result<String, String> {
    let pb = PathBuf::from(&path);
    ensure_layout(&pb).map_err(|e| format!("Failed to initialize storage layout: {e}"))?;
    *state.receiver.storage_root.write().unwrap() = pb.clone();
    Ok(pb.display().to_string())
}

#[tauri::command]
fn rotate_token(state: State<'_, AppState>) -> Result<String, String> {
    let new_token =
        regenerate_token(&state.config_dir).map_err(|e| format!("Failed to rotate token: {e}"))?;
    *state.receiver.token.write().unwrap() = new_token.clone();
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

    TrayIconBuilder::new()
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
        })
        .build(app)?;
    Ok(())
}

pub fn run() {
    let root = default_storage_root();
    let _ = ensure_layout(&root);
    let config_dir = dirs::config_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("audio-lifelog-workstation");
    let token = load_or_create_token(&config_dir).unwrap_or_else(|_| generate_token());
    let receiver = Arc::new(ReceiverState::new(root, token));

    let server_state = receiver.clone();
    tauri::async_runtime::spawn(async move {
        let app = build_router(server_state);
        if let Ok(listener) =
            tokio::net::TcpListener::bind(format!("0.0.0.0:{DEFAULT_PORT}")).await
        {
            let _ = axum::serve(listener, app).await;
        }
    });

    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .manage(AppState {
            receiver,
            config_dir,
            port: DEFAULT_PORT,
        })
        .setup(|app| {
            let _ = setup_tray(app.handle());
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
            set_storage_root,
            rotate_token,
            reveal_in_finder,
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
