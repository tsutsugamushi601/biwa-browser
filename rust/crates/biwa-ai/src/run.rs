// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! アクションを動かす（AI への問い合わせ・外部ツール・パイプライン）。

use biwa_i18n::tr;
use std::collections::HashMap;
use std::sync::Arc;

use futures_util::future::BoxFuture;
use tokio_util::sync::CancellationToken;

use crate::approval::ApprovalRequest;
use crate::config::{
    ActionDef, ActionSpec, BiwaConfig, ContextSource, ContextSpec, LlmProfile, OutputMode, Risk, SimpleSource,
    Truncate,
};
use crate::error::AiError;
use crate::llm::{self, Role, Turn};
use crate::text;
use crate::{AiEngine, mcp};

/// 端末内メモ検索の1件。
#[derive(Debug, Clone)]
pub struct RagSnippet {
    pub title: String,
    pub url: String,
    pub snippet: String,
}

/// 端末内メモ検索（FFI 側で biwa-rag をつなぐ）。
pub type RagFn = Arc<dyn Fn(String, u32) -> BoxFuture<'static, Result<Vec<RagSnippet>, String>> + Send + Sync>;

#[derive(Debug, Clone, Default)]
pub struct TabInput {
    pub title: String,
    pub url: String,
    pub markdown: String,
}

/// アクションに渡す材料。
#[derive(Clone, Default)]
pub struct RunInput {
    pub task_id: String,
    pub action_id: String,
    pub page_url: String,
    pub page_title: String,
    pub selection: Option<String>,
    pub page_markdown: String,
    pub tabs: Vec<TabInput>,
    /// 鍵の参照名 → 鍵（Kotlin が SecretVault から出して渡す。保存しない）。
    pub secrets: HashMap<String, String>,
    pub rag: Option<RagFn>,
}

/// 動いている間の知らせの受け口（FFI 側で StreamEventSink へつなぐ）。
pub trait RunEvents: Send + Sync {
    /// 届いた文字。false なら受け口が壊れている。
    fn delta(&self, text: &str) -> bool;
    /// 進み具合（「接続先を切り替えました」など）。
    fn status(&self, text: &str);
    /// 外部ツールを呼ぶ直前。
    fn tool_call(&self, tool: &str, risk: Risk, target: &str);
    /// 送る前の確認。答えは `AiEngine::resolve_approval` で。
    /// 画面へ渡せなかったら false（答えが来ないので、その場で取り消しにする）。
    fn approval(&self, req: &ApprovalRequest) -> bool;
    /// エージェントの操作と安全ゲートの判定。
    fn agent_action(&self, _action: &str, _risk: &crate::agent::AgentRisk) {}
}

#[derive(Debug, Clone)]
pub struct RunOutcome {
    pub text: String,
    pub output_mode: OutputMode,
    pub success_text: Option<String>,
    /// 続けて質問できる（会話を覚えている）。
    pub followup_ready: bool,
}

/// 覚えておく会話（続けて質問する用）。
#[derive(Debug, Clone)]
pub(crate) struct Conversation {
    pub profile_id: String,
    pub system: String,
    pub turns: Vec<Turn>,
}

const MAX_CONVERSATIONS: usize = 10;
const MAX_CONVERSATION_TURNS: usize = 20;
/// パイプラインから直接ではなく単独で外部ツールを呼ぶときの `input.content` の上限。
const MAX_INPUT_CONTENT: usize = 20_000;

