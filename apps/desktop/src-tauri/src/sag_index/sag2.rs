//! SAG2 v10 Multi-Hop Retrieval, Bridge Term Extraction, Alias Repair & DPP Diversification.
//!
//! Adapted from Zleap-AI/SAG-Wiki `core/src/retrieval.rs` & `core/src/sag2_v10.rs` (MIT License).

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use fancy_regex::Regex;
use indexmap::IndexMap;
use unicode_casefold::UnicodeCaseFold;
use unicode_normalization::{char::canonical_combining_class, UnicodeNormalization};

use super::jev::score_with_jev;
use super::store::SagIndexStore;
use super::text::{match_query, quote, tokenize};
use super::types::{ChunkCandidate, ExpansionTerm, SagHopTrace, SagSearchConfig};

static NAMES: LazyLock<Regex> = LazyLock::new(|| {
    let word = r"(?:\p{Lu}\.|\p{Lu}[\p{L}\p{M}]*(?:[-’']\p{Lu}[\p{L}\p{M}]*)*)";
    Regex::new(&format!(
        r"(?<![\p{{L}}\p{{N}}]){word}(?:[ \t]+{word})+(?![\p{{L}}\p{{N}}])"
    ))
    .unwrap()
});

static SENTENCES: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"(?<!\b[A-Z])[.!?]\s+|[。！？]+\s*|\n+").unwrap());

fn folded(text: &str) -> String {
    let mut latin = false;
    let mut result = String::new();
    for c in text.nfkd() {
        if canonical_combining_class(c) != 0 {
            if !latin {
                result.push(c);
            }
        } else {
            result.push(c);
            latin = c.is_ascii_alphabetic()
                || matches!(c as u32, 0x00c0..=0x024f | 0x1e00..=0x1eff | 0xab30..=0xab6f);
        }
    }
    result.nfkc().collect()
}

fn words(text: &str) -> Vec<String> {
    static WORDS: LazyLock<regex::Regex> =
        LazyLock::new(|| regex::Regex::new(r"[\p{L}\p{N}]+").unwrap());
    let folded: String = text.case_fold().collect();
    WORDS
        .find_iter(&folded)
        .map(|matched| matched.as_str().to_owned())
        .collect()
}

/// Extract unique case-folded vocabulary terms for corpus-level IDF & DPP diversification.
pub fn extract_vocabulary(content: &str) -> HashSet<String> {
    words(content).into_iter().collect()
}

/// Corpus-level lexical statistics for query alias repair, phrase resolution,
/// and Determinantal Point Process (DPP) result diversification.
pub struct Corpus {
    aliases: HashMap<String, String>,
    names: Option<Regex>,
    titles: HashSet<String>,
    idf: HashMap<String, f64>,
}

impl Corpus {
    pub fn from_vocabulary(documents: Vec<(String, HashSet<String>)>) -> Result<Self, String> {
        let n = documents.len().max(1) as f64;
        let mut names: HashMap<String, HashSet<String>> = HashMap::new();
        let mut titles = HashSet::new();
        let mut frequencies = HashMap::<String, usize>::new();

        for (title, terms) in documents {
            let name = title.nfkc().case_fold().collect::<String>();
            names.entry(folded(&name)).or_default().insert(name);
            let title_terms = tokenize(&title);
            if title_terms.len() >= 2 {
                titles.insert(title_terms.join(" "));
            }
            for word in terms {
                *frequencies.entry(word).or_default() += 1;
            }
        }

        let aliases: HashMap<String, String> = names
            .into_iter()
            .filter_map(|(alias, values)| {
                if values.len() == 1 && !values.contains(&alias) {
                    Some((alias, values.into_iter().next().unwrap()))
                } else {
                    None
                }
            })
            .collect();

        let mut keys: Vec<&String> = aliases.keys().collect();
        keys.sort_by(|a, b| b.chars().count().cmp(&a.chars().count()).then(a.cmp(b)));
        let pattern = if keys.is_empty() {
            None
        } else {
            let joined = keys
                .into_iter()
                .map(|s| regex::escape(s))
                .collect::<Vec<_>>()
                .join("|");
            Regex::new(&format!(
                r"(?i)(?<![\p{{L}}\p{{N}}])(?:{joined})(?![\p{{L}}\p{{N}}])"
            ))
            .ok()
        };

        let idf = frequencies
            .into_iter()
            .map(|(term, df)| (term, ((1.0 + n) / (1.0 + df as f64)).ln() + 1.0))
            .collect();

        Ok(Self {
            aliases,
            names: pattern,
            titles,
            idf,
        })
    }

