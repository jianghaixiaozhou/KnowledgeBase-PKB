use regex::Regex;
use reqwest::{Client, Method, StatusCode};
use std::collections::BTreeSet;
use std::time::Duration;

#[derive(Debug, Clone)]
pub struct WebDavEntry {
    pub href: String,
    pub is_dir: bool,
    pub etag: Option<String>,
}

#[derive(Debug, Clone)]
pub struct RemoteMarkdownFile {
    pub rel_path: String,
    pub full_url: String,
    pub etag: Option<String>,
}

const PROPFIND_BODY: &str = r#"<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype/>
    <d:getetag/>
  </d:prop>
</d:propfind>"#;

pub fn build_client() -> Result<Client, String> {
    Client::builder()
        .timeout(Duration::from_secs(30))
        .user_agent("ArkMind-Desktop/1.0")
        .build()
        .map_err(|e| format!("Failed to build HTTP client: {e}"))
}

pub fn encode_path_segment(seg: &str) -> String {
    let mut out = String::with_capacity(seg.len());
    for b in seg.as_bytes() {
        let unreserved = b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~');
        if unreserved {
            out.push(*b as char);
        } else {
            out.push_str(&format!("%{:02X}", b));
        }
    }
    out
}

pub fn percent_decode_utf8(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(h), Some(l)) = (hex_nibble(bytes[i + 1]), hex_nibble(bytes[i + 2])) {
                out.push((h << 4) | l);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).unwrap_or_else(|_| input.to_string())
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

pub fn join_webdav_url(base_url: &str, rel_path: &str, trailing_slash: bool) -> String {
    let mut result = base_url.trim().trim_end_matches('/').to_string();
    for seg in rel_path.replace('\\', "/").split('/') {
        let trimmed = seg.trim();
        if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
            continue;
        }
        result.push('/');
        result.push_str(&encode_path_segment(trimmed));
    }
    if trailing_slash && !result.ends_with('/') {
        result.push('/');
    }
    result
}

fn extract_origin_and_path(url: &str) -> (String, String) {
    if let Some(scheme_end) = url.find("://") {
        let rest = &url[scheme_end + 3..];
        if let Some(slash) = rest.find('/') {
            let origin = &url[..scheme_end + 3 + slash];
            let path = &rest[slash..];
            return (origin.to_string(), path.to_string());
        }
        return (url.to_string(), "/".to_string());
    }
    (String::new(), url.to_string())
}

fn unescape_xml(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
}

pub fn parse_propfind_xml(xml: &str) -> Vec<WebDavEntry> {
    let resp_re = Regex::new(r"(?is)<(?:[A-Za-z0-9_-]+:)?response\b[^>]*>(.*?)</(?:[A-Za-z0-9_-]+:)?response>").unwrap();
    let href_re = Regex::new(r"(?is)<(?:[A-Za-z0-9_-]+:)?href\b[^>]*>(.*?)</(?:[A-Za-z0-9_-]+:)?href>").unwrap();
    let coll_re = Regex::new(r"(?is)<(?:[A-Za-z0-9_-]+:)?collection\b[^>]*/?>").unwrap();
    let etag_re = Regex::new(r"(?is)<(?:[A-Za-z0-9_-]+:)?getetag\b[^>]*>(.*?)</(?:[A-Za-z0-9_-]+:)?getetag>").unwrap();

    let mut entries = Vec::new();
    for cap in resp_re.captures_iter(xml) {
        let block = &cap[1];
        let Some(href_cap) = href_re.captures(block) else {
            continue;
        };
        let href = unescape_xml(href_cap[1].trim());
        if href.is_empty() {
            continue;
        }
        let is_dir = coll_re.is_match(block) || href.ends_with('/');
        let etag = etag_re
            .captures(block)
            .map(|c| unescape_xml(c[1].trim()).trim_matches('"').to_string())
            .filter(|s| !s.is_empty());
        entries.push(WebDavEntry { href, is_dir, etag });
    }
    entries
}

pub async fn check_auth(
    client: &Client,
    base_url: &str,
    username: &str,
    password: &str,
) -> Result<(), String> {
    let method = Method::from_bytes(b"PROPFIND").map_err(|e| e.to_string())?;
    let resp = client
        .request(method, base_url)
        .basic_auth(username, Some(password))
        .header("Depth", "0")
        .header("Content-Type", "application/xml; charset=utf-8")
        .body(PROPFIND_BODY)
        .send()
        .await
        .map_err(|e| format!("无法连接 WebDAV 服务器：{e}"))?;
    let status = resp.status();
    if status == StatusCode::UNAUTHORIZED || status == StatusCode::FORBIDDEN {
        return Err(format!(
            "WebDAV 认证失败（{status}），请检查坚果云邮箱与第三方应用密码是否正确"
        ));
    }
    if !(status.is_success() || status.as_u16() == 207) {
        let body = resp.text().await.unwrap_or_default();
        return Err(format!(
            "WebDAV 根目录校验失败（{status}）：{}",
            body.chars().take(200).collect::<String>()
        ));
    }
    Ok(())
}

