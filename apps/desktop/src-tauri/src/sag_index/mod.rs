//! SAG2 Fast Indexing & Multi-Hop Retrieval Subsystem for LLM Wiki.
//!
//! Combines Zleap-AI/SAG-Wiki's embedded SQLite WAL + Contentless FTS5 + native `sag_bm25`
//! indexing & SAG2 v10 multi-hop retrieval (MIT License) with LLM Wiki's LanceDB vector search
//! and 4-signal Knowledge Graph expansion.

pub mod attention;
pub mod autopilot;
pub mod extractor;
pub mod governance;
pub mod jev;
pub mod sag2;
pub mod store;
pub mod text;
pub mod types;

use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::Instant;

use store::get_or_open_store;
use types::{CachedGraphDoc, ChunkCandidate, SagHopTrace, SagIndexStatus, SagSearchConfig, SagSyncStats};

const SAG_CONFIG_FILENAME: &str = "sag-config.json";

/// Load per-project SAG2 configuration from `<project_path>/.llm-wiki/sag-config.json`,
/// returning sensible defaults (enabled, 1-hop local expansion, raw sources included, DPP on)
/// if no config file exists yet.
pub fn load_config(project_path: &Path) -> SagSearchConfig {
    let path = project_path.join(".llm-wiki").join(SAG_CONFIG_FILENAME);
    fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

/// Persist per-project SAG2 configuration to `<project_path>/.llm-wiki/sag-config.json`.
pub fn save_config(project_path: &Path, cfg: &SagSearchConfig) -> Result<(), String> {
    let dir = project_path.join(".llm-wiki");
    fs::create_dir_all(&dir).map_err(|e| format!("Failed to create .llm-wiki directory: {e}"))?;
    let path = dir.join(SAG_CONFIG_FILENAME);
    let json = serde_json::to_string_pretty(cfg)
        .map_err(|e| format!("Failed to serialize SAG config: {e}"))?;
    fs::write(path, json).map_err(|e| format!("Failed to write SAG config: {e}"))
}

/// Inspect the current SQLite FTS5 index status for a project.
pub fn get_status(project_path: &Path) -> Result<SagIndexStatus, String> {
    let cfg = load_config(project_path);
    let store = get_or_open_store(project_path)?;
    let jev_configured = cfg.jev_enabled
        && !cfg.jev_endpoint.trim().is_empty()
        && !cfg.jev_model.trim().is_empty();
    store.status(jev_configured)
}

/// Force a full clean rebuild of the project's SQLite FTS5 index.
pub fn rebuild_index(
    project_path: &Path,
    include_raw_sources: Option<bool>,
) -> Result<SagSyncStats, String> {
    let cfg = load_config(project_path);
    let include_raw = include_raw_sources.unwrap_or(cfg.include_raw_sources);
    let store = get_or_open_store(project_path)?;
    store.clear_all()?;
    store.sync_project(project_path, include_raw)
}

/// Locate the owning LLM Wiki project root (containing `.llm-wiki/` or `wiki/`) for an arbitrary file path.
fn find_project_root_for_file(file_path: &Path) -> Option<PathBuf> {
    let mut cur = file_path.parent()?;
    for _ in 0..10 {
        if cur.join(".llm-wiki").is_dir() || cur.join("wiki").is_dir() {
            return Some(cur.to_path_buf());
        }
        cur = cur.parent()?;
    }
    None
}

/// Best-effort hook called when `commands/fs.rs` writes or creates a file inside a project.
pub fn notify_file_written(abs_path: &Path) {
    let Some(project_root) = find_project_root_for_file(abs_path) else {
        return;
    };
    if let Ok(store) = get_or_open_store(&project_root) {
        if let Err(err) = store.upsert_single_file(&project_root, abs_path) {
            eprintln!("[SAG2] incremental upsert failed for {}: {err}", abs_path.display());
        }
    }
    // If a file was written directly into raw/sources/, run default extraction automatically.
    on_source_file_added(abs_path);
}

/// Automatically extract a default summary Markdown into `raw/extracted/` (and optionally
/// compile into `wiki/extracted/` + FTS5 index) whenever a source file lands in `raw/sources/`.
pub fn on_source_file_added(abs_path: &Path) {
    let Some(project_root) = find_project_root_for_file(abs_path) else {
        return;
    };
    let Ok(rel) = abs_path.strip_prefix(&project_root) else {
        return;
    };
    let rel_norm = rel.to_string_lossy().replace('\\', "/");
    if !rel_norm.starts_with("raw/sources/")
        || extractor::is_sync_generated_source(abs_path)
        || rel.components().any(|c| c.as_os_str().to_string_lossy().starts_with('.'))
    {
        return;
    }
    let cfg = load_config(&project_root);
    if !cfg.auto_extract_on_upload {
        return;
    }
    let Ok(store) = get_or_open_store(&project_root) else {
        return;
    };
    let rules = extractor::load_rules(&project_root);
    for rule in rules.into_iter().filter(|r| r.enabled) {
        if let Err(err) = extractor::extract_source_with_rule(&project_root, &store, abs_path, &rule) {
            eprintln!("[SAG2 Extract] rule {} failed for {}: {err}", rule.id, abs_path.display());
        }
    }
    // Automatically synthesize & execute scoped rules once this folder reaches volume threshold.
    if cfg.auto_evolve_extraction_rules {
        let _ = extractor::evolve_rules_from_volume(
            &project_root,
            &store,
            cfg.auto_rule_volume_threshold,
        );
    }
}

/// Batch hook called after `copy_directory` imports a folder into `raw/sources/`.
/// Applies universal default & existing rules to every imported file (small or large),
/// then evaluates volume-triggered scoped rule synthesis once for the whole batch.
pub fn on_source_batch_added(abs_paths: &[String]) {
    let mut touched_projects: std::collections::BTreeSet<PathBuf> = std::collections::BTreeSet::new();
    for p_str in abs_paths {
        let abs_path = Path::new(p_str);
        let Some(project_root) = find_project_root_for_file(abs_path) else {
            continue;
        };
        let Ok(rel) = abs_path.strip_prefix(&project_root) else {
            continue;
        };
        let rel_norm = rel.to_string_lossy().replace('\\', "/");
        if !rel_norm.starts_with("raw/sources/") {
            continue;
        }
        let cfg = load_config(&project_root);
        if !cfg.auto_extract_on_upload {
            continue;
        }
        if let Ok(store) = get_or_open_store(&project_root) {
            let rules = extractor::load_rules(&project_root);
            for rule in rules.into_iter().filter(|r| r.enabled) {
                let _ = extractor::extract_source_with_rule(&project_root, &store, abs_path, &rule);
            }
            touched_projects.insert(project_root);
        }
    }
    for project_root in touched_projects {
        let cfg = load_config(&project_root);
        if cfg.auto_evolve_extraction_rules {
            if let Ok(store) = get_or_open_store(&project_root) {
                let _ = extractor::evolve_rules_from_volume(
                    &project_root,
                    &store,
                    cfg.auto_rule_volume_threshold,
                );
            }
        }
    }
}

pub fn list_extraction_rules(project_path: &Path) -> Vec<extractor::ExtractionRule> {
    extractor::load_rules(project_path)
}

pub fn save_extraction_rule(
    project_path: &Path,
    rule: extractor::ExtractionRule,
) -> Result<extractor::ExtractionRule, String> {
    extractor::upsert_rule(project_path, rule)
}

pub fn delete_extraction_rule(project_path: &Path, rule_id: &str) -> Result<bool, String> {
    extractor::delete_rule(project_path, rule_id)
}

pub fn extract_source(
    project_path: &Path,
    source_path: &Path,
    rule_id: Option<&str>,
) -> Result<Option<extractor::ExtractionArtifact>, String> {
    let store = get_or_open_store(project_path)?;
    let rules = extractor::load_rules(project_path);
    let target_id = rule_id.unwrap_or("default-summary");
    let rule = rules
        .into_iter()
        .find(|r| r.id == target_id)
        .ok_or_else(|| format!("Unknown extraction rule: {target_id}"))?;
    let abs = if source_path.is_absolute() {
        source_path.to_path_buf()
    } else {
        project_path.join(source_path)
    };
    extractor::extract_source_with_rule(project_path, &store, &abs, &rule)
}

pub fn extract_all_sources(
    project_path: &Path,
    rule_id: Option<&str>,
) -> Result<extractor::BatchExtractionResult, String> {
    let store = get_or_open_store(project_path)?;
    let rules = extractor::load_rules(project_path);
    let target_id = rule_id.unwrap_or("default-summary");
    let rule = rules
        .into_iter()
        .find(|r| r.id == target_id)
        .ok_or_else(|| format!("Unknown extraction rule: {target_id}"))?;
    extractor::extract_all_sources(project_path, &store, &rule)
}

/// Best-effort hook called when `commands/fs.rs` deletes a file inside a project.
pub fn notify_file_deleted(abs_path: &Path) {
    let Some(project_root) = find_project_root_for_file(abs_path) else {
        return;
    };
    if let Ok(store) = get_or_open_store(&project_root) {
        if let Err(err) = store.delete_single_file(&project_root, abs_path) {
            eprintln!("[SAG2] incremental delete failed for {}: {err}", abs_path.display());
        }
    }
}

pub struct SagProjectSearchOutput {
    pub candidates: Vec<ChunkCandidate>,
    pub graph_docs: BTreeMap<String, CachedGraphDoc>,
    pub traces: Vec<SagHopTrace>,
    pub used_jev: bool,
    pub index_ms: u64,
    pub search_ms: u64,
}

/// Synchronize incremental changes (< 5ms when unchanged) and execute SAG2 v10 multi-hop retrieval.
pub async fn search_project_sag2(
    project_path: &Path,
    query: &str,
    cfg_override: Option<SagSearchConfig>,
) -> Result<SagProjectSearchOutput, String> {
    let cfg = cfg_override.unwrap_or_else(|| load_config(project_path));
    let store = get_or_open_store(project_path)?;

    let sync_start = Instant::now();
    let project_buf = project_path.to_path_buf();
    let include_raw = cfg.include_raw_sources;
    let store_for_sync = store.clone();
    tokio::task::spawn_blocking(move || store_for_sync.sync_project(&project_buf, include_raw))
        .await
        .map_err(|e| format!("SAG2 sync worker failed: {e}"))??;
    let index_ms = sync_start.elapsed().as_millis() as u64;

    let search_start = Instant::now();
    let mut retrieval = sag2::retrieve_multihop(&store, query, &cfg).await?;
    apply_lifecycle_metadata_rerank(project_path, query, &mut retrieval.candidates);
    let store_for_graph = store.clone();
    let graph_docs = tokio::task::spawn_blocking(move || store_for_graph.load_graph_docs())
        .await
        .map_err(|e| format!("SAG2 graph metadata worker failed: {e}"))??;
    let search_ms = search_start.elapsed().as_millis() as u64;

    Ok(SagProjectSearchOutput {
        candidates: retrieval.candidates,
        graph_docs,
        traces: retrieval.traces,
        used_jev: retrieval.used_jev,
        index_ms,
        search_ms,
    })
}

fn query_requests_historical_content(query: &str) -> bool {
    let lower = query.to_lowercase();
    [
        "历史",
        "以前",
        "旧版",
        "作废",
        "废弃",
        "过期",
        "deprecated",
        "archived",
        "obsolete",
        "history",
        "historical",
        "legacy",
    ]
    .iter()
    .any(|kw| lower.contains(kw))
}

fn lifecycle_multiplier_for_frontmatter(head: &str, today_ymd: &str) -> f64 {
    let mut lines = head.lines();
    if lines.next().map(str::trim) != Some("---") {
        return 1.0;
    }
    let mut mult: f64 = 1.0;
    for line in lines.take(30) {
        let trimmed = line.trim();
        if trimmed == "---" {
            break;
        }
        let Some((k, v)) = trimmed.split_once(':') else {
            continue;
        };
        let key = k.trim().to_ascii_lowercase();
        let val = v
            .trim()
            .trim_matches('"')
            .trim_matches('\'')
            .to_ascii_lowercase();
        if key == "status" {
            if matches!(val.as_str(), "deprecated" | "archived" | "obsolete" | "retired") {
                mult = mult.min(0.25);
            } else if val == "draft" {
                mult = mult.min(0.75);
            }
        } else if key == "confidence" && val == "low" {
            mult = mult.min(0.75);
        } else if (key == "effective_to" || key == "valid_until") && val.len() >= 10 {
            let date_part = &val[..10];
            if date_part.as_bytes().get(4) == Some(&b'-')
                && date_part.as_bytes().get(7) == Some(&b'-')
                && date_part < today_ymd
            {
                mult = mult.min(0.35);
            }
        }
    }
    mult
}

fn apply_lifecycle_metadata_rerank(
    project_path: &Path,
    query: &str,
    candidates: &mut [ChunkCandidate],
) {
    if candidates.is_empty() || query_requests_historical_content(query) {
        return;
    }
    let today_ymd = chrono::Local::now().format("%Y-%m-%d").to_string();
    let mut cache: std::collections::HashMap<String, f64> = std::collections::HashMap::new();
    let mut any_changed = false;

    for cand in candidates.iter_mut() {
        let mult = *cache.entry(cand.path.clone()).or_insert_with(|| {
            let abs = project_path.join(&cand.path);
            let Ok(file) = std::fs::File::open(&abs) else {
                return 1.0;
            };
            use std::io::Read;
            let mut buf = Vec::with_capacity(1024);
            let _ = file.take(1024).read_to_end(&mut buf);
            let head = String::from_utf8_lossy(&buf);
            lifecycle_multiplier_for_frontmatter(&head, &today_ymd)
        });
        if (mult - 1.0).abs() > f64::EPSILON {
            cand.score *= mult;
            any_changed = true;
        }
    }

    if any_changed {
        candidates.sort_by(|a, b| {
            b.score
                .partial_cmp(&a.score)
                .unwrap_or(std::cmp::Ordering::Equal)
        });
    }
}

/// Load decayed attention re-ranking boosts for candidate document paths.
pub fn load_attention_boosts(
    project_path: &Path,
    paths: &[String],
) -> std::collections::HashMap<String, f64> {
    let cfg = load_config(project_path);
    if !cfg.attention_rerank_enabled || paths.is_empty() {
        return std::collections::HashMap::new();
    }
    let Ok(store) = get_or_open_store(project_path) else {
        return std::collections::HashMap::new();
    };
    store
        .with_conn(|conn| Ok(attention::load_attention_boosts(conn, paths, cfg.attention_boost_weight)))
        .unwrap_or_default()
}

#[derive(Default)]
struct AdaptiveGovTracker {
    last_run_at: Option<Instant>,
    signal_score: usize,
    gap_hits: std::collections::HashMap<String, usize>,
}

static ADAPTIVE_GOV_STATE: std::sync::OnceLock<std::sync::Mutex<std::collections::HashMap<String, AdaptiveGovTracker>>> =
    std::sync::OnceLock::new();

fn should_trigger_adaptive_governance(
    project_key: &str,
    query: &str,
    hit_count: usize,
    top_score: f64,
    max_hop: usize,
    min_gap_queries: usize,
) -> Option<&'static str> {
    let norm_q = query.trim().to_lowercase();
    if norm_q.chars().count() < 2 {
        return None;
    }
    let map_lock = ADAPTIVE_GOV_STATE.get_or_init(|| std::sync::Mutex::new(std::collections::HashMap::new()));
    let Ok(mut map) = map_lock.lock() else {
        return None;
    };
    let tracker = map.entry(project_key.to_string()).or_default();
    let elapsed_secs = tracker
        .last_run_at
        .map(|t| t.elapsed().as_secs())
        .unwrap_or(u64::MAX);

    let is_gap = hit_count == 0 || top_score < 0.35;
    if is_gap {
        let cnt = tracker.gap_hits.entry(norm_q).or_insert(0);
        *cnt += 1;
        tracker.signal_score += 3;
        // Signal A: Repeated knowledge gap triggers promptly (90s anti-thrash floor)
        if *cnt >= min_gap_queries.max(2) && elapsed_secs >= 90 {
            tracker.last_run_at = Some(Instant::now());
            tracker.signal_score = 0;
            tracker.gap_hits.clear();
            return Some("knowledge-gap");
        }
    } else if hit_count >= 2 || max_hop >= 1 {
        // Signal B: Multi-doc co-retrieval / multi-hop structural signal
        tracker.signal_score += 2;
    }

    // Signal C: Accumulated structural/attention drift + 5-min anti-thrash cooldown
    if tracker.signal_score >= 6 && elapsed_secs >= 300 {
        tracker.last_run_at = Some(Instant::now());
        tracker.signal_score = 0;
        return Some("structural-signal");
    }

    // Fallback safety sweep after 30 minutes if any meaningful signal accumulated
    if tracker.signal_score >= 2 && elapsed_secs >= 1800 {
        tracker.last_run_at = Some(Instant::now());
        tracker.signal_score = 0;
        return Some("periodic-drift");
    }

    None
}

