//! Core data types for SAG2 fast indexing and multi-hop retrieval inside LLM Wiki.
//!
//! Portions adapted from Zleap-AI/SAG-Wiki (MIT License).

use serde::{Deserialize, Serialize};

use crate::commands::search::SearchImageRef;

/// Per-project configuration for the SAG2 fast index & multi-hop retrieval engine,
/// persisted at `<project_path>/.llm-wiki/sag-config.json`.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SagSearchConfig {
    /// Master switch for SQLite FTS5 + BM25 fast index (enabled by default).
    #[serde(default = "default_true")]
    pub enabled: bool,
    /// Number of SAG2 query-time multi-hop expansion rounds (0 = BM25 only, 1..=2 = multi-hop).
    #[serde(default = "default_max_hops")]
    pub max_hops: usize,
    /// Also index text/Markdown files under `raw/sources/` alongside `wiki/`.
    #[serde(default = "default_true")]
    pub include_raw_sources: bool,
    /// Apply SAG2 v10 Determinantal Point Process (DPP) diversification on top candidates.
    #[serde(default = "default_true")]
    pub diversify: bool,
    /// Number of initial BM25 chunk candidates per round (default: 60).
    #[serde(default = "default_candidate_k")]
    pub candidate_k: usize,
    /// Number of top seed passages expanded per hop (default: 8).
    #[serde(default = "default_seed_k")]
    pub seed_k: usize,
    /// Max bridge expansion terms extracted per hop (default: 16).
    #[serde(default = "default_expansion_term_limit")]
    pub expansion_term_limit: usize,
    /// Enable optional JEV decision model scoring for SOTA multi-hop precision.
    /// When disabled (or unreachable), multi-hop falls back seamlessly to local BM25+IDF scoring.
    #[serde(default)]
    pub jev_enabled: bool,
    /// JEV endpoint URL (e.g. `https://openrouter.ai/api/alpha/decisions`,
    /// `https://api.zleap.com/v1`, `https://api.openai.com/v1`, or `http://127.0.0.1:8000/v1`).
    #[serde(default)]
    pub jev_endpoint: String,
    /// JEV model name (e.g. `typesafe/jev-1.13`).
    #[serde(default)]
    pub jev_model: String,
    /// Optional API key (leave empty for local unauthenticated JEV endpoints).
    #[serde(default)]
    pub jev_api_key: String,
    /// Per-batch timeout in seconds for JEV HTTP calls (default: 15).
    #[serde(default = "default_jev_timeout_secs")]
    pub jev_timeout_secs: u64,
    // --- Attention-Driven Dynamic Governance ("All Your Attention Is Your Need") ---
    /// Enable exponential-decay attention boosting during retrieval re-ranking.
    #[serde(default = "default_true")]
    pub attention_rerank_enabled: bool,
    /// Multiplier for `ln(1 + decayed_heat)` boost (bounded <= 15.0).
    #[serde(default = "default_attention_boost_weight")]
    pub attention_boost_weight: f64,
    /// Automatically run a lightweight governance cycle every N search queries.
    #[serde(default = "default_true")]
    pub auto_governance_enabled: bool,
    /// Trigger interval in search queries for automatic governance (default: 5).
    #[serde(default = "default_governance_interval")]
    pub auto_governance_every_n_queries: usize,
    /// Minimum repeated low/zero-hit searches before creating a Knowledge Gap review item.
    #[serde(default = "default_min_gap_queries")]
    pub governance_min_gap_queries: usize,
    /// Minimum co-retrieval hits before proposing/applying a Hebbian wikilink.
    #[serde(default = "default_min_cooccurrence")]
    pub governance_min_cooccurrence: usize,
    /// When true, automatically append safe `[[wikilinks]]` for strong Hebbian pairs;
    /// when false, emit a `suggestion` Review item instead.
    #[serde(default)]
    pub governance_auto_apply_links: bool,
    /// Maintain a living `wiki/attention-digest.md` governance summary page.
    #[serde(default = "default_true")]
    pub governance_write_digest: bool,
    /// Automatically extract a summary Markdown into `raw/extracted/` (and `wiki/extracted/`)
    /// whenever a new source file is uploaded into `raw/sources/`.
    #[serde(default = "default_true")]
    pub auto_extract_on_upload: bool,
    /// Automatically evolve focused extraction rules from user search attention and
    /// re-extract matching source files during governance cycles.
    #[serde(default = "default_true")]
    pub auto_evolve_extraction_rules: bool,
    /// File-count threshold within a source directory scope that automatically triggers
    /// volume-based scoped extraction rule synthesis (default: 5).
    #[serde(default = "default_volume_threshold")]
    pub auto_rule_volume_threshold: usize,
    /// Master switch for hands-free autonomous governance & review resolution (Auto-Pilot).
    #[serde(default)]
    pub auto_pilot_enabled: bool,
    /// Background Auto-Pilot interval in minutes (default: 1440 = once daily).
    #[serde(default = "default_autopilot_interval_mins")]
    pub auto_pilot_interval_mins: u64,
    /// Run LLM semantic lint automatically during scheduled governance cycles.
    #[serde(default = "default_true")]
    pub auto_pilot_semantic_lint: bool,
    /// Automatically fix structural & semantic lint findings and resolve handled reviews.
    #[serde(default = "default_true")]
    pub auto_pilot_auto_fix: bool,
}

