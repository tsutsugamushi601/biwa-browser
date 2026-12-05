// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! AI への問い合わせ（genai）。少しずつ届く文字を渡し、取り消し・待ち時間・エラーの種類分けをする。

use std::time::Duration;

use futures_util::StreamExt;
use genai::ModelIden;
use genai::ServiceTarget;
use genai::adapter::AdapterKind;
use genai::chat::{ChatMessage, ChatOptions, ChatRequest, ChatStreamEvent};
use genai::resolver::{AuthData, Endpoint};
use tokio_util::sync::CancellationToken;

use crate::config::{LlmProfile, Provider};
use crate::error::AiError;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Role {
    User,
    Assistant,
}

#[derive(Debug, Clone)]
pub struct Turn {
    pub role: Role,
    pub text: String,
}

/// 届いた文字の受け口。false を返したら止める（受け口が壊れた）。
pub type DeltaFn<'a> = dyn FnMut(&str) -> bool + Send + 'a;

/// 1つの接続先へ問い合わせ、全文を返す。届いた分は `on_delta` へ。
#[allow(clippy::too_many_arguments)]
pub async fn stream_chat(
    http: &reqwest::Client,
    label: &str,
    p: &LlmProfile,
    key: Option<&str>,
    system: &str,
    turns: &[Turn],
    cancel: &CancellationToken,
    on_delta: &mut DeltaFn<'_>,
) -> Result<String, AiError> {
    if !p.configured() {
        return Err(AiError::NotConfigured(label.to_owned()));
    }
    let key = key.map(str::trim).filter(|k| !k.is_empty());
    if p.provider.requires_key() && key.is_none() {
        return Err(AiError::MissingKey(label.to_owned()));
    }
    if p.provider == Provider::Sample {
        return sample_reply(turns, cancel, on_delta).await;
    }

    let client = genai::Client::builder()
        .with_reqwest(http.clone())
        .build()
        .map_err(|e| AiError::Io(format!("genai client: {e}")))?;
    let (kind, base) = match p.provider {
        Provider::OpenaiCompatible | Provider::Openai => (AdapterKind::OpenAI, base_url(&p.endpoint)),
        Provider::Anthropic => (AdapterKind::Anthropic, base_url(&p.endpoint)),
        Provider::Gemini => (AdapterKind::Gemini, base_url(&p.endpoint)),
        Provider::Ollama => (AdapterKind::Ollama, ollama_base(&p.endpoint)),
        Provider::Sample => unreachable!("handled above"),
    };
    let auth = match (p.provider, key) {
        (Provider::Ollama, None) => AuthData::None,
        (_, Some(k)) => AuthData::from_single(k),
        // 鍵の要らない OpenAI 互換の窓口（自宅のサーバー等）。ヘッダは付くが中身は見られない。
        (_, None) => AuthData::from_single("no-key"),
    };
    let target = ServiceTarget {
        endpoint: Endpoint::from_owned(base),
        auth,
        model: ModelIden::new(kind, p.model.trim().to_owned()),
    };

    let mut messages = Vec::with_capacity(turns.len());
    for t in turns {
        messages.push(match t.role {
            Role::User => ChatMessage::user(t.text.clone()),
            Role::Assistant => ChatMessage::assistant(t.text.clone()),
        });
    }
    let mut req = ChatRequest::new(messages);
    if !system.trim().is_empty() {
        req = req.with_system(system.to_owned());
    }
    let timeout = Duration::from_millis(u64::from(p.timeout_ms));
    let mut opts = ChatOptions::default()
        .with_stream_header_timeout(timeout)
        .with_stream_read_timeout(timeout);
    if let Some(m) = p.max_output_tokens {
        opts = opts.with_max_tokens(m);
    }

    let started = tokio::select! {
        biased;
        _ = cancel.cancelled() => return Err(AiError::Cancelled),
        r = tokio::time::timeout(timeout, client.exec_chat_stream(target, req, Some(&opts))) => r,
    };
    let mut res = started.map_err(|_| AiError::Timeout)?.map_err(|e| classify(label, key, &e))?;

    let mut full = String::new();
    loop {
        let next = tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err(AiError::Cancelled),
            n = tokio::time::timeout(timeout, res.stream.next()) => n,
        };
        let Some(ev) = next.map_err(|_| AiError::Timeout)? else { break };
        match ev.map_err(|e| classify(label, key, &e))? {
            ChatStreamEvent::Chunk(c) => {
                if c.content.is_empty() {
                    continue;
                }
                // 返事が長すぎるサーバーで端末のメモリを使い切らないよう、上限で打ち切る
                if full.len() + c.content.len() > MAX_REPLY_BYTES {
                    tracing::warn!(label, "reply too long; truncated");
                    let notice = "\n\n（返事が長すぎるため、ここで打ち切りました）";
                    full.push_str(notice);
                    on_delta(notice);
                    break;
                }
                full.push_str(&c.content);
                if !on_delta(&c.content) {
                    return Err(AiError::Cancelled);
                }
            }
            ChatStreamEvent::End(_) => break,
            // 考え中の文・ツール呼び出しは表に出さない
            _ => {}
        }
    }
    if full.trim().is_empty() {
        return Err(AiError::Model(format!("{label}: empty response")));
    }
    Ok(full)
}

