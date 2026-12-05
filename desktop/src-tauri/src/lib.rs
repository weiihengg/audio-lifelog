use lifelog_receiver::{
    build_router, detect_endpoints, load_or_create_token, render_pairing_qr_svg, PairingPayload,
    ReceiverConfig, ReceiverState, TransferRecord, APP_VERSION,
};
use serde::Serialize;
use std::path::PathBuf;
use tauri::{
    menu::{Menu, MenuItem},
    tray::TrayIconBuilder,
    AppHandle, Manager, State, WindowEvent,
};
use tauri_plugin_updater::UpdaterExt;

pub const DEFAULT_PORT: u16 = 8765;

fn default_storage_root() -> PathBuf {
    std::env::var_os("HOME")
        .or_else(|| std::env::var_os("USERPROFILE"))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("."))
        .join("Lifelog")
}

#[derive(Serialize)]
struct WorkstationSnapshot {
    version: &'static str,
    paused: bool,
    port: u16,
    storage_root: String,
    tailscale_url: Option<String>,
    lan_url: Option<String>,
    all_urls: Vec<String>,
    require_token: bool,
    transfers: Vec<TransferRecord>,
}

#[derive(Serialize)]
struct PairingQrResponse {
    payload_json: String,
    svg: String,
}

#[tauri::command]
fn get_workstation_snapshot(state: State<'_, ReceiverState>) -> WorkstationSnapshot {
    let config = state.config();
    let endpoints = detect_endpoints(DEFAULT_PORT);
    WorkstationSnapshot {
        version: APP_VERSION,
        paused: state.is_paused(),
        port: DEFAULT_PORT,
        storage_root: config.storage_root.to_string_lossy().to_string(),
        tailscale_url: endpoints.tailscale_url,
        lan_url: endpoints.lan_url,
        all_urls: endpoints.all_urls,
        require_token: config.require_token,
        transfers: state.transfers(),
    }
}

#[tauri::command]
fn get_pairing_qr(state: State<'_, ReceiverState>, url: Option<String>) -> Result<PairingQrResponse, String> {
    let config = state.config();
    let endpoints = detect_endpoints(DEFAULT_PORT);
    let chosen_url = url
        .filter(|u| !u.trim().is_empty())
        .or(endpoints.tailscale_url)
        .or(endpoints.lan_url)
        .unwrap_or_else(|| format!("http://127.0.0.1:{DEFAULT_PORT}"));
    let token = if config.require_token {
        config.ingestion_token
    } else {
        String::new()
    };
    let payload = PairingPayload {
        url: chosen_url,
        token,
    };
    let payload_json = serde_json::to_string(&payload).map_err(|e| e.to_string())?;
    let svg = render_pairing_qr_svg(&payload)?;
    Ok(PairingQrResponse { payload_json, svg })
}

#[tauri::command]
fn set_require_token(state: State<'_, ReceiverState>, require_token: bool) {
    state.set_require_token(require_token);
}

#[tauri::command]
fn set_storage_root(state: State<'_, ReceiverState>, path: String) -> Result<String, String> {
    let layout = state
        .set_storage_root(PathBuf::from(path))
        .map_err(|e| e.to_string())?;
    Ok(layout.root.to_string_lossy().to_string())
}

#[tauri::command]
fn reveal_session_dir(path: String) -> Result<(), String> {
    #[cfg(target_os = "macos")]
    let mut cmd = {
        let mut c = std::process::Command::new("open");
        c.arg(&path);
        c
    };
    #[cfg(target_os = "windows")]
    let mut cmd = {
        let mut c = std::process::Command::new("explorer");
        c.arg(&path);
        c
    };
    #[cfg(not(any(target_os = "macos", target_os = "windows")))]
    let mut cmd = {
        let mut c = std::process::Command::new("xdg-open");
        c.arg(&path);
        c
    };
    cmd.spawn().map(|_| ()).map_err(|e| e.to_string())
}

#[tauri::command]
async fn check_for_updates(app: AppHandle) -> Result<String, String> {
    let updater = app.updater().map_err(|e| e.to_string())?;
    match updater.check().await.map_err(|e| e.to_string())? {
        Some(update) => {
            let version = update.version.clone();
            update
                .download_and_install(|_, _| {}, || {})
                .await
                .map_err(|e| e.to_string())?;
            Ok(format!("Updated to v{version}. Restart to apply."))
        }
        None => Ok("Up to date.".to_string()),
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let root = default_storage_root();
    let token = load_or_create_token(&root).expect("failed to load or create ingestion token");
    let config = ReceiverConfig::new(root, token, true);
    let state = ReceiverState::new(config).expect("failed to initialize 3-stage Lifelog storage");

    let server_state = state.clone();
    tauri::Builder::default()
        .plugin(tauri_plugin_updater::Builder::new().build())
        .manage(state)
        .invoke_handler(tauri::generate_handler![
            get_workstation_snapshot,
            get_pairing_qr,
            set_require_token,
            set_storage_root,
            reveal_session_dir,
            check_for_updates
        ])
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                api.prevent_close();
                let _ = window.hide();
            }
        })
        .setup(move |app| {
            let open_item = MenuItem::with_id(app, "open", "Open Workstation", true, None::<&str>)?;
            let pause_item = MenuItem::with_id(app, "toggle_pause", "Pause Receiver", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open_item, &pause_item, &quit_item])?;

            let tray_pause_item = pause_item.clone();
            TrayIconBuilder::new()
                .menu(&menu)
                .on_menu_event(move |app, event| match event.id.as_ref() {
                    "open" => {
                        if let Some(win) = app.get_webview_window("main") {
                            let _ = win.show();
                            let _ = win.set_focus();
                        }
                    }
                    "toggle_pause" => {
                        let st = app.state::<ReceiverState>();
                        let now_paused = st.toggle_paused();
                        let label = if now_paused {
                            "Resume Receiver"
                        } else {
                            "Pause Receiver"
                        };
                        let _ = tray_pause_item.set_text(label);
                    }
                    "quit" => {
                        app.exit(0);
                    }
                    _ => {}
                })
                .build(app)?;

            let handle = app.handle().clone();
            tauri::async_runtime::spawn(async move {
                if let Ok(updater) = handle.updater() {
                    let _ = updater.check().await;
                }
            });

            tauri::async_runtime::spawn(async move {
                let addr = format!("0.0.0.0:{DEFAULT_PORT}");
                if let Ok(listener) = tokio::net::TcpListener::bind(&addr).await {
                    let _ = axum::serve(listener, build_router(server_state)).await;
                }
            });
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running Audio-Lifelog Workstation");
}
