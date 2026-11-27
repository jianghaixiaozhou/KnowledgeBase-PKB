//! Progressive Rule-Based Source Extractor & Attention-Evolved Re-Extraction Engine.
//!
//! Workflow:
//! 1. **Upload → Default Extraction**: When a (potentially huge) raw source file arrives in
//!    `raw/sources/`, immediately extract a compact, high-signal Markdown overview into
//!    `raw/extracted/<stem>__default-summary.md` (zero LLM cost, millisecond speed), optionally
//!    compile it into `wiki/extracted/<stem>__default-summary.md`, and index both into FTS5.
//! 2. **User / Attention Rules**: Custom rules live in `.llm-wiki/extraction-rules.json`.
//!    As the user searches the knowledge base, `evolve_rules_from_attention` detects recurring
//!    attention topics and knowledge gaps, synthesizes new `origin: "attention-auto"` rules,
//!    automatically re-extracts matching `raw/sources/` files into `raw/extracted/`, compiles
//!    them into `wiki/extracted/` with `[[wikilinks]]`, and updates SQLite FTS5 immediately.

use std::collections::{BTreeSet, HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use walkdir::WalkDir;

use super::attention;
use super::governance::SagAttentionReport;
use super::store::SagIndexStore;
use super::text;

const RULES_FILENAME: &str = "extraction-rules.json";
const MAX_SOURCE_SCAN: usize = 5_000;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractionRule {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    /// `"default"` | `"user"` | `"attention-auto"` | `"volume-auto"`
    #[serde(default = "default_origin")]
    pub origin: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    /// Focus keywords/phrases; empty means general structural summary mode.
    #[serde(default)]
    pub focus_keywords: Vec<String>,
    /// Optional heading substring filters (case-insensitive).
    #[serde(default)]
    pub section_patterns: Vec<String>,
    #[serde(default = "default_true")]
    pub include_headings: bool,
    #[serde(default = "default_true")]
    pub include_tables: bool,
    #[serde(default = "default_true")]
    pub include_metrics_lines: bool,
    /// Surrounding sentences retained before & after each keyword match.
    #[serde(default = "default_context_sentences")]
    pub context_sentences: usize,
    /// Character budget cap for the extracted Markdown output.
    #[serde(default = "default_max_output_chars")]
    pub max_output_chars: usize,
    /// Also compile/sync the extracted Markdown into `wiki/extracted/` as a Wiki page.
    #[serde(default = "default_true")]
    pub auto_compile_wiki: bool,
    /// Optional target source path substrings; empty applies to all files in `raw/sources/`.
    #[serde(default)]
    pub source_filter: Vec<String>,
    #[serde(default)]
    pub created_at: i64,
    #[serde(default)]
    pub updated_at: i64,
}

fn default_origin() -> String {
    "user".to_string()
}
fn default_true() -> bool {
    true
}
fn default_context_sentences() -> usize {
    2
}
fn default_max_output_chars() -> usize {
    8_000
}

impl ExtractionRule {
    pub fn default_summary() -> Self {
        let now = attention::now_secs();
        Self {
            id: "default-summary".to_string(),
            name: "默认结构概括提取".to_string(),
            description: "上传源文件后自动提取目录骨架、首段导读、关键结论/指标句与表格，零 LLM 成本实现大文件秒级提炼。".to_string(),
            origin: "default".to_string(),
            enabled: true,
            focus_keywords: Vec::new(),
            section_patterns: Vec::new(),
            include_headings: true,
            include_tables: true,
            include_metrics_lines: true,
            context_sentences: 2,
            max_output_chars: 8_000,
            auto_compile_wiki: true,
            source_filter: Vec::new(),
            created_at: now,
            updated_at: now,
        }
    }

    pub fn is_focused(&self) -> bool {
        !self.focus_keywords.is_empty() || !self.section_patterns.is_empty()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractionArtifact {
    pub source_path: String,
    pub extracted_path: String,
    pub wiki_path: Option<String>,
    pub rule_id: String,
    pub rule_name: String,
    pub original_chars: usize,
    pub extracted_chars: usize,
    pub matched_segments: usize,
    pub indexed: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BatchExtractionResult {
    pub rule_id: String,
    pub processed_sources: usize,
    pub artifacts: Vec<ExtractionArtifact>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EvolvedExtractionSummary {
    pub rules_created: Vec<ExtractionRule>,
    pub artifacts: Vec<ExtractionArtifact>,
}

fn rules_file_path(project_path: &Path) -> PathBuf {
    project_path.join(".llm-wiki").join(RULES_FILENAME)
}

/// Load all extraction rules for a project, always ensuring `default-summary` exists.
pub fn load_rules(project_path: &Path) -> Vec<ExtractionRule> {
    let path = rules_file_path(project_path);
    let mut rules: Vec<ExtractionRule> = fs::read_to_string(&path)
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default();
    if !rules.iter().any(|r| r.id == "default-summary") {
        rules.insert(0, ExtractionRule::default_summary());
    }
    rules
}

pub fn save_rules(project_path: &Path, rules: &[ExtractionRule]) -> Result<(), String> {
    let dir = project_path.join(".llm-wiki");
    fs::create_dir_all(&dir).map_err(|e| format!("Failed to create .llm-wiki dir: {e}"))?;
    let json = serde_json::to_string_pretty(rules)
        .map_err(|e| format!("Failed to serialize extraction rules: {e}"))?;
    fs::write(rules_file_path(project_path), json)
        .map_err(|e| format!("Failed to write extraction-rules.json: {e}"))
}

pub fn upsert_rule(project_path: &Path, mut rule: ExtractionRule) -> Result<ExtractionRule, String> {
    let now = attention::now_secs();
    if rule.id.trim().is_empty() {
        rule.id = slugify_id(&rule.name);
    }
    if rule.created_at == 0 {
        rule.created_at = now;
    }
    rule.updated_at = now;
    let mut rules = load_rules(project_path);
    if let Some(slot) = rules.iter_mut().find(|r| r.id == rule.id) {
        *slot = rule.clone();
    } else {
        rules.push(rule.clone());
    }
    save_rules(project_path, &rules)?;
    Ok(rule)
}

pub fn delete_rule(project_path: &Path, rule_id: &str) -> Result<bool, String> {
    if rule_id == "default-summary" {
        return Err("Cannot delete built-in default-summary rule".to_string());
    }
    let mut rules = load_rules(project_path);
    let before = rules.len();
    rules.retain(|r| r.id != rule_id);
    if rules.len() != before {
        save_rules(project_path, &rules)?;
        Ok(true)
    } else {
        Ok(false)
    }
}

fn slugify_id(input: &str) -> String {
    let mut out = String::new();
    for ch in input.chars() {
        if ch.is_ascii_alphanumeric() {
            out.push(ch.to_ascii_lowercase());
        } else if ch == '-' || ch == '_' || ch.is_whitespace() {
            if !out.ends_with('-') && !out.is_empty() {
                out.push('-');
            }
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        let hash = format!("{:x}", Sha256::digest(input.as_bytes()));
        format!("rule-{}", &hash[..8])
    } else {
        trimmed.chars().take(40).collect()
    }
}

fn safe_stem(path: &Path) -> String {
    let raw = path
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("source");
    let mut out = String::new();
    for ch in raw.chars() {
        if ch.is_alphanumeric() || ch == '-' || ch == '_' || ('\u{4e00}'..='\u{9fff}').contains(&ch) {
            out.push(ch);
        } else if ch.is_whitespace() || ch == '.' {
            if !out.ends_with('-') && !out.is_empty() {
                out.push('-');
            }
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        "source".to_string()
    } else {
        trimmed
    }
}

fn sha256_short(text: &str) -> String {
    let full = format!("{:x}", Sha256::digest(text.as_bytes()));
    full[..12].to_string()
}

fn split_sentences_vec(text: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut current = String::new();
    for ch in text.chars() {
        current.push(ch);
        if matches!(ch, '。' | '！' | '？' | '!' | '?' | '\n')
            || (ch == '.' && current.len() > 20)
        {
            let trimmed = current.trim();
            if !trimmed.is_empty() {
                out.push(trimmed.to_string());
            }
            current.clear();
        }
    }
    let tail = current.trim();
    if !tail.is_empty() {
        out.push(tail.to_string());
    }
    out
}

fn is_heading_line(line: &str) -> Option<(usize, String)> {
    let trimmed = line.trim();
    if trimmed.starts_with('#') {
        let hashes = trimmed.chars().take_while(|&c| c == '#').count();
        if hashes >= 1 && hashes <= 6 {
            let rest = trimmed[hashes..].trim().trim_end_matches('#').trim();
            if !rest.is_empty() {
                return Some((hashes, rest.to_string()));
            }
        }
    }
    // Common Chinese/numbered chapter titles in PDF/DOCX text exports
    if (trimmed.starts_with('第') && (trimmed.contains('章') || trimmed.contains('节')))
        && trimmed.chars().count() <= 48
    {
        return Some((2, trimmed.to_string()));
    }
    None
}

fn is_high_signal_sentence(s: &str, include_metrics: bool) -> bool {
    if include_metrics {
        let has_digit = s.chars().any(|c| c.is_ascii_digit());
        let has_unit = s.contains('%')
            || s.contains("ms")
            || s.contains("mK")
            || s.contains("GB")
            || s.contains("MB")
            || s.contains("亿")
            || s.contains("万")
            || s.contains("倍")
            || s.contains('$')
            || s.contains('¥');
        if has_digit && has_unit {
            return true;
        }
    }
    const CUES: &[&str] = &[
        "核心", "总结", "结论", "定义", "是指", "关键", "主要", "目标", "架构", "原理",
        "优势", "局限", "建议", "注意", "summary", "conclusion", "architecture", "key ",
        "therefore", "important", "overview",
    ];
    let lower = s.to_lowercase();
    CUES.iter().any(|cue| lower.contains(cue))
}

struct ExtractedBody {
    markdown: String,
    matched_segments: usize,
    top_terms: Vec<String>,
}

/// Core deterministic, zero-LLM rule-based extractor for arbitrary-size source text.
fn render_extracted_body(
    source_rel: &str,
    source_title: &str,
    raw_text: &str,
    rule: &ExtractionRule,
) -> Option<ExtractedBody> {
    let max_chars = rule.max_output_chars.clamp(1_000, 64_000);
    let mut headings: Vec<(usize, String)> = Vec::new();
    let mut sections: Vec<(String, Vec<String>, Vec<String>)> = Vec::new();
    let mut current_heading = "概览".to_string();
    let mut current_lines: Vec<String> = Vec::new();
    let mut current_tables: Vec<String> = Vec::new();

    // Strip YAML frontmatter if present
    let mut lines_iter = raw_text.lines().peekable();
    if lines_iter.peek().is_some_and(|l| l.trim() == "---") {
        lines_iter.next();
        for l in lines_iter.by_ref() {
            if matches!(l.trim(), "---" | "...") {
                break;
            }
        }
    }

    for line in lines_iter {
        if let Some((lvl, title)) = is_heading_line(line) {
            if !current_lines.is_empty() || !current_tables.is_empty() {
                sections.push((
                    current_heading.clone(),
                    std::mem::take(&mut current_lines),
                    std::mem::take(&mut current_tables),
                ));
            }
            headings.push((lvl, title.clone()));
            current_heading = title;
        } else if line.trim().starts_with('|') && line.trim().ends_with('|') {
            current_tables.push(line.trim().to_string());
        } else if !line.trim().is_empty() {
            current_lines.push(line.trim().to_string());
        }
    }
    if !current_lines.is_empty() || !current_tables.is_empty() {
        sections.push((current_heading, current_lines, current_tables));
    }

    // Compute top frequent domain terms for metadata tagging
    let mut term_freq: HashMap<String, usize> = HashMap::new();
    for tok in text::tokenize(&raw_text.chars().take(40_000).collect::<String>()) {
        if tok.chars().count() >= 2 && !tok.chars().all(|c| c.is_numeric()) {
            *term_freq.entry(tok).or_default() += 1;
        }
    }
    let mut top_terms_vec: Vec<(String, usize)> = term_freq.into_iter().collect();
    top_terms_vec.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    let top_terms: Vec<String> = top_terms_vec.into_iter().take(10).map(|(t, _)| t).collect();

    let mut body = String::new();
    let mut matched_segments = 0usize;

    if rule.is_focused() {
        // Focused Rule Mode: extract only sections/sentences matching focus_keywords or section_patterns
        let kw_lower: Vec<String> = rule
            .focus_keywords
            .iter()
            .map(|k| k.trim().to_lowercase())
            .filter(|k| !k.is_empty())
            .collect();
        let kw_tokens: HashSet<String> = rule
            .focus_keywords
            .iter()
            .flat_map(|k| text::tokenize(k))
            .collect();
        let sec_patterns: Vec<String> = rule
            .section_patterns
            .iter()
            .map(|p| p.trim().to_lowercase())
            .filter(|p| !p.is_empty())
            .collect();

        for (heading, lines, tables) in &sections {
            let h_lower = heading.to_lowercase();
            let heading_matched = !sec_patterns.is_empty()
                && sec_patterns.iter().any(|p| h_lower.contains(p));
            let joined = lines.join("\n");
            let sentences = split_sentences_vec(&joined);
            let mut keep_idx: BTreeSet<usize> = BTreeSet::new();

            if heading_matched {
                for i in 0..sentences.len().min(8) {
                    keep_idx.insert(i);
                }
            }

            if !kw_lower.is_empty() {
                for (idx, sent) in sentences.iter().enumerate() {
                    let s_lower = sent.to_lowercase();
                    let direct_hit = kw_lower.iter().any(|k| s_lower.contains(k));
                    let token_hit = !direct_hit
                        && kw_tokens.len() >= 2
                        && text::tokenize(sent)
                            .iter()
                            .filter(|t| kw_tokens.contains(*t))
                            .count()
                            >= 2;
                    if direct_hit || token_hit {
                        let start = idx.saturating_sub(rule.context_sentences);
                        let end = (idx + rule.context_sentences + 1).min(sentences.len());
                        for k in start..end {
                            keep_idx.insert(k);
                        }
                    }
                }
            }

            if keep_idx.is_empty() {
                continue;
            }
            if body.chars().count() >= max_chars {
                break;
            }
            matched_segments += keep_idx.len();
            if rule.include_headings {
                body.push_str(&format!("\n## {heading}\n\n"));
            }
            for idx in keep_idx {
                let s = &sentences[idx];
                if body.chars().count() + s.chars().count() + 4 > max_chars {
                    break;
                }
                body.push_str("- ");
                body.push_str(s);
                body.push('\n');
            }
            if rule.include_tables && !tables.is_empty() && body.chars().count() < max_chars {
                body.push('\n');
                for row in tables.iter().take(12) {
                    if body.chars().count() + row.chars().count() + 2 > max_chars {
                        break;
                    }
                    body.push_str(row);
                    body.push('\n');
                }
            }
        }

        if matched_segments == 0 {
            return None;
        }
    } else {
        // Default Summary Mode: structural outline + lead paragraphs + high-signal excerpts + tables
        if rule.include_headings && !headings.is_empty() {
            body.push_str("## 文档结构骨架\n\n");
            for (lvl, h) in headings.iter().take(30) {
                let indent = "  ".repeat(lvl.saturating_sub(1).min(3));
                body.push_str(&format!("{indent}- {h}\n"));
            }
            body.push('\n');
        }

        body.push_str("## 核心内容提炼\n");
        let per_section_budget = (max_chars.saturating_sub(body.chars().count()))
            / sections.len().clamp(1, 12);
        let per_section_budget = per_section_budget.max(400);

        for (heading, lines, tables) in &sections {
            if body.chars().count() >= max_chars {
                break;
            }
            let joined = lines.join("\n");
            let sentences = split_sentences_vec(&joined);
            if sentences.is_empty() && tables.is_empty() {
                continue;
            }
            let mut picked: Vec<&String> = Vec::new();
            let mut used = 0usize;
            // Always take the lead sentence(s) of each section
            for s in sentences.iter().take(2) {
                if used + s.chars().count() > per_section_budget && !picked.is_empty() {
                    break;
                }
                picked.push(s);
                used += s.chars().count();
            }
            // Then take high-signal metric/definition/conclusion sentences
            for s in sentences.iter().skip(2) {
                if used + s.chars().count() > per_section_budget {
                    break;
                }
                if is_high_signal_sentence(s, rule.include_metrics_lines) {
                    picked.push(s);
                    used += s.chars().count();
                }
            }
            if !picked.is_empty() || (rule.include_tables && !tables.is_empty()) {
                matched_segments += picked.len();
                body.push_str(&format!("\n### {heading}\n\n"));
                for s in picked {
                    if body.chars().count() + s.chars().count() + 4 > max_chars {
                        break;
                    }
                    body.push_str(s);
                    body.push_str("\n\n");
                }
                if rule.include_tables && !tables.is_empty() && body.chars().count() < max_chars {
                    for row in tables.iter().take(8) {
                        if body.chars().count() + row.chars().count() + 2 > max_chars {
                            break;
                        }
                        body.push_str(row);
                        body.push('\n');
                    }
                    body.push('\n');
                }
            }
        }
    }

    let orig_chars = raw_text.chars().count();
    let extr_chars = body.chars().count();
    let kw_yaml = serde_json::to_string(&rule.focus_keywords).unwrap_or_else(|_| "[]".into());
    let tags_yaml = serde_json::to_string(&top_terms).unwrap_or_else(|_| "[]".into());
    let hash = sha256_short(raw_text);

    let full_md = format!(
        "---\ntitle: \"{title} ({rule_name})\"\nsource_path: \"{source_rel}\"\nrule_id: \"{rule_id}\"\nrule_name: \"{rule_name}\"\nrule_origin: \"{origin}\"\nsource_hash: \"{hash}\"\nfocus_keywords: {kw_yaml}\ntags: {tags_yaml}\noriginal_chars: {orig_chars}\nextracted_chars: {extr_chars}\n---\n\n# {title} — {rule_name}\n\n> 来源文件：`{source_rel}` | 提取规则：`{rule_id}` | 压缩：{orig_chars} → {extr_chars} 字符\n{body}",
        title = source_title.replace('"', "'"),
        rule_name = rule.name.replace('"', "'"),
        rule_id = rule.id,
        origin = rule.origin,
    );

    Some(ExtractedBody {
        markdown: full_md,
        matched_segments,
        top_terms,
    })
}

/// Extract a single raw source file using `rule`, save to `raw/extracted/`,
/// optionally compile into `wiki/extracted/` with `[[wikilinks]]`, and index into SQLite FTS5.
pub fn extract_source_with_rule(
    project_path: &Path,
    store: &SagIndexStore,
    source_abs: &Path,
    rule: &ExtractionRule,
) -> Result<Option<ExtractionArtifact>, String> {
    if !source_abs.is_file() {
        return Err(format!("Source file does not exist: {}", source_abs.display()));
    }
    let source_rel = source_abs
        .strip_prefix(project_path)
        .map(|p| p.to_string_lossy().replace('\\', "/"))
        .unwrap_or_else(|_| source_abs.to_string_lossy().replace('\\', "/"));

    // Respect optional source_filter
    if !rule.source_filter.is_empty()
        && !rule
            .source_filter
            .iter()
            .any(|f| source_rel.to_lowercase().contains(&f.to_lowercase()))
    {
        return Ok(None);
    }

    let raw_text = crate::commands::fs::extract_source_plain_text(source_abs)?;
    if raw_text.trim().is_empty() {
        return Ok(None);
    }

    let file_name = source_abs
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("source");
    let source_title = crate::commands::search::extract_title(&raw_text, file_name);

    let Some(extracted) = render_extracted_body(&source_rel, &source_title, &raw_text, rule) else {
        return Ok(None);
    };

    let stem = safe_stem(source_abs);
    let out_name = format!("{stem}__{}.md", rule.id);
    let extracted_dir = project_path.join("raw").join("extracted");
    fs::create_dir_all(&extracted_dir)
        .map_err(|e| format!("Failed to create raw/extracted dir: {e}"))?;
    let extracted_abs = extracted_dir.join(&out_name);
    fs::write(&extracted_abs, &extracted.markdown)
        .map_err(|e| format!("Failed to write extracted markdown: {e}"))?;

    // Index `raw/extracted/<out_name>` immediately into SQLite FTS5
    let mut indexed = store.upsert_single_file(project_path, &extracted_abs).is_ok();

    // Optionally compile into `wiki/extracted/<out_name>` with automatic [[wikilinks]]
    let wiki_path = if rule.auto_compile_wiki {
        let wiki_rel = compile_extracted_to_wiki(
            project_path,
            store,
            &source_rel,
            &format!("raw/extracted/{out_name}"),
            &source_title,
            rule,
            &extracted.markdown,
            &extracted.top_terms,
        )?;
        let wiki_abs = project_path.join(&wiki_rel);
        if store.upsert_single_file(project_path, &wiki_abs).is_ok() {
            indexed = true;
        }
        Some(wiki_rel)
    } else {
        None
    };

    Ok(Some(ExtractionArtifact {
        source_path: source_rel,
        extracted_path: format!("raw/extracted/{out_name}"),
        wiki_path,
        rule_id: rule.id.clone(),
        rule_name: rule.name.clone(),
        original_chars: raw_text.chars().count(),
        extracted_chars: extracted.markdown.chars().count(),
        matched_segments: extracted.matched_segments,
        indexed,
    }))
}

/// Compile an extracted Markdown artifact into a structured Wiki page under `wiki/extracted/`,
/// automatically cross-linking existing Wiki entities/concepts whose titles appear in the text.
#[allow(clippy::too_many_arguments)]
fn compile_extracted_to_wiki(
    project_path: &Path,
    store: &SagIndexStore,
    source_rel: &str,
    extracted_rel: &str,
    source_title: &str,
    rule: &ExtractionRule,
    extracted_md: &str,
    top_terms: &[String],
) -> Result<String, String> {
    let wiki_dir = project_path.join("wiki").join("extracted");
    fs::create_dir_all(&wiki_dir)
        .map_err(|e| format!("Failed to create wiki/extracted dir: {e}"))?;

    let file_name = Path::new(extracted_rel)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("extract.md");
    let wiki_rel = format!("wiki/extracted/{file_name}");

    // Discover cross-links to existing wiki pages whose titles appear in the extracted text
    let body_lower = extracted_md.to_lowercase();
    let mut related_links: Vec<String> = Vec::new();
    if let Ok(graph_docs) = store.load_graph_docs() {
        for doc in graph_docs.values() {
            if doc.path == wiki_rel || doc.path.starts_with("wiki/extracted/") {
                continue;
            }
            if doc.title.chars().count() >= 2 && body_lower.contains(&doc.title.to_lowercase()) {
                let stem = Path::new(&doc.path)
                    .file_stem()
                    .and_then(|s| s.to_str())
                    .unwrap_or(&doc.title);
                let link = if stem.eq_ignore_ascii_case(&doc.title) {
                    format!("[[{}]]", doc.title)
                } else {
                    format!("[[{}|{}]]", stem, doc.title)
                };
                if !related_links.contains(&link) {
                    related_links.push(link);
                }
                if related_links.len() >= 10 {
                    break;
                }
            }
        }
    }

    // Strip the frontmatter from extracted_md so we emit one clean Wiki frontmatter
    let body_content = if let Some(rest) = extracted_md.strip_prefix("---\n") {
        rest.find("\n---\n")
            .map(|end| &rest[end + 5..])
            .unwrap_or(extracted_md)
    } else {
        extracted_md
    };

    let sources_yaml =
        serde_json::to_string(&vec![source_rel, extracted_rel]).unwrap_or_else(|_| "[]".into());
    let tags_yaml = serde_json::to_string(top_terms).unwrap_or_else(|_| "[]".into());
    let related_yaml =
        serde_json::to_string(&related_links).unwrap_or_else(|_| "[]".into());

    let mut wiki_md = format!(
        "---\ntitle: \"{title} ({rule_name})\"\ntype: source-extract\nsources: {sources_yaml}\nrule_id: \"{rule_id}\"\ntags: {tags_yaml}\nrelated: {related_yaml}\n---\n\n{body}",
        title = source_title.replace('"', "'"),
        rule_name = rule.name.replace('"', "'"),
        rule_id = rule.id,
        body = body_content.trim(),
    );

    if !related_links.is_empty() {
        wiki_md.push_str("\n\n## 相关知识节点\n\n");
        for link in &related_links {
            wiki_md.push_str(&format!("- {link}\n"));
        }
    }

    fs::write(project_path.join(&wiki_rel), wiki_md)
        .map_err(|e| format!("Failed to write compiled wiki page {wiki_rel}: {e}"))?;
    Ok(wiki_rel)
}

/// Batch-extract all source files under `raw/sources/` using a specific rule (defaulting to `default-summary`).
pub fn extract_all_sources(
    project_path: &Path,
    store: &SagIndexStore,
    rule: &ExtractionRule,
) -> Result<BatchExtractionResult, String> {
    let sources_dir = project_path.join("raw").join("sources");
    if !sources_dir.is_dir() {
        return Ok(BatchExtractionResult {
            rule_id: rule.id.clone(),
            processed_sources: 0,
            artifacts: Vec::new(),
        });
    }

    let mut processed = 0usize;
    let mut artifacts = Vec::new();
    for entry in WalkDir::new(&sources_dir).into_iter().filter_map(Result::ok) {
        if processed >= MAX_SOURCE_SCAN {
            break;
        }
        if !entry.file_type().is_file() {
            continue;
        }
        // Skip hidden cache files under `.cache/`
        if entry
            .path()
            .components()
            .any(|c| c.as_os_str().to_string_lossy().starts_with('.'))
        {
            continue;
        }
        processed += 1;
        if let Ok(Some(artifact)) = extract_source_with_rule(project_path, store, entry.path(), rule)
        {
            artifacts.push(artifact);
        }
    }

    Ok(BatchExtractionResult {
        rule_id: rule.id.clone(),
        processed_sources: processed,
        artifacts,
    })
}

/// Ensure EVERY raw source file (small or large) under `raw/sources/` has an up-to-date
/// `default-summary` extracted Markdown in `raw/extracted/` (and compiled `wiki/extracted/`).
pub fn ensure_all_sources_default_extracted(
    project_path: &Path,
    store: &SagIndexStore,
) -> Result<Vec<ExtractionArtifact>, String> {
    let sources_dir = project_path.join("raw").join("sources");
    if !sources_dir.is_dir() {
        return Ok(Vec::new());
    }
    let rules = load_rules(project_path);
    let Some(default_rule) = rules.into_iter().find(|r| r.id == "default-summary" && r.enabled) else {
        return Ok(Vec::new());
    };
    let extracted_dir = project_path.join("raw").join("extracted");
    let mut created = Vec::new();
    let mut seen = 0usize;
    for entry in WalkDir::new(&sources_dir).into_iter().filter_map(Result::ok) {
        if seen >= MAX_SOURCE_SCAN {
            break;
        }
        if !entry.file_type().is_file()
            || entry
                .path()
                .components()
                .any(|c| c.as_os_str().to_string_lossy().starts_with('.'))
        {
            continue;
        }
        seen += 1;
        let stem = safe_stem(entry.path());
        let expected = extracted_dir.join(format!("{stem}__default-summary.md"));
        let is_fresh = expected.is_file()
            && fs::metadata(&expected)
                .and_then(|em| Ok((em.modified()?, fs::metadata(entry.path())?.modified()?)))
                .is_ok_and(|(em, sm)| em >= sm);
        if is_fresh {
            continue;
        }
        if let Ok(Some(art)) = extract_source_with_rule(project_path, store, entry.path(), &default_rule) {
            created.push(art);
        }
    }
    Ok(created)
}

/// Volume-Triggered Scoped Rule Synthesis:
/// When raw source files within a directory scope (e.g. `raw/sources/papers/energy/` or
/// `raw/sources/`) reach `volume_threshold`, automatically analyze shared cross-document
/// domain terms and recurring section headings within that scope, synthesize a scoped
/// `origin: "volume-auto"` ExtractionRule (`source_filter: [scope_prefix]`), and automatically
/// extract ONLY the files in that related scope into `raw/extracted/` + `wiki/extracted/` + FTS5.
pub fn evolve_rules_from_volume(
    project_path: &Path,
    store: &SagIndexStore,
    volume_threshold: usize,
) -> Result<EvolvedExtractionSummary, String> {
    let threshold = volume_threshold.max(2);
    let sources_dir = project_path.join("raw").join("sources");
    if !sources_dir.is_dir() {
        return Ok(EvolvedExtractionSummary::default());
    }
    // Group all raw source files by their immediate directory scope relative to project root.
    let mut by_scope: HashMap<String, Vec<PathBuf>> = HashMap::new();
    for entry in WalkDir::new(&sources_dir).into_iter().filter_map(Result::ok) {
        if !entry.file_type().is_file()
            || entry
                .path()
                .components()
                .any(|c| c.as_os_str().to_string_lossy().starts_with('.'))
        {
            continue;
        }
        let Some(parent) = entry.path().parent() else {
            continue;
        };
        let scope_rel = parent
            .strip_prefix(project_path)
            .ok()
            .map(|p| format!("{}/", p.to_string_lossy().replace('\\', "/").trim_end_matches('/')))
            .unwrap_or_else(|| "raw/sources/".to_string());
        by_scope.entry(scope_rel).or_default().push(entry.path().to_path_buf());
    }

    let mut existing_rules = load_rules(project_path);
    let mut summary = EvolvedExtractionSummary::default();
    let mut rules_modified = false;
    let now = attention::now_secs();
    let extracted_dir = project_path.join("raw").join("extracted");

    let mut sorted_scopes: Vec<(String, Vec<PathBuf>)> = by_scope.into_iter().collect();
    sorted_scopes.sort_by(|a, b| a.0.cmp(&b.0));

    for (scope_prefix, files) in sorted_scopes {
        if files.len() < threshold {
            continue;
        }
        let rule_id = format!("scope-{}", sha256_short(&scope_prefix));
        // Check if this scope rule already exists and every file in scope already has a fresh extract.
        if let Some(existing_rule) = existing_rules.iter().find(|r| r.id == rule_id).cloned() {
            for file in &files {
                let stem = safe_stem(file);
                let expected = extracted_dir.join(format!("{stem}__{rule_id}.md"));
                let is_fresh = expected.is_file()
                    && fs::metadata(&expected)
                        .and_then(|em| Ok((em.modified()?, fs::metadata(file)?.modified()?)))
                        .is_ok_and(|(em, sm)| em >= sm);
                if !is_fresh {
                    if let Ok(Some(art)) = extract_source_with_rule(project_path, store, file, &existing_rule) {
                        summary.artifacts.push(art);
                    }
                }
            }
            continue;
        }

        // Synthesize shared cross-document domain terms & recurring headings for this scope.
        let mut term_df: HashMap<String, usize> = HashMap::new();
        let mut term_tf: HashMap<String, usize> = HashMap::new();
        let mut heading_df: HashMap<String, usize> = HashMap::new();
        for file in &files {
            let Ok(raw_text) = crate::commands::fs::extract_source_plain_text(file) else {
                continue;
            };
            let mut doc_terms: HashSet<String> = HashSet::new();
            for tok in text::tokenize(&raw_text.chars().take(20_000).collect::<String>()) {
                if tok.chars().count() >= 2 && !tok.chars().all(|c| c.is_numeric()) {
                    *term_tf.entry(tok.clone()).or_default() += 1;
                    doc_terms.insert(tok);
                }
            }
            for t in doc_terms {
                *term_df.entry(t).or_default() += 1;
            }
            let mut doc_headings: HashSet<String> = HashSet::new();
            for line in raw_text.lines().take(400) {
                if let Some((_, h)) = is_heading_line(line) {
                    if h.chars().count() >= 2 && h.chars().count() <= 32 {
                        doc_headings.insert(h);
                    }
                }
            }
            for h in doc_headings {
                *heading_df.entry(h).or_default() += 1;
            }
        }

        let mut ranked_terms: Vec<(String, f64)> = term_df
            .into_iter()
            .filter(|(_, df)| *df >= 2)
            .map(|(t, df)| {
                let tf = term_tf.get(&t).copied().unwrap_or(1) as f64;
                let score = (df as f64) * (1.0 + tf.ln());
                (t, score)
            })
            .collect();
        ranked_terms.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        let focus_keywords: Vec<String> = ranked_terms.into_iter().take(8).map(|(t, _)| t).collect();

        let mut ranked_headings: Vec<(String, usize)> = heading_df
            .into_iter()
            .filter(|(_, df)| *df >= 2)
            .collect();
        ranked_headings.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        let section_patterns: Vec<String> = ranked_headings.into_iter().take(6).map(|(h, _)| h).collect();

        if focus_keywords.is_empty() && section_patterns.is_empty() {
            continue;
        }

        let scope_label = scope_prefix
            .trim_end_matches('/')
            .rsplit('/')
            .next()
            .unwrap_or("sources");
        let rule = ExtractionRule {
            id: rule_id,
            name: format!("范围聚合规则：{scope_label}（{} 篇）", files.len()),
            description: format!(
                "目录 `{scope_prefix}` 原生文件达到 {} 篇后自动提炼的范围专项抽取规则，聚焦共性主题与结构。",
                files.len()
            ),
            origin: "volume-auto".to_string(),
            enabled: true,
            focus_keywords,
            section_patterns,
            include_headings: true,
            include_tables: true,
            include_metrics_lines: true,
            context_sentences: 2,
            max_output_chars: 10_000,
            auto_compile_wiki: true,
            source_filter: vec![scope_prefix.clone()],
            created_at: now,
            updated_at: now,
        };

        let mut scope_artifacts = Vec::new();
        for file in &files {
            if let Ok(Some(art)) = extract_source_with_rule(project_path, store, file, &rule) {
                scope_artifacts.push(art);
            }
        }
        if !scope_artifacts.is_empty() {
            existing_rules.push(rule.clone());
            summary.rules_created.push(rule);
            summary.artifacts.extend(scope_artifacts);
            rules_modified = true;
        }
    }

    if rules_modified {
        save_rules(project_path, &existing_rules)?;
    }
    Ok(summary)
}

/// Automatically synthesize new scoped extraction rules from user search attention (Knowledge Gaps + Hot Topics),
/// immediately re-extract matching related `raw/sources/` into `raw/extracted/`, compile into `wiki/extracted/`,
/// and update SQLite FTS5.
pub fn evolve_rules_from_attention(
    project_path: &Path,
    store: &SagIndexStore,
    report: &SagAttentionReport,
) -> Result<EvolvedExtractionSummary, String> {
    let mut existing_rules = load_rules(project_path);
    let existing_kw_sets: Vec<HashSet<String>> = existing_rules
        .iter()
        .filter(|r| r.is_focused())
        .map(|r| {
            r.focus_keywords
                .iter()
                .map(|k| k.to_lowercase())
                .collect::<HashSet<_>>()
        })
        .collect();

    let mut candidate_clusters: Vec<(String, Vec<String>)> = Vec::new();

    // Priority 1: Knowledge Gaps (repeated zero/low-hit queries!)
    for gap in report.knowledge_gaps.iter().take(3) {
        let mut kws: Vec<String> = text::search_terms(&gap.sample_query)
            .into_iter()
            .filter(|t| t.chars().count() >= 2)
            .take(6)
            .collect();
        if kws.is_empty() && !gap.sample_query.trim().is_empty() {
            kws.push(gap.sample_query.trim().to_string());
        }
        if !kws.is_empty() {
            candidate_clusters.push((gap.sample_query.clone(), kws));
        }
    }

    // Priority 2: Top recurring Attention Focus Topics (when searched >= 3 times)
    let hot_kws: Vec<String> = report
        .hot_topics
        .iter()
        .filter(|t| t.count >= 3 && t.term.chars().count() >= 2)
        .take(5)
        .map(|t| t.term.clone())
        .collect();
    if hot_kws.len() >= 2 {
        candidate_clusters.push((format!("高频关注主题：{}", hot_kws.join(" / ")), hot_kws));
    }

    let mut summary = EvolvedExtractionSummary::default();
    let now = attention::now_secs();

    for (label, kws) in candidate_clusters {
        if summary.rules_created.len() >= 2 {
            break;
        }
        let kw_set: HashSet<String> = kws.iter().map(|k| k.to_lowercase()).collect();
        // Skip if an existing focused rule already covers >= 70% of these keywords
        let already_covered = existing_kw_sets.iter().any(|existing| {
            if existing.is_empty() || kw_set.is_empty() {
                return false;
            }
            let overlap = kw_set.intersection(existing).count();
            (overlap as f64) / (kw_set.len() as f64) >= 0.7
        });
        if already_covered {
            continue;
        }

        let rule_id = format!("attn-{}", sha256_short(&kws.join("|")));
        if existing_rules.iter().any(|r| r.id == rule_id) {
            continue;
        }

        let rule = ExtractionRule {
            id: rule_id,
            name: format!("注意力演化提取：{}", label.chars().take(28).collect::<String>()),
            description: format!(
                "由搜索注意力自动演化生成的专项提取规则，聚焦关键词：{}",
                kws.join("、")
            ),
            origin: "attention-auto".to_string(),
            enabled: true,
            focus_keywords: kws,
            section_patterns: Vec::new(),
            include_headings: true,
            include_tables: true,
            include_metrics_lines: true,
            context_sentences: 2,
            max_output_chars: 10_000,
            auto_compile_wiki: true,
            source_filter: Vec::new(),
            created_at: now,
            updated_at: now,
        };

        // Run re-extraction against raw/sources/ and bind `source_filter` to the matched related scope!
        let mut rule = rule;
        let batch = extract_all_sources(project_path, store, &rule)?;
        if !batch.artifacts.is_empty() {
            let mut scopes: BTreeSet<String> = BTreeSet::new();
            for art in &batch.artifacts {
                if let Some(parent) = Path::new(&art.source_path).parent() {
                    let dir = format!("{}/", parent.to_string_lossy().replace('\\', "/").trim_end_matches('/'));
                    scopes.insert(dir);
                }
            }
            rule.source_filter = scopes.into_iter().collect();
            existing_rules.push(rule.clone());
            summary.rules_created.push(rule);
            summary.artifacts.extend(batch.artifacts);
        }
    }

    if !summary.rules_created.is_empty() {
        save_rules(project_path, &existing_rules)?;
    }

    Ok(summary)
}