pub async fn propfind_list(
    client: &Client,
    dir_url: &str,
    username: &str,
    password: &str,
) -> Result<Vec<WebDavEntry>, String> {
    let method = Method::from_bytes(b"PROPFIND").map_err(|e| e.to_string())?;
    let resp = client
        .request(method, dir_url)
        .basic_auth(username, Some(password))
        .header("Depth", "1")
        .header("Content-Type", "application/xml; charset=utf-8")
        .body(PROPFIND_BODY)
        .send()
        .await
        .map_err(|e| format!("WebDAV PROPFIND network error: {e}"))?;

    let status = resp.status();
    if status == StatusCode::UNAUTHORIZED || status == StatusCode::FORBIDDEN {
        return Err(format!(
            "WebDAV authentication failed ({status}). Please verify your email and app password."
        ));
    }
    if status == StatusCode::NOT_FOUND {
        return Ok(Vec::new());
    }
    if !(status.is_success() || status.as_u16() == 207) {
        let body = resp.text().await.unwrap_or_default();
        if status == StatusCode::CONFLICT && body.contains("AncestorsNotFound") {
            return Ok(Vec::new());
        }
        return Err(format!(
            "WebDAV PROPFIND failed ({status}): {}",
            body.chars().take(200).collect::<String>()
        ));
    }
    let xml = resp
        .text()
        .await
        .map_err(|e| format!("Failed to read PROPFIND XML: {e}"))?;
    Ok(parse_propfind_xml(&xml))
}

pub async fn ensure_dir_recursive(
    client: &Client,
    base_url: &str,
    rel_dir: &str,
    username: &str,
    password: &str,
) -> Result<(), String> {
    let method = Method::from_bytes(b"MKCOL").map_err(|e| e.to_string())?;
    let mut current = base_url.trim().trim_end_matches('/').to_string();
    for seg in rel_dir.replace('\\', "/").split('/') {
        let trimmed = seg.trim();
        if trimmed.is_empty() || trimmed == "." || trimmed == ".." {
            continue;
        }
        current.push('/');
        current.push_str(&encode_path_segment(trimmed));
        let dir_url = format!("{current}/");
        let resp = client
            .request(method.clone(), &dir_url)
            .basic_auth(username, Some(password))
            .send()
            .await
            .map_err(|e| format!("WebDAV MKCOL failed for {dir_url}: {e}"))?;
        let code = resp.status().as_u16();
        // 201 Created, 405 Method Not Allowed (already exists), 301/302/200/204
        if !matches!(code, 200 | 201 | 204 | 301 | 302 | 405) {
            let body = resp.text().await.unwrap_or_default();
            return Err(format!(
                "创建云端目录失败（MKCOL {dir_url} 返回 HTTP {code}）：{}",
                body.chars().take(180).collect::<String>()
            ));
        }
    }
    Ok(())
}