    /// Repair unaccented/case-folded entity names in queries when the accented corpus form hits.
    pub fn repair(&self, text: &str, has_hits: impl Fn(&str) -> bool) -> String {
        let Some(pattern) = &self.names else {
            return text.to_owned();
        };
        let mut result = String::new();
        let mut end = 0;
        for matched in pattern.find_iter(text).flatten() {
            result.push_str(&text[end..matched.start()]);
            let source = matched.as_str();
            let key: String = source.case_fold().collect();
            if let Some(target) = self.aliases.get(&key) {
                if !has_hits(&tokenize(source).join(" ")) && has_hits(&tokenize(target).join(" ")) {
                    result.push_str(target);
                } else {
                    result.push_str(source);
                }
            } else {
                result.push_str(source);
            }
            end = matched.end();
        }
        result.push_str(&text[end..]);
        result
    }

    pub fn resolve_terms(
        &self,
        store: &SagIndexStore,
        terms: &mut [ExpansionTerm],
        excluded: &[i64],
    ) {
        let has_hits = |term: &str| {
            store
                .has_match(&quote(term), excluded)
                .unwrap_or(false)
        };
        for term in terms {
            if has_hits(&term.term) {
                continue;
            }
            let repaired = self.repair(&term.term, &has_hits);
            if repaired != term.term {
                term.term = tokenize(&repaired).join(" ");
            }
            if term.kind == "name_phrase" && !has_hits(&term.term) {
                let parts: Vec<&str> = term.term.split_whitespace().collect();
                let mut matches = Vec::new();
                for start in 0..parts.len() {
                    for end in start + 2..=parts.len() {
                        let name = parts[start..end].join(" ");
                        if self.titles.contains(&name) {
                            matches.push((end - start, name));
                        }
                    }
                }
                matches.sort_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
                if let Some((_, name)) = matches.first() {
                    if has_hits(name) {
                        term.term = name.clone();
                    }
                }
            }
        }
    }

    /// Greedy Cholesky Determinantal Point Process (DPP) diversification on top-10 candidates.
    pub fn diversify(&self, candidates: &mut [ChunkCandidate]) {
        let n = candidates.len().min(10);
        if n <= 1 {
            return;
        }
        let vectors: Vec<IndexMap<String, f64>> = candidates[..n]
            .iter()
            .map(|c| {
                let mut counts = IndexMap::<String, usize>::new();
                for term in words(&c.content) {
                    *counts.entry(term).or_default() += 1;
                }
                let mut vector: IndexMap<String, f64> = counts
                    .into_iter()
                    .map(|(term, count)| {
                        let idf = self.idf.get(&term).copied().unwrap_or(1.0);
                        (term, (1.0 + (count as f64).ln()) * idf)
                    })
                    .collect();
                let norm = vector.values().map(|v| v * v).sum::<f64>().sqrt();
                if norm > 0.0 {
                    for value in vector.values_mut() {
                        *value /= norm;
                    }
                }
                vector
            })
            .collect();

        let mut kernel = vec![vec![0.0_f64; n]; n];
        let mut residual: Vec<f64> = candidates[..n]
            .iter()
            .map(|c| c.score.max(0.0) * c.score.max(0.0))
            .collect();
        for i in 0..n {
            for j in 0..n {
                kernel[i][j] = if i == j {
                    residual[i]
                } else {
                    candidates[i].score.max(0.0)
                        * candidates[j].score.max(0.0)
                        * vectors[i]
                            .iter()
                            .map(|(term, val)| val * vectors[j].get(term).unwrap_or(&0.0))
                            .sum::<f64>()
                };
            }
        }

        let maximum = residual.iter().copied().fold(0.0, f64::max);
        let tolerance = n as f64 * (f64::from_bits(maximum.to_bits() + 1) - maximum);
        let mut coefficients = vec![Vec::<f64>::new(); n];
        let mut remaining: Vec<usize> = (0..n).collect();
        let mut order = Vec::with_capacity(n);

        while !remaining.is_empty() {
            let winner = *remaining
                .iter()
                .max_by(|&&a, &&b| residual[a].total_cmp(&residual[b]).then(b.cmp(&a)))
                .unwrap();
            if residual[winner] <= tolerance {
                order.extend(remaining);
                break;
            }
            order.push(winner);
            remaining.retain(|&i| i != winner);
            let denominator = residual[winner].sqrt();
            if denominator <= 0.0 {
                order.extend(remaining);
                break;
            }
            for &i in &remaining {
                let dot: f64 = coefficients[winner]
                    .iter()
                    .zip(&coefficients[i])
                    .map(|(a, b)| a * b)
                    .sum();
                let projection = (kernel[winner][i] - dot) / denominator;
                coefficients[i].push(projection);
                residual[i] = (residual[i] - projection * projection).max(0.0);
            }
        }

        let snapshot = candidates[..n].to_vec();
        for (pos, idx) in order.into_iter().enumerate() {
            candidates[pos] = snapshot[idx].clone();
        }
    }
}

