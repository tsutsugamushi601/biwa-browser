// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! AI・外部ツール・プリセットの FFI の型と変換。

use biwa_i18n::tr;
use std::collections::HashMap;
use std::sync::Arc;

use biwa_ai::config::{LlmProfile, McpServer, McpTransport, Provider, UiMode};
use biwa_ai::{AiEngine, AiError, ApprovalRequest, RunEvents};

use crate::content::EmbeddingSettings;
use crate::error::{CoreError, UserFriendlyErrorCode as C};
use crate::{StreamEventSink, AgentActionRisk};

#[derive(Debug, Clone)]
pub struct AiActionInfo {
    pub id: String,
    pub label: String,
    pub icon: String,
    /// "ai_prompt" / "mcp_tool" / "pipeline"
    pub kind: String,
    /// "floating_card" / "bottom_sheet" / "toast"
    pub output_mode: String,
    pub initial_state: Option<String>,
    pub allow_followup: bool,
    pub success_text: Option<String>,
    pub requires_selection: bool,
    pub uses_selection: bool,
    pub uses_page: bool,
    pub tabs_max: u32,
    pub uses_local_rag: bool,
    pub confirms: bool,
    pub enabled: bool,
    pub ready: bool,
}

impl From<biwa_ai::ActionInfo> for AiActionInfo {
    fn from(a: biwa_ai::ActionInfo) -> Self {
        Self {
            id: a.id,
            label: a.label,
            icon: a.icon,
            kind: a.kind,
            output_mode: a.output_mode,
            initial_state: a.initial_state,
            allow_followup: a.allow_followup,
            success_text: a.success_text,
            requires_selection: a.requires_selection,
            uses_selection: a.uses_selection,
            uses_page: a.uses_page,
            tabs_max: a.tabs_max,
            uses_local_rag: a.uses_local_rag,
            confirms: a.confirms,
            enabled: a.enabled,
            ready: a.ready,
        }
    }
}

#[derive(Debug, Clone)]
pub struct AiPresetInfo {
    pub id: String,
    pub name: String,
    pub description: String,
    /// "simple" / "full_custom"
    pub ui_mode: String,
    pub enabled_action_ids: Vec<String>,
    pub gesture_sensitivity: f32,
    /// 書かれていなければ null（ui_mode から決める）。
    pub quick_control: Option<bool>,
    pub flick: Option<bool>,
    pub multi_finger_gesture: Option<bool>,
    pub toolbar_bottom: Option<bool>,
}

/// AI の接続先（鍵は持たず参照名だけ）。
#[derive(Debug, Clone)]
pub struct AiLlmProfile {
    pub id: String,
    pub name: Option<String>,
    /// "openai_compatible" / "openai" / "anthropic" / "ollama" / "gemini" / "sample"
    pub provider: String,
    pub endpoint: String,
    pub model: String,
    pub secret_ref: Option<String>,
    pub fallback_profile_id: Option<String>,
    pub timeout_ms: u32,
    /// 読むときだけ意味がある（書くときは無視）。
    pub configured: bool,
}

#[derive(Debug, Clone)]
pub struct AiMcpServer {
    pub id: String,
    pub name: Option<String>,
    pub endpoint: String,
    pub secret_ref: Option<String>,
    pub allowed_tools: Vec<String>,
    pub timeout_ms: u32,
    pub configured: bool,
}

/// ボタン・ジェスチャーへの割り当て（Kotlin が Yuzu の設定へ写す）。
#[derive(Debug, Clone)]
pub struct AiTriggerLayout {
    /// クイックコントロールの1〜3段目。
    pub qc_columns: Vec<Vec<String>>,
    pub button_tap: Option<String>,
    pub button_long_press: Option<String>,
    /// 方向（"up" / "up_right" / "right" ...）→ アクション ID。
    pub button_swipes: HashMap<String, String>,
}