pub async fn list_markdown_recursive(
    client: &Client,
    root_url: &str,
    username: &str,
    password: &str,
    max_depth: usize,
) -> Result<Vec<RemoteMarkdownFile>, String> {
    let (origin, root_path_raw) = extract_origin_and_path(root_url);
    let root_path_decoded = percent_decode_utf8(&root_path_raw)
        .trim_end_matches('/')
        .to_string();

    let mut queue: Vec<(String, usize)> = vec![(root_url.to_string(), 0)];
    let mut visited_dirs: BTreeSet<String> = BTreeSet::new();
    let mut files: Vec<RemoteMarkdownFile> = Vec::new();

    while let Some((current_url, depth)) = queue.pop() {
        let (_, current_path_raw) = extract_origin_and_path(&current_url);
        let current_norm = percent_decode_utf8(&current_path_raw)
            .trim_end_matches('/')
            .to_string();
        if !visited_dirs.insert(current_norm.clone()) {
            continue;
        }

        let entries = propfind_list(client, &current_url, username, password).await?;
        for entry in entries {
            let entry_path_raw = if entry.href.starts_with("http://") || entry.href.starts_with("https://") {
                extract_origin_and_path(&entry.href).1
            } else {
                entry.href.clone()
            };
            let entry_decoded = percent_decode_utf8(&entry_path_raw)
                .trim_end_matches('/')
                .to_string();

            // Skip self directory entry
            if entry_decoded == current_norm || entry_decoded.is_empty() {
                continue;
            }

            let Some(rel_raw) = entry_decoded.strip_prefix(&root_path_decoded) else {
                continue;
            };
            let rel_path = rel_raw.trim_start_matches('/').to_string();
            if rel_path.is_empty() {
                continue;
            }
            // Skip hidden or internal sync folders
            if rel_path.split('/').any(|s| s.starts_with('.') || s.starts_with('_')) {
                continue;
            }

            let full_url = if entry.href.starts_with("http://") || entry.href.starts_with("https://") {
                entry.href.clone()
            } else if entry.href.starts_with('/') {
                format!("{origin}{}", entry.href)
            } else {
                join_webdav_url(root_url, &rel_path, entry.is_dir)
            };

            if entry.is_dir {
                if depth < max_depth {
                    let dir_url = if full_url.ends_with('/') {
                        full_url
                    } else {
                        format!("{full_url}/")
                    };
                    queue.push((dir_url, depth + 1));
                }
            } else if rel_path.to_ascii_lowercase().ends_with(".md")
                && !rel_path.to_ascii_lowercase().ends_with(".mobile-conflict.md")
            {
                files.push(RemoteMarkdownFile {
                    rel_path,
                    full_url,
                    etag: entry.etag,
                });
            }
        }
    }

    files.sort_by(|a, b| a.rel_path.cmp(&b.rel_path));
    Ok(files)
}

pub async fn get_text(
    client: &Client,
    url: &str,
    username: &str,
    password: &str,
) -> Result<(String, Option<String>), String> {
    let resp = client
        .get(url)
        .basic_auth(username, Some(password))
        .send()
        .await
        .map_err(|e| format!("WebDAV GET error for {url}: {e}"))?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("WebDAV GET {url} returned HTTP {status}"));
    }
    let etag = resp
        .headers()
        .get("etag")
        .and_then(|v| v.to_str().ok())
        .map(|s| s.trim_matches('"').to_string());
    let text = resp
        .text()
        .await
        .map_err(|e| format!("Failed to read WebDAV text body: {e}"))?;
    Ok((text, etag))
}

pub async fn put_text(
    client: &Client,
    url: &str,
    username: &str,
    password: &str,
    content: &str,
    content_type: &str,
) -> Result<(), String> {
    let resp = client
        .put(url)
        .basic_auth(username, Some(password))
        .header("Content-Type", content_type)
        .body(content.to_string())
        .send()
        .await
        .map_err(|e| format!("WebDAV PUT error for {url}: {e}"))?;
    let status = resp.status();
    if !status.is_success() {
        let body = resp.text().await.unwrap_or_default();
        return Err(format!(
            "WebDAV PUT {url} returned HTTP {status}: {}",
            body.chars().take(200).collect::<String>()
        ));
    }
    Ok(())
}


pub async fn delete_resource(
    client: &Client,
    url: &str,
    username: &str,
    password: &str,
) -> Result<(), String> {
    let resp = client
        .delete(url)
        .basic_auth(username, Some(password))
        .send()
        .await
        .map_err(|e| format!("WebDAV DELETE error for {url}: {e}"))?;
    let code = resp.status().as_u16();
    if !matches!(code, 200 | 202 | 204 | 404) {
        return Err(format!("WebDAV DELETE {url} returned HTTP {code}"));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_jianguoyun_propfind_xml() {
        let xml = r#"<?xml version="1.0" encoding="utf-8"?>
        <d:multistatus xmlns:d="DAV:">
          <d:response>
            <d:href>/dav/ArkMind/daily/2026/</d:href>
            <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
          </d:response>
          <d:response>
            <d:href>/dav/ArkMind/daily/2026/11%E6%9C%88/2026-11-27.md</d:href>
            <d:propstat><d:prop><d:resourcetype/><d:getetag>"abc123"</d:getetag></d:prop></d:propstat>
          </d:response>
        </d:multistatus>"#;
        let entries = parse_propfind_xml(xml);
        assert_eq!(entries.len(), 2);
        assert!(entries[0].is_dir);
        assert!(!entries[1].is_dir);
        assert_eq!(entries[1].etag.as_deref(), Some("abc123"));
        assert_eq!(
            percent_decode_utf8(&entries[1].href),
            "/dav/ArkMind/daily/2026/11月/2026-11-27.md"
        );
    }
}
