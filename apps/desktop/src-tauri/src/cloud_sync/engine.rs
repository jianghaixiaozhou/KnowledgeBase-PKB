use chrono::Utc;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Component, Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};
use tauri::Emitter;
use walkdir::WalkDir;

use super::types::{
    CloudSyncConfig, CloudSyncRunReport, CloudSyncState, CloudSyncStatus, CloudSyncTestResult,
    SyncedFileRecord,
};
use super::webdav;

const CONFIG_REL_PATH: &str = ".llm-wiki/cloud-sync.json";
const STATE_REL_PATH: &str = ".llm-wiki/cloud-sync-state.json";

static ACTIVE_SYNC_PROJECTS: OnceLock<Mutex<HashSet<String>>> = OnceLock::new();
static LAST_POLL_BY_PROJECT: OnceLock<Mutex<HashMap<String, Instant>>> = OnceLock::new();
static DAILY_FILE_LOCK: Mutex<()> = Mutex::new(());

fn active_sync_projects() -> &'static Mutex<HashSet<String>> {
    ACTIVE_SYNC_PROJECTS.get_or_init(|| Mutex::new(HashSet::new()))
}

fn last_poll_map() -> &'static Mutex<HashMap<String, Instant>> {
    LAST_POLL_BY_PROJECT.get_or_init(|| Mutex::new(HashMap::new()))
}

fn project_key(project_path: &Path) -> String {
    project_path
        .to_string_lossy()
        .replace('\\', "/")
        .trim_end_matches('/')
        .to_string()
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    format!("{:x}", Sha256::digest(bytes))
}

/// Normalize CRLF/LF line endings and trailing whitespace before hashing text files
/// so Windows/WebDAV line-ending differences never cause false re-writes or re-ingests.
pub fn normalized_text_sha256(text: &str) -> String {
    let normalized = text.replace("\r\n", "\n").replace('\r', "\n");
    let trimmed = normalized.trim_end();
    sha256_hex(trimmed.as_bytes())
}

// Successive exports may arrive over different channels. Use the timestamp
// to order revisions while comparing the rest of the report for equality.
fn mobile_daily_revision(
    text: &str,
) -> Option<(String, chrono::DateTime<chrono::FixedOffset>, String)> {
    let normalized = text.replace("\r\n", "\n").replace('\r', "\n");
    let (header, body) = normalized.strip_prefix("---\n")?.split_once("\n---\n")?;
    let field = |key| {
        header
            .lines()
            .find_map(|line| line.strip_prefix(key))
            .map(|value| value.trim().trim_matches(['"', '\'']))
    };
    if field("type:")? != "mobile-daily" {
        return None;
    }
    let id = field("arkmind_id:")?.to_owned();
    let updated = chrono::DateTime::parse_from_rfc3339(field("updated_at:")?).ok()?;
    let stable_header = header
        .lines()
        .filter(|line| !line.starts_with("updated_at:"))
        .collect::<Vec<_>>()
        .join("\n");
    let hash = normalized_text_sha256(&format!("---\n{stable_header}\n---\n{body}"));
    Some((id, updated, hash))
}

pub fn load_config(project_path: &Path) -> CloudSyncConfig {
    let path = project_path.join(CONFIG_REL_PATH);
    fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<CloudSyncConfig>(&raw).ok())
        .map(|c| c.normalized())
        .unwrap_or_default()
}

pub fn save_config(project_path: &Path, cfg: &CloudSyncConfig) -> Result<CloudSyncConfig, String> {
    let normalized = cfg.normalized();
    let path = project_path.join(CONFIG_REL_PATH);
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create config dir: {e}"))?;
    }
    let json = serde_json::to_string_pretty(&normalized)
        .map_err(|e| format!("Failed to serialize cloud sync config: {e}"))?;
    write_atomic(&path, json.as_bytes())?;
    Ok(normalized)
}

pub fn load_state(project_path: &Path) -> CloudSyncState {
    let path = project_path.join(STATE_REL_PATH);
    fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<CloudSyncState>(&raw).ok())
        .unwrap_or_default()
}

pub fn save_state(project_path: &Path, state: &CloudSyncState) -> Result<(), String> {
    let path = project_path.join(STATE_REL_PATH);
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create state dir: {e}"))?;
    }
    let json = serde_json::to_string_pretty(state)
        .map_err(|e| format!("Failed to serialize cloud sync state: {e}"))?;
    write_atomic(&path, json.as_bytes())
}

fn save_webdav_state(project_path: &Path, mut state: CloudSyncState) -> Result<(), String> {
    let _guard = DAILY_FILE_LOCK
        .lock()
        .map_err(|_| "Daily sync lock poisoned".to_string())?;
    state.lan_daily_hashes = load_state(project_path).lan_daily_hashes;
    save_state(project_path, &state)
}

pub fn write_atomic(target: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create parent dir: {e}"))?;
    }
    let file_name = target
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("file");
    let tmp = target.with_file_name(format!(".{file_name}.arkmind.tmp"));
    fs::write(&tmp, bytes).map_err(|e| format!("Failed to write temp file: {e}"))?;
    if let Err(err) = fs::rename(&tmp, target) {
        // Windows rename fails if destination already exists in some cases; fallback to overwrite
        let _ = fs::remove_file(target);
        fs::rename(&tmp, target).map_err(|e2| {
            let _ = fs::remove_file(&tmp);
            format!("Failed to finalize atomic write ({err} / {e2})")
        })?;
    }
    Ok(())
}

fn safe_join_rel(base: &Path, rel: &str) -> Result<PathBuf, String> {
    let mut out = base.to_path_buf();
    for comp in Path::new(rel).components() {
        match comp {
            Component::Normal(part) => out.push(part),
            Component::CurDir => {}
            _ => return Err(format!("Unsafe relative path rejected: {rel}")),
        }
    }
    Ok(out)
}

fn conflict_path_for(target: &Path) -> PathBuf {
    let stem = target
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("daily");
    target.with_file_name(format!("{stem}.mobile-conflict.md"))
}

fn is_outbound_feed_file(remote_dir: &str, feed_dir: &str, rel_path: &str) -> bool {
    let remote_dir = remote_dir.trim_matches('/');
    let feed_dir = feed_dir.trim_matches('/');
    if remote_dir == feed_dir {
        return rel_path == "attention-digest.md";
    }
    let feed_prefix = if remote_dir.is_empty() {
        feed_dir
    } else if let Some(relative_feed) = feed_dir
        .strip_prefix(remote_dir)
        .and_then(|tail| tail.strip_prefix('/'))
    {
        relative_feed
    } else {
        return false;
    };
    !feed_prefix.is_empty()
        && rel_path
            .strip_prefix(feed_prefix)
            .is_some_and(|tail| tail.starts_with('/'))
}

