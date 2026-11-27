//! Fast CJK + English tokenization (`jieba-rs`) and Markdown/sentence-aware chunking.
//!
//! Adapted from Zleap-AI/SAG-Wiki `core/src/text.rs` (MIT License).

use std::collections::HashSet;
use std::path::Path;
use std::sync::{Arc, LazyLock, Mutex};

use indexmap::IndexMap;
use jieba_rs::Jieba;
use regex::Regex;
use unicode_normalization::UnicodeNormalization;

use super::types::SourceSpan;

const TOKEN_CACHE_MAX_BYTES: usize = 8 * 1024 * 1024;
const TOKEN_CACHE_MAX_INPUT_BYTES: usize = 8192;
const MAX_LINE_BYTES: usize = 256 * 1024;
pub const DEFAULT_CHUNK_CHARS: usize = 512;

static JIEBA: LazyLock<Jieba> = LazyLock::new(Jieba::new);
static WORD: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[\p{L}\p{N}]").unwrap());
static STOPS: LazyLock<HashSet<&'static str>> = LazyLock::new(|| {
    "的 了 是 在 和 与 或 哪 什么 哪个 哪些 如何 怎么 为什么 是否 这 那 一个 一种 请 我 你 他 它 吗 呢 吧 地 得 \
     the a an of in on at to for and or is are was were be by with from which what who how when where does do did that this it as"
        .split_whitespace()
        .collect()
});

#[derive(Default)]
struct TokenCache {
    entries: IndexMap<String, Vec<String>>,
    bytes: usize,
}

impl TokenCache {
    fn entry_bytes(source: &str, tokens: &[String]) -> usize {
        source.len()
            + std::mem::size_of_val(tokens)
            + tokens.iter().map(String::len).sum::<usize>()
    }

    fn insert(&mut self, source: &str, tokens: &[String]) {
        let bytes = Self::entry_bytes(source, tokens);
        if bytes > TOKEN_CACHE_MAX_BYTES {
            return;
        }
        if let Some(previous) = self.entries.swap_remove(source) {
            self.bytes -= Self::entry_bytes(source, &previous);
        }
        while self.bytes + bytes > TOKEN_CACHE_MAX_BYTES || self.entries.len() >= 8192 {
            if let Some((old_src, old_toks)) = self.entries.swap_remove_index(0) {
                self.bytes -= Self::entry_bytes(&old_src, &old_toks);
            } else {
                break;
            }
        }
        self.entries.insert(source.to_owned(), tokens.to_vec());
        self.bytes += bytes;
    }
}

static TOKEN_CACHE: LazyLock<Mutex<TokenCache>> =
    LazyLock::new(|| Mutex::new(TokenCache::default()));

/// Tokenize text for FTS5 indexing and BM25 querying using `jieba-rs` search mode,
/// NFKC normalization, and bilingual stopword filtering.
pub fn tokenize(text: &str) -> Vec<String> {
    if text.len() > TOKEN_CACHE_MAX_INPUT_BYTES {
        return tokenize_uncached(text);
    }
    if let Ok(mut cache) = TOKEN_CACHE.lock() {
        if let Some(tokens) = cache.entries.swap_remove(text) {
            cache.entries.insert(text.to_owned(), tokens.clone());
            return tokens;
        }
    }
    let tokens = tokenize_uncached(text);
    if let Ok(mut cache) = TOKEN_CACHE.lock() {
        cache.insert(text, &tokens);
    }
    tokens
}

fn tokenize_uncached(text: &str) -> Vec<String> {
    let s = text.nfkc().collect::<String>().to_lowercase();
    JIEBA
        .cut_for_search(&s, true)
        .into_iter()
        .map(|token| token.word)
        .filter(|tok| WORD.is_match(tok) && !STOPS.contains(tok))
        .map(str::to_owned)
        .collect()
}

/// Convert raw text into space-separated FTS5 tokens.
pub fn index_text(text: &str) -> String {
    tokenize(text).join(" ")
}

/// Escape an FTS5 phrase literal safely.
pub fn quote(text: &str) -> String {
    format!("\"{}\"", text.replace('"', "\"\""))
}

/// Deduplicated query tokens capped at 80 terms.
pub fn search_terms(text: &str) -> Vec<String> {
    let mut seen = HashSet::new();
    tokenize(text)
        .into_iter()
        .filter(|s| seen.insert(s.clone()))
        .take(80)
        .collect()
}