/// genai は base の後ろに "chat/completions" などを足すので、末尾を / にそろえる。
fn base_url(endpoint: &str) -> String {
    let e = endpoint.trim();
    if e.ends_with('/') { e.to_owned() } else { format!("{e}/") }
}

/// Ollama は base に "api/chat" を足す。利用者が ".../api" や ".../v1" まで書いても動くようにする。
fn ollama_base(endpoint: &str) -> String {
    let e = endpoint.trim().trim_end_matches('/');
    let e = e.strip_suffix("/api").or_else(|| e.strip_suffix("/v1")).unwrap_or(e);
    format!("{e}/")
}

/// エラーの文に付いてくる窓口の返事（JSON）から、人が読む説明を取り出す。
/// OpenAI・Gemini・Anthropic は `{"error":{"message":…}}`、Ollama は `{"error":"…"}`。
/// 鍵がそのまま書かれていたら伏せ、長すぎる文は切る。
fn service_reason(detail: &str, key: Option<&str>) -> Option<String> {
    let from = detail.find("Body:").unwrap_or(0);
    let start = from + detail[from..].find('{')?;
    let end = detail.rfind('}')?;
    let body: serde_json::Value = serde_json::from_str(detail.get(start..=end)?).ok()?;
    let err = body.get("error").unwrap_or(&body);
    let msg = err.as_str().or_else(|| err.get("message").and_then(|m| m.as_str()))?;
    let mut msg = msg.split_whitespace().collect::<Vec<_>>().join(" ");
    if let Some(k) = key.filter(|k| k.len() >= 8) {
        msg = msg.replace(k, "（APIキー）");
    }
    (!msg.is_empty()).then(|| short(&msg, 300))
}

fn classify(label: &str, key: Option<&str>, e: &genai::Error) -> AiError {
    let detail = e.to_string();
    tracing::warn!(label, "llm error: {}", short(&detail, 600));
    // ストリームの途中のエラーは status() に出ず、文の中に "Status: 401" とだけ書かれる
    let status = e.status().map(|s| s.as_u16()).or_else(|| status_in_text(&detail));
    if let Some(s) = status {
        return match s {
            401 | 403 => AiError::AuthFailed(label.to_owned()),
            429 => AiError::RateLimited,
            408 | 504 => AiError::Timeout,
            // Gemini は鍵の誤りを 400（API_KEY_INVALID）で返す
            400 if detail.contains("API_KEY_INVALID") => AiError::AuthFailed(label.to_owned()),
            _ => AiError::Service { label: label.to_owned(), status: s, reason: service_reason(&detail, key) },
        };
    }
    let lower = detail.to_ascii_lowercase();
    if lower.contains("timed out") || lower.contains("timeout") {
        AiError::Timeout
    } else if lower.contains("connect")
        || lower.contains("dns")
        || lower.contains("resolve")
        || lower.contains("certificate")
        || lower.contains("reqwest error")
    {
        AiError::Network(short(&detail, 200))
    } else {
        AiError::Model(format!("{label}: {}", short(&detail, 200)))
    }
}