pub fn get_status(project_path: &Path) -> CloudSyncStatus {
    let cfg = load_config(project_path);
    let state = load_state(project_path);
    let key = project_key(project_path);
    let running = active_sync_projects()
        .lock()
        .map(|set| set.contains(&key))
        .unwrap_or(false);
    CloudSyncStatus {
        enabled: cfg.enabled,
        provider: cfg.provider.clone(),
        remote_daily_url: webdav::join_webdav_url(&cfg.webdav_url, &cfg.remote_daily_dir, true),
        local_target_dir: project_path
            .join(&cfg.local_daily_subdir)
            .to_string_lossy()
            .replace('\\', "/"),
        synced_file_count: state.files.len(),
        last_sync_at: state.last_sync_at,
        last_error: state.last_error,
        running,
    }
}

pub fn build_pairing_uri(cfg: &CloudSyncConfig) -> Result<String, String> {
    let norm = cfg.normalized();
    if !norm.has_credentials() {
        return Err("Please configure WebDAV URL, username, and app password first.".to_string());
    }
    Ok(format!(
        "arkmind://sync?v=1&provider={}&url={}&user={}&pass={}&dailyDir={}&feedDir={}",
        webdav::encode_path_segment(&norm.provider),
        webdav::encode_path_segment(&norm.webdav_url),
        webdav::encode_path_segment(&norm.username),
        webdav::encode_path_segment(&norm.password),
        webdav::encode_path_segment(&norm.remote_daily_dir),
        webdav::encode_path_segment(&norm.remote_feed_dir),
    ))
}

pub async fn test_connection(cfg: &CloudSyncConfig) -> CloudSyncTestResult {
    let norm = cfg.normalized();
    if !norm.has_credentials() {
        return CloudSyncTestResult {
            ok: false,
            message: "请先填写坚果云/WebDAV 地址、账号和应用密码".to_string(),
            daily_files_found: 0,
        };
    }
    let client = match webdav::build_client() {
        Ok(c) => c,
        Err(e) => {
            return CloudSyncTestResult {
                ok: false,
                message: e,
                daily_files_found: 0,
            }
        }
    };
    if let Err(err) = webdav::check_auth(&client, &norm.webdav_url, &norm.username, &norm.password).await {
        return CloudSyncTestResult {
            ok: false,
            message: err,
            daily_files_found: 0,
        };
    }
    if let Err(err) = webdav::ensure_dir_recursive(
        &client,
        &norm.webdav_url,
        &norm.remote_daily_dir,
        &norm.username,
        &norm.password,
    )
    .await
    {
        return CloudSyncTestResult {
            ok: false,
            message: err,
            daily_files_found: 0,
        };
    }
    let daily_url = webdav::join_webdav_url(&norm.webdav_url, &norm.remote_daily_dir, true);
    match webdav::list_markdown_recursive(&client, &daily_url, &norm.username, &norm.password, 3).await {
        Ok(files) => CloudSyncTestResult {
            ok: true,
            message: format!(
                "连接成功（云端目录 {} 已就绪），共发现 {} 篇 Markdown 日报",
                norm.remote_daily_dir,
                files.len()
            ),
            daily_files_found: files.len(),
        },
        Err(err) => CloudSyncTestResult {
            ok: false,
            message: err,
            daily_files_found: 0,
        },
    }
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct WikiFeedItem {
    title: String,
    rel_path: String,
    excerpt: String,
    updated_at: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct WikiFeedSnapshot {
    version: u32,
    generated_at: String,
    project_name: String,
    total_pages: usize,
    items: Vec<WikiFeedItem>,
}

pub fn build_wiki_feed_json(project_path: &Path) -> Option<String> {
    let wiki_dir = project_path.join("wiki");
    if !wiki_dir.is_dir() {
        return None;
    }
    let mut entries: Vec<(std::time::SystemTime, PathBuf)> = Vec::new();
    for entry in WalkDir::new(&wiki_dir)
        .max_depth(4)
        .into_iter()
        .filter_map(Result::ok)
    {
        if !entry.file_type().is_file() {
            continue;
        }
        let path = entry.path();
        if path.extension().and_then(|e| e.to_str()).map(|s| s.eq_ignore_ascii_case("md")) != Some(true) {
            continue;
        }
        let mtime = entry
            .metadata()
            .ok()
            .and_then(|m| m.modified().ok())
            .unwrap_or(std::time::UNIX_EPOCH);
        entries.push((mtime, path.to_path_buf()));
    }
    entries.sort_by(|a, b| b.0.cmp(&a.0));
    let total_pages = entries.len();
    let mut items = Vec::new();
    for (mtime, path) in entries.into_iter().take(150) {
        let Ok(raw) = fs::read_to_string(&path) else {
            continue;
        };
        let rel_path = path
            .strip_prefix(project_path)
            .unwrap_or(&path)
            .to_string_lossy()
            .replace('\\', "/");
        let title = extract_markdown_title(&raw).unwrap_or_else(|| {
            path.file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or("Untitled")
                .to_string()
        });
        let excerpt = extract_markdown_excerpt(&raw, 240);
        let updated_at: chrono::DateTime<Utc> = mtime.into();
        items.push(WikiFeedItem {
            title,
            rel_path,
            excerpt,
            updated_at: updated_at.to_rfc3339(),
        });
    }
    let project_name = project_path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("ArkMind")
        .to_string();
    let snapshot = WikiFeedSnapshot {
        version: 1,
        generated_at: Utc::now().to_rfc3339(),
        project_name,
        total_pages,
        items,
    };
    serde_json::to_string_pretty(&snapshot).ok()
}

fn extract_markdown_title(raw: &str) -> Option<String> {
    let body = strip_frontmatter(raw);
    for line in body.lines() {
        let trimmed = line.trim();
        if let Some(rest) = trimmed.strip_prefix("# ") {
            let t = rest.trim();
            if !t.is_empty() {
                return Some(t.to_string());
            }
        }
    }
    None
}

fn extract_markdown_excerpt(raw: &str, max_chars: usize) -> String {
    let body = strip_frontmatter(raw);
    let mut buf = String::new();
    for line in body.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') || trimmed.starts_with("```") {
            continue;
        }
        if !buf.is_empty() {
            buf.push(' ');
        }
        buf.push_str(trimmed);
        if buf.chars().count() >= max_chars {
            break;
        }
    }
    buf.chars().take(max_chars).collect()
}