fn default_true() -> bool {
    true
}
fn default_max_hops() -> usize {
    1
}
fn default_candidate_k() -> usize {
    60
}
fn default_seed_k() -> usize {
    8
}
fn default_expansion_term_limit() -> usize {
    16
}
fn default_jev_timeout_secs() -> u64 {
    15
}
fn default_attention_boost_weight() -> f64 {
    3.5
}
fn default_governance_interval() -> usize {
    5
}
fn default_min_gap_queries() -> usize {
    2
}
fn default_min_cooccurrence() -> usize {
    3
}
fn default_volume_threshold() -> usize {
    5
}
fn default_autopilot_interval_mins() -> u64 {
    1440
}

impl Default for SagSearchConfig {
    fn default() -> Self {
        Self {
            enabled: true,
            max_hops: default_max_hops(),
            include_raw_sources: true,
            diversify: true,
            candidate_k: default_candidate_k(),
            seed_k: default_seed_k(),
            expansion_term_limit: default_expansion_term_limit(),
            jev_enabled: false,
            jev_endpoint: String::new(),
            jev_model: String::new(),
            jev_api_key: String::new(),
            jev_timeout_secs: default_jev_timeout_secs(),
            attention_rerank_enabled: true,
            attention_boost_weight: default_attention_boost_weight(),
            auto_governance_enabled: true,
            auto_governance_every_n_queries: default_governance_interval(),
            governance_min_gap_queries: default_min_gap_queries(),
            governance_min_cooccurrence: default_min_cooccurrence(),
            governance_auto_apply_links: false,
            governance_write_digest: true,
            auto_extract_on_upload: true,
            auto_evolve_extraction_rules: true,
            auto_rule_volume_threshold: default_volume_threshold(),
            auto_pilot_enabled: false,
            auto_pilot_interval_mins: default_autopilot_interval_mins(),
            auto_pilot_semantic_lint: true,
            auto_pilot_auto_fix: true,
        }
    }
}

/// Exact byte & line coordinates for a chunk inside its source file.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SourceSpan {
    pub start_byte: usize,
    pub end_byte: usize,
    pub start_line: usize,
    pub end_line: usize,
}

/// A passage candidate retrieved from SQLite FTS5 (`chunk_fts`).
#[derive(Debug, Clone)]
pub struct ChunkCandidate {
    pub id: i64,
    pub document_id: i64,
    pub path: String,
    pub source_kind: String,
    pub title: String,
    pub heading: String,
    pub content: String,
    pub start_line: usize,
    pub end_line: usize,
    pub bm25: f64,
    pub score: f64,
    pub previous_score: Option<f64>,
    pub order: usize,
    pub hop: usize,
    pub images: Vec<SearchImageRef>,
}

/// A bridge term extracted from seed passages during SAG2 multi-hop expansion.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExpansionTerm {
    pub term: String,
    pub kind: String,
    pub score: f64,
}

/// Per-hop diagnostic trace for explainable multi-hop retrieval.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SagHopTrace {
    pub hop: usize,
    pub candidate_count: usize,
    pub terms: Vec<ExpansionTerm>,
}

/// Runtime status of a project's SQLite FTS5 fast index.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SagIndexStatus {
    pub db_path: String,
    pub db_size_bytes: u64,
    pub document_count: usize,
    pub wiki_count: usize,
    pub extracted_count: usize,
    pub source_count: usize,
    pub chunk_count: usize,
    pub index_version: i64,
    pub jev_configured: bool,
}

/// Summary returned after an explicit rebuild or incremental sync.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SagSyncStats {
    pub indexed_files: usize,
    pub skipped_unchanged: usize,
    pub removed_files: usize,
    pub total_chunks: usize,
    pub elapsed_ms: u64,
}

/// Cached document-level metadata for zero-disk-walk knowledge graph expansion.
#[derive(Debug, Clone)]
pub struct CachedGraphDoc {
    pub path: String,
    pub title: String,
    pub links: Vec<String>,
    pub images: Vec<SearchImageRef>,
}