#[derive(Debug, Clone)]
pub struct AiConfigSummary {
    pub active_preset_id: String,
    pub default_llm_profile_id: Option<String>,
    pub presets: Vec<AiPresetInfo>,
    pub actions: Vec<AiActionInfo>,
    pub llm_profiles: Vec<AiLlmProfile>,
    pub mcp_servers: Vec<AiMcpServer>,
    pub triggers: AiTriggerLayout,
    /// 「許可」を覚えている操作の数。
    pub grant_count: u32,
}

#[derive(Debug, Clone)]
pub struct AiImportReport {
    pub added: u32,
    pub replaced: u32,
    pub skipped: u32,
    pub warnings: Vec<String>,
    /// 鍵を入れる必要のある参照名。
    pub secret_refs: Vec<String>,
    pub summary: AiConfigSummary,
}

#[derive(Debug, Clone)]
pub struct AiTabInput {
    pub title: String,
    pub url: String,
    pub markdown: String,
}

#[derive(Clone)]
pub struct AiRunInput {
    pub action_id: String,
    pub page_url: String,
    pub page_title: String,
    pub selection: Option<String>,
    pub page_markdown: String,
    pub tabs: Vec<AiTabInput>,
    /// 鍵の参照名 → 鍵（`ai_required_secret_refs` の分だけ SecretVault から出して渡す）。
    pub secrets: HashMap<String, String>,
    /// 端末内メモ検索で「意味でも探す」を使うときの設定。
    pub embedding: Option<EmbeddingSettings>,
}

#[derive(Debug, Clone)]
pub struct AiRunResult {
    pub text: String,
    pub output_mode: String,
    pub success_text: Option<String>,
    pub followup_ready: bool,
}

#[derive(Debug, Clone)]
pub struct AiApprovalRequest {
    pub request_id: String,
    pub action_id: String,
    pub title: String,
    pub message: String,
    pub target: String,
    pub details: String,
    /// "read_only" / "external_write" / "destructive"
    pub risk: String,
}

