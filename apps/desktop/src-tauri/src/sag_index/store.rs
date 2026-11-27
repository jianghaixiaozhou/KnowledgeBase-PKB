//! Embedded SQLite WAL + Contentless FTS5 + `sag_bm25` index store.
//!
//! Adapted from Zleap-AI/SAG-Wiki `core/src/store.rs` (MIT License) and tailored
//! for LLM Wiki's per-project `.llm-wiki/fast_index.sqlite` layout.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Instant, UNIX_EPOCH};

use indexmap::IndexMap;
use rusqlite::{params, Connection, OptionalExtension};
use sha2::{Digest, Sha256};
use walkdir::WalkDir;

use crate::commands::search::{extract_graph_links, extract_image_refs, extract_title, SearchImageRef};

use super::sag2::{extract_vocabulary, Corpus};
use super::text::{self, DEFAULT_CHUNK_CHARS};
use super::types::{CachedGraphDoc, ChunkCandidate, SagIndexStatus, SagSyncStats};

const MAX_SYNC_FILES: usize = 20_000;
const MAX_INDEXABLE_FILE_BYTES: u64 = 16 * 1024 * 1024;
const QUERY_CACHE_LIMIT: usize = 256;

extern "C" {
    fn sag_register_rank(db: *mut rusqlite::ffi::sqlite3) -> std::os::raw::c_int;
}

fn register_sag_rank(conn: &Connection) -> Result<(), String> {
    let rc = unsafe { sag_register_rank(conn.handle()) };
    if rc != rusqlite::ffi::SQLITE_OK {
        return Err(format!("Failed to register sag_rank SQLite extension (code {rc})"));
    }
    let _ = conn.pragma_update(None, "mmap_size", 2_147_483_648_i64);
    Ok(())
}

fn sha256_hex(bytes: &[u8]) -> String {
    format!("{:x}", Sha256::digest(bytes))
}

fn normalize_rel_path(path: &str) -> String {
    path.replace('\\', "/").trim_start_matches('/').to_string()
}