fn name_phrases(s: &str) -> Vec<(usize, usize, String)> {
    NAMES
        .find_iter(s)
        .flatten()
        .map(|m| (m.start(), m.end(), tokenize(m.as_str()).join(" ")))
        .filter(|(_, _, term)| !term.is_empty())
        .collect()
}

fn split_sentences(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut end = 0;
    for m in SENTENCES.find_iter(text).flatten() {
        out.push(&text[end..m.start()]);
        end = m.end();
    }
    out.push(&text[end..]);
    out
}

/// Extract high-IDF, query-context-boosted bridge terms from seed passages for multi-hop expansion.
pub fn expansion_terms(
    store: &SagIndexStore,
    query: &str,
    seeds: &[ChunkCandidate],
    limit: usize,
) -> Result<Vec<ExpansionTerm>, String> {
    if seeds.is_empty() || limit == 0 {
        return Ok(Vec::new());
    }
    let query_words = tokenize(query);
    let query_set: HashSet<String> = query_words.into_iter().collect();
    let max_score = seeds.iter().map(|s| s.score).fold(0.0_f64, f64::max);

    let mut passages = Vec::with_capacity(seeds.len());
    let mut vocabulary: HashSet<String> = query_set.clone();

    for seed in seeds {
        let mut parts = Vec::new();
        for sentence in split_sentences(&seed.content) {
            let names = name_phrases(sentence);
            let mut ungrouped = String::new();
            let mut end = 0;
            for (start, stop, _) in &names {
                ungrouped.push_str(&sentence[end..*start]);
                ungrouped.push(' ');
                end = *stop;
            }
            ungrouped.push_str(&sentence[end..]);
            let mut toks = tokenize(&ungrouped);
            toks.extend(names.iter().map(|(_, _, t)| t.clone()));
            vocabulary.extend(toks.iter().cloned());
            parts.push((sentence.to_owned(), toks, names));
        }
        passages.push((seed, parts));
    }

    let total = store.chunk_count()?.max(1) as f64;
    let vocab_vec: Vec<String> = vocabulary.into_iter().collect();
    let freqs = store.frequencies(&vocab_vec)?;
    let idf = |term: &str| -> f64 {
        let df = freqs.get(term).copied().unwrap_or(0) as f64;
        (1.0 + (total - df + 0.5) / (df + 0.5)).ln()
    };

    let mut ranked: HashMap<String, ExpansionTerm> = HashMap::new();
    for (seed, parts) in passages {
        let weight = 0.5
            + 0.5
                * if max_score > 0.0 {
                    (seed.score / max_score).clamp(0.0, 1.0)
                } else {
                    0.0
                };
        let mut counts: IndexMap<String, usize> = IndexMap::new();
        let mut contexts: HashMap<String, f64> = HashMap::new();
        let mut name_terms = HashSet::new();

        for (sentence, toks, names) in &parts {
            let mut unique = HashSet::new();
            let mut context = 0.0;
            for word in tokenize(sentence) {
                if unique.insert(word.clone()) && query_set.contains(&word) {
                    context += idf(&word);
                }
            }
            for word in toks {
                *counts.entry(word.clone()).or_default() += 1;
                let entry = contexts.entry(word.clone()).or_default();
                *entry = entry.max(context);
            }
            name_terms.extend(names.iter().map(|(_, _, t)| t.clone()));
        }

        for (term, tf) in counts {
            if term.chars().count() < 2
                || tokenize(&term).iter().all(|w| query_set.contains(w))
                || freqs.get(&term).copied().unwrap_or(0) == 0
            {
                continue;
            }
            let ctx = contexts.get(&term).copied().unwrap_or(0.0);
            let score = (1.0 + (tf as f64).ln()) * idf(&term) * (1.0 + ctx) * weight;
            if !ranked.contains_key(&term) || score > ranked[&term].score {
                ranked.insert(
                    term.clone(),
                    ExpansionTerm {
                        kind: if name_terms.contains(&term) {
                            "name_phrase".into()
                        } else {
                            "word".into()
                        },
                        term,
                        score,
                    },
                );
            }
        }
    }

    let mut terms: Vec<ExpansionTerm> = ranked.into_values().collect();
    terms.sort_by(|a, b| b.score.total_cmp(&a.score).then_with(|| a.term.cmp(&b.term)));
    terms.truncate(limit);
    Ok(terms)
}