/// Record search telemetry & co-retrieval edges; adaptively triggers governance
/// based on real signals (knowledge gaps, cross-document co-retrieval, attention drift)
/// with anti-thrash cooldown instead of a rigid fixed-count schedule.
pub fn record_search_attention(
    project_path: &Path,
    query: &str,
    hit_paths: &[String],
    top_score: f64,
    used_jev: bool,
    max_hop: usize,
) {
    let cfg = load_config(project_path);
    let Ok(store) = get_or_open_store(project_path) else {
        return;
    };
    let _ = store.with_conn_mut(|conn| {
        attention::record_search_event(conn, query, hit_paths, top_score, used_jev, max_hop)
    });
    if !cfg.auto_governance_enabled {
        return;
    }
    let key = project_path
        .to_string_lossy()
        .replace('\\', "/")
        .trim_end_matches('/')
        .to_string();
    if let Some(reason) = should_trigger_adaptive_governance(
        &key,
        query,
        hit_paths.len(),
        top_score,
        max_hop,
        cfg.governance_min_gap_queries,
    ) {
        eprintln!("[SAG2 Governance] adaptive trigger fired ({reason}) for query={query:?}");
        if cfg.auto_pilot_enabled {
            if let Err(err) = autopilot::run_autopilot_once(project_path) {
                eprintln!("[SAG2 Auto-Pilot] adaptive cycle failed: {err}");
            }
        } else if let Err(err) = governance::run_governance_cycle(project_path, &store, &cfg, None) {
            eprintln!("[SAG2 Governance] adaptive cycle failed: {err}");
        }
    }
}