fn status_in_text(detail: &str) -> Option<u16> {
    for marker in ["Status: ", "status code '"] {
        if let Some(i) = detail.find(marker) {
            let digits: String = detail[i + marker.len()..].chars().take_while(char::is_ascii_digit).collect();
            if let Ok(n) = digits.parse::<u16>()
                && (100..600).contains(&n)
            {
                return Some(n);
            }
        }
    }
    None
}

/// AI の返事の上限（バイト）。日本語でおよそ 8 万字。
const MAX_REPLY_BYTES: usize = 256 * 1024;

fn short(s: &str, max: usize) -> String {
    let t: String = s.chars().take(max).collect();
    if t.len() < s.len() { format!("{t}…") } else { t }
}

/// 見本の応答（通信しない）。最後の問いの中身の先頭の数行を箇条書きにして、少しずつ返す。
async fn sample_reply(
    turns: &[Turn],
    cancel: &CancellationToken,
    on_delta: &mut DeltaFn<'_>,
) -> Result<String, AiError> {
    let last = turns.iter().rev().find(|t| t.role == Role::User).map_or("", |t| t.text.as_str());
    let mut text = String::from("これは見本の応答です（AI には何も送っていません）。\n\n");
    let mut n = 0;
    for line in last.lines().map(str::trim).filter(|l| l.chars().count() >= 4) {
        let l: String = line.trim_start_matches(['#', '-', '*', '>', ' ']).chars().take(60).collect();
        if l.is_empty() {
            continue;
        }
        text.push('・');
        text.push_str(&l);
        text.push('\n');
        n += 1;
        if n >= 8 {
            break;
        }
    }
    text.push_str("\n本物の AI を使うには、設定の「AIの接続先」を開いてください。");
    let chars: Vec<char> = text.chars().collect();
    for chunk in chars.chunks(6) {
        let delta: String = chunk.iter().collect();
        tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err(AiError::Cancelled),
            _ = tokio::time::sleep(Duration::from_millis(15)) => {}
        }
        if !on_delta(&delta) {
            return Err(AiError::Cancelled);
        }
    }
    Ok(text)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bases() {
        assert_eq!(base_url("https://a/v1"), "https://a/v1/");
        assert_eq!(base_url("https://a/v1/"), "https://a/v1/");
        assert_eq!(ollama_base("http://192.168.1.5:11434"), "http://192.168.1.5:11434/");
        assert_eq!(ollama_base("http://h:11434/api/"), "http://h:11434/");
        assert_eq!(ollama_base("http://h:11434/v1"), "http://h:11434/");
    }

    #[test]
    fn service_reasons() {
        // genai の文の形（Gemini の 404）
        let gemini = "HTTP error\nStatus: 404 Not Found Not Found\nBody: {\n  \"error\": {\n    \"code\": 404,\n    \
            \"message\": \"This model models/x is no longer available. Please use models/y.\",\n    \"status\": \"NOT_FOUND\"\n  }\n}\n";
        assert_eq!(
            service_reason(gemini, None).as_deref(),
            Some("This model models/x is no longer available. Please use models/y.")
        );
        // Ollama は error が文字列
        assert_eq!(service_reason("Status: 404 Body: {\"error\":\"model 'q' not found\"}", None).as_deref(), Some("model 'q' not found"));
        // 鍵が書かれていたら伏せる
        let leaked = "Body: {\"error\":{\"message\":\"bad key sk-secret-123456\"}}";
        assert_eq!(service_reason(leaked, Some("sk-secret-123456")).as_deref(), Some("bad key （APIキー）"));
        // JSON が無い・読めない
        assert_eq!(service_reason("Status: 500 oops", None), None);
        assert_eq!(service_reason("Body: {not json}", None), None);
        assert_eq!(service_reason("Body: {\"error\":{\"code\":1}}", None), None);
        // 長すぎる文は切る
        let long = format!("Body: {{\"error\":{{\"message\":\"{}\"}}}}", "a".repeat(500));
        assert_eq!(service_reason(&long, None).unwrap().chars().count(), 301);
    }
}
