use std::path::Path;

use crate::cloud_sync::engine;
use crate::cloud_sync::types::{
    CloudSyncConfig, CloudSyncRunReport, CloudSyncStatus, CloudSyncTestResult,
};

#[tauri::command]
pub fn cloud_sync_get_config(project_path: String) -> Result<CloudSyncConfig, String> {
    Ok(engine::load_config(Path::new(&project_path)))
}

#[tauri::command]
pub fn cloud_sync_save_config(
    project_path: String,
    config: CloudSyncConfig,
) -> Result<CloudSyncConfig, String> {
    engine::save_config(Path::new(&project_path), &config)
}

#[tauri::command]
pub fn cloud_sync_status(project_path: String) -> Result<CloudSyncStatus, String> {
    Ok(engine::get_status(Path::new(&project_path)))
}

#[tauri::command]
pub async fn cloud_sync_test_connection(config: CloudSyncConfig) -> Result<CloudSyncTestResult, String> {
    Ok(engine::test_connection(&config).await)
}

#[tauri::command]
pub async fn cloud_sync_run_now(project_path: String) -> Result<CloudSyncRunReport, String> {
    engine::run_sync_once(Path::new(&project_path)).await
}

#[tauri::command]
pub fn cloud_sync_export_pairing_uri(project_path: String) -> Result<String, String> {
    let cfg = engine::load_config(Path::new(&project_path));
    engine::build_pairing_uri(&cfg)
}

#[tauri::command]
pub fn cloud_sync_get_lan_ips() -> Vec<String> {
    let mut ips = Vec::new();
    for target in ["8.8.8.8:80", "223.5.5.5:80", "1.1.1.1:80"] {
        if let Ok(sock) = std::net::UdpSocket::bind("0.0.0.0:0") {
            if sock.connect(target).is_ok() {
                if let Ok(addr) = sock.local_addr() {
                    let ip = addr.ip().to_string();
                    if !ip.starts_with("127.") && !ip.starts_with("0.") && !ips.contains(&ip) {
                        ips.push(ip);
                    }
                }
            }
        }
    }
    ips
}

#[tauri::command]
pub async fn cloud_sync_todos_now(project_path: String) -> Result<usize, String> {
    let merged = engine::sync_todos_only(Path::new(&project_path)).await?;
    Ok(merged.iter().filter(|it| !it.deleted).count())
}
