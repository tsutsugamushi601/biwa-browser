// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! AI への問い合わせ（genai）。少しずつ届く文字を渡し、取り消し・待ち時間・エラーの種類分けをする。

use std::time::Duration;

use futures_util::StreamExt;
use genai::ModelIden;
use genai::ServiceTarget;
use genai::adapter::AdapterKind;
use genai::chat::{ChatMessage, ChatOptions, ChatRequest, ChatStreamEvent, StopReason};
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
    let mut stop: Option<StopReason> = None;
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
                    let notice = format!(
                        "\n\n{}",
                        biwa_i18n::tr!(
                            "ai_reply_truncated",
                            "（返事が長すぎるため、ここで打ち切りました）"
                        )
                    );
                    full.push_str(&notice);
                    on_delta(&notice);
                    break;
                }
                full.push_str(&c.content);
                if !on_delta(&c.content) {
                    return Err(AiError::Cancelled);
                }
            }
            ChatStreamEvent::End(end) => {
                stop = end.captured_stop_reason;
                break;
            }
            // 考え中の文・ツール呼び出しは表に出さない
            _ => {}
        }
    }
    // Claude の "refusal"・Gemini の "SAFETY" など。途中まで答えていても断られたと伝える
    // （カスタマイズ・エージェントは途中の文を使えず、「読めない」と出てしまうため）
    if matches!(stop, Some(StopReason::ContentFilter(_))) {
        return Err(AiError::Refused(label.to_owned()));
    }
    if full.trim().is_empty() {
        return Err(AiError::Model(format!("{label}: empty response")));
    }
    Ok(full)
}

/// 接続先が今使えるモデル名の一覧（設定画面の「一覧から選ぶ」用）。
/// 会話に使えない物（埋め込み・画像・音声など）は省く。モデル名は各社がよく入れ替えるので、
/// 埋め込みの名前ではなく、その場で窓口に聞く。
pub async fn list_models(
    http: &reqwest::Client,
    provider: Provider,
    endpoint: &str,
    key: Option<&str>,
) -> Result<Vec<String>, AiError> {
    let label = biwa_i18n::tr!("ai_label_model_list", "モデル一覧");
    let key = key.map(str::trim).filter(|k| !k.is_empty());
    if provider == Provider::Sample {
        return Ok(Vec::new());
    }
    if provider.requires_key() && key.is_none() {
        return Err(AiError::MissingKey(label.clone()));
    }
    let endpoint = match endpoint.trim() {
        "" => match provider {
            Provider::Openai => "https://api.openai.com/v1",
            Provider::Anthropic => "https://api.anthropic.com/v1",
            Provider::Gemini => "https://generativelanguage.googleapis.com/v1beta",
            _ => return Err(AiError::NotConfigured(label.clone())),
        },
        e => e,
    };
    if let Some(problem) = crate::config::endpoint_problem(endpoint) {
        // Blocked は外部ツール用の決まった文になるので、アドレスの理由がそのまま出る InvalidConfig で返す
        return Err(AiError::InvalidConfig(crate::config::ConfigIssues(vec![problem])));
    }
    let req = match provider {
        Provider::Gemini => {
            let r = http.get(format!("{}models?pageSize=1000", base_url(endpoint)));
            r.header("x-goog-api-key", key.unwrap_or_default())
        }
        Provider::Anthropic => http
            .get(format!("{}models?limit=1000", base_url(endpoint)))
            .header("x-api-key", key.unwrap_or_default())
            .header("anthropic-version", "2023-06-01"),
        Provider::Ollama => http.get(format!("{}api/tags", ollama_base(endpoint))),
        Provider::OpenaiCompatible | Provider::Openai => {
            let r = http.get(format!("{}models", base_url(endpoint)));
            match key {
                Some(k) => r.bearer_auth(k),
                None => r,
            }
        }
        Provider::Sample => unreachable!("handled above"),
    };
    let res = req.timeout(Duration::from_secs(20)).send().await.map_err(net_error)?;
    let status = res.status().as_u16();
    let body = res.bytes().await.map_err(net_error)?;
    if body.len() > MAX_REPLY_BYTES * 16 {
        return Err(AiError::Model(format!("{label}: response too large")));
    }
    let text = String::from_utf8_lossy(&body);
    if !(200..300).contains(&status) {
        return Err(match status {
            401 | 403 => AiError::AuthFailed(label.clone()),
            400 if text.contains("API_KEY_INVALID") => AiError::AuthFailed(label.clone()),
            429 => AiError::RateLimited,
            408 | 504 => AiError::Timeout,
            _ => AiError::Service {
                label: label.clone(),
                status,
                reason: service_reason(&text, key),
            },
        });
    }
    let json: serde_json::Value = serde_json::from_str(&text).map_err(|e| {
        AiError::Model(format!(
            "{label}: {}",
            crate::text::short(&e.to_string(), 200)
        ))
    })?;
    Ok(model_names(provider, &json))
}