/// Round-robin interleave and deduplicate candidate lists from multiple expansion terms.
pub fn interleave(lists: Vec<Vec<ChunkCandidate>>, limit: usize) -> Vec<ChunkCandidate> {
    let mut seen = HashSet::new();
    let mut result = Vec::new();
    for rank in 0..limit {
        for list in &lists {
            if let Some(c) = list.get(rank) {
                if seen.insert(c.id) {
                    let mut item = c.clone();
                    item.order = result.len();
                    result.push(item);
                    if result.len() == limit {
                        return result;
                    }
                }
            }
        }
    }
    result
}

/// Local fallback scoring when JEV is disabled or unreachable:
/// normalizes BM25 scores into `[0, 1]` and gently decays later-hop candidates
/// so direct Hop-0 matches remain prioritized unless Hop-1/2 matches are strong.
fn score_locally(mut pool: Vec<ChunkCandidate>, hop: usize) -> Vec<ChunkCandidate> {
    let max_bm25 = pool
        .iter()
        .map(|c| (-c.bm25).max(0.0))
        .fold(0.0_f64, f64::max)
        .max(1e-6);
    for c in &mut pool {
        let norm_bm25 = ((-c.bm25).max(0.0) / max_bm25).clamp(0.0, 1.0);
        let hop_decay = match c.hop {
            0 => 1.0,
            1 => 0.82,
            _ => 0.68,
        };
        let blended = if hop > 0 && c.previous_score.is_some() {
            c.previous_score.unwrap().max(norm_bm25 * hop_decay)
        } else {
            norm_bm25 * hop_decay
        };
        c.score = blended;
    }
    pool
}

fn rank_candidates(mut candidates: Vec<ChunkCandidate>) -> Vec<ChunkCandidate> {
    candidates.sort_by(|a, b| {
        b.score
            .total_cmp(&a.score)
            .then_with(|| a.hop.cmp(&b.hop))
            .then_with(|| a.order.cmp(&b.order))
            .then_with(|| a.id.cmp(&b.id))
    });
    candidates
}

pub struct Sag2RetrievalOutput {
    pub candidates: Vec<ChunkCandidate>,
    pub traces: Vec<SagHopTrace>,
    pub used_jev: bool,
}

