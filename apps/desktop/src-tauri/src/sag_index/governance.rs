//! Search-Driven Dynamic Knowledge Governance Engine ("All Your Attention Is Your Need").
//!
//! Turns accumulated search & click attention into concrete, self-evolving governance actions:
//! 1. **Knowledge Gap → Review Queue**: Repeated zero/low-hit queries automatically generate
//!    deduplicated `missing-page` Review items in `.llm-wiki/review.json` with Deep Research triggers.
//! 2. **Hebbian Auto-Linking**: Wiki pages repeatedly co-retrieved/co-clicked together without
//!    an explicit link either emit a `suggestion` Review item OR safely inject a `[[wikilink]]`
//!    under `## Related (Attention-Discovered)` (with `file_history` backup + instant FTS5 sync).
//! 3. **Hot Raw-Source Promotion**: Uncompiled files in `raw/sources/` that attract real search
//!    attention are prioritized into the Review Queue for compilation into structured `wiki/` pages.
//! 4. **Living Attention Digest**: Optional auto-maintained `wiki/attention-digest.md` summarizing
//!    hot focus topics, blind spots, emerging connections, and cold isolated pages.

use std::fs;
use std::path::Path;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

use super::attention::{
    self, ColdPageCandidate, EmergingLinkCandidate, HotDocumentStat, QueryGapCandidate,
};
use super::extractor::{self, EvolvedExtractionSummary};
use super::store::SagIndexStore;
use super::types::SagSearchConfig;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GovernanceTopic {
    pub term: String,
    pub count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SagAttentionReport {
    pub total_queries: usize,
    pub total_clicks: usize,
    pub hot_topics: Vec<GovernanceTopic>,
    pub hot_wiki_pages: Vec<HotDocumentStat>,
    pub hot_raw_sources: Vec<HotDocumentStat>,
    pub knowledge_gaps: Vec<QueryGapCandidate>,
    pub emerging_links: Vec<EmergingLinkCandidate>,
    pub cold_pages: Vec<ColdPageCandidate>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SagGovernanceRunResult {
    pub reviews_added: usize,
    pub gap_reviews_added: usize,
    pub source_promotion_reviews_added: usize,
    pub link_suggestions_added: usize,
    pub links_auto_applied: usize,
    pub evolved_rules_count: usize,
    pub reextracted_files_count: usize,
    pub evolved_extraction: EvolvedExtractionSummary,
    pub digest_written: bool,
    pub report: SagAttentionReport,
}

/// Deterministic FNV-1a 32-bit review ID matching `src/stores/review-store.ts::reviewIdFor`.
fn stable_review_id(review_type: &str, title: &str) -> String {
    let norm_title: String = title
        .trim()
        .to_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ");
    let key = format!("{review_type}::{norm_title}");
    let mut h: u32 = 0x811c_9dc5;
    for byte in key.encode_utf16() {
        h ^= (byte & 0xff) as u32;
        h = h.wrapping_mul(0x0100_0193);
    }
    format!("review-{h:08x}")
}

/// Build a structured Attention & Governance Report from `.llm-wiki/fast_index.sqlite`.
pub fn build_attention_report(
    store: &SagIndexStore,
    cfg: &SagSearchConfig,
) -> Result<SagAttentionReport, String> {
    store.with_conn(|conn| {
        let (total_queries, total_clicks, topic_map) = attention::query_attention_totals(conn);
        let mut hot_topics: Vec<GovernanceTopic> = topic_map
            .into_iter()
            .map(|(term, count)| GovernanceTopic { term, count })
            .collect();
        hot_topics.sort_by(|a, b| b.count.cmp(&a.count).then_with(|| a.term.cmp(&b.term)));
        hot_topics.truncate(15);

        let all_hot = attention::query_hot_documents(conn, 25);
        let hot_wiki_pages: Vec<HotDocumentStat> = all_hot
            .iter()
            .filter(|d| d.source_kind == "wiki")
            .take(12)
            .cloned()
            .collect();
        let hot_raw_sources: Vec<HotDocumentStat> = all_hot
            .iter()
            .filter(|d| d.source_kind == "source")
            .take(10)
            .cloned()
            .collect();

        let knowledge_gaps = attention::query_knowledge_gaps(
            conn,
            cfg.governance_min_gap_queries.max(2),
            12.0,
            10,
        );
        let emerging_links = attention::query_emerging_links(
            conn,
            cfg.governance_min_cooccurrence.max(2),
            1.5,
            10,
        );
        let cold_pages = attention::query_cold_pages(conn, 15);

        Ok(SagAttentionReport {
            total_queries,
            total_clicks,
            hot_topics,
            hot_wiki_pages,
            hot_raw_sources,
            knowledge_gaps,
            emerging_links,
            cold_pages,
        })
    })
}

/// Execute one full dynamic governance cycle driven by accumulated search attention.
pub fn run_governance_cycle(
    project_path: &Path,
    store: &SagIndexStore,
    cfg: &SagSearchConfig,
    auto_apply_links_override: Option<bool>,
) -> Result<SagGovernanceRunResult, String> {
    let report = build_attention_report(store, cfg)?;
    let auto_apply_links = auto_apply_links_override.unwrap_or(cfg.governance_auto_apply_links);

    let review_path = project_path.join(".llm-wiki").join("review.json");
    let mut reviews: Vec<Value> = fs::read_to_string(&review_path)
        .ok()
        .and_then(|raw| serde_json::from_str::<Vec<Value>>(&raw).ok())
        .unwrap_or_default();

    let mut existing_ids: std::collections::HashSet<String> = reviews
        .iter()
        .filter_map(|v| v.get("id").and_then(Value::as_str).map(ToOwned::to_owned))
        .collect();

    let now_ms = attention::now_secs() * 1000;
    let mut gap_reviews_added = 0usize;
    let mut source_promotion_reviews_added = 0usize;
    let mut link_suggestions_added = 0usize;
    let mut links_auto_applied = 0usize;

    // 1. Knowledge Gaps → `missing-page` Review Items with Deep Research queries
    for gap in &report.knowledge_gaps {
        let title = format!("补充知识盲区：{}", gap.sample_query);
        let id = stable_review_id("missing-page", &title);
        if existing_ids.insert(id.clone()) {
            reviews.push(json!({
                "id": id,
                "type": "missing-page",
                "title": title,
                "description": format!(
                    "近期被搜索 {} 次，但平均仅命中 {:.1} 篇文档（最高分 {:.1}）。建议发起 Deep Research 或新建词条补齐该主题。",
                    gap.search_count, gap.avg_hits, gap.max_top_score
                ),
                "searchQueries": [gap.sample_query],
                "options": [
                    { "label": "Deep Research", "action": "deep-research" },
                    { "label": "Create Page", "action": "create-page" },
                    { "label": "Skip", "action": "skip" }
                ],
                "resolved": false,
                "createdAt": now_ms,
                "origin": "sag-attention-governance"
            }));
            gap_reviews_added += 1;
        }
    }

    // 2. Hot Raw Sources → Prioritize compiling high-attention raw/sources/ into wiki/
    for src in &report.hot_raw_sources {
        if src.impression_count < 2 && src.click_count == 0 {
            continue;
        }
        let title = format!("提炼高频原始资料：{}", src.title);
        let id = stable_review_id("suggestion", &title);
        if existing_ids.insert(id.clone()) {
            reviews.push(json!({
                "id": id,
                "type": "suggestion",
                "title": title,
                "description": format!(
                    "原始文件 `{}` 已被检索命中 {} 次（点击 {} 次，当前注意力热度 {:.2}），建议将其编译提炼为结构化 Wiki 页面并建立知识图谱关联。",
                    src.path, src.impression_count, src.click_count, src.heat
                ),
                "sourcePath": src.path,
                "options": [
                    { "label": "Create Page", "action": "create-page" },
                    { "label": "Skip", "action": "skip" }
                ],
                "resolved": false,
                "createdAt": now_ms,
                "origin": "sag-attention-governance"
            }));
            source_promotion_reviews_added += 1;
        }
    }

    // 3. Hebbian Co-Retrieval Emerging Links → Auto-Heal Wikilink OR Review Suggestion
    for edge in &report.emerging_links {
        if auto_apply_links {
            if append_attention_wikilink(project_path, &edge.path_a, &edge.title_b, &edge.path_b)
                .is_ok_and(|changed| changed)
            {
                let abs_a = project_path.join(&edge.path_a);
                let _ = store.upsert_single_file(project_path, &abs_a);
                links_auto_applied += 1;
                continue;
            }
        }
        let title = format!("建立注意力关联：{} ↔ {}", edge.title_a, edge.title_b);
        let id = stable_review_id("suggestion", &title);
        if existing_ids.insert(id.clone()) {
            let queries_preview = if edge.shared_queries.is_empty() {
                String::new()
            } else {
                format!("（共同触发查询：{}）", edge.shared_queries.join("、"))
            };
            reviews.push(json!({
                "id": id,
                "type": "suggestion",
                "title": title,
                "description": format!(
                    "`{}` 与 `{}` 在搜索中被共同召回 {} 次（赫布关联强度 {:.2}）{}，但知识图谱中尚无双向链接。建议补充 [[wikilink]]。",
                    edge.path_a, edge.path_b, edge.hit_count, edge.weight, queries_preview
                ),
                "affectedPages": [edge.path_a, edge.path_b],
                "options": [
                    { "label": "Create Page", "action": "create-page" },
                    { "label": "Skip", "action": "skip" }
                ],
                "resolved": false,
                "createdAt": now_ms,
                "origin": "sag-attention-governance"
            }));
            link_suggestions_added += 1;
        }
    }

    let reviews_added = gap_reviews_added + source_promotion_reviews_added + link_suggestions_added;
    if reviews_added > 0 {
        if let Some(parent) = review_path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        let serialized = serde_json::to_string_pretty(&reviews)
            .map_err(|e| format!("Failed to serialize review.json: {e}"))?;
        fs::write(&review_path, serialized)
            .map_err(|e| format!("Failed to write review.json: {e}"))?;
    }

    // 4. Universal Default Extraction Backfill + Volume-Scoped & Attention-Driven Rule Evolution
    let mut evolved_extraction = EvolvedExtractionSummary::default();
    if cfg.auto_extract_on_upload {
        if let Ok(backfilled) = extractor::ensure_all_sources_default_extracted(project_path, store) {
            evolved_extraction.artifacts.extend(backfilled);
        }
    }
    if cfg.auto_evolve_extraction_rules {
        if let Ok(vol) = extractor::evolve_rules_from_volume(
            project_path,
            store,
            cfg.auto_rule_volume_threshold,
        ) {
            evolved_extraction.rules_created.extend(vol.rules_created);
            evolved_extraction.artifacts.extend(vol.artifacts);
        }
        if let Ok(attn) = extractor::evolve_rules_from_attention(project_path, store, &report) {
            evolved_extraction.rules_created.extend(attn.rules_created);
            evolved_extraction.artifacts.extend(attn.artifacts);
        }
    }
    let evolved_rules_count = evolved_extraction.rules_created.len();
    let reextracted_files_count = evolved_extraction.artifacts.len();

    // 5. Write living `wiki/attention-digest.md` if enabled and there is real telemetry.
    let digest_written = if cfg.governance_write_digest && report.total_queries > 0 {
        write_attention_digest(project_path, &report, &evolved_extraction).is_ok()
    } else {
        false
    };

    Ok(SagGovernanceRunResult {
        reviews_added,
        gap_reviews_added,
        source_promotion_reviews_added,
        link_suggestions_added,
        links_auto_applied,
        evolved_rules_count,
        reextracted_files_count,
        evolved_extraction,
        digest_written,
        report,
    })
}

/// Safely append an attention-discovered `[[target]]` wikilink into a Markdown page
/// under `## Related (Attention-Discovered)` after recording a file history baseline.
fn append_attention_wikilink(
    project_path: &Path,
    source_rel: &str,
    target_title: &str,
    target_rel: &str,
) -> Result<bool, String> {
    let abs = project_path.join(source_rel);
    if !abs.is_file() {
        return Ok(false);
    }
    let content = fs::read_to_string(&abs)
        .map_err(|e| format!("Failed to read {source_rel}: {e}"))?;
    let target_stem = Path::new(target_rel)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or(target_title);
    let wikilink = if target_stem.eq_ignore_ascii_case(target_title) {
        format!("[[{target_title}]]")
    } else {
        format!("[[{target_stem}|{target_title}]]")
    };
    if content.contains(&format!("[[{target_stem}"))
        || content.contains(&format!("[[{target_title}"))
    {
        return Ok(false);
    }

    crate::commands::file_history::record_file_version(
        &abs,
        "baseline",
        "before.sag.attention_autolink",
    );

    let section_header = "## Related (Attention-Discovered)";
    let updated = if content.contains(section_header) {
        format!("{}\n- {wikilink}\n", content.trim_end())
    } else {
        format!("{}\n\n{section_header}\n\n- {wikilink}\n", content.trim_end())
    };
    fs::write(&abs, updated)
        .map_err(|e| format!("Failed to write auto-link into {source_rel}: {e}"))?;
    crate::commands::file_history::record_file_version(
        &abs,
        "ai",
        "sag.attention_autolink",
    );
    Ok(true)
}

fn write_attention_digest(
    project_path: &Path,
    report: &SagAttentionReport,
    evolved: &EvolvedExtractionSummary,
) -> Result<(), String> {
    let wiki_dir = project_path.join("wiki");
    if !wiki_dir.is_dir() {
        return Ok(());
    }
    let mut md = String::new();
    md.push_str("---\ntitle: Attention Digest (动态治理简报)\ntype: synthesis\nauto_generated: true\n---\n\n");
    md.push_str("# Attention Digest — 搜索驱动的知识库动态治理\n\n");
    md.push_str(&format!(
        "- 累计检索次数：**{}** | 累计深度点击：**{}**\n\n",
        report.total_queries, report.total_clicks
    ));

    if !report.hot_topics.is_empty() {
        md.push_str("## 当前注意力焦点\n\n");
        let topics: Vec<String> = report
            .hot_topics
            .iter()
            .take(10)
            .map(|t| format!("`{}` ({})", t.term, t.count))
            .collect();
        md.push_str(&topics.join(" · "));
        md.push_str("\n\n");
    }

    if !report.hot_wiki_pages.is_empty() {
        md.push_str("## 高频核心 Wiki 页面\n\n");
        for doc in report.hot_wiki_pages.iter().take(8) {
            let stem = Path::new(&doc.path)
                .file_stem()
                .and_then(|s| s.to_str())
                .unwrap_or(&doc.title);
            md.push_str(&format!(
                "- [[{}|{}]] — 热度 {:.2}（命中 {} 次，点击 {} 次）\n",
                stem, doc.title, doc.heat, doc.impression_count, doc.click_count
            ));
        }
        md.push('\n');
    }

    if !report.knowledge_gaps.is_empty() {
        md.push_str("## 知识盲区（高频低命中查询）\n\n");
        for gap in &report.knowledge_gaps {
            md.push_str(&format!(
                "- **{}** — 搜索 {} 次，平均命中 {:.1} 篇\n",
                gap.sample_query, gap.search_count, gap.avg_hits
            ));
        }
        md.push('\n');
    }

    if !report.emerging_links.is_empty() {
        md.push_str("## 注意力发现的潜在关联\n\n");
        for edge in &report.emerging_links {
            md.push_str(&format!(
                "- **{}** ↔ **{}**（共同召回 {} 次，强度 {:.2}）\n",
                edge.title_a, edge.title_b, edge.hit_count, edge.weight
            ));
        }
        md.push('\n');
    }

    if !report.cold_pages.is_empty() {
        md.push_str("## 冷寂孤岛页面（零检索关注）\n\n");
        for cold in report.cold_pages.iter().take(10) {
            md.push_str(&format!(
                "- `{}`（出链 {} 条）\n",
                cold.path, cold.outgoing_links
            ));
        }
        md.push('\n');
    }

    if !evolved.rules_created.is_empty() || !evolved.artifacts.is_empty() {
        md.push_str("## 注意力演化提取规则与自动重提取结果\n\n");
        for rule in &evolved.rules_created {
            md.push_str(&format!(
                "- **新规则 `{}`**：{}（聚焦词：{}）\n",
                rule.id,
                rule.name,
                rule.focus_keywords.join("、")
            ));
        }
        for art in &evolved.artifacts {
            md.push_str(&format!(
                "- `{}` → `{}`{}",
                art.source_path,
                art.extracted_path,
                art.wiki_path
                    .as_ref()
                    .map(|w| format!(" → 已编译 Wiki `{w}`\n"))
                    .unwrap_or_else(|| "\n".to_string())
            ));
        }
        md.push('\n');
    }

    fs::write(wiki_dir.join("attention-digest.md"), md)
        .map_err(|e| format!("Failed to write wiki/attention-digest.md: {e}"))
}
