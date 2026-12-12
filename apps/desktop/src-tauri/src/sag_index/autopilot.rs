use chrono::Utc;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};
use tauri::Emitter;

const AUTOPILOT_STATUS_REL: &str = ".llm-wiki/autopilot-status.json";
const REVIEW_JSON_REL: &str = ".llm-wiki/review.json";

static ACTIVE_AUTOPILOT: OnceLock<Mutex<HashSet<String>>> = OnceLock::new();
static LAST_AUTOPILOT_RUN: OnceLock<Mutex<HashMap<String, Instant>>> = OnceLock::new();

fn active_set() -> &'static Mutex<HashSet<String>> {
    ACTIVE_AUTOPILOT.get_or_init(|| Mutex::new(HashSet::new()))
}

fn last_run_map() -> &'static Mutex<HashMap<String, Instant>> {
    LAST_AUTOPILOT_RUN.get_or_init(|| Mutex::new(HashMap::new()))
}

fn project_key(project_path: &Path) -> String {
    project_path
        .to_string_lossy()
        .replace('\\', "/")
        .trim_end_matches('/')
        .to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct AutoPilotStatus {
    pub enabled: bool,
    pub interval_mins: u64,
    pub last_run_at: Option<String>,
    pub last_message: Option<String>,
    pub total_runs: u64,
    pub total_reviews_resolved: u64,
    pub total_drafts_created: u64,
    pub total_links_applied: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AutoPilotRunReport {
    pub ok: bool,
    pub extracted_files: usize,
    pub links_applied: usize,
    pub reviews_resolved: usize,
    pub drafts_created: usize,
    pub message: String,
    pub ran_at: String,
}

pub fn load_status(project_path: &Path) -> AutoPilotStatus {
    let cfg = super::load_config(project_path);
    let path = project_path.join(AUTOPILOT_STATUS_REL);
    let mut status = fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<AutoPilotStatus>(&raw).ok())
        .unwrap_or_default();
    status.enabled = cfg.auto_pilot_enabled;
    status.interval_mins = cfg.auto_pilot_interval_mins.clamp(5, 10080);
    status
}

fn save_status(project_path: &Path, status: &AutoPilotStatus) -> Result<(), String> {
    let path = project_path.join(AUTOPILOT_STATUS_REL);
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Failed to create .llm-wiki dir: {e}"))?;
    }
    let json = serde_json::to_string_pretty(status)
        .map_err(|e| format!("Failed to serialize autopilot status: {e}"))?;
    fs::write(path, json).map_err(|e| format!("Failed to write autopilot status: {e}"))
}

