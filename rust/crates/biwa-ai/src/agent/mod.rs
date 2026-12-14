// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Web エージェント（Phase 5）。Kotlin が隔離した WebView でページを読み・操作し、
//! Rust が「次の1手」を AI に聞いて、安全ゲートに通してから返す。
//!
//! 守り（多層）:
//! 1. ページの文字は JS で見えている物だけ集め、Rust でも見えない文字・目印を消す（[`snapshot`]）。
//! 2. ページ由来の文字は Spotlighting で「データ」と分けて AI に渡す（[`prompt`]）。
//! 3. 開始したサイトに固定。別のサイトは人の確認が要る。
//! 4. 手順は最大 [`MAX_STEPS`] 回。同じ操作を繰り返したら止める。
//! 5. 送信・購入・公開・削除・別サイト・ページの書き込み機能は人の確認（[`policy`]）。
//!    確認は毎回聞く（「次から聞かない」は使えない）。
//! 6. 答えの中の画像は文字に置き換える（外の画像を読み込ませて中身を送らせる手口を防ぐ）。
//! 7. エージェントは端末内検索（RAG）に何も保存しない（この module は RAG を持たない）。

pub mod policy;
pub mod prompt;
pub mod sample;
pub mod snapshot;

use biwa_i18n::tr;
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use futures_util::future::BoxFuture;
use tokio_util::sync::CancellationToken;

use crate::approval::ApprovalRequest;
use crate::config::{Provider, Risk};
use crate::error::AiError;
use crate::llm::{Role, Turn};
use crate::run::{QuietWith, RunEvents};
use crate::{AiEngine, text};
use policy::{RiskKind, Verdict, origin_of};
use prompt::HistoryItem;
use snapshot::{PageSnapshot, clean_line, clean_text};

/// 1回のエージェントで AI に聞く回数の上限。
pub const MAX_STEPS: u32 = 12;
/// AI の返事が続けて読めなかったら止める回数。
const MAX_UNREADABLE: u32 = 2;
/// 同時に覚えておくエージェントの数。
const MAX_SESSIONS: usize = 4;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AgentAction {
    Click { id: u32 },
    Type { id: u32, text: String, enter: bool },
    Select { id: u32, value: String, enter: bool },
    Scroll { down: bool },
    Navigate { url: String },
    Back,
    CallTool { name: String, args_json: String },
    Done { answer: String },
}

impl AgentAction {
    pub fn kind(&self) -> &'static str {
        match self {
            Self::Click { .. } => "click",
            Self::Type { .. } => "type",
            Self::Select { .. } => "select",
            Self::Scroll { .. } => "scroll",
            Self::Navigate { .. } => "navigate",
            Self::Back => "back",
            Self::CallTool { .. } => "call_tool",
            Self::Done { .. } => "done",
        }
    }

    /// AI に見せる短い記録（ページ由来の文字を入れない）。
    fn brief(&self) -> String {
        // AI が改行を混ぜても「これまでの操作」の行の形を崩せないよう、1行にする
        let one = |t: &str, n: usize| text::head(t, n).replace(|c: char| c.is_control(), " ");
        match self {
            Self::Click { id } => format!("click [{id}]"),
            Self::Type { id, text, enter } => {
                format!("type [{id}] 「{}」{}", one(text, 80), if *enter { " + Enter" } else { "" })
            }
            Self::Select { id, value, .. } => format!("select [{id}] 「{}」", one(value, 80)),
            Self::Scroll { down } => format!("scroll {}", if *down { "down" } else { "up" }),
            Self::Navigate { url } => format!("navigate {}", one(url, 200)),
            Self::Back => "back".into(),
            Self::CallTool { name, args_json } => format!("call_tool {} {}", one(name, 80), one(args_json, 200)),
            Self::Done { .. } => "done".into(),
        }
    }

    /// 繰り返しを見分ける印（同じページ・同じ位置での同じ操作）。
    fn signature(&self, page: &PageSnapshot) -> String {
        let pos = if matches!(self, Self::Scroll { .. }) { format!("@{:.0}", page.scroll_y) } else { String::new() };
        format!("{}{pos}|{}", page.url, self.brief())
    }

    /// 利用者に見せる説明。
    pub fn describe(&self, page: &PageSnapshot) -> String {
        let label = |id: &u32| {
            page.element(*id)
                .map(|e| if e.label.is_empty() { e.tag.clone() } else { clean_line(&e.label, 40) })
                .unwrap_or_default()
        };
        match self {
            Self::Click { id } => tr!("ai_agent_do_click", "[%1$s]「%2$s」を押す", id, label(id)),
            Self::Type { id, text, enter } => {
                let t = text::head(text, 60);
                if *enter {
                    tr!(
                        "ai_agent_do_type_send",
                        "[%1$s]「%2$s」に「%3$s」と入れる（Enter で送る）",
                        id,
                        label(id),
                        t
                    )
                } else {
                    tr!(
                        "ai_agent_do_type",
                        "[%1$s]「%2$s」に「%3$s」と入れる",
                        id,
                        label(id),
                        t
                    )
                }
            }
            Self::Select { id, value, .. } => {
                tr!(
                    "ai_agent_do_select",
                    "[%1$s]「%2$s」で「%3$s」を選ぶ",
                    id,
                    label(id),
                    text::head(value, 60)
                )
            }
            Self::Scroll { down } => {
                if *down {
                    tr!("ai_agent_do_scroll_down", "下へスクロール")
                } else {
                    tr!("ai_agent_do_scroll_up", "上へスクロール")
                }
            }
            Self::Navigate { url } => {
                tr!("ai_agent_do_navigate", "%1$s を開く", text::head(url, 120))
            }
            Self::Back => tr!("ai_agent_do_back", "前のページに戻る"),
            Self::CallTool { name, args_json } => {
                tr!(
                    "ai_agent_do_call_tool",
                    "ページの機能「%1$s」を使う（%2$s）",
                    name,
                    text::head(args_json, 120)
                )
            }
            Self::Done { .. } => tr!("ai_agent_do_done", "終える"),
        }
    }
}