fn strip_frontmatter(raw: &str) -> &str {
    let trimmed = raw.trim_start();
    if let Some(rest) = trimmed.strip_prefix("---") {
        if let Some(end_idx) = rest.find("\n---") {
            return &rest[end_idx + 4..];
        }
    }
    raw
}

pub async fn run_sync_once(project_path: &Path) -> Result<CloudSyncRunReport, String> {
    let key = project_key(project_path);
    {
        let mut set = active_sync_projects()
            .lock()
            .map_err(|_| "Cloud sync lock poisoned".to_string())?;
        if !set.insert(key.clone()) {
            return Err("该知识库正在同步中，请稍候".to_string());
        }
    }

    let result = run_sync_inner(project_path).await;

    if let Ok(mut set) = active_sync_projects().lock() {
        set.remove(&key);
    }
    result
}

async fn run_sync_inner(project_path: &Path) -> Result<CloudSyncRunReport, String> {
    let cfg = load_config(project_path);
    if !cfg.has_credentials() {
        return Err("请先配置坚果云/WebDAV 账号与应用密码".to_string());
    }
    let mut state = load_state(project_path);
    let client = webdav::build_client()?;
    let now = Utc::now().to_rfc3339();

    // Verify credentials and auto-create remote daily directory (fixes Jianguoyun 409 AncestorsNotFound)
    if let Err(err) = webdav::check_auth(&client, &cfg.webdav_url, &cfg.username, &cfg.password).await {
        state.last_error = Some(err.clone());
        let _ = save_webdav_state(project_path, state);
        return Err(err);
    }
    // Build unified sync target list: primary daily folder + user-configured extra mappings
    let mut sync_targets: Vec<(String, String, bool)> = vec![(
        cfg.remote_daily_dir.clone(),
        cfg.local_daily_subdir.clone(),
        true,
    )];
    for m in &cfg.extra_mappings {
        if m.enabled && !m.remote_dir.trim().is_empty() && !m.local_subdir.trim().is_empty() {
            sync_targets.push((m.remote_dir.clone(), m.local_subdir.clone(), false));
        }
    }

    let mut downloaded = 0usize;
    let mut updated = 0usize;
    let mut conflicts = 0usize;
    let mut skipped = 0usize;
    let mut newly_written_paths: Vec<PathBuf> = Vec::new();

    for (remote_dir, local_subdir, is_primary) in sync_targets {
        if let Err(err) = webdav::ensure_dir_recursive(
            &client,
            &cfg.webdav_url,
            &remote_dir,
            &cfg.username,
            &cfg.password,
        )
        .await
        {
            if is_primary {
                state.last_error = Some(err.clone());
                let _ = save_webdav_state(project_path, state);
                return Err(err);
            }
            continue;
        }

        let target_url = webdav::join_webdav_url(&cfg.webdav_url, &remote_dir, true);
        let remote_files = match webdav::list_markdown_recursive(
            &client,
            &target_url,
            &cfg.username,
            &cfg.password,
            3,
        )
        .await
        {
            Ok(list) => list,
            Err(err) => {
                if is_primary {
                    state.last_error = Some(err.clone());
                    let _ = save_webdav_state(project_path, state);
                    return Err(err);
                }
                continue;
            }
        };

        let local_root = project_path.join(&local_subdir);

        for rf in remote_files {
            if is_outbound_feed_file(&remote_dir, &cfg.remote_feed_dir, &rf.rel_path) {
                skipped += 1;
                continue;
            }
            let state_key = if is_primary {
                rf.rel_path.clone()
            } else {
                format!("{remote_dir}/{}", rf.rel_path)
            };

            let local_target = match safe_join_rel(&local_root, &rf.rel_path) {
                Ok(p) => p,
                Err(_) => {
                    skipped += 1;
                    continue;
                }
            };

            // Fast-path skip if ETag unchanged and local file still exists
            if let Some(prev) = state.files.get(&state_key) {
                if prev.remote_etag.is_some()
                    && prev.remote_etag == rf.etag
                    && local_target.is_file()
                {
                    skipped += 1;
                    continue;
                }
            }

            let (remote_content, fetched_etag) =
                match webdav::get_text(&client, &rf.full_url, &cfg.username, &cfg.password).await {
                    Ok(pair) => pair,
                    Err(_) => {
                        skipped += 1;
                        continue;
                    }
                };

            let remote_hash = sha256_hex(remote_content.as_bytes());
            let remote_norm_hash = normalized_text_sha256(&remote_content);
            let effective_etag = fetched_etag.or(rf.etag.clone());
            let local_rel = local_target
                .strip_prefix(project_path)
                .unwrap_or(&local_target)
                .to_string_lossy()
                .replace('\\', "/");

            let _guard = DAILY_FILE_LOCK
                .lock()
                .map_err(|_| "Daily sync lock poisoned".to_string())?;
            let mut baseline_hash = remote_hash.clone();
            if !local_target.is_file() {
                write_atomic(&local_target, remote_content.as_bytes())?;
                downloaded += 1;
                newly_written_paths.push(local_target.clone());
            } else {
                let local_bytes = fs::read(&local_target)
                    .map_err(|e| format!("Failed to read local daily file: {e}"))?;
                let local_hash = sha256_hex(&local_bytes);
                let local_text = String::from_utf8_lossy(&local_bytes);
                let local_norm_hash = normalized_text_sha256(&local_text);
                let daily_revisions = mobile_daily_revision(&local_text)
                    .zip(mobile_daily_revision(&remote_content))
                    .filter(|(local, remote)| local.0 == remote.0);
                let same_daily_content = daily_revisions
                    .as_ref()
                    .is_some_and(|(local, remote)| local.2 == remote.2);
                if local_hash == remote_hash
                    || local_norm_hash == remote_norm_hash
                    || same_daily_content
                {
                    baseline_hash = local_norm_hash;
                    skipped += 1;
                } else {
                    let prev_hash = state
                        .files
                        .get(&state_key)
                        .map(|r| r.last_synced_hash.as_str());
                    let from_webdav = prev_hash == Some(local_hash.as_str())
                        || prev_hash == Some(local_norm_hash.as_str());
                    let from_lan = !from_webdav
                        && daily_revisions.is_some()
                        && load_state(project_path).lan_daily_hashes.get(&local_rel)
                            == Some(&local_norm_hash);
                    let remote_is_older = daily_revisions
                        .as_ref()
                        .is_some_and(|(local, remote)| local.1 > remote.1);
                    if (from_lan || from_webdav) && remote_is_older {
                        baseline_hash = local_norm_hash;
                        skipped += 1;
                    } else if from_webdav || from_lan {
                        write_atomic(&local_target, remote_content.as_bytes())?;
                        updated += 1;
                        newly_written_paths.push(local_target.clone());
                    } else {
                        // User modified local copy; preserve local file and only write conflict copy
                        // if the conflict file doesn't already hold identical remote content.
                        let conflict_target = conflict_path_for(&local_target);
                        let conflict_already_same = fs::read(&conflict_target)
                            .ok()
                            .map(|b| {
                                normalized_text_sha256(&String::from_utf8_lossy(&b))
                                    == remote_norm_hash
                            })
                            .unwrap_or(false);
                        if conflict_already_same {
                            skipped += 1;
                        } else {
                            write_atomic(&conflict_target, remote_content.as_bytes())?;
                            conflicts += 1;
                            newly_written_paths.push(conflict_target);
                        }
                    }
                }
            }

            state.files.insert(
                state_key.clone(),
                SyncedFileRecord {
                    remote_path: state_key,
                    local_rel_path: local_rel,
                    last_synced_hash: baseline_hash,
                    remote_etag: effective_etag,
                    synced_at: now.clone(),
                },
            );
        }
    }

    // Trigger SAG2 incremental indexing & adaptive extraction for synced daily reports
    if !newly_written_paths.is_empty() {
        let paths_for_index = newly_written_paths.clone();
        let _ = tokio::task::spawn_blocking(move || {
            for p in paths_for_index {
                crate::sag_index::on_source_file_added(&p);
            }
        })
        .await;
    }

    // If Auto-Pilot is enabled and new/updated mobile daily reports arrived, run autonomous governance & review
    if !newly_written_paths.is_empty() && crate::sag_index::load_config(project_path).auto_pilot_enabled {
        let p_ap = project_path.to_path_buf();
        let _ = tokio::task::spawn_blocking(move || {
            let _ = crate::sag_index::autopilot::run_autopilot_once(&p_ap);
        })
        .await;
    }

    // Push governance digest & lightweight wiki feed snapshot back to mobile
    let mut feed_pushed = false;
    if cfg.push_digest_to_mobile {
        if webdav::ensure_dir_recursive(
            &client,
            &cfg.webdav_url,
            &cfg.remote_feed_dir,
            &cfg.username,
            &cfg.password,
        )
        .await
        .is_ok()
        {
            let digest_path = project_path.join("wiki").join("attention-digest.md");
            if let Ok(digest_md) = fs::read_to_string(&digest_path) {
                let remote_digest_url = webdav::join_webdav_url(
                    &cfg.webdav_url,
                    &format!("{}/attention-digest.md", cfg.remote_feed_dir),
                    false,
                );
                if webdav::put_text(
                    &client,
                    &remote_digest_url,
                    &cfg.username,
                    &cfg.password,
                    &digest_md,
                    "text/markdown; charset=utf-8",
                )
                .await
                .is_ok()
                {
                    feed_pushed = true;
                }
            }
            if let Some(feed_json) = build_wiki_feed_json(project_path) {
                let remote_feed_url = webdav::join_webdav_url(
                    &cfg.webdav_url,
                    &format!("{}/wiki-feed.json", cfg.remote_feed_dir),
                    false,
                );
                if webdav::put_text(
                    &client,
                    &remote_feed_url,
                    &cfg.username,
                    &cfg.password,
                    &feed_json,
                    "application/json; charset=utf-8",
                )
                .await
                .is_ok()
                {
                    feed_pushed = true;
                }
            }
        }
    }

    // Bidirectional 7-status personal todos sync via {remote_feed_dir}/todos.json
    if webdav::ensure_dir_recursive(
        &client,
        &cfg.webdav_url,
        &cfg.remote_feed_dir,
        &cfg.username,
        &cfg.password,
    )
    .await
    .is_ok()
    {
        let remote_todos_url = webdav::join_webdav_url(
            &cfg.webdav_url,
            &format!("{}/todos.json", cfg.remote_feed_dir),
            false,
        );
        let remote_items: Vec<SyncTodoItem> = match webdav::get_text(
            &client,
            &remote_todos_url,
            &cfg.username,
            &cfg.password,
        )
        .await
        {
            Ok((raw_json, _)) => serde_json::from_str::<Vec<SyncTodoItem>>(&raw_json).unwrap_or_default(),
            Err(_) => Vec::new(),
        };
        if let Ok(merged_todos) = merge_today_todos(project_path, remote_items) {
            if let Ok(serialized) = serde_json::to_string_pretty(&merged_todos) {
                let _ = webdav::put_text(
                    &client,
                    &remote_todos_url,
                    &cfg.username,
                    &cfg.password,
                    &serialized,
                    "application/json; charset=utf-8",
                )
                .await;
            }
        }
    }

    state.last_sync_at = Some(now.clone());
    state.last_error = None;
    save_webdav_state(project_path, state)?;

    let message = format!(
        "同步完成：新增 {downloaded} 篇、更新 {updated} 篇、跳过 {skipped} 篇{}",
        if conflicts > 0 {
            format!("、冲突保留 {conflicts} 篇")
        } else {
            String::new()
        }
    );

    Ok(CloudSyncRunReport {
        ok: true,
        downloaded,
        updated,
        conflicts,
        skipped,
        feed_pushed,
        message,
        synced_at: now,
    })
}