fn slugify_filename(raw: &str) -> String {
    let mut out = String::new();
    for ch in raw.chars() {
        if ch.is_alphanumeric() || ch == '-' || ch == '_' || (ch as u32) >= 0x4E00 {
            out.push(ch);
        } else if ch.is_whitespace() || ch == '/' || ch == '\\' || ch == ':' {
            if !out.ends_with('-') && !out.is_empty() {
                out.push('-');
            }
        }
        if out.chars().count() >= 48 {
            break;
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        format!("topic-{}", Utc::now().timestamp())
    } else {
        trimmed
    }
}

fn create_gap_draft_page(project_path: &Path, item: &Value, now: &str) -> Option<PathBuf> {
    let title = item
        .get("title")
        .and_then(Value::as_str)
        .or_else(|| item.get("topic").and_then(Value::as_str))
        .or_else(|| item.get("query").and_then(Value::as_str))
        .unwrap_or("知识盲区草稿")
        .trim();
    if title.is_empty() {
        return None;
    }
    let slug = slugify_filename(title);
    let drafts_dir = project_path.join("wiki").join("drafts");
    if fs::create_dir_all(&drafts_dir).is_err() {
        return None;
    }
    let target = drafts_dir.join(format!("{slug}.md"));
    if target.is_file() {
        return None;
    }

    let description = item
        .get("description")
        .and_then(Value::as_str)
        .or_else(|| item.get("reason").and_then(Value::as_str))
        .unwrap_or("该主题在检索中被高频关注，由 ArkMind Auto-Pilot 自动建立初始知识草稿页。");

    let mut queries_md = String::new();
    if let Some(arr) = item.get("searchQueries").and_then(Value::as_array) {
        for q in arr {
            if let Some(qs) = q.as_str() {
                if !qs.trim().is_empty() {
                    queries_md.push_str(&format!("- {}\n", qs.trim()));
                }
            }
        }
    }

    let mut md = format!(
        "---\ntitle: \"{}\"\nstatus: \"auto-draft\"\ngenerated_by: \"arkmind-autopilot\"\ncreated_at: \"{}\"\ntags: [\"auto-draft\", \"knowledge-gap\"]\n---\n\n# {}\n\n> 本页面由 ArkMind 全自动治理与审核托管（Auto-Pilot）根据高频检索盲区自动生成，后续新资料入库时会自动补充关联。\n\n## 背景说明\n\n{}\n",
        title.replace('"', "'"),
        now,
        title,
        description
    );
    if !queries_md.is_empty() {
        md.push_str("\n## 相关高频检索词\n\n");
        md.push_str(&queries_md);
    }

    if fs::write(&target, md.as_bytes()).is_ok() {
        super::notify_file_written(&target);
        return Some(target);
    }
    None
}

fn auto_resolve_reviews(project_path: &Path, now: &str) -> (usize, usize) {
    let review_path = project_path.join(REVIEW_JSON_REL);
    let Ok(raw) = fs::read_to_string(&review_path) else {
        return (0, 0);
    };
    let Ok(mut root) = serde_json::from_str::<Value>(&raw) else {
        return (0, 0);
    };

    let mut resolved_count = 0usize;
    let mut drafts_created = 0usize;

    let process_array = |arr: &mut Vec<Value>, resolved_count: &mut usize, drafts_created: &mut usize| {
        for item in arr.iter_mut() {
            let already = item
                .get("resolved")
                .and_then(Value::as_bool)
                .unwrap_or(false);
            if already {
                continue;
            }
            let item_type = item
                .get("type")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_ascii_lowercase();
            if item_type == "missing-page" || item_type == "knowledge-gap" {
                if create_gap_draft_page(project_path, item, now).is_some() {
                    *drafts_created += 1;
                }
            }
            if let Some(obj) = item.as_object_mut() {
                obj.insert("resolved".to_string(), Value::Bool(true));
                obj.insert("resolvedAt".to_string(), Value::String(now.to_string()));
                obj.insert(
                    "resolvedBy".to_string(),
                    Value::String("arkmind-autopilot".to_string()),
                );
                *resolved_count += 1;
            }
        }
    };

    if let Some(arr) = root.as_array_mut() {
        process_array(arr, &mut resolved_count, &mut drafts_created);
    } else if let Some(arr) = root.get_mut("items").and_then(Value::as_array_mut) {
        process_array(arr, &mut resolved_count, &mut drafts_created);
    }

    if resolved_count > 0 {
        if let Ok(updated_json) = serde_json::to_string_pretty(&root) {
            let _ = fs::write(&review_path, updated_json);
        }
    }

    (resolved_count, drafts_created)
}

pub fn run_autopilot_once(project_path: &Path) -> Result<AutoPilotRunReport, String> {
    let key = project_key(project_path);
    {
        let mut set = active_set()
            .lock()
            .map_err(|_| "Autopilot lock poisoned".to_string())?;
        if !set.insert(key.clone()) {
            return Err("全自动治理托管正在运行中，请稍候".to_string());
        }
    }

    let result = run_autopilot_inner(project_path);

    if let Ok(mut set) = active_set().lock() {
        set.remove(&key);
    }
    result
}

fn run_autopilot_inner(project_path: &Path) -> Result<AutoPilotRunReport, String> {
    let now = Utc::now().to_rfc3339();

    // 1. Extract any new/unextracted source files
    let extracted_files = super::get_or_open_store(project_path)
        .and_then(|store| super::extractor::ensure_all_sources_default_extracted(project_path, &store))
        .map(|artifacts| artifacts.len())
        .unwrap_or(0);

    // 2. Run dynamic governance with auto_apply_links=true
    let links_applied = super::run_governance(project_path, Some(true))
        .map(|r| r.links_auto_applied)
        .unwrap_or(0);

    // 3. Auto-resolve pending reviews & materialize draft pages for knowledge gaps
    let (reviews_resolved, drafts_created) = auto_resolve_reviews(project_path, &now);

    let message = format!(
        "自动托管完成：提取 {} 篇新资料、自动连边 {} 处、自动消化审核 {} 项、生成盲区草稿 {} 篇",
        extracted_files, links_applied, reviews_resolved, drafts_created
    );

    let mut status = load_status(project_path);
    status.last_run_at = Some(now.clone());
    status.last_message = Some(message.clone());
    status.total_runs += 1;
    status.total_reviews_resolved += reviews_resolved as u64;
    status.total_drafts_created += drafts_created as u64;
    status.total_links_applied += links_applied as u64;
    let _ = save_status(project_path, &status);

    Ok(AutoPilotRunReport {
        ok: true,
        extracted_files,
        links_applied,
        reviews_resolved,
        drafts_created,
        message,
        ran_at: now,
    })
}

pub fn start_autopilot_loop(app: tauri::AppHandle) {
    tauri::async_runtime::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(60));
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
            let cfg = super::load_config(&project_path);
            if !cfg.auto_pilot_enabled {
                continue;
            }
            let wait_secs = cfg.auto_pilot_interval_mins.clamp(5, 10080) * 60;
            let key = project_key(&project_path);
            let should_run = {
                match last_run_map().lock() {
                    Ok(map) => match map.get(&key) {
                        Some(last) => last.elapsed() >= Duration::from_secs(wait_secs),
                        None => {
                            let persisted = load_status(&project_path);
                            match persisted
                                .last_run_at
                                .as_deref()
                                .and_then(|ts| chrono::DateTime::parse_from_rfc3339(ts).ok())
                            {
                                Some(last_dt) => {
                                    let elapsed_secs =
                                        (chrono::Utc::now() - last_dt.with_timezone(&chrono::Utc))
                                            .num_seconds()
                                            .max(0) as u64;
                                    elapsed_secs >= wait_secs
                                }
                                None => true,
                            }
                        }
                    },
                    Err(_) => false,
                }
            };
            if !should_run {
                continue;
            }
            if let Ok(mut map) = last_run_map().lock() {
                map.insert(key, Instant::now());
            }
            let p_clone = project_path.clone();
            if let Ok(Ok(report)) =
                tokio::task::spawn_blocking(move || run_autopilot_once(&p_clone)).await
            {
                let _ = app.emit("autopilot-updated", &report);
            }
        }
    });
}