/// 窓口の返事（JSON）からモデル名を抜き出す。会話に使えない物は省き、重なりを除く。
fn model_names(provider: Provider, json: &serde_json::Value) -> Vec<String> {
    let items = |field: &str| json.get(field).and_then(|v| v.as_array()).cloned().unwrap_or_default();
    let mut names: Vec<String> = match provider {
        Provider::Gemini => items("models")
            .iter()
            .filter(|m| {
                m.get("supportedGenerationMethods")
                    .and_then(|v| v.as_array())
                    .is_some_and(|a| a.iter().any(|x| x.as_str() == Some("generateContent")))
            })
            .filter_map(|m| m.get("name").and_then(|v| v.as_str()))
            .map(|n| n.strip_prefix("models/").unwrap_or(n).to_owned())
            .collect(),
        Provider::Ollama => items("models")
            .iter()
            .filter_map(|m| m.get("name").and_then(|v| v.as_str()).map(str::to_owned))
            .collect(),
        _ => items("data")
            .iter()
            .filter_map(|m| m.get("id").and_then(|v| v.as_str()).map(str::to_owned))
            .collect(),
    };
    names.retain(|n| {
        let l = n.to_ascii_lowercase();
        !n.trim().is_empty() && !NOT_FOR_CHAT.iter().any(|w| l.contains(w))
    });
    // Anthropic は新しい順に返すのでそのまま。ほかは名前の逆順（数字の大きい新しい物が上に来やすい）。
    if provider != Provider::Anthropic {
        names.sort_by(|a, b| b.cmp(a));
    }
    let mut seen = std::collections::HashSet::new();
    names.retain(|n| seen.insert(n.clone()));
    names.truncate(300);
    names
}

/// 名前にこれが入るモデルは会話に使えない（埋め込み・画像・音声・読み上げ・審査など）。
const NOT_FOR_CHAT: &[&str] = &[
    "embed", "tts", "whisper", "dall-e", "imagen", "image", "audio", "realtime", "moderation", "transcribe", "veo",
    "-live",
];

fn net_error(e: reqwest::Error) -> AiError {
    if e.is_timeout() { AiError::Timeout } else { AiError::Network(crate::text::short(&e.to_string(), 200)) }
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
        msg = msg.replace(k, &biwa_i18n::tr!("ai_redacted_api_key", "（APIキー）"));
    }
    (!msg.is_empty()).then(|| crate::text::short(&msg, 300))
}

fn classify(label: &str, key: Option<&str>, e: &genai::Error) -> AiError {
    let detail = e.to_string();
    tracing::warn!(label, "llm error: {}", crate::text::short(&detail, 600));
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
        AiError::Network(crate::text::short(&detail, 200))
    } else {
        AiError::Model(format!("{label}: {}", crate::text::short(&detail, 200)))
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

/// 見本の応答（通信しない）。最後の問いの中身の先頭の数行を箇条書きにして、少しずつ返す。
async fn sample_reply(
    turns: &[Turn],
    cancel: &CancellationToken,
    on_delta: &mut DeltaFn<'_>,
) -> Result<String, AiError> {
    let last = turns
        .iter()
        .rev()
        .find(|t| t.role == Role::User)
        .map_or("", |t| t.text.as_str());
    let mut text = biwa_i18n::tr!(
        "ai_sample_reply_head",
        "これは見本の応答です（AI には何も送っていません）。"
    );
    text.push_str("\n\n");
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
    text.push('\n');
    text.push_str(&biwa_i18n::tr!(
        "ai_sample_reply_tail",
        "本物の AI を使うには、設定の「AIの接続先」を開いてください。"
    ));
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
    fn model_lists() {
        let gemini = serde_json::json!({"models": [
            {"name": "models/gemini-3.5-flash-lite", "supportedGenerationMethods": ["generateContent", "countTokens"]},
            {"name": "models/gemini-embedding-2", "supportedGenerationMethods": ["embedContent"]},
            {"name": "models/gemini-3.8-flash-tts", "supportedGenerationMethods": ["generateContent"]},
            {"name": "models/gemini-4-hydrogen", "supportedGenerationMethods": ["generateContent"]},
        ]});
        assert_eq!(model_names(Provider::Gemini, &gemini), ["gemini-4-hydrogen", "gemini-3.5-flash-lite"]);

        let openai = serde_json::json!({"data": [
            {"id": "gpt-5.5"}, {"id": "text-embedding-3-small"}, {"id": "gpt-5.6-sol"}, {"id": "gpt-5.5"},
        ]});
        assert_eq!(model_names(Provider::Openai, &openai), ["gpt-5.6-sol", "gpt-5.5"]);

        // Anthropic は返ってきた順（新しい順）のまま
        let anthropic = serde_json::json!({"data": [{"id": "claude-sonnet-5-5"}, {"id": "claude-opus-5-5"}]});
        assert_eq!(model_names(Provider::Anthropic, &anthropic), ["claude-sonnet-5-5", "claude-opus-5-5"]);

        let ollama = serde_json::json!({"models": [{"name": "llama3.2:latest"}, {"name": "nomic-embed-text:latest"}]});
        assert_eq!(model_names(Provider::Ollama, &ollama), ["llama3.2:latest"]);

        assert!(model_names(Provider::Gemini, &serde_json::json!({})).is_empty());
    }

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