/// 1手の結果。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StepStatus {
    /// `action` を実行して `agent_report` で結果を返すこと。
    Execute,
    /// 安全ゲートが止めた（実行しない）。次の手を聞いてよい。
    Blocked,
    /// 目的を果たした。`message` が答え。
    Finished,
    /// 止めた（上限・繰り返し・利用者の拒否など）。`message` が理由。
    Stopped,
}

impl StepStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Execute => "execute",
            Self::Blocked => "blocked",
            Self::Finished => "finished",
            Self::Stopped => "stopped",
        }
    }
}

#[derive(Debug, Clone)]
pub struct AgentStep {
    pub step_index: u32,
    pub max_steps: u32,
    pub status: StepStatus,
    pub action: Option<AgentAction>,
    pub thought: String,
    pub description: String,
    pub message: String,
    /// 人が確認して許した危険の種類。
    pub approved: Option<RiskKind>,
}

#[derive(Debug, Clone)]
pub struct AgentStart {
    pub session_id: String,
    pub origin: String,
    pub max_steps: u32,
    /// 見本の接続先（AI に送らず、目的に書いた手順を動かす）。
    pub sample: bool,
    pub secret_refs: Vec<String>,
}

/// 安全ゲートの判定を画面へ知らせる。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AgentRisk {
    Safe,
    NeedsApproval { kind: RiskKind, target_origin: String },
    Blocked { reason: String },
}

pub(crate) struct Session {
    goal: String,
    start_origin: String,
    allowed: Vec<String>,
    step: u32,
    history: Vec<HistoryItem>,
    signatures: Vec<String>,
    nonce: String,
    script: Option<Vec<AgentAction>>,
    cursor: usize,
    /// 実行を頼んで、まだ結果が来ていない操作。
    pending: Option<String>,
    unreadable: u32,
    done: bool,
}

#[derive(Default)]
pub(crate) struct AgentSessions {
    next: AtomicU64,
    map: Mutex<Vec<(String, Arc<tokio::sync::Mutex<Session>>)>>,
}

impl AgentSessions {
    fn get(&self, id: &str) -> Option<Arc<tokio::sync::Mutex<Session>>> {
        let m = self.map.lock().unwrap_or_else(|p| p.into_inner());
        m.iter().find(|(i, _)| i == id).map(|(_, s)| Arc::clone(s))
    }
}

/// AI への問い（テストでは差し替える）。
pub trait Planner: Send + Sync {
    fn plan<'a>(&'a self, system: &'a str, user: &'a str, cancel: &'a CancellationToken)
    -> BoxFuture<'a, Result<String, AiError>>;
}

struct LlmPlanner<'a> {
    engine: &'a AiEngine,
    http: &'a reqwest::Client,
    chain: Vec<(String, crate::config::LlmProfile)>,
    secrets: &'a HashMap<String, String>,
    events: &'a dyn RunEvents,
}