/// Build an FTS5 OR-query expression from natural-language text.
pub fn match_query(text: &str) -> String {
    search_terms(text)
        .iter()
        .map(|s| quote(s))
        .collect::<Vec<_>>()
        .join(" OR ")
}

pub fn is_markdown(path: &Path) -> bool {
    path.extension()
        .and_then(|e| e.to_str())
        .is_some_and(|e| matches!(e.to_ascii_lowercase().as_str(), "md" | "markdown"))
}

pub fn is_plain_indexable_source(path: &Path) -> bool {
    let Some(ext) = path.extension().and_then(|e| e.to_str()) else {
        return false;
    };
    matches!(
        ext.to_ascii_lowercase().as_str(),
        "md" | "markdown"
            | "txt"
            | "rst"
            | "org"
            | "csv"
            | "json"
            | "yaml"
            | "yml"
            | "toml"
            | "html"
            | "htm"
            | "xml"
            | "rs"
            | "ts"
            | "tsx"
            | "js"
            | "jsx"
            | "py"
            | "go"
            | "java"
            | "c"
            | "cpp"
            | "h"
            | "sql"
            | "sh"
    )
}

/// Exclude embedded image URLs, base64 data URIs, and `<svg>` blocks while preserving
/// Markdown/HTML alt-text captions so image-aware search still matches captions.
pub fn indexable_ranges(source: &str, path: &Path) -> Vec<(usize, usize)> {
    if !path.extension().is_some_and(|ext| {
        ["html", "htm", "md", "markdown"]
            .iter()
            .any(|kind| ext.eq_ignore_ascii_case(kind))
    }) {
        return vec![(0, source.len())];
    }

    static RESOURCE_DATA: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?i)data:(?:image|font|audio|video|application)/[a-z0-9.+-]+(?:;[^;,\s"'<>]+)*,"#)
            .unwrap()
    });
    static SVG_TAG: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"(?is)<(/?)svg\b[^>]*>").unwrap());
    static IMAGE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"!\[((?:\\.|\[[^\]\n]*\]|[^\]\\])*)\]\((?:\\.|[^()\n]|\([^()\n]*\))*\)").unwrap()
    });
    static HTML_IMAGE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r#"(?is)<img\b(?:"[^"]*"|'[^']*'|[^'">])*>"#).unwrap());
    static ALT: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r#"(?is)\balt\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))"#).unwrap()
    });

    let bytes = source.as_bytes();
    let mut excluded: Vec<(usize, usize)> = Vec::new();

    for image in IMAGE.captures_iter(source) {
        let whole = image.get(0).unwrap();
        let alt = image.get(1).unwrap();
        excluded.push((whole.start(), alt.start()));
        excluded.push((alt.end(), whole.end()));
    }
    for image in HTML_IMAGE.find_iter(source) {
        if let Some(alt) = ALT
            .captures(image.as_str())
            .and_then(|c| c.get(1).or_else(|| c.get(2)).or_else(|| c.get(3)))
        {
            excluded.push((image.start(), image.start() + alt.start()));
            excluded.push((image.start() + alt.end(), image.end()));
        } else {
            excluded.push((image.start(), image.end()));
        }
    }
    for resource in RESOURCE_DATA.find_iter(source) {
        let quoted = resource.start() > 0 && matches!(bytes[resource.start() - 1], b'\'' | b'"');
        let base64 = resource.as_str().to_ascii_lowercase().contains(";base64,");
        let mut end = resource.end();
        while end < bytes.len() {
            let byte = bytes[end];
            let allowed = if base64 {
                byte.is_ascii_alphanumeric()
                    || matches!(byte, b'+' | b'/' | b'=')
                    || (quoted && byte.is_ascii_whitespace())
            } else {
                !byte.is_ascii_whitespace()
                    && !matches!(byte, b'\'' | b'"' | b'<' | b'>' | b')')
            };
            if !allowed {
                break;
            }
            end += 1;
        }
        excluded.push((resource.start(), end));
    }

    let (mut svg_depth, mut svg_start) = (0usize, 0usize);
    for tag in SVG_TAG.captures_iter(source) {
        let whole = tag.get(0).unwrap();
        if &tag[1] == "/" {
            if svg_depth > 0 {
                svg_depth -= 1;
                if svg_depth == 0 {
                    excluded.push((svg_start, whole.end()));
                }
            }
        } else if whole.as_str().ends_with("/>") {
            if svg_depth == 0 {
                excluded.push((whole.start(), whole.end()));
            }
        } else {
            if svg_depth == 0 {
                svg_start = whole.start();
            }
            svg_depth += 1;
        }
    }
    if svg_depth > 0 {
        excluded.push((svg_start, source.len()));
    }

    excluded.sort_unstable();
    let mut ranges = Vec::new();
    let mut cursor = 0;
    for (start, end) in excluded {
        if cursor < start {
            ranges.push((cursor, start));
        }
        cursor = cursor.max(end);
    }
    if cursor < source.len() {
        ranges.push((cursor, source.len()));
    }
    ranges
}