pub fn start_background_sync_loop(app: tauri::AppHandle) {
    super::remote_query::start_remote_query_relay_loop();
    tauri::async_runtime::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(30));
        loop {
            interval.tick().await;
            let project_str = crate::clip_server::current_project_path();
            if project_str.trim().is_empty() {
                continue;
            }
            let project_path = PathBuf::from(&project_str);
            if !project_path.is_dir() {
                continue;
            }
            let cfg = load_config(&project_path);
            if !cfg.enabled || !cfg.has_credentials() {
                continue;
            }
            let key = project_key(&project_path);
            let should_run = {
                let guard = last_poll_map().lock();
                match guard {
                    Ok(map) => match map.get(&key) {
                        Some(last) => last.elapsed() >= Duration::from_secs(cfg.poll_interval_secs),
                        None => true,
                    },
                    Err(_) => false,
                }
            };
            if !should_run {
                continue;
            }
            if let Ok(mut map) = last_poll_map().lock() {
                map.insert(key, Instant::now());
            }
            if let Ok(report) = run_sync_once(&project_path).await {
                if report.downloaded > 0 || report.updated > 0 || report.conflicts > 0 {
                    let _ = app.emit("cloud-sync-updated", &report);
                }
            }
        }
    });
}


/// Receive a daily report Markdown directly from ArkMind Mobile over LAN Wi-Fi,
/// write it atomically into the project's configured `local_daily_subdir`, and
/// immediately trigger SAG2 incremental indexing + themed extraction.
fn sanitize_lan_subdir(raw: &str) -> Result<String, String> {
    let normalized = raw.trim().replace('\\', "/");
    let trimmed = normalized.trim_matches('/');
    if trimmed.is_empty() {
        return Ok(String::new());
    }
    if trimmed.contains(':') {
        return Err("Invalid target folder: drive prefix is not allowed".to_string());
    }
    let mut parts = Vec::new();
    for seg in trimmed.split('/') {
        let s = seg.trim();
        if s.is_empty() || s == "." {
            continue;
        }
        if s == ".." {
            return Err("Invalid target folder: parent traversal is not allowed".to_string());
        }
        parts.push(s);
    }
    Ok(parts.join("/"))
}

