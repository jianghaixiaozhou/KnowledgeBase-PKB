use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::time::Duration;

use super::engine;
use super::webdav;

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct RemoteQueryRequest {
    id: String,
    query: String,
    #[serde(default = "default_top_k")]
    top_k: usize,
}

fn default_top_k() -> usize {
    8
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct RemoteQueryHit {
    path: String,
    title: String,
    heading: Option<String>,
    start_line: Option<usize>,
    end_line: Option<usize>,
    hop: Option<usize>,
    score: f64,
    snippet: String,
    content: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct RemoteQueryAnswer {
    id: String,
    ok: bool,
    mode: String,
    search_ms: u64,
    answered_at: String,
    error: Option<String>,
    results: Vec<RemoteQueryHit>,
}

fn sync_root_rel(remote_feed_dir: &str) -> String {
    let trimmed = remote_feed_dir.trim().trim_matches('/');
    if let Some((parent, _)) = trimmed.rsplit_once('/') {
        if !parent.is_empty() {
            return format!("{parent}/_sync");
        }
    }
    "ArkMind/_sync".to_string()
}

fn truncate_chars(s: &str, max_chars: usize) -> String {
    if s.chars().count() <= max_chars {
        s.to_string()
    } else {
        let mut out: String = s.chars().take(max_chars).collect();
        out.push_str("\n…（已截断）");
        out
    }
}

async fn poll_and_answer_once(project_path: &Path) {
    let cfg = engine::load_config(project_path);
    if !cfg.enabled || !cfg.has_credentials() {
        return;
    }
    let Ok(client) = webdav::build_client() else {
        return;
    };

    let sync_root = sync_root_rel(&cfg.remote_feed_dir);
    let queries_rel = format!("{sync_root}/queries");
    let answers_rel = format!("{sync_root}/answers");
    let queries_url = webdav::join_webdav_url(&cfg.webdav_url, &queries_rel, true);

    let Ok(entries) = webdav::propfind_list(&client, &queries_url, &cfg.username, &cfg.password).await else {
        return;
    };
    if entries.is_empty() {
        return;
    }

    let mut ensured_answers = false;
    for entry in entries {
        if entry.is_dir {
            continue;
        }
        let decoded = webdav::percent_decode_utf8(&entry.href);
        let file_name = decoded
            .trim_end_matches('/')
            .rsplit('/')
            .next()
            .unwrap_or("")
            .to_string();
        if !file_name.ends_with(".json") || file_name.starts_with('.') {
            continue;
        }

        let query_file_url = webdav::join_webdav_url(
            &cfg.webdav_url,
            &format!("{queries_rel}/{file_name}"),
            false,
        );
        let Ok((raw_json, _)) =
            webdav::get_text(&client, &query_file_url, &cfg.username, &cfg.password).await
        else {
            continue;
        };

        let parsed = serde_json::from_str::<RemoteQueryRequest>(&raw_json);
        let answer = match parsed {
            Ok(req) => {
                let top_k = req.top_k.clamp(1, 12);
                let proj_str = project_path.to_string_lossy().into_owned();
                match crate::commands::search::search_project_inner(
                    proj_str,
                    req.query.clone(),
                    top_k,
                    true,
                    None,
                )
                .await
                {
                    Ok(resp) => {
                        let results = resp
                            .results
                            .into_iter()
                            .map(|r| RemoteQueryHit {
                                path: r.path,
                                title: r.title,
                                heading: r.heading,
                                start_line: r.start_line,
                                end_line: r.end_line,
                                hop: r.hop,
                                score: r.score,
                                snippet: truncate_chars(&r.snippet, 360),
                                content: r.content.map(|c| truncate_chars(&c, 1800)),
                            })
                            .collect();
                        RemoteQueryAnswer {
                            id: req.id,
                            ok: true,
                            mode: resp.mode,
                            search_ms: resp.search_ms.unwrap_or(0),
                            answered_at: Utc::now().to_rfc3339(),
                            error: None,
                            results,
                        }
                    }
                    Err(err) => RemoteQueryAnswer {
                        id: req.id,
                        ok: false,
                        mode: "error".to_string(),
                        search_ms: 0,
                        answered_at: Utc::now().to_rfc3339(),
                        error: Some(err),
                        results: Vec::new(),
                    },
                }
            }
            Err(err) => RemoteQueryAnswer {
                id: file_name.trim_end_matches(".json").to_string(),
                ok: false,
                mode: "error".to_string(),
                search_ms: 0,
                answered_at: Utc::now().to_rfc3339(),
                error: Some(format!("Invalid query JSON: {err}")),
                results: Vec::new(),
            },
        };

        if !ensured_answers {
            let _ = webdav::ensure_dir_recursive(
                &client,
                &cfg.webdav_url,
                &answers_rel,
                &cfg.username,
                &cfg.password,
            )
            .await;
            ensured_answers = true;
        }

        if let Ok(ans_json) = serde_json::to_string(&answer) {
            let ans_url = webdav::join_webdav_url(
                &cfg.webdav_url,
                &format!("{answers_rel}/{}.json", answer.id),
                false,
            );
            let _ = webdav::put_text(
                &client,
                &ans_url,
                &cfg.username,
                &cfg.password,
                &ans_json,
                "application/json; charset=utf-8",
            )
            .await;
        }

        // Remove processed query file so it is never re-executed
        let _ = webdav::delete_resource(&client, &query_file_url, &cfg.username, &cfg.password).await;
    }
}

pub fn start_remote_query_relay_loop() {
    tauri::async_runtime::spawn(async move {
        let mut interval = tokio::time::interval(Duration::from_secs(3));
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
            poll_and_answer_once(&project_path).await;
        }
    });
}
