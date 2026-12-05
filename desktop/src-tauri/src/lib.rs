use lifelog_receiver::{
    build_router, generate_ingestion_token, ReceiverConfig, ReceiverState,
};
use std::path::PathBuf;
use tauri::Manager;

pub const DEFAULT_PORT: u16 = 8765;

fn default_storage_root() -> PathBuf {
    std::env::var_os("HOME")
        .or_else(|| std::env::var_os("USERPROFILE"))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("."))
        .join("Lifelog")
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let token = generate_ingestion_token();
    let config = ReceiverConfig::new(default_storage_root(), token, true);
    let state = ReceiverState::new(config).expect("failed to initialize 3-stage Lifelog storage");

    let server_state = state.clone();
    tauri::Builder::default()
        .manage(state)
        .setup(move |_app| {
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
