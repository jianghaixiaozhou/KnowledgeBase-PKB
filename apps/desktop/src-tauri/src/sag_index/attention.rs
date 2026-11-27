//! Attention Telemetry Engine ("All Your Attention Is Your Need").
//!
//! Captures every search query, result impression, result click/dwell, and co-retrieval pair
//! inside `.llm-wiki/fast_index.sqlite` using exponential time-decay so the knowledge base
//! continuously learns what the user actually needs.

use std::collections::{BTreeMap, HashMap};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};

use super::text;

pub const ATTENTION_SCHEMA_SQL: &str = "
CREATE TABLE IF NOT EXISTS attention_queries(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    query TEXT NOT NULL,
    normalized_query TEXT NOT NULL,
    tokens_json TEXT NOT NULL DEFAULT '[]',
    hit_count INTEGER NOT NULL DEFAULT 0,
    top_score REAL NOT NULL DEFAULT 0.0,
    used_jev INTEGER NOT NULL DEFAULT 0,
    max_hop INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_attention_queries_norm ON attention_queries(normalized_query);
CREATE INDEX IF NOT EXISTS idx_attention_queries_time ON attention_queries(created_at);

CREATE TABLE IF NOT EXISTS attention_doc_stats(
    path TEXT PRIMARY KEY,
    impression_count INTEGER NOT NULL DEFAULT 0,
    click_count INTEGER NOT NULL DEFAULT 0,
    dwell_ms INTEGER NOT NULL DEFAULT 0,
    decayed_heat REAL NOT NULL DEFAULT 0.0,
    last_hit_at INTEGER NOT NULL DEFAULT 0,
    last_clicked_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS attention_cooccurrence(
    path_a TEXT NOT NULL,
    path_b TEXT NOT NULL,
    weight REAL NOT NULL DEFAULT 0.0,
    hit_count INTEGER NOT NULL DEFAULT 0,
    shared_queries_json TEXT NOT NULL DEFAULT '[]',
    last_seen_at INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY(path_a, path_b)
);
CREATE INDEX IF NOT EXISTS idx_attention_coocc_weight ON attention_cooccurrence(weight DESC);

CREATE TABLE IF NOT EXISTS governance_actions(
    id TEXT PRIMARY KEY,
    kind TEXT NOT NULL,
    target TEXT NOT NULL,
    summary TEXT NOT NULL,
    status TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
";

/// Exponential decay half-life in seconds (14 days).
const HALF_LIFE_SECS: f64 = 14.0 * 86_400.0;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HotDocumentStat {
    pub path: String,
    pub title: String,
    pub source_kind: String,
    pub impression_count: usize,
    pub click_count: usize,
    pub heat: f64,
    pub last_hit_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QueryGapCandidate {
    pub normalized_query: String,
    pub sample_query: String,
    pub search_count: usize,
    pub avg_hits: f64,
    pub max_top_score: f64,
    pub last_searched_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EmergingLinkCandidate {
    pub path_a: String,
    pub title_a: String,
    pub path_b: String,
    pub title_b: String,
    pub weight: f64,
    pub hit_count: usize,
    pub shared_queries: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ColdPageCandidate {
    pub path: String,
    pub title: String,
    pub outgoing_links: usize,
    pub impression_count: usize,
}

pub fn now_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

pub fn normalize_query(query: &str) -> String {
    let toks = text::search_terms(query);
    if toks.is_empty() {
        query.trim().to_lowercase()
    } else {
        toks.join(" ")
    }
}

/// Apply exponential decay to a stored heat value based on elapsed seconds.
pub fn decay_heat(stored_heat: f64, last_ts: i64, now_ts: i64) -> f64 {
    if stored_heat <= 0.0 {
        return 0.0;
    }
    let dt = (now_ts - last_ts).max(0) as f64;
    let factor = (-std::f64::consts::LN_2 * dt / HALF_LIFE_SECS).exp();
    stored_heat * factor
}

/// Record a search event, document impressions, and Hebbian co-retrieval edges in one transaction.
pub fn record_search_event(
    conn: &mut Connection,
    query: &str,
    hit_paths: &[String],
    top_score: f64,
    used_jev: bool,
    max_hop: usize,
) -> Result<i64, String> {
    let now = now_secs();
    let norm_q = normalize_query(query);
    let tokens_json =
        serde_json::to_string(&text::search_terms(query)).unwrap_or_else(|_| "[]".into());

    let tx = conn
        .transaction()
        .map_err(|e| format!("Failed to begin attention tx: {e}"))?;

    tx.execute(
        "INSERT INTO attention_queries(query, normalized_query, tokens_json, hit_count, top_score, used_jev, max_hop, created_at)
         VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
        params![
            query.trim(),
            norm_q,
            tokens_json,
            hit_paths.len() as i64,
            top_score,
            if used_jev { 1_i64 } else { 0_i64 },
            max_hop as i64,
            now
        ],
    )
    .map_err(|e| format!("Failed to insert attention_queries: {e}"))?;
    let query_count: i64 = tx
        .query_row("SELECT COUNT(*) FROM attention_queries", [], |r| r.get(0))
        .unwrap_or(0);

    // Update per-document impression heat for top 10 returned pages.
    let top_paths: Vec<&String> = hit_paths.iter().take(10).collect();
    for (rank, path) in top_paths.iter().enumerate() {
        let rank_weight = 1.0 / (1.0 + (rank as f64) * 0.35);
        let prev: Option<(f64, i64)> = tx
            .query_row(
                "SELECT decayed_heat, last_hit_at FROM attention_doc_stats WHERE path=?1",
                [path.as_str()],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()
            .unwrap_or(None);
        let new_heat = match prev {
            Some((old_heat, last_ts)) => decay_heat(old_heat, last_ts, now) + rank_weight,
            None => rank_weight,
        };
        tx.execute(
            "INSERT INTO attention_doc_stats(path, impression_count, click_count, dwell_ms, decayed_heat, last_hit_at, last_clicked_at)
             VALUES(?1, 1, 0, 0, ?2, ?3, 0)
             ON CONFLICT(path) DO UPDATE SET
               impression_count = impression_count + 1,
               decayed_heat = ?2,
               last_hit_at = ?3",
            params![path.as_str(), new_heat, now],
        )
        .map_err(|e| format!("Failed to upsert attention_doc_stats: {e}"))?;
    }

    // Hebbian co-retrieval wiring among top 5 wiki pages returned together.
    let wiki_top: Vec<&str> = top_paths
        .iter()
        .map(|s| s.as_str())
        .filter(|p| p.starts_with("wiki/"))
        .take(5)
        .collect();
    for i in 0..wiki_top.len() {
        for j in (i + 1)..wiki_top.len() {
            let (a, b) = if wiki_top[i] <= wiki_top[j] {
                (wiki_top[i], wiki_top[j])
            } else {
                (wiki_top[j], wiki_top[i])
            };
            let existing: Option<(f64, i64, String)> = tx
                .query_row(
                    "SELECT weight, last_seen_at, shared_queries_json
                     FROM attention_cooccurrence WHERE path_a=?1 AND path_b=?2",
                    params![a, b],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
                )
                .optional()
                .unwrap_or(None);
            let pair_gain = 1.0 / ((i + j + 1) as f64).sqrt();
            let (new_weight, mut queries): (f64, Vec<String>) = match existing {
                Some((old_w, last_ts, q_json)) => (
                    decay_heat(old_w, last_ts, now) + pair_gain,
                    serde_json::from_str(&q_json).unwrap_or_default(),
                ),
                None => (pair_gain, Vec::new()),
            };
            let trimmed_q = query.trim().to_string();
            if !trimmed_q.is_empty() && !queries.contains(&trimmed_q) {
                queries.push(trimmed_q);
                if queries.len() > 8 {
                    queries.remove(0);
                }
            }
            let q_json = serde_json::to_string(&queries).unwrap_or_else(|_| "[]".into());
            tx.execute(
                "INSERT INTO attention_cooccurrence(path_a, path_b, weight, hit_count, shared_queries_json, last_seen_at)
                 VALUES(?1, ?2, ?3, 1, ?4, ?5)
                 ON CONFLICT(path_a, path_b) DO UPDATE SET
                   weight = ?3,
                   hit_count = hit_count + 1,
                   shared_queries_json = ?4,
                   last_seen_at = ?5",
                params![a, b, new_weight, q_json, now],
            )
            .map_err(|e| format!("Failed to upsert attention_cooccurrence: {e}"))?;
        }
    }

    tx.commit()
        .map_err(|e| format!("Failed to commit attention tx: {e}"))?;
    Ok(query_count)
}

/// Record an explicit user click / open on a retrieved document (strongest attention signal).
pub fn record_click_event(
    conn: &mut Connection,
    path: &str,
    query: Option<&str>,
    dwell_ms: Option<u64>,
) -> Result<(), String> {
    let now = now_secs();
    let norm_path = path.replace('\\', "/").trim_start_matches('/').to_string();
    let dwell = dwell_ms.unwrap_or(0).min(3_600_000) as i64;
    // Clicks carry 3x the weight of a passive impression, plus bounded dwell bonus.
    let click_gain = 3.0 + ((dwell as f64) / 30_000.0).min(2.0);

    let tx = conn
        .transaction()
        .map_err(|e| format!("Failed to begin click tx: {e}"))?;
    let prev: Option<(f64, i64)> = tx
        .query_row(
            "SELECT decayed_heat, last_hit_at FROM attention_doc_stats WHERE path=?1",
            [&norm_path],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()
        .unwrap_or(None);
    let new_heat = match prev {
        Some((old_heat, last_ts)) => decay_heat(old_heat, last_ts, now) + click_gain,
        None => click_gain,
    };
    tx.execute(
        "INSERT INTO attention_doc_stats(path, impression_count, click_count, dwell_ms, decayed_heat, last_hit_at, last_clicked_at)
         VALUES(?1, 1, 1, ?2, ?3, ?4, ?4)
         ON CONFLICT(path) DO UPDATE SET
           click_count = click_count + 1,
           dwell_ms = dwell_ms + ?2,
           decayed_heat = ?3,
           last_hit_at = ?4,
           last_clicked_at = ?4",
        params![norm_path, dwell, new_heat, now],
    )
    .map_err(|e| format!("Failed to record click stat: {e}"))?;

    // If a query was supplied, strengthen co-occurrence with the most recently clicked wiki page
    // within the last 5 minutes (same research session).
    if let Some(q) = query.map(str::trim).filter(|s| !s.is_empty()) {
        if norm_path.starts_with("wiki/") {
            let recent_peer: Option<String> = tx
                .query_row(
                    "SELECT path FROM attention_doc_stats
                     WHERE path != ?1 AND path LIKE 'wiki/%' AND last_clicked_at >= ?2
                     ORDER BY last_clicked_at DESC LIMIT 1",
                    params![norm_path, now - 300],
                    |r| r.get(0),
                )
                .optional()
                .unwrap_or(None);
            if let Some(peer) = recent_peer {
                let (a, b) = if norm_path <= peer {
                    (norm_path.as_str(), peer.as_str())
                } else {
                    (peer.as_str(), norm_path.as_str())
                };
                let existing: Option<(f64, i64, String)> = tx
                    .query_row(
                        "SELECT weight, last_seen_at, shared_queries_json
                         FROM attention_cooccurrence WHERE path_a=?1 AND path_b=?2",
                        params![a, b],
                        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
                    )
                    .optional()
                    .unwrap_or(None);
                let (new_w, mut qs): (f64, Vec<String>) = match existing {
                    Some((w, ts, raw)) => (
                        decay_heat(w, ts, now) + 2.5,
                        serde_json::from_str(&raw).unwrap_or_default(),
                    ),
                    None => (2.5, Vec::new()),
                };
                if !qs.contains(&q.to_string()) {
                    qs.push(q.to_string());
                    if qs.len() > 8 {
                        qs.remove(0);
                    }
                }
                let q_json = serde_json::to_string(&qs).unwrap_or_else(|_| "[]".into());
                let _ = tx.execute(
                    "INSERT INTO attention_cooccurrence(path_a, path_b, weight, hit_count, shared_queries_json, last_seen_at)
                     VALUES(?1, ?2, ?3, 1, ?4, ?5)
                     ON CONFLICT(path_a, path_b) DO UPDATE SET
                       weight = ?3,
                       hit_count = hit_count + 1,
                       shared_queries_json = ?4,
                       last_seen_at = ?5",
                    params![a, b, new_w, q_json, now],
                );
            }
        }
    }

    tx.commit()
        .map_err(|e| format!("Failed to commit click tx: {e}"))?;
    Ok(())
}

/// Load current decayed attention boost scores for a set of document paths.
/// Returns a bounded boost in `[0.0, 15.0]` only for documents with real repeat/click attention.
pub fn load_attention_boosts(
    conn: &Connection,
    paths: &[String],
    weight: f64,
) -> HashMap<String, f64> {
    let mut out = HashMap::new();
    if paths.is_empty() || weight <= 0.0 {
        return out;
    }
    let now = now_secs();
    let Ok(mut stmt) = conn.prepare(
        "SELECT impression_count, click_count, decayed_heat, last_hit_at
         FROM attention_doc_stats WHERE path=?1",
    ) else {
        return out;
    };
    for path in paths {
        if let Ok(Some((impressions, clicks, raw_heat, last_ts))) = stmt
            .query_row([path.as_str()], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, i64>(1)?,
                    r.get::<_, f64>(2)?,
                    r.get::<_, i64>(3)?,
                ))
            })
            .optional()
        {
            if clicks > 0 || impressions >= 2 {
                let heat = decay_heat(raw_heat, last_ts, now);
                let boost = ((1.0 + heat).ln() * weight).clamp(0.0, 15.0);
                if boost > 0.0 {
                    out.insert(path.clone(), boost);
                }
            }
        }
    }
    out
}

/// Fetch top hot documents (both wiki pages and uncompiled raw sources).
pub fn query_hot_documents(conn: &Connection, limit: usize) -> Vec<HotDocumentStat> {
    let now = now_secs();
    let Ok(mut stmt) = conn.prepare(
        "SELECT s.path, COALESCE(d.title, s.path), COALESCE(d.source_kind, 'wiki'),
                s.impression_count, s.click_count, s.decayed_heat, s.last_hit_at
         FROM attention_doc_stats s
         LEFT JOIN documents d ON d.path = s.path
         WHERE s.decayed_heat > 0.01
         ORDER BY s.decayed_heat DESC
         LIMIT ?1",
    ) else {
        return Vec::new();
    };
    let mut rows: Vec<HotDocumentStat> = stmt
        .query_map([limit as i64], |r| {
            let raw_heat: f64 = r.get(5)?;
            let last_hit_at: i64 = r.get(6)?;
            Ok(HotDocumentStat {
                path: r.get(0)?,
                title: r.get(1)?,
                source_kind: r.get(2)?,
                impression_count: r.get::<_, i64>(3)?.max(0) as usize,
                click_count: r.get::<_, i64>(4)?.max(0) as usize,
                heat: decay_heat(raw_heat, last_hit_at, now),
                last_hit_at,
            })
        })
        .map(|it| it.flatten().collect())
        .unwrap_or_default();
    rows.sort_by(|a, b| b.heat.total_cmp(&a.heat));
    rows
}

/// Detect repeated zero-hit or low-confidence search queries ("Knowledge Gaps").
pub fn query_knowledge_gaps(
    conn: &Connection,
    min_searches: usize,
    low_score_threshold: f64,
    limit: usize,
) -> Vec<QueryGapCandidate> {
    let Ok(mut stmt) = conn.prepare(
        "SELECT normalized_query,
                MAX(query) AS sample_query,
                COUNT(*) AS cnt,
                AVG(hit_count) AS avg_hits,
                MAX(top_score) AS max_score,
                MAX(created_at) AS last_at
         FROM attention_queries
         WHERE normalized_query != ''
         GROUP BY normalized_query
         HAVING COUNT(*) >= ?1 AND (AVG(hit_count) < 1.0 OR MAX(top_score) < ?2)
         ORDER BY cnt DESC, last_at DESC
         LIMIT ?3",
    ) else {
        return Vec::new();
    };
    stmt.query_map(
        params![min_searches as i64, low_score_threshold, limit as i64],
        |r| {
            Ok(QueryGapCandidate {
                normalized_query: r.get(0)?,
                sample_query: r.get(1)?,
                search_count: r.get::<_, i64>(2)?.max(0) as usize,
                avg_hits: r.get(3)?,
                max_top_score: r.get(4)?,
                last_searched_at: r.get(5)?,
            })
        },
    )
    .map(|it| it.flatten().collect())
    .unwrap_or_default()
}

/// Detect wiki page pairs frequently retrieved/clicked together that are NOT yet linked.
pub fn query_emerging_links(
    conn: &Connection,
    min_hits: usize,
    min_weight: f64,
    limit: usize,
) -> Vec<EmergingLinkCandidate> {
    let now = now_secs();
    let Ok(mut stmt) = conn.prepare(
        "SELECT c.path_a, COALESCE(da.title, c.path_a), COALESCE(da.links_json, '[]'),
                c.path_b, COALESCE(db.title, c.path_b), COALESCE(db.links_json, '[]'),
                c.weight, c.hit_count, c.shared_queries_json, c.last_seen_at
         FROM attention_cooccurrence c
         JOIN documents da ON da.path = c.path_a AND da.source_kind = 'wiki'
         JOIN documents db ON db.path = c.path_b AND db.source_kind = 'wiki'
         WHERE c.hit_count >= ?1 AND c.weight >= ?2
         ORDER BY c.weight DESC
         LIMIT ?3",
    ) else {
        return Vec::new();
    };

    let mut out = Vec::new();
    if let Ok(rows) = stmt.query_map(params![min_hits as i64, min_weight, (limit * 3) as i64], |r| {
        Ok((
            r.get::<_, String>(0)?,
            r.get::<_, String>(1)?,
            r.get::<_, String>(2)?,
            r.get::<_, String>(3)?,
            r.get::<_, String>(4)?,
            r.get::<_, String>(5)?,
            r.get::<_, f64>(6)?,
            r.get::<_, i64>(7)?,
            r.get::<_, String>(8)?,
            r.get::<_, i64>(9)?,
        ))
    }) {
        for row in rows.flatten() {
            let (pa, ta, la_raw, pb, tb, lb_raw, raw_w, hits, q_raw, last_ts) = row;
            let w = decay_heat(raw_w, last_ts, now);
            if w < min_weight {
                continue;
            }
            let la: Vec<String> = serde_json::from_str(&la_raw).unwrap_or_default();
            let lb: Vec<String> = serde_json::from_str(&lb_raw).unwrap_or_default();
            if already_linked(&pa, &ta, &la, &pb, &tb, &lb) {
                continue;
            }
            let shared_queries: Vec<String> = serde_json::from_str(&q_raw).unwrap_or_default();
            out.push(EmergingLinkCandidate {
                path_a: pa,
                title_a: ta,
                path_b: pb,
                title_b: tb,
                weight: w,
                hit_count: hits.max(0) as usize,
                shared_queries,
            });
            if out.len() >= limit {
                break;
            }
        }
    }
    out
}

fn already_linked(
    path_a: &str,
    title_a: &str,
    links_a: &[String],
    path_b: &str,
    title_b: &str,
    links_b: &[String],
) -> bool {
    let norm = |s: &str| {
        s.trim()
            .trim_end_matches(".md")
            .replace('\\', "/")
            .to_lowercase()
    };
    let stem = |p: &str| {
        std::path::Path::new(p)
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_lowercase()
    };
    let targets_b = [norm(path_b), norm(title_b), stem(path_b)];
    let targets_a = [norm(path_a), norm(title_a), stem(path_a)];
    let a_to_b = links_a.iter().any(|l| {
        let nl = norm(l);
        targets_b.iter().any(|t| !t.is_empty() && (nl == *t || nl.ends_with(&format!("/{t}"))))
    });
    let b_to_a = links_b.iter().any(|l| {
        let nl = norm(l);
        targets_a.iter().any(|t| !t.is_empty() && (nl == *t || nl.ends_with(&format!("/{t}"))))
    });
    a_to_b || b_to_a
}

/// Detect cold / zero-attention isolated wiki pages.
pub fn query_cold_pages(conn: &Connection, limit: usize) -> Vec<ColdPageCandidate> {
    let Ok(mut stmt) = conn.prepare(
        "SELECT d.path, d.title, d.links_json, COALESCE(s.impression_count, 0) AS imp
         FROM documents d
         LEFT JOIN attention_doc_stats s ON s.path = d.path
         WHERE d.source_kind = 'wiki'
           AND d.path NOT IN ('wiki/index.md', 'wiki/log.md', 'wiki/overview.md', 'wiki/attention-digest.md')
           AND COALESCE(s.impression_count, 0) = 0
         ORDER BY d.mtime ASC
         LIMIT ?1",
    ) else {
        return Vec::new();
    };
    stmt.query_map([limit as i64], |r| {
        let links_raw: String = r.get(2)?;
        let links: Vec<String> = serde_json::from_str(&links_raw).unwrap_or_default();
        Ok(ColdPageCandidate {
            path: r.get(0)?,
            title: r.get(1)?,
            outgoing_links: links.len(),
            impression_count: r.get::<_, i64>(3)?.max(0) as usize,
        })
    })
    .map(|it| it.flatten().collect())
    .unwrap_or_default()
}

/// Summarize total recorded search queries and top recurring query terms.
pub fn query_attention_totals(conn: &Connection) -> (usize, usize, BTreeMap<String, usize>) {
    let total_queries: i64 = conn
        .query_row("SELECT COUNT(*) FROM attention_queries", [], |r| r.get(0))
        .unwrap_or(0);
    let total_clicks: i64 = conn
        .query_row(
            "SELECT COALESCE(SUM(click_count), 0) FROM attention_doc_stats",
            [],
            |r| r.get(0),
        )
        .unwrap_or(0);
    let mut topic_counts = BTreeMap::new();
    if let Ok(mut stmt) = conn.prepare(
        "SELECT tokens_json FROM attention_queries ORDER BY created_at DESC LIMIT 200",
    ) {
        if let Ok(rows) = stmt.query_map([], |r| r.get::<_, String>(0)) {
            for raw in rows.flatten() {
                if let Ok(toks) = serde_json::from_str::<Vec<String>>(&raw) {
                    for tok in toks {
                        if tok.chars().count() >= 2 {
                            *topic_counts.entry(tok).or_insert(0) += 1;
                        }
                    }
                }
            }
        }
    }
    (
        total_queries.max(0) as usize,
        total_clicks.max(0) as usize,
        topic_counts,
    )
}
