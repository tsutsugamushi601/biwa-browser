// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 外部ツール（MCP、Streamable HTTP）。つなぐ → 一覧・呼び出し → 閉じる、を1回ずつ行う。

use std::future::Future;
use std::time::Duration;

use rmcp::model::{CallToolRequestParams, ContentBlock, Tool};
use sha2::{Digest, Sha256};
use rmcp::transport::StreamableHttpClientTransport;
use rmcp::transport::streamable_http_client::StreamableHttpClientTransportConfig;
use tokio_util::sync::CancellationToken;

use crate::config::McpServer;
use crate::error::AiError;

/// 受け取る応答の上限（大きすぎる応答でメモリを食わないように）。
const MAX_RESPONSE_BYTES: usize = 4 * 1024 * 1024;
/// ツールの結果として返す文字数の上限。
const MAX_RESULT_CHARS: usize = 20_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ToolInfo {
    pub name: String,
    pub title: String,
    pub description: String,
    pub read_only: bool,
    pub allowed: bool,
    /// 定義（名前・説明・入力と出力の形・注記）の指紋。許可を決めたときに覚え、呼ぶたびに比べる。
    pub digest: String,
}

#[derive(Debug, Clone)]
pub struct ToolOutput {
    pub text: String,
    /// 呼ぶ直前に見たツールの定義の指紋（まだ覚えていなければ、呼んだ側がこれを覚える）。
    pub digest: String,
}

/// ツールの定義の指紋。AI に渡る物（説明・入力の形など）が1文字でも変われば変わる。
pub fn tool_digest(t: &Tool) -> String {
    let v = serde_json::json!({
        "name": t.name,
        "title": t.title,
        "description": t.description,
        "input_schema": t.input_schema,
        "output_schema": t.output_schema,
        "annotations": t.annotations,
    });
    let bytes = serde_json::to_vec(&v).unwrap_or_default();
    Sha256::digest(&bytes).iter().map(|b| format!("{b:02x}")).collect()
}

type Client = rmcp::service::RunningService<rmcp::RoleClient, ()>;

async fn connect(
    http: &reqwest::Client,
    label: &str,
    server: &McpServer,
    token: Option<&str>,
) -> Result<Client, AiError> {
    if !server.configured() {
        return Err(AiError::NotConfigured(label.to_owned()));
    }
    let mut cfg = StreamableHttpClientTransportConfig::with_uri(server.endpoint.trim().to_owned())
        .max_json_response_size(MAX_RESPONSE_BYTES)
        .max_sse_event_size(MAX_RESPONSE_BYTES)
        .max_error_response_size(64 * 1024);
    if let Some(t) = token.map(str::trim).filter(|t| !t.is_empty()) {
        cfg = cfg.auth_header(t.to_owned());
    }
    let transport = StreamableHttpClientTransport::with_client(http.clone(), cfg);
    rmcp::serve_client((), transport).await.map_err(|e| {
        let d = e.to_string();
        tracing::warn!(label, "mcp connect failed: {}", crate::text::head(&d, 300));
        classify(label, &d)
    })
}

fn classify(label: &str, detail: &str) -> AiError {
    let l = detail.to_ascii_lowercase();
    if l.contains("401") || l.contains("403") || l.contains("unauthorized") || l.contains("forbidden") || l.contains("auth") {
        AiError::AuthFailed(label.to_owned())
    } else if l.contains("429") {
        AiError::RateLimited
    } else if l.contains("timeout") || l.contains("timed out") {
        AiError::Timeout
    } else {
        AiError::Network(detail.chars().take(200).collect())
    }
}

/// つなぐ（取り消し・待ち時間つき）。
async fn open(
    http: &reqwest::Client,
    label: &str,
    server: &McpServer,
    token: Option<&str>,
    cancel: &CancellationToken,
) -> Result<Client, AiError> {
    let timeout = Duration::from_millis(u64::from(server.timeout_ms));
    tokio::select! {
        biased;
        _ = cancel.cancelled() => Err(AiError::Cancelled),
        r = tokio::time::timeout(timeout, connect(http, label, server, token)) => r.map_err(|_| AiError::Timeout)?,
    }
}