pub fn get_lan_sync_folders_json(project_path: &Path) -> serde_json::Value {
    let cfg = load_config(project_path);
    let default_dir = if !cfg.lan_daily_subdir.trim().is_empty() {
        cfg.lan_daily_subdir.clone()
    } else if !cfg.local_daily_subdir.trim().is_empty() {
        cfg.local_daily_subdir.clone()
    } else {
        "raw/sources/日迹日报".to_string()
    };
    let folders: Vec<serde_json::Value> = cfg
        .lan_folder_mappings
        .iter()
        .filter(|m| m.enabled && !m.remote_dir.trim().is_empty() && !m.local_subdir.trim().is_empty())
        .map(|m| {
            serde_json::json!({
                "id": m.id,
                "name": m.remote_dir,
                "localSubdir": m.local_subdir,
            })
        })
        .collect();
    serde_json::json!({
        "lanDailySubdir": default_dir,
        "lanOrganizeByYm": cfg.lan_organize_by_ym,
        "folders": folders,
    })
}

pub fn receive_lan_daily_markdown(
    project_path: &Path,
    day: &str,
    organize_by_ym: Option<bool>,
    markdown: &str,
    target_subdir: Option<&str>,
) -> Result<String, String> {
    let clean_day = day.trim();
    if clean_day.len() != 10
        || !clean_day
            .chars()
            .all(|c| c.is_ascii_digit() || c == '-')
    {
        return Err("Invalid day format, expected YYYY-MM-DD".to_string());
    }
    if markdown.trim().is_empty() {
        return Err("Daily report markdown cannot be empty".to_string());
    }

    let cfg = load_config(project_path);
    let requested = target_subdir.unwrap_or("").trim();
    let resolved_subdir = if !requested.is_empty() {
        if let Some(mapped) = cfg.lan_folder_mappings.iter().find(|m| {
            m.enabled && m.remote_dir.trim().eq_ignore_ascii_case(requested)
        }) {
            sanitize_lan_subdir(&mapped.local_subdir)?
        } else {
            sanitize_lan_subdir(requested)?
        }
    } else if !cfg.lan_daily_subdir.trim().is_empty() {
        sanitize_lan_subdir(&cfg.lan_daily_subdir)?
    } else {
        sanitize_lan_subdir(&cfg.local_daily_subdir)?
    };
    let base_subdir = if resolved_subdir.is_empty() {
        "raw/sources/日迹日报".to_string()
    } else {
        resolved_subdir
    };

    let effective_ym = organize_by_ym.unwrap_or(cfg.lan_organize_by_ym);
    let rel_sub = if effective_ym {
        let year = &clean_day[0..4];
        let month = &clean_day[5..7];
        format!("{base_subdir}/{year}/{month}月/{clean_day}.md")
    } else {
        format!("{base_subdir}/{clean_day}.md")
    };

    let target_abs = project_path.join(&rel_sub);
    {
        let _guard = DAILY_FILE_LOCK
            .lock()
            .map_err(|_| "Daily sync lock poisoned".to_string())?;
        let mut state = load_state(project_path);
        let incoming_hash = normalized_text_sha256(markdown);
        if target_abs.is_file() {
            let local = fs::read_to_string(&target_abs)
                .map_err(|e| format!("Failed to read local daily file: {e}"))?;
            let local_hash = normalized_text_sha256(&local);
            let revisions = mobile_daily_revision(&local)
                .zip(mobile_daily_revision(markdown))
                .filter(|(local, incoming)| local.0 == incoming.0);
            if local_hash == incoming_hash
                || revisions
                    .as_ref()
                    .is_some_and(|(local, incoming)| local.2 == incoming.2)
            {
                if state.lan_daily_hashes.get(&rel_sub) != Some(&local_hash) {
                    state.lan_daily_hashes.insert(rel_sub.clone(), local_hash);
                    save_state(project_path, &state)?;
                }
                return Ok(rel_sub);
            }
            if revisions.is_some_and(|(local, incoming)| local.1 > incoming.1) {
                return Ok(rel_sub);
            }
        }
        write_atomic(&target_abs, markdown.as_bytes())?;
        state.lan_daily_hashes.insert(rel_sub.clone(), incoming_hash);
        save_state(project_path, &state)?;
    }

    // Trigger SAG2 fast index + themed extraction immediately
    crate::sag_index::on_source_file_added(&target_abs);

    Ok(rel_sub)
}

#[cfg(test)]
mod daily_sync_tests {
    use super::{is_outbound_feed_file, mobile_daily_revision};

    #[test]
    fn outbound_feed_matches_directory_boundaries() {
        assert!(is_outbound_feed_file("ArkMind", "ArkMind/feed", "feed/attention-digest.md"));
        assert!(!is_outbound_feed_file("ArkMind", "ArkMind/feed", "feed-archive/report.md"));
        assert!(!is_outbound_feed_file("ArkMind", "ArkMind2/feed", "feed/report.md"));
        assert!(!is_outbound_feed_file("ArkMind", "ArkMind", "2026/12月/2026-12-10.md"));
    }