#[derive(Clone, Debug)]
pub struct Chunk {
    pub heading: String,
    pub content: String,
    pub start_line: usize,
    pub end_line: usize,
    pub start_byte: usize,
    pub end_byte: usize,
    pub spans: Vec<SourceSpan>,
}

struct Lines {
    spans: Vec<(usize, usize)>,
}

impl Lines {
    fn new(source: &str) -> Self {
        let bytes = source.as_bytes();
        let mut spans = Vec::new();
        let mut start = 0;
        let mut i = 0;
        while i < bytes.len() {
            if bytes[i] == b'\r' || bytes[i] == b'\n' {
                spans.push((start, i));
                if bytes[i] == b'\r' && bytes.get(i + 1) == Some(&b'\n') {
                    i += 1;
                }
                start = i + 1;
            }
            i += 1;
        }
        spans.push((start, bytes.len()));
        Self { spans }
    }

    fn line_of(&self, byte: usize) -> usize {
        self.spans
            .partition_point(|(start, _)| *start <= byte)
            .saturating_sub(1)
            + 1
    }

    fn span(&self, start: usize, end: usize) -> SourceSpan {
        SourceSpan {
            start_byte: start,
            end_byte: end,
            start_line: self.line_of(start),
            end_line: self.line_of(end.saturating_sub(1).max(start)),
        }
    }
}

fn sentence_ranges(
    source: &str,
    start: usize,
    end: usize,
    code: bool,
) -> impl Iterator<Item = (usize, usize)> + '_ {
    let mut cursor = start;
    let mut chars = source[start..end].char_indices().peekable();
    std::iter::from_fn(move || {
        while let Some((offset, ch)) = chars.next() {
            let boundary = if code {
                ch == '\n'
            } else {
                "。！？!?".contains(ch)
                    || (ch == '.'
                        && chars.peek().is_none_or(|(_, next)| {
                            next.is_whitespace() || "\"'”’）)]}".contains(*next)
                        }))
            };
            if !boundary {
                continue;
            }
            let mut cut = start + offset + ch.len_utf8();
            if !code {
                while let Some(&(off, c)) = chars.peek() {
                    if !(c.is_whitespace() || "。！？!?\"'”’）)]}".contains(c)) {
                        break;
                    }
                    cut = start + off + c.len_utf8();
                    chars.next();
                }
            }
            let part = (cursor, cut);
            cursor = cut;
            return Some(part);
        }
        if cursor < end {
            let part = (cursor, end);
            cursor = end;
            Some(part)
        } else {
            None
        }
    })
}

fn split_oversized_range(
    source: &str,
    mut start: usize,
    end: usize,
    limit: usize,
) -> Vec<(usize, usize)> {
    let limit = limit.min(MAX_LINE_BYTES / 4);
    let mut parts = Vec::new();
    while start < end {
        let mut length = 0;
        let mut whitespace = None;
        let mut cut = end;
        for (offset, ch) in source[start..end].char_indices() {
            if length + ch.len_utf16() > limit {
                cut = whitespace.unwrap_or(start + offset);
                if cut <= start {
                    cut = start + offset.max(ch.len_utf8());
                }
                break;
            }
            length += ch.len_utf16();
            if ch.is_whitespace() {
                whitespace = Some(start + offset + ch.len_utf8());
            }
        }
        parts.push((start, cut));
        start = cut;
    }
    parts
}

