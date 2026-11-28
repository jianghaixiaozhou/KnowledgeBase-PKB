//! Tauri IPC commands for managing the per-project SAG2 fast index,
//! attention telemetry, dynamic governance, and progressive rule-based source extraction.

use std::path::PathBuf;

use crate::panic_guard::run_guarded_async;
use crate::sag_index;
use crate::sag_index::extractor::{BatchExtractionResult, ExtractionArtifact, ExtractionRule};
use crate::sag_index::governance::{SagAttentionReport, SagGovernanceRunResult};
use crate::sag_index::types::{SagIndexStatus, SagSearchConfig, SagSyncStats};

#[tauri::command]
pub async fn sag_index_status(project_path: String) -> Result<SagIndexStatus, String> {
    run_guarded_async("sag_index_status", async move {
        let path = PathBuf::from(project_path);
        tokio::task::spawn_blocking(move || sag_index::get_status(&path))
            .await
            .map_err(|e| format!("sag_index_status worker failed: {e}"))?
    })
    .await
}

#[tauri::command]
pub async fn sag_index_rebuild(
    project_path: String,
    include_raw_sources: Option<bool>,
) -> Result<SagSyncStats, String> {
    run_guarded_async("sag_index_rebuild", async move {
        let path = PathBuf::from(project_path);
        tokio::task::spawn_blocking(move || sag_index::rebuild_index(&path, include_raw_sources))
            .await
            .map_err(|e| format!("sag_index_rebuild worker failed: {e}"))?
    })
    .await
}

#[tauri::command]
pub async fn sag_get_config(project_path: String) -> Result<SagSearchConfig, String> {
    run_guarded_async("sag_get_config", async move {
        let path = PathBuf::from(project_path);
        Ok(sag_index::load_config(&path))
    })
    .await
}

#[tauri::command]
pub async fn sag_save_config(
    project_path: String,
    config: SagSearchConfig,
) -> Result<(), String> {
    run_guarded_async("sag_save_config", async move {
        let path = PathBuf::from(project_path);
        sag_index::save_config(&path, &config)
    })
    .await
}

#[tauri::command]
pub async fn sag_record_attention_click(
    project_path: String,
    path: String,
    query: Option<String>,
    dwell_ms: Option<u64>,
) -> Result<(), String> {
    run_guarded_async("sag_record_attention_click", async move {
        let project = PathBuf::from(project_path);
        tokio::task::spawn_blocking(move || {
            sag_index::record_attention_click(&project, &path, query.as_deref(), dwell_ms)
        })
        .await
        .map_err(|e| format!("sag_record_attention_click worker failed: {e}"))?
    })
    .await
}

#[tauri::command]
pub async fn sag_get_attention_report(project_path: String) -> Result<SagAttentionReport, String> {
    run_guarded_async("sag_get_attention_report", async move {
        let project = PathBuf::from(project_path);
        tokio::task::spawn_blocking(move || sag_index::get_attention_report(&project))
            .await
            .map_err(|e| format!("sag_get_attention_report worker failed: {e}"))?
    })
    .await
}

#[tauri::command]
pub async fn sag_run_governance(
    project_path: String,
    auto_apply_links: Option<bool>,
) -> Result<SagGovernanceRunResult, String> {
    run_guarded_async("sag_run_governance", async move {
        let project = PathBuf::from(project_path);
        tokio::task::spawn_blocking(move || sag_index::run_governance(&project, auto_apply_links))
            .await
            .map_err(|e| format!("sag_run_governance worker failed: {e}"))?
    })
    .await
}

#[tauri::command]
pub async fn sag_list_extraction_rules(project_path: String) -> Result<Vec<ExtractionRule>, String> {
    run_guarded_async("sag_list_extraction_rules", async move {
        let project = PathBuf::from(project_path);
        Ok(sag_index::list_extraction_rules(&project))
    })
    .await
}

#[tauri::command]
pub async fn sag_save_extraction_rule(
    project_path: String,
    rule: ExtractionRule,
) -> Result<ExtractionRule, String> {
    run_guarded_async("sag_save_extraction_rule", async move {
        let project = PathBuf::from(project_path);
        sag_index::save_extraction_rule(&project, rule)
    })
    .await
}

#[tauri::command]
pub async fn sag_delete_extraction_rule(
    project_path: String,
    rule_id: String,
) -> Result<bool, String> {
    run_guarded_async("sag_delete_extraction_rule", async move {
        let project = PathBuf::from(project_path);
        sag_index::delete_extraction_rule(&project, &rule_id)
    })
    .await
}

#[tauri::command]
pub async fn sag_extract_source(
    project_path: String,
    source_path: String,
    rule_id: Option<String>,
) -> Result<Option<ExtractionArtifact>, String> {
    run_guarded_async("sag_extract_source", async move {
        let project = PathBuf::from(project_path);
        let source = PathBuf::from(source_path);
        tokio::task::spawn_blocking(move || {
            sag_index::extract_source(&project, &source, rule_id.as_deref())
        })
        .await
        .map_err(|e| format!("sag_extract_source worker failed: {e}"))?
    })
    .await
}

#[tauri::command]
pub async fn sag_extract_all_sources(
    project_path: String,
    rule_id: Option<String>,
) -> Result<BatchExtractionResult, String> {
    run_guarded_async("sag_extract_all_sources", async move {
        let project = PathBuf::from(project_path);
        tokio::task::spawn_blocking(move || {
            sag_index::extract_all_sources(&project, rule_id.as_deref())
        })
        .await
        .map_err(|e| format!("sag_extract_all_sources worker failed: {e}"))?
    })
    .await
}


#[tauri::command]
pub fn sag_get_autopilot_status(
    project_path: String,
) -> Result<crate::sag_index::autopilot::AutoPilotStatus, String> {
    Ok(crate::sag_index::autopilot::load_status(std::path::Path::new(&project_path)))
}

#[tauri::command]
pub async fn sag_run_autopilot_now(
    project_path: String,
) -> Result<crate::sag_index::autopilot::AutoPilotRunReport, String> {
    let path = std::path::PathBuf::from(project_path);
    tokio::task::spawn_blocking(move || crate::sag_index::autopilot::run_autopilot_once(&path))
        .await
        .map_err(|e| format!("Auto-Pilot task failed: {e}"))?
}