    #[test]
    fn successive_mobile_exports_keep_the_same_content_hash() {
        let report = "---\narkmind_id: \"daily-2026-12-10\"\ntype: \"mobile-daily\"\n\
                      updated_at: \"2026-12-10T09:00:00+08:00\"\n---\n# Report\nBody";
        let (_, first_time, first_hash) = mobile_daily_revision(report).unwrap();
        let newer = report.replace("T09:00", "T11:00").replace('\n', "\r\n");
        let (_, newer_time, newer_hash) = mobile_daily_revision(&newer).unwrap();
        assert!(first_time < newer_time);
        assert_eq!(first_hash, newer_hash);
        let (_, _, edited_hash) = mobile_daily_revision(&newer.replace("Body", "Edited")).unwrap();
        assert_ne!(first_hash, edited_hash);
    }
}

/// Fast bidirectional sync for personal todos ONLY (`{remote_feed_dir}/todos.json`).
/// Safe to call right after any local todo edit/check/delete for near-instant cross-device sync.
pub async fn sync_todos_only(project_path: &Path) -> Result<Vec<SyncTodoItem>, String> {
    let cfg = load_config(project_path);
    if !cfg.enabled || cfg.webdav_url.trim().is_empty() || cfg.username.trim().is_empty() {
        return Ok(load_today_todos(project_path));
    }
    let client = webdav::build_client()?;
    let _ = webdav::ensure_dir_recursive(
        &client,
        &cfg.webdav_url,
        &cfg.remote_feed_dir,
        &cfg.username,
        &cfg.password,
    )
    .await;
    let remote_todos_url = webdav::join_webdav_url(
        &cfg.webdav_url,
        &format!("{}/todos.json", cfg.remote_feed_dir),
        false,
    );
    let remote_items: Vec<SyncTodoItem> = match webdav::get_text(
        &client,
        &remote_todos_url,
        &cfg.username,
        &cfg.password,
    )
    .await
    {
        Ok((raw_json, _)) => serde_json::from_str::<Vec<SyncTodoItem>>(&raw_json).unwrap_or_default(),
        Err(_) => Vec::new(),
    };
    let merged = merge_today_todos(project_path, remote_items)?;
    if let Ok(serialized) = serde_json::to_string_pretty(&merged) {
        let _ = webdav::put_text(
            &client,
            &remote_todos_url,
            &cfg.username,
            &cfg.password,
            &serialized,
            "application/json; charset=utf-8",
        )
        .await;
    }
    // Also sync desktop's AI proactive suggestions bidirectionally so mobile rejections persist
    let remote_sugg_url = webdav::join_webdav_url(
        &cfg.webdav_url,
        &format!("{}/todo-suggestions.json", cfg.remote_feed_dir),
        false,
    );
    if let Ok((remote_sugg_raw, _)) =
        webdav::get_text(&client, &remote_sugg_url, &cfg.username, &cfg.password).await
    {
        if let Ok(remote_arr) = serde_json::from_str::<Vec<serde_json::Value>>(&remote_sugg_raw) {
            let remote_handled: Vec<HandledSuggestion> = remote_arr
                .iter()
                .filter_map(|v| {
                    let obj = v.as_object()?;
                    let id = obj.get("id")?.as_str()?.trim().to_string();
                    let st = obj.get("status")?.as_str()?.trim().to_string();
                    if id.is_empty() || st == "pending" {
                        return None;
                    }
                    Some(HandledSuggestion {
                        id,
                        status: st,
                        title: obj
                            .get("title")
                            .and_then(|x| x.as_str())
                            .unwrap_or("")
                            .to_string(),
                        suggested_action: obj
                            .get("suggestedAction")
                            .and_then(|x| x.as_str())
                            .map(|s| s.to_string()),
                    })
                })
                .collect();
            if !remote_handled.is_empty() {
                apply_mobile_handled_suggestions(project_path, &remote_handled);
            }
        }
    }
    let suggestions = load_todo_suggestions(project_path);
    if let Ok(sugg_json) = serde_json::to_string_pretty(&suggestions) {
        let _ = webdav::put_text(
            &client,
            &remote_sugg_url,
            &cfg.username,
            &cfg.password,
            &sugg_json,
            "application/json; charset=utf-8",
        )
        .await;
    }
    Ok(merged)
}