impl From<&ApprovalRequest> for AiApprovalRequest {
    fn from(r: &ApprovalRequest) -> Self {
        Self {
            request_id: r.request_id.clone(),
            action_id: r.action_id.clone(),
            title: r.title.clone(),
            message: r.message.clone(),
            target: r.target.clone(),
            details: r.details.clone(),
            risk: r.risk.as_str().to_owned(),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AiApprovalDecision {
    /// 許可（次から聞かない）。
    Allow,
    AllowOnce,
    Cancel,
}

impl From<AiApprovalDecision> for biwa_ai::Decision {
    fn from(d: AiApprovalDecision) -> Self {
        match d {
            AiApprovalDecision::Allow => Self::Allow,
            AiApprovalDecision::AllowOnce => Self::AllowOnce,
            AiApprovalDecision::Cancel => Self::Cancel,
        }
    }
}

/// エージェントを始めたときの情報。
#[derive(Debug, Clone)]
pub struct AgentSessionInfo {
    pub session_id: String,
    /// 固定したサイト（scheme://host[:port]）。
    pub origin: String,
    pub max_steps: u32,
    /// 見本の接続先（AI に送らず、目的に書いた手順を1行ずつ動かす）。
    pub sample: bool,
    /// 鍵の参照名（SecretVault から出して agent_step に渡す）。
    pub secret_refs: Vec<String>,
}

/// エージェントの1手。`status` が "execute" のときだけ操作を実行し、`agent_report` で結果を返す。
#[derive(Debug, Clone)]
pub struct AgentStepResult {
    pub step_index: u32,
    pub max_steps: u32,
    /// "execute" / "blocked" / "finished" / "stopped"
    pub status: String,
    /// "click" / "type" / "select" / "scroll" / "navigate" / "back" / "call_tool" / "done"（無ければ空）
    pub kind: String,
    pub element_id: Option<u32>,
    /// type の文字・select の項目。
    pub text: Option<String>,
    /// 入れたあと Enter で送る。
    pub enter: bool,
    pub scroll_down: bool,
    pub url: Option<String>,
    pub tool_name: Option<String>,
    pub tool_args_json: Option<String>,
    /// AI の説明（ページの文に影響されている恐れがあるので、そのまま信じない）。
    pub thought: String,
    /// 利用者向けの説明（「[3]「検索」に「靴」と入れる」など）。
    pub description: String,
    /// 止めた理由・答え。
    pub message: String,
    /// 人が確認して許した危険の種類（"purchase" など）。
    pub approved_risk: Option<String>,
}

impl From<biwa_ai::AgentStep> for AgentStepResult {
    fn from(s: biwa_ai::AgentStep) -> Self {
        use biwa_ai::AgentAction as A;
        let mut r = Self {
            step_index: s.step_index,
            max_steps: s.max_steps,
            status: s.status.as_str().to_owned(),
            kind: s.action.as_ref().map(|a| a.kind().to_owned()).unwrap_or_default(),
            element_id: None,
            text: None,
            enter: false,
            scroll_down: false,
            url: None,
            tool_name: None,
            tool_args_json: None,
            thought: s.thought,
            description: s.description,
            message: s.message,
            approved_risk: s.approved.map(|k| k.as_str().to_owned()),
        };
        match s.action {
            Some(A::Click { id }) => r.element_id = Some(id),
            Some(A::Type { id, text, enter }) | Some(A::Select { id, value: text, enter }) => {
                r.element_id = Some(id);
                r.text = Some(text);
                r.enter = enter;
            }
            Some(A::Scroll { down }) => r.scroll_down = down,
            Some(A::Navigate { url }) => r.url = Some(url),
            Some(A::CallTool { name, args_json }) => {
                r.tool_name = Some(name);
                r.tool_args_json = Some(args_json);
            }
            Some(A::Back) | Some(A::Done { .. }) | None => {}
        }
        r
    }
}

#[derive(Debug, Clone)]
pub struct AiMcpTool {
    pub name: String,
    pub title: String,
    pub description: String,
    pub read_only: bool,
    pub allowed: bool,
}

impl From<biwa_ai::mcp::ToolInfo> for AiMcpTool {
    fn from(t: biwa_ai::mcp::ToolInfo) -> Self {
        Self {
            name: t.name,
            title: t.title,
            description: t.description,
            read_only: t.read_only,
            allowed: t.allowed,
        }
    }
}

pub fn summary(engine: &AiEngine) -> AiConfigSummary {
    let c = engine.config();
    let presets = c
        .presets
        .iter()
        .map(|(id, p)| AiPresetInfo {
            id: id.clone(),
            name: p.display_name(id),
            description: p.display_description(id),
            ui_mode: match p.ui_mode {
                UiMode::Simple => "simple",
                UiMode::FullCustom => "full_custom",
            }
            .into(),
            enabled_action_ids: p.enabled_action_ids.clone(),
            gesture_sensitivity: p.gesture_sensitivity,
            quick_control: p.features.quick_control,
            flick: p.features.flick,
            multi_finger_gesture: p.features.multi_finger_gesture,
            toolbar_bottom: p.features.toolbar_bottom,
        })
        .collect();
    let llm_profiles = c
        .profiles
        .llm
        .iter()
        .map(|(id, p)| AiLlmProfile {
            id: id.clone(),
            name: p.name.as_ref().map(|_| p.display_name(id)),
            provider: p.provider.as_str().into(),
            endpoint: p.endpoint.clone(),
            model: p.model.clone(),
            secret_ref: p.secret_ref.clone(),
            fallback_profile_id: p.fallback_profile_id.clone(),
            timeout_ms: p.timeout_ms,
            configured: p.configured(),
        })
        .collect();
    let mcp_servers = c
        .profiles
        .mcp_servers
        .iter()
        .map(|(id, s)| AiMcpServer {
            id: id.clone(),
            name: s.name.as_ref().map(|_| s.display_name(id)),
            endpoint: s.endpoint.clone(),
            secret_ref: s.secret_ref.clone(),
            allowed_tools: s.allowed_tools.clone(),
            timeout_ms: s.timeout_ms,
            configured: s.configured(),
        })
        .collect();
    let qc_columns = c
        .triggers
        .quick_controls
        .as_ref()
        .and_then(|q| q.right_edge.as_ref())
        .map(|l| l.columns.clone())
        .unwrap_or_default();
    let fb = c.triggers.floating_button.clone().unwrap_or_default();
    AiConfigSummary {
        active_preset_id: c.active_preset_id.clone(),
        default_llm_profile_id: c.default_llm_profile_id.clone(),
        presets,
        actions: engine.actions().into_iter().map(Into::into).collect(),
        llm_profiles,
        mcp_servers,
        triggers: AiTriggerLayout {
            qc_columns,
            button_tap: fb.tap,
            button_long_press: fb.long_press,
            button_swipes: fb.swipes_6way.into_iter().map(|(d, a)| (d.as_str().to_owned(), a)).collect(),
        },
        grant_count: engine.grant_count() as u32,
    }
}

pub fn to_llm_profile(p: &AiLlmProfile) -> Result<LlmProfile, CoreError> {
    let provider = Provider::parse(&p.provider).ok_or_else(|| {
        CoreError::user(
            C::InvalidConfigJson,
            tr!(
                "ffi_bad_provider",
                "「%1$s」という種類の接続先は使えません",
                p.provider
            ),
            "設定を開く",
        )
    })?;
    Ok(LlmProfile {
        name: p.name.clone().filter(|n| !n.trim().is_empty()),
        provider,
        endpoint: p.endpoint.trim().to_owned(),
        model: p.model.trim().to_owned(),
        secret_ref: p.secret_ref.clone().filter(|r| !r.is_empty()),
        fallback_profile_id: p.fallback_profile_id.clone().filter(|r| !r.is_empty()),
        timeout_ms: p.timeout_ms,
        max_output_tokens: None,
    })
}

pub fn to_mcp_server(s: &AiMcpServer) -> McpServer {
    McpServer {
        name: s.name.clone().filter(|n| !n.trim().is_empty()),
        transport: McpTransport::StreamableHttp,
        endpoint: s.endpoint.trim().to_owned(),
        secret_ref: s.secret_ref.clone().filter(|r| !r.is_empty()),
        allowed_tools: s.allowed_tools.iter().map(|t| t.trim().to_owned()).filter(|t| !t.is_empty()).collect(),
        // 指紋は Rust の中で付け直す（AiEngine::set_mcp_server が直前の一覧から引き継ぐ）
        tool_digests: Default::default(),
        timeout_ms: s.timeout_ms,
    }
}

/// 端末内メモ検索を AI の材料に使う。
pub fn rag_fn(
    rag: Arc<biwa_rag::RagStore>,
    http: biwa_net::HttpClient,
    embedding: Option<EmbeddingSettings>,
) -> biwa_ai::RagFn {
    let cfg = embedding.map(biwa_rag::EmbeddingConfig::from);
    Arc::new(move |query: String, top_k: u32| {
        let (rag, http, cfg) = (Arc::clone(&rag), http.clone(), cfg.clone());
        Box::pin(async move {
            let opts = biwa_rag::SearchOptions { top_k, ..Default::default() };
            let out = biwa_rag::search(rag, &http, query, None, cfg.as_ref(), opts)
                .await
                .map_err(|e| e.to_string())?;
            Ok(out
                .hits
                .into_iter()
                .map(|h| biwa_ai::RagSnippet {
                    title: h.title,
                    url: h.url,
                    snippet: h.chunk_text.chars().take(600).collect(),
                })
                .collect())
        })
    })
}

/// 動いている間の知らせを StreamEventSink へ渡す。
pub struct SinkEvents {
    pub task_id: String,
    pub sink: Box<dyn StreamEventSink>,
}

impl RunEvents for SinkEvents {
    fn delta(&self, text: &str) -> bool {
        self.sink.on_token(self.task_id.clone(), text.to_owned()).is_ok()
    }

    fn status(&self, text: &str) {
        let _ = self.sink.on_status(self.task_id.clone(), text.to_owned());
    }

    fn tool_call(&self, tool: &str, risk: biwa_ai::config::Risk, target: &str) {
        let risk = match risk {
            biwa_ai::config::Risk::ReadOnly => AgentActionRisk::SafeAuto,
            _ => AgentActionRisk::RequiresHumanApproval {
                reason: risk.as_str().to_owned(),
                target_origin: target.to_owned(),
            },
        };
        let _ = self.sink.on_tool_call(self.task_id.clone(), tool.to_owned(), risk);
    }

    fn agent_action(&self, action: &str, risk: &biwa_ai::AgentRisk) {
        let risk = match risk {
            biwa_ai::AgentRisk::Safe => AgentActionRisk::SafeAuto,
            biwa_ai::AgentRisk::NeedsApproval { kind, target_origin } => AgentActionRisk::RequiresHumanApproval {
                reason: kind.as_str().to_owned(),
                target_origin: target_origin.clone(),
            },
            biwa_ai::AgentRisk::Blocked { reason } => AgentActionRisk::BlockedPolicyViolation { reason: reason.clone() },
        };
        let _ = self.sink.on_tool_call(self.task_id.clone(), action.to_owned(), risk);
    }

    fn approval(&self, req: &ApprovalRequest) -> bool {
        // 受け口が壊れていたら答えが来ないので、その場で断る（作業は Cancelled で終わる）
        let ok = self.sink.on_approval_request(self.task_id.clone(), req.into()).is_ok();
        if !ok {
            tracing::warn!("approval sink failed; cancelling");
        }
        ok
    }
}

impl From<AiError> for CoreError {
    fn from(e: AiError) -> Self {
        tracing::info!("ai error: {e}");
        match e {
            AiError::NotConfigured(l) => Self::user(
                C::MissingApiKey,
                tr!("ffi_not_configured", "「%1$s」がまだ設定されていません", l),
                "設定を開く",
            ),
            AiError::MissingKey(l) => Self::user(
                C::MissingApiKey,
                tr!("ffi_missing_key", "「%1$s」の APIキーが入っていません", l),
                "設定を開く",
            ),
            AiError::AuthFailed(l) => Self::user(
                C::MissingApiKey,
                tr!(
                    "ffi_auth_failed",
                    "「%1$s」の APIキーが正しくないか、期限が切れています",
                    l
                ),
                "設定を開く",
            ),
            AiError::RateLimited => Self::user(
                C::RateLimitedOrQuota,
                tr!(
                    "ffi_rate_limited",
                    "使える回数・量の上限に達しました。少し待つか、予備の接続先を設定してください"
                ),
                "再試行",
            ),
            AiError::Timeout => Self::user(
                C::ModelTimeoutOrError,
                tr!("ffi_ai_timeout", "AIの応答が時間内にありませんでした"),
                "再試行",
            ),
            AiError::Network(_) => Self::user(
                C::NetworkOffline,
                tr!(
                    "ffi_ai_network",
                    "接続先につながりませんでした。通信の状態とアドレスを確かめてください"
                ),
                "再試行",
            ),
            AiError::Model(_) => Self::user(
                C::ModelTimeoutOrError,
                tr!(
                    "ffi_ai_model_error",
                    "AIがエラーを返しました。モデル名が正しいか確かめてください"
                ),
                "設定を開く",
            ),
            AiError::Service { status, reason, .. } => {
                let head = match status {
                    404 => tr!(
                        "ffi_ai_404",
                        "AIの窓口でモデルが見つかりませんでした。モデル名とアドレスを確かめてください"
                    ),
                    // Gemini の前払い残高切れ（"prepayment credits are depleted"）など。名前の誤りではない
                    // 前払いにつないだプロジェクトは、残高が 0 でも無料枠には戻らない（Google の決まり）
                    402 => tr!(
                        "ffi_ai_402",
                        "AIの窓口の支払い残高（クレジット）が足りません。窓口のサイト（Gemini なら Google AI Studio）で残高と支払いの設定を確かめてください。無料枠で使うなら、支払い設定をつないでいないプロジェクトで作ったキーにしてください"
                    ),
                    _ => tr!(
                        "ffi_ai_model_error",
                        "AIがエラーを返しました。モデル名が正しいか確かめてください"
                    ),
                };
                // 窓口の説明（「代わりに○○を使って」など）があれば、そのまま添える
                let msg = match reason {
                    Some(r) => format!("{head}\n{}", tr!("ffi_ai_reason", "AIからの説明: %1$s", r)),
                    None => tr!("ffi_ai_head_status", "%1$s（%2$s）", head, status),
                };
                Self::user(C::ModelTimeoutOrError, msg, "設定を開く")
            }
            AiError::Tool(d) => Self::user(
                C::ModelTimeoutOrError,
                if d.trim().is_empty() {
                    tr!("ffi_tool_failed", "外部ツールが失敗を返しました")
                } else {
                    tr!(
                        "ffi_tool_failed_detail",
                        "外部ツールが失敗を返しました：%1$s",
                        d
                    )
                },
                "再試行",
            ),
            AiError::Blocked(_) => Self::user(
                C::UnsafeAgentActionBlocked,
                tr!(
                    "ffi_tool_blocked",
                    "このツールは「使ってよいツール」に入っていないため止めました"
                ),
                "設定を開く",
            ),
            AiError::ToolChanged(tool) => Self::user(
                C::UnsafeAgentActionBlocked,
                tr!(
                    "ffi_tool_changed",
                    "外部ツール「%1$s」の中身（説明や入力の形）が、使ってよいと決めたときから変わっていたので止めました。設定の「外部ツール連携」でツールの一覧を開き直し、中身を確かめてから選び直してください",
                    tool
                ),
                "設定を開く",
            ),
            AiError::InvalidConfig(issues) => {
                let mut msg: Vec<String> = issues.0.iter().take(5).cloned().collect();
                if issues.0.len() > 5 {
                    msg.push(tr!("ai_and_n_more", "ほか %1$s 件", issues.0.len() - 5));
                }
                Self::user(C::InvalidConfigJson, msg.join("\n"), "閉じる")
            }
            AiError::UnknownAction(_) => Self::user(
                C::InvalidConfigJson,
                tr!(
                    "ffi_unknown_action",
                    "このボタンの AI アクションが見つかりません（設定を読み込み直したかもしれません）"
                ),
                "設定を開く",
            ),
            AiError::NothingToSend(what) => Self::user(
                C::ContentNotReadable,
                match what.as_str() {
                    "selection" => tr!("ffi_need_selection", "文字を選んでから使ってください"),
                    "local_rag" => tr!(
                        "ffi_no_rag_hits",
                        "保存したページに関係しそうなものが見つかりませんでした"
                    ),
                    "question" => tr!("ffi_need_question", "質問を入れてください"),
                    "conversation" => tr!(
                        "ffi_no_conversation",
                        "前のやりとりが見つかりません。もう一度ボタンから始めてください"
                    ),
                    "goal" => tr!(
                        "ffi_need_goal",
                        "エージェントにしてほしいことを入れてください"
                    ),
                    "instruction" => tr!("ffi_need_instruction", "どう変えたいかを入れてください"),
                    "agent" => tr!(
                        "ffi_no_agent",
                        "エージェントが見つかりません。もう一度始めてください"
                    ),
                    _ => tr!(
                        "ffi_page_unreadable",
                        "このページから本文を取り出せませんでした"
                    ),
                },
                "閉じる",
            ),
            AiError::Agent(msg) => Self::user(C::UnsafeAgentActionBlocked, msg, "閉じる"),
            AiError::Customize(msg) => Self::user(C::InvalidConfigJson, msg, "閉じる"),
            AiError::Refused(l) => Self::user(
                C::ModelTimeoutOrError,
                tr!(
                    "ffi_refused",
                    "「%1$s」がこの頼みごとを断りました。安全のためと思われます。頼み方を変えてください",
                    l
                ),
                "閉じる",
            ),
            AiError::Cancelled => Self::Cancelled,
            AiError::Io(d) => Self::internal(d),
        }
    }
}

// ---- AI によるカスタマイズ ----

/// 承認画面に見せる中身（CSS・スクリプト・AI への指示文）。
#[derive(Debug, Clone)]
pub struct CustomizeCode {
    pub title: String,
    /// "json" / "css" / "javascript"
    pub language: String,
    pub code: String,
}

/// カスタマイズ案の承認画面。`changes`・`reasons` はブラウザが調べて書いた物、`summary_ja` は AI の説明。
#[derive(Debug, Clone)]
pub struct CustomizePreview {
    pub proposal_id: String,
    pub summary_ja: String,
    /// "low" / "medium" / "high"
    pub risk: String,
    /// "低" / "中" / "高"
    pub risk_label: String,
    /// 高リスク: 「中身を確かめました」の確認を求める。
    pub needs_double_check: bool,
    pub reasons: Vec<String>,
    pub changes: Vec<String>,
    pub warnings: Vec<String>,
    pub code: Vec<CustomizeCode>,
}

impl From<biwa_ai::customize::Preview> for CustomizePreview {
    fn from(p: biwa_ai::customize::Preview) -> Self {
        Self {
            proposal_id: p.proposal_id,
            summary_ja: p.summary_ja,
            risk: p.risk.as_str().to_owned(),
            risk_label: p.risk.label_ja().to_owned(),
            needs_double_check: p.risk == biwa_ai::customize::RiskLevel::High,
            reasons: p.reasons,
            changes: p.changes,
            warnings: p.warnings,
            code: p
                .code
                .into_iter()
                .map(|c| CustomizeCode { title: c.title, language: c.language, code: c.code })
                .collect(),
        }
    }
}

/// AI への指示文（ほかの AI のチャットへ貼るとき用）。
#[derive(Debug, Clone)]
pub struct CustomizePromptText {
    pub system: String,
    pub user: String,
}

#[derive(Debug, Clone)]
pub struct CustomizeHistoryItem {
    pub id: String,
    pub summary_ja: String,
    /// UNIX 秒。
    pub applied_at: u64,
    pub risk: String,
}

/// サイト別の見た目・スクリプト（一覧画面用）。
#[derive(Debug, Clone)]
pub struct SiteRuleInfo {
    pub id: String,
    pub label: String,
    /// "style" / "script"
    pub kind: String,
    pub matches: Vec<String>,
    /// スクリプトだけ: "document_start" / "document_end"
    pub run_at: String,
    pub enabled: bool,
    pub code: String,
    pub added_at: u64,
}

pub fn site_rule_infos(r: &biwa_ai::customize::SiteRules) -> Vec<SiteRuleInfo> {
    let styles = r.styles.iter().map(|s| SiteRuleInfo {
        id: s.id.clone(),
        label: s.label.clone(),
        kind: "style".into(),
        matches: s.matches.clone(),
        run_at: String::new(),
        enabled: s.enabled,
        code: s.css.clone(),
        added_at: s.added_at,
    });
    let scripts = r.scripts.iter().map(|s| SiteRuleInfo {
        id: s.id.clone(),
        label: s.label.clone(),
        kind: "script".into(),
        matches: s.matches.clone(),
        run_at: s.run_at.as_str().to_owned(),
        enabled: s.enabled,
        code: s.js.clone(),
        added_at: s.added_at,
    });
    styles.chain(scripts).collect()
}

/// ページへ差し込む JS。`start_js` は読み込みの始め、`end_js` は終わりに evaluateJavascript で動かす。
#[derive(Debug, Clone)]
pub struct SiteInjectionJs {
    pub start_js: Vec<String>,
    pub end_js: Vec<String>,
}