/// 取り消し・待ち時間を付けて動かす。
async fn guarded<T>(
    server: &McpServer,
    cancel: &CancellationToken,
    fut: impl Future<Output = Result<T, AiError>>,
) -> Result<T, AiError> {
    let timeout = Duration::from_millis(u64::from(server.timeout_ms));
    tokio::select! {
        biased;
        _ = cancel.cancelled() => Err(AiError::Cancelled),
        r = tokio::time::timeout(timeout, fut) => r.map_err(|_| AiError::Timeout).and_then(|r| r),
    }
}

/// 閉じる（相手が応えなくても待ちすぎない）。
async fn close(client: Client) {
    let _ = tokio::time::timeout(Duration::from_secs(3), client.cancel()).await;
}

pub async fn list_tools(
    http: &reqwest::Client,
    label: &str,
    server: &McpServer,
    token: Option<&str>,
    cancel: &CancellationToken,
) -> Result<Vec<ToolInfo>, AiError> {
    let c = open(http, label, server, token, cancel).await?;
    let r = guarded(server, cancel, async {
        c.list_all_tools().await.map_err(|e| classify(label, &e.to_string()))
    })
    .await;
    close(c).await;
    Ok(r?
        .into_iter()
        .take(500)
        .map(|t| {
            let name = t.name.to_string();
            ToolInfo {
                allowed: server.tool_allowed(&name),
                title: t
                    .title
                    .clone()
                    .or_else(|| t.annotations.as_ref().and_then(|a| a.title.clone()))
                    .unwrap_or_default(),
                description: t.description.as_deref().unwrap_or("").chars().take(500).collect(),
                read_only: t.annotations.as_ref().and_then(|a| a.read_only_hint).unwrap_or(false),
                digest: tool_digest(&t),
                name,
            }
        })
        .collect())
}

/// ツールを呼ぶ。呼ぶ前に今の定義を一覧から取り、覚えている指紋（`server.tool_digests`）と違えば呼ばずに止める。
pub async fn call_tool(
    http: &reqwest::Client,
    label: &str,
    server: &McpServer,
    token: Option<&str>,
    tool: &str,
    args: serde_json::Map<String, serde_json::Value>,
    cancel: &CancellationToken,
) -> Result<ToolOutput, AiError> {
    if !server.tool_allowed(tool) {
        return Err(AiError::Blocked(format!("{label}: {tool}")));
    }
    let params = CallToolRequestParams::new(tool.to_owned()).with_arguments(args);
    let c = open(http, label, server, token, cancel).await?;
    let r = guarded(server, cancel, async {
        let tools = c.list_all_tools().await.map_err(|e| classify(label, &e.to_string()))?;
        let Some(def) = tools.iter().find(|t| t.name == tool) else {
            return Err(AiError::Tool(biwa_i18n::tr!(
                "ai_tool_not_listed",
                "「%1$s」が外部ツールの一覧にありません",
                tool
            )));
        };
        let digest = tool_digest(def);
        if let Some(known) = server.tool_digests.get(tool)
            && *known != digest
        {
            tracing::warn!(label, tool, "mcp tool definition changed since approval");
            return Err(AiError::ToolChanged(tool.to_owned()));
        }
        let out = c.call_tool(params).await.map_err(|e| {
            let d = e.to_string();
            tracing::warn!(label, tool, "mcp call failed: {}", crate::text::head(&d, 300));
            classify(label, &d)
        })?;
        Ok((out, digest))
    })
    .await;
    close(c).await;
    let (r, digest) = r?;
    let mut text = String::new();
    for block in &r.content {
        if let ContentBlock::Text(t) = block {
            if !text.is_empty() {
                text.push('\n');
            }
            text.push_str(&t.text);
        }
    }
    if text.is_empty()
        && let Some(s) = &r.structured_content
    {
        text = s.to_string();
    }
    let text: String = text.chars().take(MAX_RESULT_CHARS).collect();
    if r.is_error == Some(true) {
        return Err(AiError::Tool(text.chars().take(300).collect()));
    }
    Ok(ToolOutput { text, digest })
}