/// Build the desktop knowledge feed payload (governance digest + wiki-feed snapshot)
/// for direct LAN pull by ArkMind Mobile.
const TODAY_TODOS_REL_PATH: &str = ".llm-wiki/today-todos.json";
const TODO_SUGGESTIONS_REL_PATH: &str = ".llm-wiki/todo-suggestions.json";
const TODO_SUPPRESSIONS_REL_PATH: &str = ".llm-wiki/todo-suppressions.json";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HandledSuggestion {
    pub id: String,
    pub status: String,
    #[serde(default)]
    pub title: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub suggested_action: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TodoSuppressionEntry {
    key: String,
    title: String,
    reason: String,
    created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncTodoItem {
    #[serde(default)]
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub status: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub evidence: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source_path: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub source_label: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub record_date: Option<String>,
    #[serde(default)]
    pub origin: String,
    #[serde(default)]
    pub updated_at: i64,
    #[serde(default)]
    pub deleted: bool,
}

fn normalize_todo_key(title: &str) -> String {
    title
        .to_lowercase()
        .chars()
        .filter(|c| {
            !c.is_whitespace()
                && !matches!(
                    c,
                    '-' | '_'
                        | '.'
                        | ','
                        | '，'
                        | '。'
                        | '！'
                        | '？'
                        | '!'
                        | '?'
                        | ':'
                        | '：'
                        | ';'
                        | '；'
                        | '('
                        | ')'
                        | '（'
                        | '）'
                        | '['
                        | ']'
                        | '【'
                        | '】'
                        | '"'
                        | '\''
                        | '`'
                )
        })
        .take(48)
        .collect()
}

fn normalize_todo_status(raw: &str) -> &'static str {
    let s = raw.trim().to_lowercase();
    match s.as_str() {
        "in_progress" | "进行中" => "in_progress",
        "delayed" | "已延迟" | "overdue" => "delayed",
        "incomplete" | "未完成" | "unfinished" => "incomplete",
        "not_started" | "未开始" | "open" => "not_started",
        "pending_confirm" | "待确定" | "待确认" => "pending_confirm",
        "completed" | "done" | "已完成" => "completed",
        "closed_unnecessary" | "dismissed" | "已结束（非必要）" | "已结束(非必要)" => {
            "closed_unnecessary"
        }
        _ => "not_started",
    }
}

fn todo_status_order(status: &str) -> u8 {
    match status {
        "in_progress" => 0,
        "delayed" => 1,
        "incomplete" => 2,
        "not_started" => 3,
        "pending_confirm" => 4,
        "completed" => 5,
        "closed_unnecessary" => 6,
        _ => 3,
    }
}

fn is_disallowed_sync_todo(item: &SyncTodoItem) -> bool {
    let title = item.title.trim();
    let char_len = title.chars().count();
    if char_len < 3 || (char_len > 64 && item.origin != "manual" && item.origin != "mobile-manual") {
        return true;
    }
    if title.starts_with("暂无") || title.starts_with("可从「") {
        return true;
    }
    if item.origin == "review" {
        return true;
    }
    let label = item
        .source_label
        .as_deref()
        .unwrap_or("")
        .trim()
        .to_lowercase();
    if matches!(
        label.as_str(),
        "log" | "log.md" | "index" | "index.md" | "attention-digest" | "attention-digest.md"
    ) {
        return true;
    }
    if let Some(sp) = item.source_path.as_deref() {
        let norm = sp.replace('\\', "/").to_lowercase();
        if norm.contains("/wiki/")
            || norm.starts_with("wiki/")
            || norm.ends_with("/log.md")
            || norm.ends_with("/index.md")
            || norm.contains("attention-digest")
        {
            return true;
        }
    }
    let combined = format!(
        "{} {}",
        title.to_lowercase(),
        item.evidence.as_deref().unwrap_or("").to_lowercase()
    );
    const BLOCKED: &[&str] = &[
        "知识库维护",
        "知识库整理",
        "回链",
        "立实体页",
        "实体页",
        "二次摄入",
        "摄入日志",
        "抓取滞后",
        "快照校验",
        "审阅队列",
        "attention-digest",
        "log.md",
        "index.md",
    ];
    item.origin != "manual"
        && item.origin != "mobile-manual"
        && BLOCKED.iter().any(|k| combined.contains(k))
}

pub fn load_today_todos(project_path: &Path) -> Vec<SyncTodoItem> {
    let path = project_path.join(TODAY_TODOS_REL_PATH);
    let Ok(raw) = fs::read_to_string(&path) else {
        return Vec::new();
    };
    let parsed: Vec<SyncTodoItem> = serde_json::from_str(&raw).unwrap_or_default();
    parsed
        .into_iter()
        .filter(|it| !is_disallowed_sync_todo(it))
        .map(|mut it| {
            it.status = normalize_todo_status(&it.status).to_string();
            if it.id.trim().is_empty() {
                it.id = format!("todo-{}", normalize_todo_key(&it.title));
            }
            if it.origin.trim().is_empty() {
                it.origin = "kb-rule".to_string();
            }
            it
        })
        .collect()
}

fn todo_core_topic(norm_key: &str) -> String {
    const WRAPPERS: &[&str] = &[
        "回归验证", "定位并验证", "修复并验证", "排查并修复", "排查并验证",
        "验证并修复", "确认并修复", "核实并修复", "跟进并确认",
        "排查", "定位", "修复", "验证", "回归", "闭环", "确认", "核实",
        "跟进", "处理", "推进", "完成", "检查", "解决", "优化", "完善",
        "整理", "补充", "更新", "测试", "复查", "复盘", "任务", "事项", "待办", "计划", "工作",
    ];
    let mut out = norm_key.to_string();
    for w in WRAPPERS {
        out = out.replace(w, "");
    }
    if out.chars().count() >= 3 {
        out
    } else {
        norm_key.to_string()
    }
}

fn find_matching_todo_key(by_key: &HashMap<String, SyncTodoItem>, incoming_key: &str) -> Option<String> {
    if by_key.contains_key(incoming_key) {
        return Some(incoming_key.to_string());
    }
    let inc_core = todo_core_topic(incoming_key);
    let inc_chars = inc_core.chars().count();
    if inc_chars < 4 {
        return None;
    }
    for existing_key in by_key.keys() {
        let ex_core = todo_core_topic(existing_key);
        let ex_chars = ex_core.chars().count();
        if ex_chars < 4 {
            continue;
        }
        if inc_core == ex_core {
            return Some(existing_key.clone());
        }
        let min_chars = inc_chars.min(ex_chars);
        if min_chars >= 5 && (inc_core.contains(&ex_core) || ex_core.contains(&inc_core)) {
            return Some(existing_key.clone());
        }
    }
    None
}

pub fn load_todo_suggestions(project_path: &Path) -> Vec<serde_json::Value> {
    let path = project_path.join(TODO_SUGGESTIONS_REL_PATH);
    let Ok(raw) = fs::read_to_string(&path) else {
        return Vec::new();
    };
    serde_json::from_str::<Vec<serde_json::Value>>(&raw).unwrap_or_default()
}

fn now_epoch_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub fn append_todo_suppressions(project_path: &Path, additions: &[(String, &str)]) {
    if additions.is_empty() {
        return;
    }
    let path = project_path.join(TODO_SUPPRESSIONS_REL_PATH);
    let mut existing: Vec<TodoSuppressionEntry> = fs::read_to_string(&path)
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default();
    let mut by_key: HashMap<String, TodoSuppressionEntry> = HashMap::new();
    for mut item in existing.drain(..) {
        let k = if item.key.trim().is_empty() {
            normalize_todo_key(&item.title)
        } else {
            item.key.clone()
        };
        if k.is_empty() {
            continue;
        }
        item.key = k.clone();
        by_key.insert(k, item);
    }
    let now = now_epoch_ms();
    let mut changed = false;
    for (raw_title, reason) in additions {
        let title = raw_title.trim();
        if title.chars().count() < 2 {
            continue;
        }
        let k = normalize_todo_key(title);
        if k.is_empty() {
            continue;
        }
        match by_key.get_mut(&k) {
            Some(prev) => {
                if prev.reason != *reason {
                    prev.reason = (*reason).to_string();
                    prev.created_at = prev.created_at.max(now);
                    changed = true;
                }
            }
            None => {
                by_key.insert(
                    k.clone(),
                    TodoSuppressionEntry {
                        key: k,
                        title: title.to_string(),
                        reason: (*reason).to_string(),
                        created_at: now,
                    },
                );
                changed = true;
            }
        }
    }
    if !changed {
        return;
    }
    let mut merged: Vec<TodoSuppressionEntry> = by_key.into_values().collect();
    merged.sort_by(|a, b| b.created_at.cmp(&a.created_at));
    if merged.len() > 500 {
        merged.truncate(500);
    }
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(&merged) {
        let _ = fs::write(&path, json.as_bytes());
    }
}

pub fn apply_mobile_handled_suggestions(project_path: &Path, handled: &[HandledSuggestion]) {
    if handled.is_empty() {
        return;
    }
    let mut by_id: HashMap<String, &HandledSuggestion> = HashMap::new();
    let mut suppressions: Vec<(String, &str)> = Vec::new();
    for h in handled {
        let id = h.id.trim();
        let st = h.status.trim();
        if !id.is_empty() && (st == "rejected" || st == "accepted" || st == "deferred") {
            by_id.insert(id.to_string(), h);
        }
        if st == "rejected" {
            if !h.title.trim().is_empty() {
                suppressions.push((h.title.trim().to_string(), "rejected_suggestion"));
            }
            if let Some(act) = h.suggested_action.as_deref() {
                if !act.trim().is_empty() {
                    suppressions.push((act.trim().to_string(), "rejected_suggestion"));
                }
            }
        }
    }

    let mut suggestions = load_todo_suggestions(project_path);
    let mut sugg_changed = false;
    for s in &mut suggestions {
        let Some(obj) = s.as_object_mut() else {
            continue;
        };
        let id = obj.get("id").and_then(|v| v.as_str()).unwrap_or("").trim();
        if let Some(h) = by_id.get(id) {
            let cur_status = obj.get("status").and_then(|v| v.as_str()).unwrap_or("pending");
            if cur_status == "pending" && cur_status != h.status {
                obj.insert(
                    "status".to_string(),
                    serde_json::Value::String(h.status.clone()),
                );
                sugg_changed = true;
                if h.status == "rejected" {
                    if let Some(t) = obj.get("title").and_then(|v| v.as_str()) {
                        suppressions.push((t.to_string(), "rejected_suggestion"));
                    }
                    if let Some(a) = obj.get("suggestedAction").and_then(|v| v.as_str()) {
                        suppressions.push((a.to_string(), "rejected_suggestion"));
                    }
                }
            }
        }
    }
    if sugg_changed {
        let path = project_path.join(TODO_SUGGESTIONS_REL_PATH);
        if let Some(parent) = path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        if let Ok(json) = serde_json::to_string_pretty(&suggestions) {
            let _ = fs::write(&path, json.as_bytes());
        }
    }
    if !suppressions.is_empty() {
        append_todo_suppressions(project_path, &suppressions);
    }
}

/// Merge incoming todos (from mobile LAN sync or WebDAV todos.json) with desktop's
/// `.llm-wiki/today-todos.json` using semantic core-topic deduplication + Last-Write-Wins on `updatedAt`.
pub fn merge_today_todos(
    project_path: &Path,
    incoming: Vec<SyncTodoItem>,
) -> Result<Vec<SyncTodoItem>, String> {
    let local = load_today_todos(project_path);
    let mut by_key: HashMap<String, SyncTodoItem> = HashMap::new();

    for item in local {
        let key = normalize_todo_key(&item.title);
        if key.is_empty() {
            continue;
        }
        if let Some(matched_key) = find_matching_todo_key(&by_key, &key) {
            if let Some(existing) = by_key.get(&matched_key) {
                if item.updated_at > existing.updated_at {
                    by_key.insert(matched_key, item);
                }
            }
        } else {
            by_key.insert(key, item);
        }
    }

    for mut item in incoming {
        if is_disallowed_sync_todo(&item) {
            continue;
        }
        item.title = item.title.trim().to_string();
        item.status = normalize_todo_status(&item.status).to_string();
        let key = normalize_todo_key(&item.title);
        if key.is_empty() {
            continue;
        }
        if item.id.trim().is_empty() {
            item.id = format!("sync-{key}");
        }
        if item.origin.trim().is_empty() {
            item.origin = "mobile-manual".to_string();
        }
        // Single-brain rule: drop competing mobile-ai duplicates when an item already exists
        if item.origin == "mobile-ai" && !item.deleted {
            if find_matching_todo_key(&by_key, &key).is_some() {
                continue;
            }
        }
        let target_key = find_matching_todo_key(&by_key, &key).unwrap_or(key);
        match by_key.get(&target_key) {
            Some(existing) if existing.updated_at >= item.updated_at => {
                // Local desktop record is newer or equal; keep it
            }
            Some(existing) => {
                if item.source_path.is_none() {
                    item.source_path = existing.source_path.clone();
                }
                if item.source_label.is_none() {
                    item.source_label = existing.source_label.clone();
                }
                if item.record_date.is_none() {
                    item.record_date = existing.record_date.clone();
                }
                by_key.insert(target_key, item);
            }
            None => {
                by_key.insert(target_key, item);
            }
        }
    }

    let mut merged: Vec<SyncTodoItem> = by_key.into_values().collect();
    merged.sort_by(|a, b| {
        todo_status_order(&a.status)
            .cmp(&todo_status_order(&b.status))
            .then_with(|| b.updated_at.cmp(&a.updated_at))
    });
    let suppressions: Vec<(String, &str)> = merged
        .iter()
        .filter_map(|it| {
            if it.deleted {
                Some((it.title.clone(), "deleted"))
            } else if it.status == "completed" {
                Some((it.title.clone(), "completed"))
            } else if it.status == "closed_unnecessary" {
                Some((it.title.clone(), "ignored"))
            } else {
                None
            }
        })
        .collect();
    if !suppressions.is_empty() {
        append_todo_suppressions(project_path, &suppressions);
    }
    if merged.len() > 60 {
        merged.truncate(60);
    }

    let target = project_path.join(TODAY_TODOS_REL_PATH);
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("Failed to create .llm-wiki dir: {e}"))?;
    }
    let json = serde_json::to_string_pretty(&merged)
        .map_err(|e| format!("Failed to serialize merged todos: {e}"))?;
    fs::write(&target, json.as_bytes())
        .map_err(|e| format!("Failed to write today-todos.json: {e}"))?;

    Ok(merged)
}

/// Build the desktop knowledge feed payload (governance digest + wiki-feed snapshot + todos)
/// for direct LAN pull by ArkMind Mobile.
pub fn build_lan_feed_payload(project_path: &Path) -> serde_json::Value {
    let digest = fs::read_to_string(project_path.join("wiki").join("attention-digest.md"))
        .ok()
        .filter(|s| !s.trim().is_empty());
    let wiki_feed = build_wiki_feed_json(project_path)
        .and_then(|raw| serde_json::from_str::<serde_json::Value>(&raw).ok());
    let todos = load_today_todos(project_path);
    let suggestions = load_todo_suggestions(project_path);
    serde_json::json!({
        "ok": true,
        "digest": digest,
        "wikiFeed": wiki_feed,
        "todos": todos,
        "suggestions": suggestions,
    })
}