/// Execute the full SAG2 v10 multi-hop retrieval loop over `SagIndexStore`.
pub async fn retrieve_multihop(
    store: &SagIndexStore,
    query: &str,
    cfg: &SagSearchConfig,
) -> Result<Sag2RetrievalOutput, String> {
    let max_hops = cfg.max_hops.min(2);
    let candidate_k = cfg.candidate_k.clamp(10, 150);
    let seed_k = cfg.seed_k.clamp(2, 20);
    let term_limit = cfg.expansion_term_limit.clamp(4, 30);

    let corpus = store.load_corpus()?;
    let repaired = corpus.repair(query, |term| {
        store.has_match(&quote(term), &[]).unwrap_or(false)
    });
    let expression = match_query(&repaired);
    if expression.is_empty() {
        return Ok(Sag2RetrievalOutput {
            candidates: Vec::new(),
            traces: Vec::new(),
            used_jev: false,
        });
    }

    let mut retained: Vec<ChunkCandidate> = Vec::new();
    let mut frontier: Vec<ChunkCandidate> = Vec::new();
    let mut expanded: HashSet<i64> = HashSet::new();
    let mut seen: HashSet<i64> = HashSet::new();
    let mut carried: IndexMap<i64, ChunkCandidate> = IndexMap::new();
    let mut protected: IndexMap<i64, ChunkCandidate> = IndexMap::new();
    let mut latest: IndexMap<i64, ChunkCandidate> = IndexMap::new();
    let mut traces: Vec<SagHopTrace> = Vec::new();
    let mut used_jev = false;

    for hop in 0..=max_hops {
        if hop > 0 && frontier.is_empty() {
            break;
        }
        let mut terms = if hop > 0 {
            expansion_terms(store, query, &frontier, term_limit)?
        } else {
            Vec::new()
        };
        if hop > 0 && terms.is_empty() {
            break;
        }

        let excluded: Vec<i64> = seen.iter().copied().collect();
        if !terms.is_empty() {
            corpus.resolve_terms(store, &mut terms, &excluded);
        }

        let candidates = if hop == 0 {
            let hits = store.bm25_search(&expression, None, &excluded, candidate_k, 0)?;
            for c in hits.iter().take(5) {
                protected.insert(c.id, c.clone());
            }
            hits
        } else {
            let ranking = format!(
                "{} OR ({expression})",
                terms
                    .iter()
                    .map(|t| quote(&t.term))
                    .collect::<Vec<_>>()
                    .join(" OR ")
            );
            let mut lists = Vec::with_capacity(terms.len());
            for term in &terms {
                let req = quote(&term.term);
                if let Ok(list) =
                    store.bm25_search(&ranking, Some(&req), &excluded, candidate_k, hop)
                {
                    if !list.is_empty() {
                        lists.push(list);
                    }
                }
            }
            interleave(lists, candidate_k)
        };

        if candidates.is_empty() {
            break;
        }

        for c in &frontier {
            carried.insert(c.id, c.clone());
        }

        let mut pool: IndexMap<i64, ChunkCandidate> = IndexMap::new();
        if hop > 0 {
            for (id, c) in &protected {
                pool.insert(*id, c.clone());
            }
            for (id, c) in &carried {
                pool.insert(*id, c.clone());
            }
        }
        for c in &candidates {
            pool.entry(c.id).or_insert_with(|| c.clone());
        }

        let evidence: Vec<ChunkCandidate> = if hop == 2 {
            retained
                .iter()
                .take(10)
                .cloned()
                .map(|mut c| {
                    c.previous_score = Some(c.score);
                    c
                })
                .collect()
        } else if hop > 0 {
            let mut ev = carried.clone();
            for c in candidates.iter().take(seed_k) {
                ev.entry(c.id).or_insert_with(|| c.clone());
            }
            ev.into_values().collect()
        } else {
            Vec::new()
        };

        traces.push(SagHopTrace {
            hop,
            candidate_count: candidates.len(),
            terms,
        });

        let pool_vec: Vec<ChunkCandidate> = pool.into_values().collect();
        let scored = if cfg.jev_enabled && !cfg.jev_endpoint.trim().is_empty() {
            match score_with_jev(cfg, query, pool_vec.clone(), &evidence).await {
                Ok(jev_scored) => {
                    used_jev = true;
                    jev_scored
                }
                Err(err) => {
                    eprintln!("[SAG2] JEV scoring failed on hop {hop}, falling back to local BM25: {err}");
                    score_locally(pool_vec, hop)
                }
            }
        } else {
            score_locally(pool_vec, hop)
        };

        retained = rank_candidates(scored);
        for c in &retained {
            latest.insert(c.id, c.clone());
        }
        seen.extend(retained.iter().map(|c| c.id));
        frontier = retained
            .iter()
            .filter(|c| !expanded.contains(&c.id))
            .take(seed_k)
            .cloned()
            .collect();
        expanded.extend(frontier.iter().map(|c| c.id));
    }

    if cfg.diversify && retained.len() > 1 {
        corpus.diversify(&mut retained);
    }

    Ok(Sag2RetrievalOutput {
        candidates: retained,
        traces,
        used_jev,
    })
}