impl Planner for LlmPlanner<'_> {
    fn plan<'a>(
        &'a self,
        system: &'a str,
        user: &'a str,
        cancel: &'a CancellationToken,
    ) -> BoxFuture<'a, Result<String, AiError>> {
        Box::pin(async move {
            let cfg = self.engine.config();
            let turns = [Turn { role: Role::User, text: user.to_owned() }];
            // 返事（JSON）は画面に流さない
            let quiet = QuietWith(self.events);
            let (_, reply) = self
                .engine
                .chat_with_fallback(self.http, &cfg, &self.chain, system, &turns, self.secrets, &quiet, cancel)
                .await?;
            Ok(reply)
        })
    }
}

fn new_nonce(n: u64) -> String {
    use std::hash::{BuildHasher, Hasher};
    let mut h = std::collections::hash_map::RandomState::new().build_hasher();
    h.write_u64(n);
    h.write_u128(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_nanos()));
    format!("{:016x}", h.finish())
}

impl AiEngine {
    /// エージェントを始める。`start_url` のオリジンに固定する。
    pub fn agent_start(&self, goal: &str, start_url: &str) -> Result<AgentStart, AiError> {
        let goal = goal.trim();
        if goal.is_empty() {
            return Err(AiError::NothingToSend("goal".into()));
        }
        let origin = origin_of(start_url).ok_or_else(|| {
            AiError::Agent(tr!(
                "ai_agent_http_only",
                "エージェントは http・https のページでだけ使えます"
            ))
        })?;
        let cfg = self.config();
        let first = cfg.resolve_llm_profile_id(None).ok_or_else(|| AiError::NotConfigured("AI".into()))?;
        let chain = cfg.llm_chain(&first);
        let head = chain.first().ok_or_else(|| AiError::NotConfigured(first.clone()))?;
        let sample = head.1.provider == Provider::Sample;
        let mut secret_refs: Vec<String> = chain.iter().filter_map(|(_, p)| p.secret_ref.clone()).collect();
        secret_refs.sort();
        secret_refs.dedup();
        let n = self.agents.next.fetch_add(1, Ordering::Relaxed);
        let id = format!("agent-{n}-{}", &new_nonce(n)[..8]);
        let session = Session {
            goal: text::head(goal, 2_000),
            start_origin: origin.clone(),
            allowed: vec![origin.clone()],
            step: 0,
            history: Vec::new(),
            signatures: Vec::new(),
            nonce: new_nonce(n ^ 0x9e37_79b9),
            script: sample.then(|| sample::parse_script(goal)),
            cursor: 0,
            pending: None,
            unreadable: 0,
            done: false,
        };
        let mut m = self.agents.map.lock().unwrap_or_else(|p| p.into_inner());
        m.push((id.clone(), Arc::new(tokio::sync::Mutex::new(session))));
        while m.len() > MAX_SESSIONS {
            m.remove(0);
        }
        tracing::info!(session = %id, %origin, sample, "agent start");
        Ok(AgentStart { session_id: id, origin, max_steps: MAX_STEPS, sample, secret_refs })
    }