fn file_mtime_secs(meta: &fs::Metadata) -> i64 {
    meta.modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

#[derive(Clone, Hash, PartialEq, Eq)]
struct CandidateQueryKey {
    expression: String,
    required: Option<String>,
    excluded: Vec<i64>,
    limit: usize,
}

#[derive(Default)]
struct QueryCache {
    version: Option<i64>,
    rank_stats: IndexMap<String, Vec<u8>>,
    frequencies: HashMap<String, usize>,
    corpus: Option<Arc<Corpus>>,
    candidates: IndexMap<CandidateQueryKey, Vec<ChunkCandidate>>,
}

impl QueryCache {
    fn ensure_version(&mut self, version: i64) {
        if self.version != Some(version) {
            self.rank_stats.clear();
            self.frequencies.clear();
            self.corpus = None;
            self.candidates.clear();
            self.version = Some(version);
        }
    }
}

pub struct SagIndexStore {
    db_path: PathBuf,
    conn: Mutex<Connection>,
    cache: Mutex<QueryCache>,
}

static STORE_REGISTRY: OnceLock<Mutex<HashMap<String, Arc<SagIndexStore>>>> = OnceLock::new();

/// Return a cached `SagIndexStore` handle for the given project root,
/// creating `<project_path>/.llm-wiki/fast_index.sqlite` if needed.
pub fn get_or_open_store(project_path: &Path) -> Result<Arc<SagIndexStore>, String> {
    let key = project_path
        .canonicalize()
        .unwrap_or_else(|_| project_path.to_path_buf())
        .to_string_lossy()
        .replace('\\', "/");
    let registry = STORE_REGISTRY.get_or_init(|| Mutex::new(HashMap::new()));
    if let Ok(guard) = registry.lock() {
        if let Some(existing) = guard.get(&key) {
            return Ok(existing.clone());
        }
    }
    let db_path = project_path.join(".llm-wiki").join("fast_index.sqlite");
    let store = Arc::new(SagIndexStore::open(&db_path)?);
    if let Ok(mut guard) = registry.lock() {
        guard.insert(key, store.clone());
    }
    Ok(store)
}

impl SagIndexStore {
    pub fn open(db_path: &Path) -> Result<Self, String> {
        if let Some(parent) = db_path.parent() {
            fs::create_dir_all(parent)
                .map_err(|e| format!("Failed to create index directory: {e}"))?;
        }
        let conn = Connection::open(db_path)
            .map_err(|e| format!("Failed to open fast index SQLite DB: {e}"))?;
        register_sag_rank(&conn)?;
        conn.execute_batch(
            "PRAGMA journal_mode=WAL;
             PRAGMA synchronous=NORMAL;
             PRAGMA foreign_keys=ON;
             PRAGMA busy_timeout=5000;
             CREATE TABLE IF NOT EXISTS metadata(
                 id INTEGER PRIMARY KEY CHECK(id=1),
                 version INTEGER NOT NULL DEFAULT 0
             );
             INSERT OR IGNORE INTO metadata(id, version) VALUES(1, 0);
             CREATE TABLE IF NOT EXISTS documents(
                 id INTEGER PRIMARY KEY AUTOINCREMENT,
                 path TEXT UNIQUE NOT NULL,
                 source_kind TEXT NOT NULL,
                 title TEXT NOT NULL,
                 hash TEXT NOT NULL,
                 mtime INTEGER NOT NULL,
                 size INTEGER NOT NULL,
                 links_json TEXT NOT NULL DEFAULT '[]',
                 images_json TEXT NOT NULL DEFAULT '[]'
             );
             CREATE INDEX IF NOT EXISTS idx_documents_kind ON documents(source_kind);
             CREATE TABLE IF NOT EXISTS chunks(
                 id INTEGER PRIMARY KEY AUTOINCREMENT,
                 document_id INTEGER NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                 heading TEXT NOT NULL,
                 start_line INTEGER NOT NULL,
                 end_line INTEGER NOT NULL,
                 start_byte INTEGER NOT NULL,
                 end_byte INTEGER NOT NULL,
                 snippet_text TEXT NOT NULL
             );
             CREATE INDEX IF NOT EXISTS idx_chunks_doc ON chunks(document_id);
             CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts5(
                 title,
                 heading,
                 body,
                 content='',
                 contentless_delete=1
             );
             CREATE VIRTUAL TABLE IF NOT EXISTS chunk_vocab USING fts5vocab(chunk_fts, 'col');
             CREATE TABLE IF NOT EXISTS retrieval_vocabulary(
                 document_id INTEGER PRIMARY KEY REFERENCES documents(id) ON DELETE CASCADE,
                 terms TEXT NOT NULL
             );",
        )
        .map_err(|e| format!("Failed to initialize fast index schema: {e}"))?;
        conn.execute_batch(super::attention::ATTENTION_SCHEMA_SQL)
            .map_err(|e| format!("Failed to initialize attention schema: {e}"))?;

        Ok(Self {
            db_path: db_path.to_path_buf(),
            conn: Mutex::new(conn),
            cache: Mutex::new(QueryCache::default()),
        })
    }

    pub fn with_conn<T>(&self, f: impl FnOnce(&Connection) -> Result<T, String>) -> Result<T, String> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        f(&conn)
    }

    pub fn with_conn_mut<T>(&self, f: impl FnOnce(&mut Connection) -> Result<T, String>) -> Result<T, String> {
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        f(&mut conn)
    }

    pub fn version(&self) -> Result<i64, String> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        conn.query_row("SELECT version FROM metadata WHERE id=1", [], |r| r.get(0))
            .map_err(|e| format!("Failed to read index version: {e}"))
    }

    pub fn chunk_count(&self) -> Result<usize, String> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let count: i64 = conn
            .query_row("SELECT COUNT(*) FROM chunks", [], |r| r.get(0))
            .map_err(|e| format!("Failed to count chunks: {e}"))?;
        Ok(count.max(0) as usize)
    }

    pub fn status(&self, jev_configured: bool) -> Result<SagIndexStatus, String> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let version: i64 = conn
            .query_row("SELECT version FROM metadata WHERE id=1", [], |r| r.get(0))
            .unwrap_or(0);
        let document_count: i64 = conn
            .query_row("SELECT COUNT(*) FROM documents", [], |r| r.get(0))
            .unwrap_or(0);
        let wiki_count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM documents WHERE source_kind='wiki'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let extracted_count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM documents WHERE source_kind='extracted'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let source_count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM documents WHERE source_kind='source'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let chunk_count: i64 = conn
            .query_row("SELECT COUNT(*) FROM chunks", [], |r| r.get(0))
            .unwrap_or(0);
        let db_size_bytes = fs::metadata(&self.db_path).map(|m| m.len()).unwrap_or(0);

        Ok(SagIndexStatus {
            db_path: self.db_path.to_string_lossy().to_string(),
            db_size_bytes,
            document_count: document_count.max(0) as usize,
            wiki_count: wiki_count.max(0) as usize,
            extracted_count: extracted_count.max(0) as usize,
            source_count: source_count.max(0) as usize,
            chunk_count: chunk_count.max(0) as usize,
            index_version: version,
            jev_configured,
        })
    }

    /// Clear all indexed rows so the next sync performs a clean rebuild.
    pub fn clear_all(&self) -> Result<(), String> {
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let tx = conn
            .transaction()
            .map_err(|e| format!("Failed to start clear transaction: {e}"))?;
        tx.execute_batch(
            "DELETE FROM chunk_fts;
             DELETE FROM chunks;
             DELETE FROM retrieval_vocabulary;
             DELETE FROM documents;
             UPDATE metadata SET version = version + 1;",
        )
        .map_err(|e| format!("Failed to clear fast index: {e}"))?;
        tx.commit()
            .map_err(|e| format!("Failed to commit clear transaction: {e}"))?;
        Ok(())
    }

    /// Incrementally synchronize `wiki/` (and optionally `raw/sources/`) into SQLite FTS5.
    ///
    /// Unchanged files are skipped via `(mtime, size)` without reading file contents.
    /// Modified/new files are chunked, tokenized, and written inside a single SQLite transaction.
    pub fn sync_project(
        &self,
        project_path: &Path,
        include_raw_sources: bool,
    ) -> Result<SagSyncStats, String> {
        let started = Instant::now();

        // 1. Collect candidate files on disk.
        let mut disk_files: Vec<(String, String, PathBuf, i64, i64)> = Vec::new();
        let wiki_root = project_path.join("wiki");
        if wiki_root.exists() {
            for entry in WalkDir::new(&wiki_root).into_iter().filter_map(Result::ok) {
                if disk_files.len() >= MAX_SYNC_FILES {
                    break;
                }
                if !entry.file_type().is_file() || !text::is_markdown(entry.path()) {
                    continue;
                }
                let Ok(meta) = entry.metadata() else {
                    continue;
                };
                if meta.len() > MAX_INDEXABLE_FILE_BYTES {
                    continue;
                }
                let rel = entry
                    .path()
                    .strip_prefix(project_path)
                    .ok()
                    .map(|p| normalize_rel_path(&p.to_string_lossy()))
                    .unwrap_or_default();
                if rel.is_empty() {
                    continue;
                }
                disk_files.push((
                    rel,
                    "wiki".to_string(),
                    entry.path().to_path_buf(),
                    file_mtime_secs(&meta),
                    meta.len() as i64,
                ));
            }
        }

        let extracted_root = project_path.join("raw").join("extracted");
        if extracted_root.exists() {
            for entry in WalkDir::new(&extracted_root).into_iter().filter_map(Result::ok) {
                if disk_files.len() >= MAX_SYNC_FILES {
                    break;
                }
                if !entry.file_type().is_file() || !text::is_markdown(entry.path()) {
                    continue;
                }
                let Ok(meta) = entry.metadata() else {
                    continue;
                };
                if meta.len() > MAX_INDEXABLE_FILE_BYTES {
                    continue;
                }
                let rel = entry
                    .path()
                    .strip_prefix(project_path)
                    .ok()
                    .map(|p| normalize_rel_path(&p.to_string_lossy()))
                    .unwrap_or_default();
                if rel.is_empty() {
                    continue;
                }
                disk_files.push((
                    rel,
                    "extracted".to_string(),
                    entry.path().to_path_buf(),
                    file_mtime_secs(&meta),
                    meta.len() as i64,
                ));
            }
        }

        if include_raw_sources {
            let sources_root = project_path.join("raw").join("sources");
            if sources_root.exists() {
                for entry in WalkDir::new(&sources_root)
                    .into_iter()
                    .filter_map(Result::ok)
                {
                    if disk_files.len() >= MAX_SYNC_FILES {
                        break;
                    }
                    if !entry.file_type().is_file()
                        || !text::is_plain_indexable_source(entry.path())
                    {
                        continue;
                    }
                    let Ok(meta) = entry.metadata() else {
                        continue;
                    };
                    if meta.len() > MAX_INDEXABLE_FILE_BYTES {
                        continue;
                    }
                    let rel = entry
                        .path()
                        .strip_prefix(project_path)
                        .ok()
                        .map(|p| normalize_rel_path(&p.to_string_lossy()))
                        .unwrap_or_default();
                    if rel.is_empty() {
                        continue;
                    }
                    disk_files.push((
                        rel,
                        "source".to_string(),
                        entry.path().to_path_buf(),
                        file_mtime_secs(&meta),
                        meta.len() as i64,
                    ));
                }
            }
        }

        // 2. Read existing `(path -> (id, hash, mtime, size))` snapshot.
        let existing: HashMap<String, (i64, String, i64, i64)> = {
            let conn = self
                .conn
                .lock()
                .map_err(|_| "Fast index DB lock poisoned".to_string())?;
            let mut stmt = conn
                .prepare("SELECT id, path, hash, mtime, size FROM documents")
                .map_err(|e| format!("Failed to query documents: {e}"))?;
            let rows = stmt
                .query_map([], |r| {
                    Ok((
                        r.get::<_, String>(1)?,
                        (r.get(0)?, r.get(2)?, r.get(3)?, r.get(4)?),
                    ))
                })
                .map_err(|e| format!("Failed to read documents: {e}"))?;
            rows.filter_map(Result::ok).collect()
        };

        let mut seen_paths: HashSet<String> = HashSet::with_capacity(disk_files.len());
        let mut to_prepare: Vec<(String, String, PathBuf, i64, i64, Option<(i64, String)>)> =
            Vec::new();
        let mut skipped_unchanged = 0usize;

        for (rel, kind, abs, mtime, size) in disk_files {
            seen_paths.insert(rel.clone());
            if let Some((id, hash, old_mtime, old_size)) = existing.get(&rel) {
                if *old_mtime == mtime && *old_size == size {
                    skipped_unchanged += 1;
                    continue;
                }
                to_prepare.push((rel, kind, abs, mtime, size, Some((*id, hash.clone()))));
            } else {
                to_prepare.push((rel, kind, abs, mtime, size, None));
            }
        }

        let removed_ids: Vec<i64> = existing
            .iter()
            .filter(|(path, _)| !seen_paths.contains(*path))
            .map(|(_, (id, _, _, _))| *id)
            .collect();

        if to_prepare.is_empty() && removed_ids.is_empty() {
            let total_chunks = self.chunk_count().unwrap_or(0);
            return Ok(SagSyncStats {
                indexed_files: 0,
                skipped_unchanged,
                removed_files: 0,
                total_chunks,
                elapsed_ms: started.elapsed().as_millis() as u64,
            });
        }

        // 3. Prepare changed files outside the SQLite lock (read, hash, chunk, tokenize).
        struct PreparedDoc {
            rel: String,
            kind: String,
            title: String,
            title_tokens: String,
            hash: String,
            mtime: i64,
            size: i64,
            links_json: String,
            images_json: String,
            vocab_json: String,
            chunks: Vec<(String, usize, usize, usize, usize, String, String, String)>,
            existing_id: Option<i64>,
            mtime_only: bool,
        }

        let mut prepared_docs: Vec<PreparedDoc> = Vec::with_capacity(to_prepare.len());
        for (rel, kind, abs, mtime, size, prev) in to_prepare {
            let Ok(bytes) = fs::read(&abs) else {
                continue;
            };
            let hash = sha256_hex(&bytes);
            if let Some((id, old_hash)) = &prev {
                if *old_hash == hash {
                    prepared_docs.push(PreparedDoc {
                        rel,
                        kind,
                        title: String::new(),
                        title_tokens: String::new(),
                        hash,
                        mtime,
                        size,
                        links_json: String::new(),
                        images_json: String::new(),
                        vocab_json: String::new(),
                        chunks: Vec::new(),
                        existing_id: Some(*id),
                        mtime_only: true,
                    });
                    skipped_unchanged += 1;
                    continue;
                }
            }
            let content = String::from_utf8_lossy(&bytes).into_owned();
            let file_name = abs.file_name().and_then(|s| s.to_str()).unwrap_or("");
            let title = extract_title(&content, file_name);
            let title_tokens = text::index_text(&format!("{title} {file_name}"));
            let links_json = if kind == "wiki" {
                serde_json::to_string(&extract_graph_links(&content)).unwrap_or_else(|_| "[]".into())
            } else {
                "[]".into()
            };
            let images_json = if kind == "wiki" {
                serde_json::to_string(&extract_image_refs(&content)).unwrap_or_else(|_| "[]".into())
            } else {
                "[]".into()
            };
            let vocab = extract_vocabulary(&content);
            let vocab_json = serde_json::to_string(&vocab).unwrap_or_else(|_| "[]".into());
            let raw_chunks = text::chunks_for_file(&content, DEFAULT_CHUNK_CHARS, &abs);
            let chunks = raw_chunks
                .into_iter()
                .map(|c| {
                    let heading_tokens = text::index_text(&c.heading);
                    let body_tokens = text::index_text(&c.content);
                    (
                        c.heading,
                        c.start_line,
                        c.end_line,
                        c.start_byte,
                        c.end_byte,
                        c.content,
                        heading_tokens,
                        body_tokens,
                    )
                })
                .collect();

            prepared_docs.push(PreparedDoc {
                rel,
                kind,
                title,
                title_tokens,
                hash,
                mtime,
                size,
                links_json,
                images_json,
                vocab_json,
                chunks,
                existing_id: prev.map(|(id, _)| id),
                mtime_only: false,
            });
        }

        // 4. Commit all removals and upserts in ONE single SQLite transaction.
        let mut indexed_files = 0usize;
        let removed_files = removed_ids.len();
        {
            let mut conn = self
                .conn
                .lock()
                .map_err(|_| "Fast index DB lock poisoned".to_string())?;
            let tx = conn
                .transaction()
                .map_err(|e| format!("Failed to begin sync transaction: {e}"))?;

            for doc_id in &removed_ids {
                tx.execute(
                    "DELETE FROM chunk_fts WHERE rowid IN (SELECT id FROM chunks WHERE document_id=?1)",
                    [doc_id],
                )
                .map_err(|e| format!("Failed to delete stale FTS rows: {e}"))?;
                tx.execute("DELETE FROM chunks WHERE document_id=?1", [doc_id])
                    .map_err(|e| format!("Failed to delete stale chunks: {e}"))?;
                tx.execute(
                    "DELETE FROM retrieval_vocabulary WHERE document_id=?1",
                    [doc_id],
                )
                .map_err(|e| format!("Failed to delete stale vocab: {e}"))?;
                tx.execute("DELETE FROM documents WHERE id=?1", [doc_id])
                    .map_err(|e| format!("Failed to delete stale document: {e}"))?;
            }

            let mut mutated = removed_files > 0;
            for doc in prepared_docs {
                if doc.mtime_only {
                    if let Some(id) = doc.existing_id {
                        let _ = tx.execute(
                            "UPDATE documents SET mtime=?1, size=?2 WHERE id=?3",
                            params![doc.mtime, doc.size, id],
                        );
                    }
                    continue;
                }
                mutated = true;
                indexed_files += 1;
                let doc_id = if let Some(id) = doc.existing_id {
                    tx.execute(
                        "DELETE FROM chunk_fts WHERE rowid IN (SELECT id FROM chunks WHERE document_id=?1)",
                        [id],
                    )
                    .map_err(|e| format!("Failed to purge old FTS rows: {e}"))?;
                    tx.execute("DELETE FROM chunks WHERE document_id=?1", [id])
                        .map_err(|e| format!("Failed to purge old chunks: {e}"))?;
                    tx.execute(
                        "UPDATE documents SET source_kind=?1, title=?2, hash=?3, mtime=?4, size=?5, links_json=?6, images_json=?7 WHERE id=?8",
                        params![
                            doc.kind,
                            doc.title,
                            doc.hash,
                            doc.mtime,
                            doc.size,
                            doc.links_json,
                            doc.images_json,
                            id
                        ],
                    )
                    .map_err(|e| format!("Failed to update document: {e}"))?;
                    id
                } else {
                    tx.execute(
                        "INSERT INTO documents(path, source_kind, title, hash, mtime, size, links_json, images_json)
                         VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                        params![
                            doc.rel,
                            doc.kind,
                            doc.title,
                            doc.hash,
                            doc.mtime,
                            doc.size,
                            doc.links_json,
                            doc.images_json
                        ],
                    )
                    .map_err(|e| format!("Failed to insert document: {e}"))?;
                    tx.last_insert_rowid()
                };

                tx.execute(
                    "INSERT INTO retrieval_vocabulary(document_id, terms) VALUES(?1, ?2)
                     ON CONFLICT(document_id) DO UPDATE SET terms=excluded.terms",
                    params![doc_id, doc.vocab_json],
                )
                .map_err(|e| format!("Failed to upsert retrieval vocabulary: {e}"))?;

                for (heading, s_line, e_line, s_byte, e_byte, snippet, h_tok, b_tok) in doc.chunks {
                    tx.execute(
                        "INSERT INTO chunks(document_id, heading, start_line, end_line, start_byte, end_byte, snippet_text)
                         VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                        params![
                            doc_id,
                            heading,
                            s_line as i64,
                            e_line as i64,
                            s_byte as i64,
                            e_byte as i64,
                            snippet
                        ],
                    )
                    .map_err(|e| format!("Failed to insert chunk: {e}"))?;
                    let chunk_id = tx.last_insert_rowid();
                    tx.execute(
                        "INSERT INTO chunk_fts(rowid, title, heading, body) VALUES(?1, ?2, ?3, ?4)",
                        params![chunk_id, doc.title_tokens, h_tok, b_tok],
                    )
                    .map_err(|e| format!("Failed to insert chunk_fts: {e}"))?;
                }
            }

            if mutated {
                tx.execute("UPDATE metadata SET version = version + 1", [])
                    .map_err(|e| format!("Failed to bump index version: {e}"))?;
            }
            tx.commit()
                .map_err(|e| format!("Failed to commit sync transaction: {e}"))?;
        }

        let total_chunks = self.chunk_count().unwrap_or(0);
        Ok(SagSyncStats {
            indexed_files,
            skipped_unchanged,
            removed_files,
            total_chunks,
            elapsed_ms: started.elapsed().as_millis() as u64,
        })
    }

    /// Incrementally upsert a single written file into the fast index (< 5ms).
    pub fn upsert_single_file(&self, project_path: &Path, abs_path: &Path) -> Result<(), String> {
        let Ok(rel_path) = abs_path.strip_prefix(project_path) else {
            return Ok(());
        };
        let rel = normalize_rel_path(&rel_path.to_string_lossy());
        let kind = if rel.starts_with("wiki/") && text::is_markdown(abs_path) {
            "wiki"
        } else if rel.starts_with("raw/extracted/") && text::is_markdown(abs_path) {
            "extracted"
        } else if rel.starts_with("raw/sources/") && text::is_plain_indexable_source(abs_path) {
            "source"
        } else {
            return Ok(());
        };

        let Ok(meta) = fs::metadata(abs_path) else {
            return Ok(());
        };
        if meta.len() > MAX_INDEXABLE_FILE_BYTES {
            return Ok(());
        }
        let Ok(bytes) = fs::read(abs_path) else {
            return Ok(());
        };
        let hash = sha256_hex(&bytes);
        let mtime = file_mtime_secs(&meta);
        let size = meta.len() as i64;
        let content = String::from_utf8_lossy(&bytes).into_owned();
        let file_name = abs_path.file_name().and_then(|s| s.to_str()).unwrap_or("");
        let title = extract_title(&content, file_name);
        let title_tokens = text::index_text(&format!("{title} {file_name}"));
        let links_json = if kind == "wiki" {
            serde_json::to_string(&extract_graph_links(&content)).unwrap_or_else(|_| "[]".into())
        } else {
            "[]".into()
        };
        let images_json = if kind == "wiki" {
            serde_json::to_string(&extract_image_refs(&content)).unwrap_or_else(|_| "[]".into())
        } else {
            "[]".into()
        };
        let vocab_json =
            serde_json::to_string(&extract_vocabulary(&content)).unwrap_or_else(|_| "[]".into());
        let chunks = text::chunks_for_file(&content, DEFAULT_CHUNK_CHARS, abs_path);

        let mut conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let tx = conn
            .transaction()
            .map_err(|e| format!("Failed to start upsert tx: {e}"))?;

        let existing: Option<(i64, String)> = tx
            .query_row("SELECT id, hash FROM documents WHERE path=?1", [&rel], |r| {
                Ok((r.get(0)?, r.get(1)?))
            })
            .optional()
            .map_err(|e| format!("Failed to check document: {e}"))?;

        if let Some((id, old_hash)) = &existing {
            if *old_hash == hash {
                let _ = tx.execute(
                    "UPDATE documents SET mtime=?1, size=?2 WHERE id=?3",
                    params![mtime, size, id],
                );
                tx.commit().ok();
                return Ok(());
            }
        }

        let doc_id = if let Some((id, _)) = existing {
            tx.execute(
                "DELETE FROM chunk_fts WHERE rowid IN (SELECT id FROM chunks WHERE document_id=?1)",
                [id],
            )
            .map_err(|e| format!("Failed to delete FTS rows: {e}"))?;
            tx.execute("DELETE FROM chunks WHERE document_id=?1", [id])
                .map_err(|e| format!("Failed to delete chunks: {e}"))?;
            tx.execute(
                "UPDATE documents SET source_kind=?1, title=?2, hash=?3, mtime=?4, size=?5, links_json=?6, images_json=?7 WHERE id=?8",
                params![kind, title, hash, mtime, size, links_json, images_json, id],
            )
            .map_err(|e| format!("Failed to update document: {e}"))?;
            id
        } else {
            tx.execute(
                "INSERT INTO documents(path, source_kind, title, hash, mtime, size, links_json, images_json)
                 VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                params![rel, kind, title, hash, mtime, size, links_json, images_json],
            )
            .map_err(|e| format!("Failed to insert document: {e}"))?;
            tx.last_insert_rowid()
        };

        tx.execute(
            "INSERT INTO retrieval_vocabulary(document_id, terms) VALUES(?1, ?2)
             ON CONFLICT(document_id) DO UPDATE SET terms=excluded.terms",
            params![doc_id, vocab_json],
        )
        .map_err(|e| format!("Failed to update retrieval_vocabulary: {e}"))?;

        for c in chunks {
            let h_tok = text::index_text(&c.heading);
            let b_tok = text::index_text(&c.content);
            tx.execute(
                "INSERT INTO chunks(document_id, heading, start_line, end_line, start_byte, end_byte, snippet_text)
                 VALUES(?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                params![
                    doc_id,
                    c.heading,
                    c.start_line as i64,
                    c.end_line as i64,
                    c.start_byte as i64,
                    c.end_byte as i64,
                    c.content
                ],
            )
            .map_err(|e| format!("Failed to insert chunk: {e}"))?;
            let chunk_id = tx.last_insert_rowid();
            tx.execute(
                "INSERT INTO chunk_fts(rowid, title, heading, body) VALUES(?1, ?2, ?3, ?4)",
                params![chunk_id, title_tokens, h_tok, b_tok],
            )
            .map_err(|e| format!("Failed to insert FTS row: {e}"))?;
        }

        tx.execute("UPDATE metadata SET version = version + 1", [])
            .map_err(|e| format!("Failed to bump version: {e}"))?;
        tx.commit()
            .map_err(|e| format!("Failed to commit upsert tx: {e}"))?;
        Ok(())
    }

    /// Remove a deleted file from the fast index immediately.
    pub fn delete_single_file(&self, project_path: &Path, abs_path: &Path) -> Result<(), String> {
        let Ok(rel_path) = abs_path.strip_prefix(project_path) else {
            return Ok(());
        };
        let rel = normalize_rel_path(&rel_path.to_string_lossy());
        let mut conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let tx = conn
            .transaction()
            .map_err(|e| format!("Failed to start delete tx: {e}"))?;
        let doc_id: Option<i64> = tx
            .query_row("SELECT id FROM documents WHERE path=?1", [&rel], |r| r.get(0))
            .optional()
            .map_err(|e| format!("Failed to lookup document: {e}"))?;
        if let Some(id) = doc_id {
            tx.execute(
                "DELETE FROM chunk_fts WHERE rowid IN (SELECT id FROM chunks WHERE document_id=?1)",
                [id],
            )
            .map_err(|e| format!("Failed to delete FTS rows: {e}"))?;
            tx.execute("DELETE FROM chunks WHERE document_id=?1", [id])
                .map_err(|e| format!("Failed to delete chunks: {e}"))?;
            tx.execute(
                "DELETE FROM retrieval_vocabulary WHERE document_id=?1",
                [id],
            )
            .map_err(|e| format!("Failed to delete vocab: {e}"))?;
            tx.execute("DELETE FROM documents WHERE id=?1", [id])
                .map_err(|e| format!("Failed to delete document: {e}"))?;
            tx.execute("UPDATE metadata SET version = version + 1", [])
                .map_err(|e| format!("Failed to bump version: {e}"))?;
        }
        tx.commit()
            .map_err(|e| format!("Failed to commit delete tx: {e}"))?;
        Ok(())
    }

    /// Execute a fast BM25 search using SAG-Wiki's native `sag_stats` + `sag_bm25` C extension
    /// with exact WAND-style upper-bound pruning for long queries (>= 8 phrases).
    pub fn bm25_search(
        &self,
        expression: &str,
        required: Option<&str>,
        excluded: &[i64],
        limit: usize,
        hop: usize,
    ) -> Result<Vec<ChunkCandidate>, String> {
        if expression.trim().is_empty() || limit == 0 {
            return Ok(Vec::new());
        }
        let version = self.version()?;
        let key = CandidateQueryKey {
            expression: expression.to_string(),
            required: required.map(ToOwned::to_owned),
            excluded: excluded.to_vec(),
            limit,
        };

        if let Ok(mut cache) = self.cache.lock() {
            cache.ensure_version(version);
            if let Some(cached) = cache.candidates.shift_remove(&key) {
                cache.candidates.insert(key.clone(), cached.clone());
                let mut out = cached;
                for c in &mut out {
                    c.hop = hop;
                }
                return Ok(out);
            }
        }

        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;

        // 1. Fetch or compute cached `sag_stats` blob for `expression`.
        let stats: Option<Vec<u8>> = {
            let cached_stats = self.cache.lock().ok().and_then(|mut c| {
                c.ensure_version(version);
                c.rank_stats.get(expression).cloned()
            });
            if let Some(blob) = cached_stats {
                Some(blob)
            } else {
                let blob: Option<Vec<u8>> = conn
                    .query_row(
                        "SELECT sag_stats(chunk_fts) FROM chunk_fts WHERE chunk_fts MATCH ?1 LIMIT 1",
                        [expression],
                        |r| r.get(0),
                    )
                    .optional()
                    .map_err(|e| format!("sag_stats query failed: {e}"))?;
                if let Some(ref b) = blob {
                    if let Ok(mut c) = self.cache.lock() {
                        c.ensure_version(version);
                        c.rank_stats.insert(expression.to_string(), b.clone());
                    }
                }
                blob
            }
        };

        let Some(stats) = stats else {
            return Ok(Vec::new());
        };

        let match_expr = required.map_or_else(
            || expression.to_string(),
            |req| format!("({expression}) AND ({req})"),
        );
        let excluded_json = serde_json::to_string(excluded).unwrap_or_else(|_| "[]".into());

        let sql = "WITH top_hits AS MATERIALIZED (
                SELECT rowid, sag_bm25(chunk_fts, ?4, 2.0, 2.0, 1.0) AS score
                FROM chunk_fts
                WHERE chunk_fts MATCH ?1
                  AND rowid NOT IN (SELECT value FROM json_each(?2))
                ORDER BY score, rowid
                LIMIT ?3
            )
            SELECT c.id, d.id, d.path, d.source_kind, d.title, c.heading,
                   c.start_line, c.end_line, c.snippet_text, h.score, d.images_json
            FROM top_hits h
            JOIN chunks c ON c.id = h.rowid
            JOIN documents d ON d.id = c.document_id
            ORDER BY h.score, c.id";

        let run_query = |query_sql: &str,
                         values: &[rusqlite::types::Value]|
         -> Result<Vec<ChunkCandidate>, String> {
            let mut stmt = conn
                .prepare(query_sql)
                .map_err(|e| format!("Failed to prepare BM25 query: {e}"))?;
            let mut rows = stmt
                .query(rusqlite::params_from_iter(values))
                .map_err(|e| format!("Failed to execute BM25 query: {e}"))?;
            let mut out = Vec::new();
            while let Some(row) = rows
                .next()
                .map_err(|e| format!("Failed to read BM25 row: {e}"))?
            {
                let bm25: f64 = row.get(9).unwrap_or(0.0);
                let images_raw: String = row.get(10).unwrap_or_else(|_| "[]".into());
                let images: Vec<SearchImageRef> =
                    serde_json::from_str(&images_raw).unwrap_or_default();
                let order = out.len();
                out.push(ChunkCandidate {
                    id: row.get(0).unwrap_or(0),
                    document_id: row.get(1).unwrap_or(0),
                    path: row.get(2).unwrap_or_default(),
                    source_kind: row.get(3).unwrap_or_else(|_| "wiki".into()),
                    title: row.get(4).unwrap_or_default(),
                    heading: row.get(5).unwrap_or_default(),
                    start_line: row.get::<_, i64>(6).unwrap_or(1).max(1) as usize,
                    end_line: row.get::<_, i64>(7).unwrap_or(1).max(1) as usize,
                    content: row.get(8).unwrap_or_default(),
                    bm25,
                    score: (-bm25).max(0.0),
                    previous_score: None,
                    order,
                    hop,
                    images,
                });
            }
            Ok(out)
        };

        let mut values: Vec<rusqlite::types::Value> = vec![
            match_expr.into(),
            excluded_json.into(),
            (limit as i64).into(),
            stats.clone().into(),
        ];

        // Exact WAND-style upper-bound pruning adapted from SAG-Wiki store.rs
        let mut results: Option<Vec<ChunkCandidate>> = None;
        if required.is_none() && limit >= 60 {
            static PHRASES: OnceLock<regex::Regex> = OnceLock::new();
            let phrase_re = PHRASES.get_or_init(|| regex::Regex::new(r#""(?:""|[^"])*""#).unwrap());
            let phrases: Vec<&str> = phrase_re
                .find_iter(expression)
                .map(|m| m.as_str())
                .collect();
            let idfs: Vec<f64> = stats
                .chunks_exact(8)
                .skip(1)
                .map(|bytes| f64::from_ne_bytes(bytes.try_into().unwrap()))
                .collect();
            if phrases.len() >= 8 && phrases.len() == idfs.len() {
                let mut selected: Vec<usize> = (0..idfs.len()).collect();
                selected.sort_by(|&a, &b| idfs[b].total_cmp(&idfs[a]).then(a.cmp(&b)));
                selected.truncate((idfs.len() as f64 * 0.55).ceil() as usize);
                let subset = selected
                    .iter()
                    .map(|&i| phrases[i])
                    .collect::<Vec<_>>()
                    .join(" OR ");
                let bound = 2.2
                    * idfs
                        .iter()
                        .enumerate()
                        .filter(|(i, _)| !selected.contains(i))
                        .map(|(_, idf)| idf)
                        .sum::<f64>();
                let restricted = sql.replace(
                    "ORDER BY score, rowid",
                    "AND +rowid IN (SELECT rowid FROM chunk_fts WHERE chunk_fts MATCH ?5) ORDER BY score, rowid",
                );
                values.push(subset.into());
                if let Ok(possible) = run_query(&restricted, &values) {
                    if possible.len() == limit && -possible.last().unwrap().bm25 > bound {
                        results = Some(possible);
                    }
                }
                values.pop();
            }
        }

        let results = match results {
            Some(r) => r,
            None => run_query(sql, &values)?,
        };

        if let Ok(mut cache) = self.cache.lock() {
            cache.ensure_version(version);
            cache.candidates.insert(key, results.clone());
            while cache.candidates.len() > QUERY_CACHE_LIMIT {
                cache.candidates.shift_remove_index(0);
            }
        }
        Ok(results)
    }

    pub fn has_match(&self, expression: &str, excluded: &[i64]) -> Result<bool, String> {
        if expression.trim().is_empty() {
            return Ok(false);
        }
        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let excluded_json = serde_json::to_string(excluded).unwrap_or_else(|_| "[]".into());
        conn.query_row(
            "SELECT EXISTS(
                 SELECT 1 FROM chunk_fts
                 WHERE chunk_fts MATCH ?1
                   AND rowid NOT IN (SELECT value FROM json_each(?2))
             )",
            params![expression, excluded_json],
            |r| r.get::<_, bool>(0),
        )
        .map_err(|e| format!("has_match query failed: {e}"))
    }

    /// Look up document frequency (number of matching chunks) for each term.
    pub fn frequencies(&self, terms: &[String]) -> Result<HashMap<String, usize>, String> {
        let version = self.version()?;
        let mut out = HashMap::with_capacity(terms.len());
        let mut missing = Vec::new();

        if let Ok(mut cache) = self.cache.lock() {
            cache.ensure_version(version);
            for term in terms {
                if let Some(&count) = cache.frequencies.get(term) {
                    out.insert(term.clone(), count);
                } else {
                    missing.push(term.clone());
                }
            }
        } else {
            missing.extend(terms.iter().cloned());
        }

        if missing.is_empty() {
            return Ok(out);
        }

        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let mut fetched = Vec::with_capacity(missing.len());
        for term in missing {
            let count: i64 = if !term.contains(' ') {
                // Fast O(1) lookup via fts5vocab for single tokens
                conn.query_row(
                    "SELECT COALESCE(doc, 0) FROM chunk_vocab WHERE col='body' AND term=?1",
                    [&term],
                    |r| r.get(0),
                )
                .optional()
                .unwrap_or(None)
                .unwrap_or(0)
            } else {
                conn.query_row(
                    "SELECT COUNT(*) FROM chunk_fts WHERE chunk_fts MATCH ?1",
                    [format!("body : {}", text::quote(&term))],
                    |r| r.get(0),
                )
                .unwrap_or(0)
            };
            let c = count.max(0) as usize;
            out.insert(term.clone(), c);
            fetched.push((term, c));
        }

        if let Ok(mut cache) = self.cache.lock() {
            cache.ensure_version(version);
            for (term, c) in fetched {
                cache.frequencies.insert(term, c);
            }
        }
        Ok(out)
    }

    /// Load or return cached SAG2 v10 `Corpus` statistics (aliases, multi-word titles, IDF).
    pub fn load_corpus(&self) -> Result<Arc<Corpus>, String> {
        let version = self.version()?;
        if let Ok(mut cache) = self.cache.lock() {
            cache.ensure_version(version);
            if let Some(corpus) = &cache.corpus {
                return Ok(corpus.clone());
            }
        }

        let rows: Vec<(String, HashSet<String>)> = {
            let conn = self
                .conn
                .lock()
                .map_err(|_| "Fast index DB lock poisoned".to_string())?;
            let mut stmt = conn
                .prepare(
                    "SELECT d.title, COALESCE(v.terms, '[]')
                     FROM documents d
                     LEFT JOIN retrieval_vocabulary v ON v.document_id = d.id",
                )
                .map_err(|e| format!("Failed to load corpus vocabulary: {e}"))?;
            let mapped = stmt
                .query_map([], |r| {
                    let title: String = r.get(0)?;
                    let raw: String = r.get(1)?;
                    let terms: HashSet<String> = serde_json::from_str(&raw).unwrap_or_default();
                    Ok((title, terms))
                })
                .map_err(|e| format!("Failed to read corpus rows: {e}"))?;
            mapped.filter_map(Result::ok).collect()
        };

        let corpus = Arc::new(Corpus::from_vocabulary(rows)?);
        if let Ok(mut cache) = self.cache.lock() {
            cache.ensure_version(version);
            cache.corpus = Some(corpus.clone());
        }
        Ok(corpus)
    }

    /// Load cached wiki graph metadata (`path`, `title`, `links`, `images`) directly from SQLite
    /// so `blend_graph_results` never has to walk the filesystem on every query.
    pub fn load_graph_docs(&self) -> Result<BTreeMap<String, CachedGraphDoc>, String> {
        let conn = self
            .conn
            .lock()
            .map_err(|_| "Fast index DB lock poisoned".to_string())?;
        let mut stmt = conn
            .prepare(
                "SELECT path, title, links_json, images_json
                 FROM documents
                 WHERE source_kind = 'wiki'",
            )
            .map_err(|e| format!("Failed to query graph docs: {e}"))?;
        let rows = stmt
            .query_map([], |r| {
                let path: String = r.get(0)?;
                let title: String = r.get(1)?;
                let links_raw: String = r.get(2)?;
                let images_raw: String = r.get(3)?;
                let links: Vec<String> = serde_json::from_str(&links_raw).unwrap_or_default();
                let images: Vec<SearchImageRef> =
                    serde_json::from_str(&images_raw).unwrap_or_default();
                Ok((
                    normalize_rel_path(&path),
                    CachedGraphDoc {
                        path,
                        title,
                        links,
                        images,
                    },
                ))
            })
            .map_err(|e| format!("Failed to read graph docs: {e}"))?;

        let mut map = BTreeMap::new();
        for item in rows.flatten() {
            map.insert(item.0, item.1);
        }
        Ok(map)
    }
}