/// Record an explicit user click / open on a search result.
pub fn record_attention_click(
    project_path: &Path,
    rel_or_abs_path: &str,
    query: Option<&str>,
    dwell_ms: Option<u64>,
) -> Result<(), String> {
    let store = get_or_open_store(project_path)?;
    let proj_norm = project_path.to_string_lossy().replace('\\', "/");
    let path_norm = rel_or_abs_path.replace('\\', "/");
    let rel = path_norm
        .strip_prefix(&format!("{}/", proj_norm.trim_end_matches('/')))
        .unwrap_or(&path_norm)
        .trim_start_matches('/');
    store.with_conn_mut(|conn| attention::record_click_event(conn, rel, query, dwell_ms))
}

/// Return the live Attention & Dynamic Governance report for a project.
pub fn get_attention_report(project_path: &Path) -> Result<governance::SagAttentionReport, String> {
    let cfg = load_config(project_path);
    let store = get_or_open_store(project_path)?;
    governance::build_attention_report(&store, &cfg)
}

/// Run a full Search-Driven Dynamic Governance cycle on demand.
pub fn run_governance(
    project_path: &Path,
    auto_apply_links: Option<bool>,
) -> Result<governance::SagGovernanceRunResult, String> {
    let cfg = load_config(project_path);
    let store = get_or_open_store(project_path)?;
    governance::run_governance_cycle(project_path, &store, &cfg, auto_apply_links)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn tmp_dir(tag: &str) -> PathBuf {
        let p = std::env::temp_dir().join(format!(
            "llm_wiki_sag2_test_{tag}_{}",
            uuid::Uuid::new_v4()
        ));
        fs::create_dir_all(p.join("wiki/concepts")).unwrap();
        fs::create_dir_all(p.join("raw/sources")).unwrap();
        p
    }

    #[tokio::test]
    async fn sag2_indexes_and_retrieves_multihop_bridge_evidence() {
        let root = tmp_dir("multihop");
        fs::write(
            root.join("wiki/concepts/alpha.md"),
            "---\ntitle: 量子芯片项目\n---\n# 量子芯片项目\n\n本项目核心采用超导工艺代号 Qubit-X9 进行低温封装测试。",
        )
        .unwrap();
        fs::write(
            root.join("wiki/concepts/beta.md"),
            "---\ntitle: Qubit-X9 封装规范\n---\n# Qubit-X9 封装规范\n\nQubit-X9 的目标运行温度为 15 mK，采用稀释制冷机方案。",
        )
        .unwrap();
        fs::write(
            root.join("wiki/concepts/unrelated.md"),
            "---\ntitle: 烹饪笔记\n---\n# 烹饪笔记\n\n红烧肉需要冰糖和生抽。",
        )
        .unwrap();

        let cfg = SagSearchConfig {
            max_hops: 1,
            jev_enabled: false,
            ..Default::default()
        };
        let out = search_project_sag2(&root, "量子芯片项目 运行温度", Some(cfg))
            .await
            .unwrap();
        assert!(!out.candidates.is_empty());
        assert!(out.candidates.iter().any(|c| c.path.contains("alpha.md")));
        assert!(out.candidates.iter().any(|c| c.path.contains("beta.md")));
        assert!(!out.candidates.iter().any(|c| c.path.contains("unrelated.md")));
        let _ = fs::remove_dir_all(root);
    }

    #[test]
    fn autopilot_only_extracts_new_or_changed_sources() {
        let root = tmp_dir("autopilot_incremental");
        let sources = root.join("raw/sources");
        fs::create_dir_all(&sources).unwrap();
        let report = "# Report\n\nThe source describes the timeline, decisions and outcomes of a project.";
        fs::write(sources.join("report.md"), report).unwrap();
        fs::write(sources.join("report.mobile-conflict.md"), report).unwrap();
        fs::write(sources.join("attention-digest.md"), report).unwrap();

        assert_eq!(autopilot::run_autopilot_once(&root).unwrap().extracted_files, 1);
        assert_eq!(autopilot::run_autopilot_once(&root).unwrap().extracted_files, 0);
    }

    #[tokio::test]
    async fn sag2_incremental_upsert_and_delete_keep_index_synced() {
        let root = tmp_dir("incremental");
        let file = root.join("wiki/concepts/dynamic.md");
        fs::write(&file, "# Dynamic\n\n初始关键字 alpha_token_991。").unwrap();
        let out1 = search_project_sag2(&root, "alpha_token_991", None)
            .await
            .unwrap();
        assert_eq!(out1.candidates.len(), 1);

        fs::write(&file, "# Dynamic\n\n更新后关键字 beta_token_882。").unwrap();
        notify_file_written(&file);
        let out2 = search_project_sag2(&root, "alpha_token_991", None)
            .await
            .unwrap();
        assert!(out2.candidates.is_empty());
        let out3 = search_project_sag2(&root, "beta_token_882", None)
            .await
            .unwrap();
        assert_eq!(out3.candidates.len(), 1);

        fs::remove_file(&file).unwrap();
        notify_file_deleted(&file);
        let out4 = search_project_sag2(&root, "beta_token_882", None)
            .await
            .unwrap();
        assert!(out4.candidates.is_empty());
        let _ = fs::remove_dir_all(root);
    }

    #[tokio::test]
    async fn attention_drives_gap_reviews_and_hebbian_autolinking() {
        let root = tmp_dir("attention_gov");
        fs::write(
            root.join("wiki/concepts/a.md"),
            "---\ntitle: 稀疏注意力\n---\n# 稀疏注意力\n\n稀疏注意力降低长上下文显存占用。",
        ).unwrap();
        fs::write(
            root.join("wiki/concepts/b.md"),
            "---\ntitle: KV Cache 压缩\n---\n# KV Cache 压缩\n\nKV Cache 压缩与稀疏注意力协同加速推理。",
        ).unwrap();
        let _ = search_project_sag2(&root, "稀疏注意力", None).await.unwrap();
        // Simulate repeated zero-hit gap query
        record_search_attention(&root, "量子纠错表面码", &[], 0.0, false, 0);
        record_search_attention(&root, "量子纠错表面码", &[], 0.0, false, 0);
        // Simulate repeated co-retrieval of a.md and b.md
        let pair = vec!["wiki/concepts/a.md".to_string(), "wiki/concepts/b.md".to_string()];
        for _ in 0..3 {
            record_search_attention(&root, "稀疏注意力 推理加速", &pair, 25.0, false, 1);
        }
        let res = run_governance(&root, Some(true)).unwrap();
        assert!(res.gap_reviews_added >= 1, "expected missing-page gap review");
        assert!(res.links_auto_applied >= 1, "expected Hebbian auto-link applied");
        assert!(res.digest_written, "expected attention-digest.md written");
        let a_after = fs::read_to_string(root.join("wiki/concepts/a.md")).unwrap();
        assert!(a_after.contains("## Related (Attention-Discovered)"));
        assert!(a_after.contains("[[b|KV Cache 压缩]]"));
        let _ = fs::remove_dir_all(root);
    }

    #[tokio::test]
    async fn progressive_extraction_and_attention_rule_evolution_loop() {
        let root = tmp_dir("prog_extract");
        // Simulate a large raw source document with buried specialized details
        let big_source = root.join("raw/sources/quantum_handbook.md");
        let filler = "这是常规背景说明段落，介绍一般实验室管理流程与安全规范。\n\n".repeat(80);
        let body = format!(
            "# 量子工程手册\n\n## 概述\n\n核心目标是构建可扩展超导量子处理器。\n\n## 常规流程\n\n{filler}\n## 低温封装细节\n\n稀释制冷机在 15 mK 条件下维持表面码逻辑比特相干时间超过 200 微秒。采用多层磁屏蔽抑制环境噪声。\n"
        );
        fs::write(&big_source, &body).unwrap();
        // 1. Upload triggers default summary extraction -> raw/extracted/<theme>/ + wiki/extracted/<theme>/ + FTS5
        on_source_file_added(&big_source);
        assert!(root.join("raw/extracted/综合概览/quantum_handbook__default-summary.md").is_file());
        assert!(root.join("wiki/extracted/综合概览/quantum_handbook__default-summary.md").is_file());
        // 2. Repeated searches for a specialized topic drive automatic rule evolution & re-extraction
        record_search_attention(&root, "稀释制冷机 表面码", &[], 0.0, false, 0);
        record_search_attention(&root, "稀释制冷机 表面码", &[], 0.0, false, 0);
        let gov = run_governance(&root, Some(false)).unwrap();
        assert!(gov.evolved_rules_count >= 1, "expected attention-evolved extraction rule");
        assert!(gov.reextracted_files_count >= 1, "expected focused re-extraction artifact");
        let art = &gov.evolved_extraction.artifacts[0];
        assert!(!art.theme.is_empty(), "expected non-empty extraction theme");
        assert!(art.extracted_path.starts_with(&format!("raw/extracted/{}/quantum_handbook__attn-", art.theme)));
        assert!(art.wiki_path.as_deref().is_some_and(|w| w.starts_with(&format!("wiki/extracted/{}/", art.theme))));
        // 3. Re-extracted & compiled content is immediately searchable via SAG2
        let out = search_project_sag2(&root, "稀释制冷机 表面码", None).await.unwrap();
        assert!(out.candidates.iter().any(|c| c.path.contains("quantum_handbook__attn-")));
        let _ = fs::remove_dir_all(root);
    }

    #[tokio::test]
    async fn volume_threshold_synthesizes_scoped_rule_for_related_sources() {
        let root = tmp_dir("vol_scope");
        let fin_dir = root.join("raw/sources/finance");
        let cook_dir = root.join("raw/sources/cooking");
        fs::create_dir_all(&fin_dir).unwrap();
        fs::create_dir_all(&cook_dir).unwrap();
        // Add 1 unrelated file in cooking/
        let cook_file = cook_dir.join("noodles.md");
        fs::write(&cook_file, "# 阳春面\n\n面条煮沸三分钟即可出锅。").unwrap();
        on_source_file_added(&cook_file);
        // Add 5 small raw source files in finance/ to trigger default volume threshold (5)
        let mut batch = Vec::new();
        for i in 1..=5 {
            let f = fin_dir.join(format!("q{i}_report.md"));
            fs::write(
                &f,
                format!("# 第{i}季度财报\n\n## 营收与毛利率\n\n本季度云业务营收同比增长 2{i}%，自由现金流保持稳健。\n"),
            ).unwrap();
            batch.push(f.to_string_lossy().to_string());
        }
        on_source_batch_added(&batch);
        // Verify a volume-auto scoped rule was synthesized strictly for raw/sources/finance/
        let rules = list_extraction_rules(&root);
        let scope_rule = rules
            .iter()
            .find(|r| r.origin == "volume-auto" && r.source_filter.iter().any(|s| s == "raw/sources/finance/"))
            .expect("expected volume-auto scoped rule for raw/sources/finance/");
        // Verify finance files got scoped extracts & compiled wiki pages under theme folder, while cooking did not
        let theme = scope_rule.theme_folder();
        assert_eq!(theme, "finance");
        assert!(root.join(format!("raw/extracted/{theme}/q1_report__{}.md", scope_rule.id)).is_file());
        assert!(root.join(format!("wiki/extracted/{theme}/q1_report__{}.md", scope_rule.id)).is_file());
        assert!(!root.join(format!("raw/extracted/{theme}/noodles__{}.md", scope_rule.id)).is_file());
        let _ = fs::remove_dir_all(root);
    }

    #[test]
    fn legacy_flat_extracted_files_migrate_into_theme_folders() {
        let root = tmp_dir("legacy_flat_extract");
        fs::create_dir_all(root.join("raw/extracted")).unwrap();
        fs::create_dir_all(root.join("wiki/extracted")).unwrap();
        let flat_raw = root.join("raw/extracted/sample__default-summary.md");
        let flat_wiki = root.join("wiki/extracted/sample__default-summary.md");
        fs::write(&flat_raw, "# Sample\n\nLegacy flat extract.").unwrap();
        fs::write(&flat_wiki, "# Sample\n\nLegacy flat wiki extract.").unwrap();

        let store = store::SagIndexStore::open(&root).unwrap();
        let moved = extractor::migrate_legacy_flat_extracted(&root, &store);
        assert_eq!(moved, 2);
        assert!(!flat_raw.exists());
        assert!(!flat_wiki.exists());
        assert!(root.join("raw/extracted/综合概览/sample__default-summary.md").is_file());
        assert!(root.join("wiki/extracted/综合概览/sample__default-summary.md").is_file());
        let _ = fs::remove_dir_all(root);
    }
}