fn split_block(
    source: &str,
    start: usize,
    end: usize,
    limit: usize,
    code: bool,
) -> Vec<(usize, usize)> {
    let mut parts = Vec::new();
    let mut cursor = start;
    let mut length = 0;
    let sentences = sentence_ranges(source, start, end, code).flat_map(|(s, e)| {
        if e - s > MAX_LINE_BYTES || source[s..e].encode_utf16().count() > limit * 2 {
            split_oversized_range(source, s, e, limit)
        } else {
            vec![(s, e)]
        }
    });
    for (s, e) in sentences {
        let size = source[s..e].encode_utf16().count();
        if length > 0 && length + size > limit {
            parts.push((cursor, s));
            cursor = s;
            length = 0;
        }
        length += size;
    }
    if cursor < end {
        parts.push((cursor, end));
    }
    parts
}

/// Split a document into ~512-character heading-aware, sentence-aligned chunks
/// with 80-character sentence overlap (SAG-Wiki strategy).
pub fn chunks_for_file(content: &str, max_chars: usize, path: &Path) -> Vec<Chunk> {
    let max_chars = max_chars.max(64);
    let markdown = is_markdown(path);
    let code = !markdown
        && path.extension().and_then(|e| e.to_str()).is_some_and(|e| {
            matches!(
                e.to_ascii_lowercase().as_str(),
                "rs" | "ts"
                    | "tsx"
                    | "js"
                    | "jsx"
                    | "py"
                    | "go"
                    | "java"
                    | "c"
                    | "cpp"
                    | "h"
                    | "sql"
                    | "sh"
                    | "json"
                    | "yaml"
                    | "yml"
                    | "toml"
            )
        });

    let ranges = indexable_ranges(content, path);
    let lines = Lines::new(content);
    static HEADING_RE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^\s{0,3}(#{1,6})\s+(.+?)\s*#*\s*$").unwrap());
    static FENCE_RE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^\s{0,3}(`{3,}|~{3,})").unwrap());

    let mut headings: Vec<String> = Vec::new();
    let mut current_heading: Arc<str> = Arc::from("");
    let mut start: Option<usize> = None;
    let mut fence: Option<String> = None;
    let mut front = markdown
        && lines
            .spans
            .first()
            .is_some_and(|(s, e)| content[*s..*e].trim() == "---");
    let mut blocks: Vec<(Arc<str>, usize, usize, bool)> = Vec::new();

    let flush = |last: usize,
                 start: &mut Option<usize>,
                 heading: &Arc<str>,
                 is_code: bool,
                 blocks: &mut Vec<(Arc<str>, usize, usize, bool)>| {
        if let Some(first) = start.take() {
            let s = lines.spans[first].0;
            let e = lines.spans[last].1;
            if !content[s..e].trim().is_empty() {
                blocks.push((heading.clone(), s, e, is_code));
            }
        }
    };

    if !markdown {
        if !content.trim().is_empty() {
            blocks.push((current_heading.clone(), 0, content.len(), code));
        }
    } else {
        for (i, (s, e)) in lines.spans.iter().enumerate() {
            let line = &content[*s..*e];
            if front {
                if i > 0 && matches!(line.trim(), "---" | "...") {
                    front = false;
                }
                continue;
            }
            if let Some(m) = FENCE_RE.captures(line) {
                let f = m[1].to_owned();
                if fence.is_none() {
                    if i > 0 {
                        flush(i - 1, &mut start, &current_heading, false, &mut blocks);
                    }
                    start = Some(i);
                    fence = Some(f);
                } else if fence
                    .as_ref()
                    .is_some_and(|old| old.starts_with(&f[..1]) && f.len() >= old.len())
                {
                    fence = None;
                    flush(i, &mut start, &current_heading, true, &mut blocks);
                }
                continue;
            }
            if fence.is_some() {
                continue;
            }
            if let Some(h) = HEADING_RE.captures(line) {
                if i > 0 {
                    flush(i - 1, &mut start, &current_heading, false, &mut blocks);
                }
                let level = h[1].len();
                headings.resize(level, String::new());
                headings.truncate(level);
                headings[level - 1] = h[2].to_owned();
                current_heading = headings
                    .iter()
                    .filter(|h| !h.is_empty())
                    .cloned()
                    .collect::<Vec<_>>()
                    .join(" / ")
                    .into();
                continue;
            }
            if line.trim().is_empty() {
                if i > 0 {
                    flush(i - 1, &mut start, &current_heading, false, &mut blocks);
                }
            } else if start.is_none() {
                start = Some(i);
            }
        }
        if !lines.spans.is_empty() {
            flush(
                lines.spans.len() - 1,
                &mut start,
                &current_heading,
                fence.is_some(),
                &mut blocks,
            );
        }
    }

    let overlap = if max_chars >= 160 { 80 } else { 0 };
    let body_limit = max_chars.saturating_sub(if overlap > 0 { overlap + 2 } else { 0 });
    let mut result: Vec<Chunk> = Vec::new();
    let mut sentences: Vec<Vec<(usize, usize)>> = Vec::new();
    let mut length = 0usize;

    let filtered_blocks = blocks.into_iter().flat_map(|(heading, s, e, is_code)| {
        ranges.iter().filter_map(move |&(allowed_s, allowed_e)| {
            let s = s.max(allowed_s);
            let e = e.min(allowed_e);
            (s < e).then(|| (heading.clone(), s, e, is_code))
        })
    });

    for (heading, s, e, is_code) in filtered_blocks {
        for (ps, pe) in split_block(content, s, e, body_limit, is_code) {
            let part = &content[ps..pe];
            if part.trim().is_empty() {
                continue;
            }
            let sentence_parts: Vec<_> = sentence_ranges(content, ps, pe, is_code).collect();
            let n = part.encode_utf16().count();
            let new_chunk = result
                .last()
                .is_none_or(|c| c.heading != heading.as_ref())
                || length + 2 + n > body_limit;
            let span = lines.span(ps, pe);
            if new_chunk {
                result.push(Chunk {
                    heading: heading.to_string(),
                    content: part.to_string(),
                    start_line: span.start_line,
                    end_line: span.end_line,
                    start_byte: span.start_byte,
                    end_byte: span.end_byte,
                    spans: vec![span],
                });
                sentences.push(sentence_parts);
                length = n;
            } else if let Some(c) = result.last_mut() {
                c.content.push_str("\n\n");
                c.content.push_str(part);
                c.end_line = span.end_line;
                c.end_byte = span.end_byte;
                c.spans.push(span);
                if let Some(prev_s) = sentences.last_mut() {
                    prev_s.extend(sentence_parts);
                }
                length += 2 + n;
            }
        }
    }

    // Add sentence-aligned overlap between adjacent chunks sharing the same heading.
    for i in (1..result.len()).rev() {
        if overlap == 0 || result[i - 1].heading != result[i].heading {
            continue;
        }
        let mut used = 0;
        let mut prefix = Vec::new();
        for &(s, e) in sentences[i - 1].iter().rev() {
            let size = content[s..e].encode_utf16().count();
            if !prefix.is_empty() && used + size > overlap {
                break;
            }
            prefix.push((s, e));
            used += size;
            if used >= overlap {
                break;
            }
        }
        if prefix.is_empty() {
            continue;
        }
        prefix.reverse();
        let mut merged_parts: Vec<(usize, usize)> = Vec::new();
        for (s, e) in prefix
            .into_iter()
            .chain(result[i].spans.iter().map(|sp| (sp.start_byte, sp.end_byte)))
        {
            if let Some(prev) = merged_parts.last_mut().filter(|prev| s <= prev.1) {
                prev.1 = prev.1.max(e);
            } else {
                merged_parts.push((s, e));
            }
        }
        let spans: Vec<SourceSpan> = merged_parts
            .iter()
            .map(|&(s, e)| lines.span(s, e))
            .collect();
        let mut text = String::new();
        for sp in &spans {
            let part = &content[sp.start_byte..sp.end_byte];
            if !text.is_empty() && !text.ends_with('\n') && !part.starts_with('\n') {
                text.push_str("\n\n");
            }
            text.push_str(part);
        }
        let first = spans.first().unwrap();
        let last = spans.last().unwrap();
        result[i] = Chunk {
            heading: result[i].heading.clone(),
            content: text,
            start_line: first.start_line,
            end_line: last.end_line,
            start_byte: first.start_byte,
            end_byte: last.end_byte,
            spans,
        };
    }

    // Ensure non-empty files with only headings/frontmatter still produce at least one chunk.
    if result.is_empty() && !content.trim().is_empty() {
        let trimmed = content.trim();
        result.push(Chunk {
            heading: String::new(),
            content: trimmed.chars().take(max_chars).collect(),
            start_line: 1,
            end_line: lines.spans.len().max(1),
            start_byte: 0,
            end_byte: content.len(),
            spans: vec![lines.span(0, content.len())],
        });
    }

    result
}