    /// 次の1手を決める。`snapshot_json` は WebView の JS が作ったページの様子。
    pub async fn agent_step(
        &self,
        http: &reqwest::Client,
        session_id: &str,
        snapshot_json: &str,
        secrets: &HashMap<String, String>,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<AgentStep, AiError> {
        let cfg = self.config();
        let first = cfg.resolve_llm_profile_id(None).ok_or_else(|| AiError::NotConfigured("AI".into()))?;
        let planner = LlmPlanner { engine: self, http, chain: cfg.llm_chain(&first), secrets, events };
        self.agent_step_with(session_id, snapshot_json, &planner, events, cancel).await
    }

    pub async fn agent_step_with(
        &self,
        session_id: &str,
        snapshot_json: &str,
        planner: &dyn Planner,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<AgentStep, AiError> {
        let arc = self.agents.get(session_id).ok_or_else(|| AiError::NothingToSend("agent".into()))?;
        let mut s = arc.lock().await;
        let page = PageSnapshot::parse(snapshot_json)?;
        let mut out = AgentStep {
            step_index: s.step,
            max_steps: MAX_STEPS,
            status: StepStatus::Stopped,
            action: None,
            thought: String::new(),
            description: String::new(),
            message: String::new(),
            approved: None,
        };
        if s.done {
            out.message = tr!(
                "ai_agent_already_done",
                "このエージェントはもう終わっています"
            );
            return Ok(out);
        }
        if let Some(d) = s.pending.take() {
            s.history.push(HistoryItem {
                description: d,
                result: "result unknown".into(),
            });
        }
        let stop = |s: &mut Session, mut out: AgentStep, why: &str| {
            s.done = true;
            out.status = StepStatus::Stopped;
            out.message = why.to_owned();
            tracing::info!(step = out.step_index, "agent stopped: {why}");
            Ok(out)
        };

        // 3. オリジン固定: 許していないサイトへ移っていたら、続けるか人に聞く
        let Some(here) = origin_of(&page.url) else {
            return stop(
                &mut s,
                out,
                &tr!(
                    "ai_agent_stop_non_http",
                    "http・https 以外のページに移ったため止めました"
                ),
            );
        };
        if !s.allowed.contains(&here) {
            let desc = tr!(
                "ai_agent_moved_continue",
                "ページが %1$s へ移りました。このサイトで続ける",
                here
            );
            let ok = self
                .agent_confirm(&s, RiskKind::CrossOrigin, &here, &here, &desc, "", events, cancel)
                .await?;
            if !ok {
                return stop(
                    &mut s,
                    out,
                    &tr!(
                        "ai_agent_stop_other_site",
                        "許可していないサイト（%1$s）へ移ったため止めました",
                        here
                    ),
                );
            }
            s.allowed.push(here.clone());
        }

        // 4. 回数の上限
        if s.step >= MAX_STEPS {
            return stop(
                &mut s,
                out,
                &tr!(
                    "ai_agent_stop_max_steps",
                    "手順の上限（%1$s回）に達したため止めました",
                    MAX_STEPS
                ),
            );
        }
        s.step += 1;
        out.step_index = s.step;

        // 次の手を決める（見本は手順の行、ふだんは AI）
        let scripted = s.script.as_ref().map(|sc| sc.get(s.cursor).cloned());
        let (thought, action) = if let Some(next) = scripted {
            s.cursor += 1;
            match next {
                Some(a) => (tr!("ai_agent_sample_step", "見本の手順"), a),
                None => (
                    tr!("ai_agent_sample_done", "見本の手順が終わりました"),
                    AgentAction::Done {
                        answer: sample::summary(&page),
                    },
                ),
            }
        } else {
            let user = prompt::user_prompt(&prompt::PromptInput {
                goal: &s.goal,
                start_origin: &s.start_origin,
                step: s.step,
                max_steps: MAX_STEPS,
                nonce: &s.nonce,
                history: &s.history,
                page: &page,
            });
            events.status(&tr!(
                "ai_agent_thinking",
                "%1$s/%2$s：次の操作を考えています",
                s.step,
                MAX_STEPS
            ));
            let reply = planner
                .plan(&prompt::system_prompt(), &user, cancel)
                .await?;
            match prompt::parse_reply(&reply) {
                Ok(r) => {
                    s.unreadable = 0;
                    r
                }
                Err(e) => {
                    tracing::warn!("{e}");
                    s.unreadable += 1;
                    if s.unreadable >= MAX_UNREADABLE {
                        return stop(
                            &mut s,
                            out,
                            &tr!(
                                "ai_agent_stop_unreadable",
                                "AIの返事が読めなかったため止めました（モデルを替えると直ることがあります）"
                            ),
                        );
                    }
                    s.history.push(HistoryItem {
                        description: "(your reply was not a single JSON object)".into(),
                        result: "Return exactly one JSON object in the required format".into(),
                    });
                    out.status = StepStatus::Blocked;
                    out.message = tr!(
                        "ai_agent_unreadable_retry",
                        "AIの返事が読めませんでした。もう一度聞きます"
                    );
                    return Ok(out);
                }
            }
        };
        out.thought = thought;
        out.description = action.describe(&page);

        if let AgentAction::Done { answer } = &action {
            s.done = true;
            out.status = StepStatus::Finished;
            let a = clean_text(answer, 6_000);
            let a = if a.is_empty() {
                tr!("ai_agent_finished", "終わりました")
            } else {
                a
            };
            out.message = text::neutralize_md_images(&a);
            out.action = Some(action);
            return Ok(out);
        }

        // 5. 同じ操作の繰り返し（直前と同じ、または3回目）
        let sig = action.signature(&page);
        let seen = s.signatures.iter().filter(|x| **x == sig).count();
        if s.signatures.last() == Some(&sig) || seen >= 2 {
            return stop(
                &mut s,
                out,
                &tr!("ai_agent_stop_repeat", "同じ操作を繰り返したため止めました"),
            );
        }
        s.signatures.push(sig);

        // 6. 安全ゲート
        let brief = action.brief();
        match policy::evaluate(&action, &page, &s.allowed) {
            Verdict::Allow => {
                events.agent_action(action.kind(), &AgentRisk::Safe);
            }
            Verdict::Block { reason } => {
                events.agent_action(
                    action.kind(),
                    &AgentRisk::Blocked {
                        reason: reason.clone(),
                    },
                );
                s.history.push(HistoryItem {
                    description: brief,
                    result: format!("Blocked for safety: {reason}"),
                });
                out.status = StepStatus::Blocked;
                out.message = reason;
                out.action = Some(action);
                return Ok(out);
            }
            Verdict::Confirm { kind, target_origin } => {
                events.agent_action(
                    action.kind(),
                    &AgentRisk::NeedsApproval { kind, target_origin: target_origin.clone() },
                );
                let ok = self
                    .agent_confirm(&s, kind, &target_origin, &here, &out.description, &out.thought, events, cancel)
                    .await?;
                if !ok {
                    return stop(&mut s, out, &tr!("ai_agent_stop_user_cancel", "確認で「キャンセル」が選ばれたため止めました"));
                }
                if kind == RiskKind::CrossOrigin && !s.allowed.contains(&target_origin) {
                    s.allowed.push(target_origin);
                }
                out.approved = Some(kind);
            }
        }
        s.pending = Some(brief);
        out.status = StepStatus::Execute;
        out.action = Some(action);
        Ok(out)
    }

    /// 人に確認する（毎回。「次から聞かない」は使わない）。許可なら true。取り消しは Err。
    #[allow(clippy::too_many_arguments)]
    async fn agent_confirm(
        &self,
        s: &Session,
        kind: RiskKind,
        target_origin: &str,
        here: &str,
        description: &str,
        thought: &str,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<bool, AiError> {
        let mut details = tr!(
            "ai_agent_confirm_details",
            "操作：%1$s\n今のページ：%2$s\n開始したサイト：%3$s",
            description,
            here,
            s.start_origin
        );
        if !thought.is_empty() {
            details.push_str("\n\n");
            details.push_str(&tr!(
                "ai_agent_confirm_thought",
                "AIの説明（ページの文に影響されている恐れがあります）：%1$s",
                thought
            ));
        }
        let req = ApprovalRequest {
            request_id: String::new(),
            action_id: "agent".into(),
            title: tr!("ai_agent_title", "エージェント"),
            message: tr!(
                "ai_agent_confirm_message",
                "エージェントが「%1$s」をしようとしています。続けてよいですか。",
                kind.label()
            ),
            target: target_origin.to_owned(),
            details,
            risk: if kind.destructive() { Risk::Destructive } else { Risk::ExternalWrite },
        };
        match self.approvals.ask_once(req, cancel, |r| events.approval(r)).await {
            Ok(()) => Ok(true),
            Err(AiError::Cancelled) if !cancel.is_cancelled() => Ok(false),
            Err(e) => Err(e),
        }
    }

    /// 実行した結果を返す（次の手を考える材料。ページ由来の文字はデータとして扱われる）。
    pub fn agent_report(&self, session_id: &str, ok: bool, result: &str) -> Result<(), AiError> {
        let arc = self
            .agents
            .get(session_id)
            .ok_or_else(|| AiError::NothingToSend("agent".into()))?;
        let mut s = arc.try_lock().map_err(|_| {
            AiError::Agent(tr!(
                "ai_agent_busy",
                "エージェントが次の手を考えている途中です"
            ))
        })?;
        let description = s.pending.take().unwrap_or_else(|| "(action)".into());
        let r = clean_text(result, 1_500);
        let result = format!(
            "{}{}{r}",
            if ok { "succeeded" } else { "failed" },
            if r.is_empty() { "" } else { ": " }
        );
        s.history.push(HistoryItem {
            description,
            result,
        });
        Ok(())
    }

    /// エージェントを終える（覚えている中身を捨てる）。
    pub fn agent_end(&self, session_id: &str) -> bool {
        let mut m = self.agents.map.lock().unwrap_or_else(|p| p.into_inner());
        let before = m.len();
        m.retain(|(i, _)| i != session_id);
        before != m.len()
    }
}

#[cfg(test)]
mod tests;