impl AiEngine {
    pub async fn run_action(
        &self,
        http: &reqwest::Client,
        input: RunInput,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<RunOutcome, AiError> {
        let cfg = self.config();
        let action = cfg
            .action(&input.action_id)
            .cloned()
            .ok_or_else(|| AiError::UnknownAction(input.action_id.clone()))?;
        let mut vars = base_vars(&input);
        match &action.spec {
            ActionSpec::Pipeline { steps } => {
                let n = steps.len();
                let mut last: Option<(String, Option<String>, bool)> = None;
                for (i, step) in steps.iter().enumerate() {
                    let mut sub = cfg
                        .action(&step.action_id)
                        .cloned()
                        .ok_or_else(|| AiError::UnknownAction(step.action_id.clone()))?;
                    for (k, t) in &step.pass_inputs {
                        let v = text::render(t, &vars);
                        vars.insert(format!("input.{k}"), v);
                    }
                    let mode = step.override_output.as_ref().map_or(sub.output.mode, |o| o.mode);
                    if mode == OutputMode::PipeOnly {
                        // 画面に出さない手順の会話は覚えない（続けて質問できない）
                        sub.output.allow_followup = false;
                    }
                    events.status(&tr!(
                        "ai_status_pipeline_step",
                        "%1$s/%2$s：%3$s",
                        i + 1,
                        n,
                        sub.display_label()
                    ));
                    let quiet = QuietWith(events);
                    let ev: &dyn RunEvents = if mode == OutputMode::PipeOnly { &quiet } else { events };
                    let (out, followup) = self.run_single(http, &cfg, &sub, &input, &vars, ev, cancel).await?;
                    if let Some(name) = &step.save_as {
                        vars.insert(format!("steps.{name}"), out.clone());
                    }
                    last = Some((out, sub.output.success_text.clone(), followup));
                }
                let (text, sub_success, followup) = last.unwrap_or_default();
                Ok(RunOutcome {
                    text,
                    output_mode: action.output.mode,
                    success_text: action.output.success_text.clone().or(sub_success),
                    followup_ready: followup,
                })
            }
            _ => {
                let (text, followup) = self.run_single(http, &cfg, &action, &input, &vars, events, cancel).await?;
                Ok(RunOutcome {
                    text,
                    output_mode: action.output.mode,
                    success_text: action.output.success_text.clone(),
                    followup_ready: followup,
                })
            }
        }
    }

    /// AI か外部ツールを1つ動かす。（結果の文, 会話を覚えたか）
    #[allow(clippy::too_many_arguments)]
    async fn run_single(
        &self,
        http: &reqwest::Client,
        cfg: &BiwaConfig,
        action: &ActionDef,
        input: &RunInput,
        vars: &HashMap<String, String>,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<(String, bool), AiError> {
        match &action.spec {
            ActionSpec::AiPrompt { profile_id, context, prompt, .. } => {
                let first = cfg
                    .resolve_llm_profile_id(profile_id.as_deref())
                    .ok_or_else(|| AiError::NotConfigured("AI".into()))?;
                let chain = cfg.llm_chain(&first);
                if chain.is_empty() {
                    return Err(AiError::NotConfigured(first));
                }
                let mut vars = vars.clone();
                let ctx = build_context(context, input, &vars, action.guardrail.redact_pii, cancel).await?;
                for (k, v) in &ctx.vars {
                    vars.insert(k.clone(), v.clone());
                }
                let system = text::render(&prompt.system, &vars);
                let user = text::render(&prompt.user, &vars);

                if action.guardrail.confirm_before_run {
                    let targets = chain_targets(&chain);
                    let chars = text::char_count(&system) + text::char_count(&user);
                    let mut details = if ctx.tab_count > 0 {
                        tr!(
                            "ai_confirm_send_size_tabs",
                            "送る量：約%1$s文字（タブ %2$s 枚分）",
                            chars,
                            ctx.tab_count
                        )
                    } else {
                        tr!("ai_confirm_send_size", "送る量：約%1$s文字", chars)
                    };
                    details.push_str("\n\n");
                    details.push_str(&text::head(&user, 400));
                    let req = ApprovalRequest {
                        request_id: String::new(),
                        action_id: action.id.clone(),
                        title: action.display_label(),
                        message: action.display_confirm_message().unwrap_or_else(|| {
                            tr!(
                                "ai_confirm_send_llm",
                                "「%1$s」の内容をAIへ送ります。",
                                action.display_label()
                            )
                        }),
                        target: tr!("ai_confirm_target_llm", "AIの接続先：%1$s", targets),
                        details,
                        risk: action.guardrail.risk,
                    };
                    // 送り先のアドレス全体とアクションの中身が変わったら、もう一度聞く
                    let endpoints: Vec<&str> = chain.iter().map(|(_, p)| p.endpoint.as_str()).collect();
                    let key = format!("{}|llm|{targets}|{}", action.id, fingerprint(action, &endpoints));
                    self.approvals.ask(&key, req, cancel, |r| events.approval(r)).await?;
                }

                let turns = vec![Turn { role: Role::User, text: user }];
                let (used, reply) = self.chat_with_fallback(http, cfg, &chain, &system, &turns, &input.secrets, events, cancel).await?;
                let followup = action.output.allow_followup;
                if followup {
                    let mut turns = turns;
                    turns.push(Turn { role: Role::Assistant, text: reply.clone() });
                    self.remember(&input.task_id, Conversation { profile_id: used, system, turns });
                }
                // 答えの画像は読み込まれない文字にする（外へ取りに行かせて中身を送らせる手口を防ぐ）
                Ok((text::neutralize_md_images(&reply), followup))
            }
            ActionSpec::McpTool { server_id, tool_name, arguments } => {
                let server = cfg
                    .profiles
                    .mcp_servers
                    .get(server_id)
                    .ok_or_else(|| AiError::NotConfigured(server_id.clone()))?;
                let label = server.display_name(server_id);
                if !server.configured() {
                    return Err(AiError::NotConfigured(label));
                }
                let mut vars = vars.clone();
                vars.entry("input.content".into()).or_insert_with(|| {
                    let c = input.selection.as_deref().filter(|s| !s.trim().is_empty()).unwrap_or(&input.page_markdown);
                    text::head(c, MAX_INPUT_CONTENT)
                });
                let args: serde_json::Map<String, serde_json::Value> = arguments
                    .iter()
                    .map(|(k, v)| (k.clone(), render_json(v, &vars)))
                    .collect();
                let host = host_of(&server.endpoint);
                let req = ApprovalRequest {
                    request_id: String::new(),
                    action_id: action.id.clone(),
                    title: action.display_label(),
                    message: action.display_confirm_message().unwrap_or_else(|| {
                        tr!(
                            "ai_confirm_send_mcp",
                            "外部ツール「%1$s」へ次の内容を送ります。",
                            label
                        )
                    }),
                    target: tr!(
                        "ai_confirm_target_mcp",
                        "外部ツール：%1$s（%2$s）／ツール：%3$s",
                        label,
                        host,
                        tool_name
                    ),
                    details: preview_args(&args),
                    risk: action.guardrail.risk,
                };
                let key = format!(
                    "{}|mcp|{server_id}|{tool_name}|{host}|{}",
                    action.id,
                    fingerprint(action, &[server.endpoint.as_str()])
                );
                self.approvals.ask(&key, req, cancel, |r| events.approval(r)).await?;
                events.tool_call(tool_name, action.guardrail.risk, &host);
                let token = server.secret_ref.as_ref().and_then(|r| input.secrets.get(r)).map(String::as_str);
                let out = mcp::call_tool(http, &label, server, token, tool_name, args, cancel).await?;
                if !server.tool_digests.contains_key(tool_name.as_str()) {
                    self.learn_tool_digest(server_id, &server.endpoint, tool_name, &out.digest);
                }
                let text = if out.text.trim().is_empty() {
                    tr!("ai_done", "完了しました")
                } else {
                    text::neutralize_md_images(&out.text)
                };
                Ok((text, false))
            }
            ActionSpec::Pipeline { .. } => Err(AiError::UnknownAction(format!("{} (nested pipeline)", action.id))),
        }
    }

    /// 接続先を順に試す。文字が1つも届く前の失敗なら予備へ切り替える。（使った接続先, 全文）
    #[allow(clippy::too_many_arguments)]
    pub(crate) async fn chat_with_fallback(
        &self,
        http: &reqwest::Client,
        _cfg: &BiwaConfig,
        chain: &[(String, LlmProfile)],
        system: &str,
        turns: &[Turn],
        secrets: &HashMap<String, String>,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<(String, String), AiError> {
        let mut first_err: Option<AiError> = None;
        for (i, (id, p)) in chain.iter().enumerate() {
            let label = p.display_name(id);
            let key = p
                .secret_ref
                .as_ref()
                .and_then(|r| secrets.get(r))
                .map(String::as_str);
            let mut emitted = false;
            let mut on_delta = |d: &str| {
                emitted = true;
                events.delta(d)
            };
            match llm::stream_chat(http, &label, p, key, system, turns, cancel, &mut on_delta).await {
                Ok(t) => return Ok((id.clone(), t)),
                Err(e) if !emitted && e.can_fall_back() && i + 1 < chain.len() => {
                    let next = chain[i + 1].1.display_name(&chain[i + 1].0);
                    tracing::info!(from = %id, to = %chain[i + 1].0, "llm fallback: {e}");
                    events.status(&tr!(
                        "ai_status_fallback",
                        "「%1$s」が使えないため「%2$s」に切り替えます",
                        label,
                        next
                    ));
                    first_err.get_or_insert(e);
                }
                Err(e) => {
                    // 予備も全部だめなら、最初の失敗（利用者が設定した主の接続先）の理由を返す
                    return Err(match (first_err, &e) {
                        (Some(f), _) if e.can_fall_back() => f,
                        _ => e,
                    });
                }
            }
        }
        Err(first_err.unwrap_or_else(|| AiError::NotConfigured("AI".into())))
    }

    fn remember(&self, task_id: &str, c: Conversation) {
        let mut m = self.conversations.lock().unwrap_or_else(|p| p.into_inner());
        m.retain(|(id, _)| id != task_id);
        m.push_back((task_id.to_owned(), c));
        while m.len() > MAX_CONVERSATIONS {
            m.pop_front();
        }
    }

    /// 前の結果に続けて質問する。`parent_task_id` の会話を引き継ぎ、`task_id` として覚え直す。
    #[allow(clippy::too_many_arguments)]
    pub async fn run_followup(
        &self,
        http: &reqwest::Client,
        task_id: &str,
        parent_task_id: &str,
        question: &str,
        secrets: &HashMap<String, String>,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<String, AiError> {
        let q = question.trim();
        if q.is_empty() {
            return Err(AiError::NothingToSend("question".into()));
        }
        let convo = {
            let m = self.conversations.lock().unwrap_or_else(|p| p.into_inner());
            m.iter().find(|(id, _)| id == parent_task_id).map(|(_, c)| c.clone())
        }
        .ok_or_else(|| AiError::NothingToSend("conversation".into()))?;
        let cfg = self.config();
        let chain = cfg.llm_chain(&convo.profile_id);
        if chain.is_empty() {
            return Err(AiError::NotConfigured(convo.profile_id));
        }
        let mut turns = convo.turns;
        turns.push(Turn { role: Role::User, text: text::head(q, 4_000) });
        let (used, reply) =
            self.chat_with_fallback(http, &cfg, &chain, &convo.system, &turns, secrets, events, cancel).await?;
        turns.push(Turn { role: Role::Assistant, text: reply.clone() });
        while turns.len() > MAX_CONVERSATION_TURNS {
            // 最初の問い（材料入り）は残し、間の古いやりとりから捨てる
            turns.drain(1..3);
        }
        self.remember(task_id, Conversation { profile_id: used, system: convo.system, turns });
        Ok(text::neutralize_md_images(&reply))
    }

    /// 接続テスト（短い問いを1つ送る）。
    pub async fn test_llm_profile(
        &self,
        http: &reqwest::Client,
        profile_id: &str,
        secrets: &HashMap<String, String>,
        cancel: &CancellationToken,
    ) -> Result<String, AiError> {
        let cfg = self.config();
        let p = cfg
            .profiles
            .llm
            .get(profile_id)
            .cloned()
            .ok_or_else(|| AiError::NotConfigured(profile_id.to_owned()))?;
        let label = p.display_name(profile_id);
        let key = p
            .secret_ref
            .as_ref()
            .and_then(|r| secrets.get(r))
            .map(String::as_str);
        let turns = [Turn {
            role: Role::User,
            text: format!(
                "Reply with only the words \"Connected successfully\", written in {}.",
                biwa_i18n::user_language()
            ),
        }];
        let mut p = p;
        p.max_output_tokens = Some(p.max_output_tokens.unwrap_or(64).min(64));
        let mut sink = |_: &str| true;
        llm::stream_chat(http, &label, &p, key, "", &turns, cancel, &mut sink).await
    }
}

fn base_vars(input: &RunInput) -> HashMap<String, String> {
    let mut v = HashMap::new();
    v.insert("page.title".into(), input.page_title.clone());
    v.insert("page.url".into(), input.page_url.clone());
    // AI に答えさせる言語（端末の言語。Kotlin が set_ui_locale で渡す）
    v.insert("user.language".into(), biwa_i18n::user_language());
    v.insert(
        "selection".into(),
        input.selection.clone().unwrap_or_default(),
    );
    v
}

struct Context {
    vars: HashMap<String, String>,
    tab_count: usize,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Slot {
    Primary,
    Tabs,
    Rag,
}

impl Slot {
    fn var(self) -> &'static str {
        match self {
            Self::Primary => "context.primary",
            Self::Tabs => "context.tabs",
            Self::Rag => "context.local_rag",
        }
    }
}

fn simple_source(k: SimpleSource, input: &RunInput) -> Option<String> {
    let s = match k {
        SimpleSource::Selection => input.selection.as_deref().unwrap_or(""),
        SimpleSource::CurrentPageMd => &text::strip_md_link_urls(&input.page_markdown),
    };
    let s = s.trim();
    (!s.is_empty()).then(|| s.to_owned())
}

async fn build_context(
    spec: &ContextSpec,
    input: &RunInput,
    vars: &HashMap<String, String>,
    redact: bool,
    cancel: &CancellationToken,
) -> Result<Context, AiError> {
    let mut parts: Vec<(Slot, String)> = Vec::new();
    let mut tab_count = 0;
    let mut wants_selection_only = true;
    for src in &spec.sources {
        match src {
            ContextSource::Selection => {
                if let Some(s) = simple_source(SimpleSource::Selection, input) {
                    parts.push((Slot::Primary, s));
                }
            }
            ContextSource::CurrentPageMd => {
                wants_selection_only = false;
                if let Some(s) = simple_source(SimpleSource::CurrentPageMd, input) {
                    parts.push((Slot::Primary, s));
                }
            }
            ContextSource::Fallback { candidates } => {
                if candidates.iter().any(|c| *c != SimpleSource::Selection) {
                    wants_selection_only = false;
                }
                if let Some(s) = candidates.iter().find_map(|c| simple_source(*c, input)) {
                    parts.push((Slot::Primary, s));
                }
            }
            ContextSource::OpenTabsMd { max_tabs, .. } => {
                wants_selection_only = false;
                let mut out = String::new();
                for (i, t) in input
                    .tabs
                    .iter()
                    .filter(|t| !t.markdown.trim().is_empty() || !t.title.is_empty())
                    .take(*max_tabs as usize)
                    .enumerate()
                {
                    let body = text::strip_md_link_urls(&t.markdown);
                    out.push_str(&format!("## [{}] {}\nURL: {}\n\n{}\n\n", i + 1, t.title, t.url, body.trim()));
                    tab_count += 1;
                }
                if !out.is_empty() {
                    parts.push((Slot::Tabs, out));
                }
            }
            ContextSource::LocalRag { top_k, optional, query } => {
                wants_selection_only = false;
                let q = query
                    .as_ref()
                    .map(|q| text::render(q, vars))
                    .filter(|q| !q.trim().is_empty())
                    .or_else(|| input.selection.clone().filter(|s| !s.trim().is_empty()).map(|s| text::head(&s, 200)))
                    .unwrap_or_else(|| input.page_title.clone());
                let hits = match (&input.rag, q.trim().is_empty()) {
                    (Some(rag), false) => {
                        let fut = rag(q, *top_k);
                        tokio::select! {
                            biased;
                            _ = cancel.cancelled() => return Err(AiError::Cancelled),
                            r = fut => r,
                        }
                    }
                    _ => Ok(Vec::new()),
                };
                match hits {
                    Ok(h) if !h.is_empty() => {
                        let mut out = String::new();
                        for s in h {
                            out.push_str(&format!("- {} ({})\n  {}\n", s.title, s.url, s.snippet.replace('\n', " ")));
                        }
                        parts.push((Slot::Rag, out));
                    }
                    Ok(_) if !optional => {
                        return Err(AiError::NothingToSend("local_rag".into()));
                    }
                    Err(e) if !optional => {
                        tracing::warn!("local rag failed: {e}");
                        return Err(AiError::NothingToSend("local_rag".into()));
                    }
                    Ok(_) => {}
                    Err(e) => tracing::warn!("local rag failed (optional): {e}"),
                }
            }
        }
    }
    if parts.is_empty() {
        return Err(AiError::NothingToSend(if wants_selection_only { "selection" } else { "page" }.into()));
    }

    // 文字数の割り振り
    let max = spec.max_chars as usize;
    let lens: Vec<usize> = parts.iter().map(|(_, s)| text::char_count(s)).collect();
    let alloc = if lens.iter().sum::<usize>() <= max {
        lens.clone()
    } else if spec.truncate == Truncate::PerSourceBalanced {
        text::balance(&lens, max)
    } else {
        let mut left = max;
        lens.iter()
            .map(|l| {
                let g = (*l).min(left);
                left -= g;
                g
            })
            .collect()
    };
    let mut slots: HashMap<&'static str, String> = HashMap::new();
    for ((slot, s), (len, a)) in parts.into_iter().zip(lens.into_iter().zip(alloc)) {
        if a == 0 {
            continue;
        }
        let s = if a >= len {
            s
        } else if spec.truncate == Truncate::Head {
            text::head(&s, a)
        } else {
            text::head_tail(&s, a)
        };
        let s = if redact { text::redact_pii(&s) } else { s };
        let e = slots.entry(slot.var()).or_default();
        if !e.is_empty() {
            e.push_str("\n\n");
        }
        e.push_str(&s);
    }
    let mut out = HashMap::new();
    for (k, v) in slots {
        out.insert(k.to_owned(), v);
    }
    if redact && let Some(sel) = vars.get("selection") {
        out.insert("selection".into(), text::redact_pii(sel));
    }
    Ok(Context { vars: out, tab_count })
}

fn render_json(v: &serde_json::Value, vars: &HashMap<String, String>) -> serde_json::Value {
    match v {
        serde_json::Value::String(s) => serde_json::Value::String(text::render(s, vars)),
        serde_json::Value::Array(a) => serde_json::Value::Array(a.iter().map(|x| render_json(x, vars)).collect()),
        serde_json::Value::Object(o) => {
            serde_json::Value::Object(o.iter().map(|(k, x)| (k.clone(), render_json(x, vars))).collect())
        }
        other => other.clone(),
    }
}

fn preview_args(args: &serde_json::Map<String, serde_json::Value>) -> String {
    let mut out = String::new();
    for (k, v) in args {
        let s = match v {
            serde_json::Value::String(s) => s.clone(),
            other => other.to_string(),
        };
        out.push_str(&format!("{k}: {}\n", text::head(&s, 300)));
    }
    out
}

/// 「許可」の記録に使う指紋（アクションの中身・確認の決まり・送り先のアドレス全体）。
/// 版をまたいでも変わらないよう FNV-1a で作る。
fn fingerprint(action: &ActionDef, endpoints: &[&str]) -> String {
    let mut h: u64 = 0xcbf2_9ce4_8422_2325;
    let mut eat = |s: &str| {
        for b in s.bytes().chain(std::iter::once(0)) {
            h ^= u64::from(b);
            h = h.wrapping_mul(0x0000_0100_0000_01b3);
        }
    };
    eat(&serde_json::to_string(&action.spec).unwrap_or_default());
    eat(&serde_json::to_string(&action.guardrail).unwrap_or_default());
    for e in endpoints {
        eat(e.trim());
    }
    format!("{h:016x}")
}

pub(crate) fn host_of(endpoint: &str) -> String {
    reqwest::Url::parse(endpoint.trim())
        .ok()
        .and_then(|u| {
            u.host_str().map(|h| match u.port() {
                Some(p) => format!("{h}:{p}"),
                None => h.to_owned(),
            })
        })
        .unwrap_or_else(|| tr!("ai_host_unset", "（未設定）"))
}

fn chain_targets(chain: &[(String, LlmProfile)]) -> String {
    let mut names: Vec<String> = Vec::new();
    for (_, p) in chain {
        let n = if p.provider == crate::config::Provider::Sample {
            tr!("ai_target_sample", "見本（送信なし）")
        } else {
            host_of(&p.endpoint)
        };
        if !names.contains(&n) {
            names.push(n);
        }
    }
    let mut it = names.into_iter();
    let first = it.next().unwrap_or_default();
    it.fold(first, |acc, n| {
        tr!("ai_target_with_fallback", "%1$s、予備：%2$s", acc, n)
    })
}

/// パイプラインの途中（画面に出さない手順）用: 文字は捨て、確認と状態は通す。
pub(crate) struct QuietWith<'a>(pub(crate) &'a dyn RunEvents);

impl RunEvents for QuietWith<'_> {
    fn delta(&self, _text: &str) -> bool {
        true
    }
    fn status(&self, text: &str) {
        self.0.status(text);
    }
    fn tool_call(&self, tool: &str, risk: Risk, target: &str) {
        self.0.tool_call(tool, risk, target);
    }
    fn approval(&self, req: &ApprovalRequest) -> bool {
        self.0.approval(req)
    }
    fn agent_action(&self, action: &str, risk: &crate::agent::AgentRisk) {
        self.0.agent_action(action, risk);
    }
}
