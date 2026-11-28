use futures::StreamExt;
use serde::Serialize;
use std::fs::{self, File};
use std::io::Write;
use std::path::PathBuf;
use std::time::{Duration, Instant};
use tauri::Emitter;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppUpdateProgress {
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
    pub percent: u8,
    pub stage: String,
}

fn sanitize_filename(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains("..") {
        return Err("Invalid installer filename".to_string());
    }
    let lower = trimmed.to_ascii_lowercase();
    if !(lower.ends_with(".exe") || lower.ends_with(".msi")) {
        return Err("Only .exe and .msi installers are supported for in-app update".to_string());
    }
    Ok(trimmed.to_string())
}

#[tauri::command]
pub async fn download_and_install_update(
    app: tauri::AppHandle,
    download_url: String,
    file_name: String,
    github_token: Option<String>,
) -> Result<String, String> {
    let url = download_url.trim();
    if !url.starts_with("https://") {
        return Err("Update download URL must use https://".to_string());
    }
    let safe_name = sanitize_filename(&file_name)?;

    let updates_dir: PathBuf = std::env::temp_dir().join("ArkMind-Updates");
    fs::create_dir_all(&updates_dir)
        .map_err(|e| format!("Failed to create temp update folder: {e}"))?;
    let dest_path = updates_dir.join(&safe_name);
    let part_path = updates_dir.join(format!("{safe_name}.part"));

    let _ = app.emit(
        "app-update-progress",
        AppUpdateProgress {
            downloaded_bytes: 0,
            total_bytes: 0,
            percent: 0,
            stage: "connecting".to_string(),
        },
    );

    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(300))
        .user_agent("ArkMind-Desktop/1.0")
        .build()
        .map_err(|e| format!("Failed to build download client: {e}"))?;

    let mut req = client.get(url);
    if let Some(tok) = github_token.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        req = req.header("Authorization", format!("Bearer {tok}"));
    }

    let resp = req
        .send()
        .await
        .map_err(|e| format!("下载更新包失败（网络错误）：{e}"))?;
    if !resp.status().is_success() {
        return Err(format!("下载更新包失败（HTTP {}）", resp.status()));
    }

    let total_bytes = resp.content_length().unwrap_or(0);
    let mut file = File::create(&part_path)
        .map_err(|e| format!("创建临时安装文件失败：{e}"))?;

    let mut stream = resp.bytes_stream();
    let mut downloaded: u64 = 0;
    let mut last_emit = Instant::now();

    while let Some(chunk_res) = stream.next().await {
        let chunk = chunk_res.map_err(|e| format!("下载中断：{e}"))?;
        file.write_all(&chunk)
            .map_err(|e| format!("写入更新包失败：{e}"))?;
        downloaded += chunk.len() as u64;

        if last_emit.elapsed() >= Duration::from_millis(120) {
            let percent = if total_bytes > 0 {
                ((downloaded.saturating_mul(100)) / total_bytes).min(99) as u8
            } else {
                0
            };
            let _ = app.emit(
                "app-update-progress",
                AppUpdateProgress {
                    downloaded_bytes: downloaded,
                    total_bytes,
                    percent,
                    stage: "downloading".to_string(),
                },
            );
            last_emit = Instant::now();
        }
    }

    file.flush()
        .map_err(|e| format!("刷新安装文件缓冲区失败：{e}"))?;
    drop(file);

    if dest_path.exists() {
        let _ = fs::remove_file(&dest_path);
    }
    fs::rename(&part_path, &dest_path)
        .map_err(|e| format!("准备安装包失败：{e}"))?;

    let _ = app.emit(
        "app-update-progress",
        AppUpdateProgress {
            downloaded_bytes: downloaded,
            total_bytes: if total_bytes > 0 { total_bytes } else { downloaded },
            percent: 100,
            stage: "launching".to_string(),
        },
    );

    #[cfg(target_os = "windows")]
    {
        let lower = safe_name.to_ascii_lowercase();
        let spawn_res = if lower.ends_with(".msi") {
            std::process::Command::new("msiexec")
                .arg("/i")
                .arg(&dest_path)
                .spawn()
        } else {
            std::process::Command::new(&dest_path).spawn()
        };
        if let Err(err) = spawn_res {
            return Err(format!("启动安装程序失败：{err}"));
        }
        let app_exit = app.clone();
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(Duration::from_millis(500)).await;
            app_exit.exit(0);
        });
    }

    Ok(dest_path.to_string_lossy().into_owned())
}
