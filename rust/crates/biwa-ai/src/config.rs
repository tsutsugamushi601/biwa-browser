// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! アクション・プリセット・接続先の設定（JSON）。仕様 4.2 の形。
//!
//! 決まり:
//! - 知らない項目は弾く（`deny_unknown_fields`）。APIキーなどの秘密は持たず `secret_ref`（参照名）だけ。
//! - 外へ書き込む操作（MCP）は、取り込んだ設定に何と書かれていても必ず確認を出す。
//! - 平文の http は自宅・端末内のアドレスだけ。

use biwa_i18n::tr;
use std::collections::{BTreeMap, HashSet};
use std::net::IpAddr;

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

pub const SCHEMA_VERSION: u32 = 1;

/// 組み込みの設定（初回・初期状態に戻すとき）。
pub const DEFAULT_CONFIG_JSON: &str = include_str!("default_config.json");

/// Yuzu の操作に対応する組み込みのアクション（Kotlin 側で Yuzu の SingleAction へ置き換える）。
pub const BUILTIN_ACTION_IDS: &[&str] = &[
    "builtin_back",
    "builtin_forward",
    "builtin_reload",
    "builtin_home",
    "builtin_new_tab",
    "builtin_close_tab",
    "builtin_restore_tab",
    "builtin_tabs",
    "builtin_tab_list",
    "builtin_settings",
    "builtin_scroll_top",
    "builtin_scroll_bottom",
    "builtin_find",
    "builtin_share",
    "builtin_bookmarks",
    "builtin_history",
    "builtin_reader_mode",
    "builtin_read_later",
    "builtin_read_later_list",
    "builtin_local_search",
    "builtin_menu",
    "builtin_ai_menu",
];

const MAX_ID_LEN: usize = 64;
const MAX_NAME_CHARS: usize = 80;
const MAX_TEXT_CHARS: usize = 20_000;
const MAX_ACTIONS: usize = 300;
const MAX_PRESETS: usize = 50;

/// 2026-12-09 に足した構成。前の版の設定には無いので、読み込むときに足す。
const LATER_BUILTIN_PRESETS: &[&str] = &["qc_standard", "super_simple", "gesture_focus"];
const MAX_PROFILES: usize = 50;
const MAX_PIPELINE_STEPS: usize = 8;
pub const MAX_CONTEXT_CHARS: u32 = 200_000;
pub const MAX_TABS: u32 = 12;
const MAX_FALLBACK_CHAIN: usize = 4;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct BiwaConfig {
    pub schema_version: u32,
    pub active_preset_id: String,
    /// アクションが `profile_id` を書かないときに使う AI の接続先。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub default_llm_profile_id: Option<String>,
    pub presets: IndexMap<String, Preset>,
    #[serde(default)]
    pub profiles: Profiles,
    #[serde(default)]
    pub actions: Vec<ActionDef>,
    #[serde(default)]
    pub triggers: Triggers,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum UiMode {
    Simple,
    FullCustom,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Preset {
    pub name: String,
    #[serde(default)]
    pub description: String,
    pub ui_mode: UiMode,
    #[serde(default)]
    pub enabled_action_ids: Vec<String>,
    #[serde(default = "one")]
    pub gesture_sensitivity: f32,
    /// Yuzu の機能の入り切り。書かなければ ui_mode から決める。
    #[serde(default, skip_serializing_if = "PresetFeatures::is_empty")]
    pub features: PresetFeatures,
}

fn one() -> f32 {
    1.0
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(deny_unknown_fields)]
pub struct PresetFeatures {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quick_control: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub flick: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub multi_finger_gesture: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub toolbar_bottom: Option<bool>,
}

impl PresetFeatures {
    fn is_empty(&self) -> bool {
        *self == Self::default()
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Profiles {
    #[serde(default)]
    pub llm: IndexMap<String, LlmProfile>,
    #[serde(default)]
    pub mcp_servers: IndexMap<String, McpServer>,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Provider {
    /// OpenAI 互換の API（LM Studio・llama.cpp・各社の互換窓口など）。
    OpenaiCompatible,
    Openai,
    Anthropic,
    Ollama,
    Gemini,
    /// 通信しない見本（APIキーなしで画面を試す用）。
    Sample,
}

impl Provider {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::OpenaiCompatible => "openai_compatible",
            Self::Openai => "openai",
            Self::Anthropic => "anthropic",
            Self::Ollama => "ollama",
            Self::Gemini => "gemini",
            Self::Sample => "sample",
        }
    }

    pub fn parse(s: &str) -> Option<Self> {
        Some(match s {
            "openai_compatible" => Self::OpenaiCompatible,
            "openai" => Self::Openai,
            "anthropic" => Self::Anthropic,
            "ollama" => Self::Ollama,
            "gemini" => Self::Gemini,
            "sample" => Self::Sample,
            _ => return None,
        })
    }

    /// 鍵が無いと使えない接続先。
    pub fn requires_key(self) -> bool {
        matches!(self, Self::Openai | Self::Anthropic | Self::Gemini)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct LlmProfile {
    /// 画面に出す名前（無ければ ID）。
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    pub provider: Provider,
    #[serde(default)]
    pub endpoint: String,
    #[serde(default)]
    pub model: String,
    #[serde(default)]
    pub secret_ref: Option<String>,
    #[serde(default)]
    pub fallback_profile_id: Option<String>,
    #[serde(default = "default_timeout")]
    pub timeout_ms: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max_output_tokens: Option<u32>,
}

fn default_timeout() -> u32 {
    30_000
}

impl LlmProfile {
    /// 使える形になっているか（見本は常に使える）。
    pub fn configured(&self) -> bool {
        self.provider == Provider::Sample || (!self.endpoint.trim().is_empty() && !self.model.trim().is_empty())
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum McpTransport {
    StreamableHttp,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct McpServer {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    pub transport: McpTransport,
    #[serde(default)]
    pub endpoint: String,
    #[serde(default)]
    pub secret_ref: Option<String>,
    /// 呼んでよいツール。空なら一覧のどれでも（呼ぶ前の確認は必ず出る）。
    #[serde(default)]
    pub allowed_tools: Vec<String>,
    /// 使ってよいと決めたときのツールの定義の指紋（ツール名 → SHA-256）。呼ぶたびに今の定義と比べ、
    /// 変わっていたら止める（承認後にサーバーが説明や入力の形をすり替える「rug pull」対策）。
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub tool_digests: BTreeMap<String, String>,
    #[serde(default = "default_timeout")]
    pub timeout_ms: u32,
}

impl McpServer {
    pub fn configured(&self) -> bool {
        !self.endpoint.trim().is_empty()
    }

    /// 一覧にあるツールだけ使える（空なら何も使えない）。
    pub fn tool_allowed(&self, tool: &str) -> bool {
        self.allowed_tools.iter().any(|t| t == tool)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct ActionDef {
    pub id: String,
    pub label: String,
    #[serde(default)]
    pub icon: String,
    pub spec: ActionSpec,
    #[serde(default)]
    pub guardrail: Guardrail,
    #[serde(default)]
    pub output: OutputSpec,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type", rename_all = "snake_case", deny_unknown_fields)]
pub enum ActionSpec {
    AiPrompt {
        #[serde(default, skip_serializing_if = "Option::is_none")]
        profile_id: Option<String>,
        #[serde(default)]
        context: ContextSpec,
        prompt: PromptSpec,
        #[serde(default = "yes")]
        streaming: bool,
    },
    McpTool {
        server_id: String,
        tool_name: String,
        /// 値の中の文字列は `{{...}}` を埋めてから送る。
        #[serde(default)]
        arguments: IndexMap<String, serde_json::Value>,
    },
    Pipeline {
        steps: Vec<PipelineStep>,
    },
}

fn yes() -> bool {
    true
}

impl ActionSpec {
    pub fn kind(&self) -> &'static str {
        match self {
            Self::AiPrompt { .. } => "ai_prompt",
            Self::McpTool { .. } => "mcp_tool",
            Self::Pipeline { .. } => "pipeline",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct ContextSpec {
    #[serde(default = "default_sources")]
    pub sources: Vec<ContextSource>,
    #[serde(default = "default_max_chars")]
    pub max_chars: u32,
    #[serde(default)]
    pub truncate: Truncate,
}

impl Default for ContextSpec {
    fn default() -> Self {
        Self {
            sources: default_sources(),
            max_chars: default_max_chars(),
            truncate: Truncate::default(),
        }
    }
}

fn default_sources() -> Vec<ContextSource> {
    vec![ContextSource::CurrentPageMd]
}

fn default_max_chars() -> u32 {
    12_000
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum SimpleSource {
    Selection,
    CurrentPageMd,
}

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum TabScope {
    CurrentGroup,
    #[default]
    All,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "kind", rename_all = "snake_case", deny_unknown_fields)]
pub enum ContextSource {
    Selection,
    CurrentPageMd,
    /// 前から順に、中身のある最初の1つ。
    Fallback { candidates: Vec<SimpleSource> },
    OpenTabsMd {
        #[serde(default)]
        scope: TabScope,
        #[serde(default = "default_max_tabs")]
        max_tabs: u32,
    },
    LocalRag {
        #[serde(default = "default_top_k")]
        top_k: u32,
        #[serde(default = "yes")]
        optional: bool,
        /// 探す言葉（`{{...}}` 可）。無ければ選んだ文字かページの題名。
        #[serde(default, skip_serializing_if = "Option::is_none")]
        query: Option<String>,
    },
}

fn default_max_tabs() -> u32 {
    6
}

fn default_top_k() -> u32 {
    3
}

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Truncate {
    #[default]
    HeadTail,
    Head,
    PerSourceBalanced,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct PromptSpec {
    #[serde(default)]
    pub system: String,
    pub user: String,
}

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Risk {
    #[default]
    ReadOnly,
    ExternalWrite,
    Destructive,
}

impl Risk {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::ReadOnly => "read_only",
            Self::ExternalWrite => "external_write",
            Self::Destructive => "destructive",
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Guardrail {
    #[serde(default)]
    pub risk: Risk,
    #[serde(default)]
    pub confirm_before_run: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub confirm_message: Option<String>,
    #[serde(default)]
    pub redact_pii: bool,
    #[serde(default)]
    pub preview_payload: bool,
}

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum OutputMode {
    #[default]
    FloatingCard,
    BottomSheet,
    Toast,
    /// 次の手順へ渡すだけで、画面に出さない（パイプラインの途中用）。
    PipeOnly,
}

impl OutputMode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::FloatingCard => "floating_card",
            Self::BottomSheet => "bottom_sheet",
            Self::Toast => "toast",
            Self::PipeOnly => "pipe_only",
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum SheetState {
    Collapsed,
    HalfExpanded,
    Expanded,
}

impl SheetState {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Collapsed => "collapsed",
            Self::HalfExpanded => "half_expanded",
            Self::Expanded => "expanded",
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct OutputSpec {
    #[serde(default)]
    pub mode: OutputMode,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub initial_state: Option<SheetState>,
    #[serde(default)]
    pub allow_followup: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub success_text: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct PipelineStep {
    pub action_id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub override_output: Option<OutputOverride>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub save_as: Option<String>,
    #[serde(default)]
    pub pass_inputs: IndexMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct OutputOverride {
    pub mode: OutputMode,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Triggers {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub quick_controls: Option<QuickControls>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub floating_button: Option<FloatingButton>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct QuickControls {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub right_edge: Option<QcLayout>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct QcLayout {
    /// 3列（Yuzu のクイックコントロールの1〜3段目）。
    pub columns: Vec<Vec<String>>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct FloatingButton {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub tap: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub long_press: Option<String>,
    #[serde(default)]
    pub swipes_6way: IndexMap<SwipeDir, String>,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "snake_case")]
pub enum SwipeDir {
    Up,
    UpRight,
    Right,
    DownRight,
    Down,
    DownLeft,
    Left,
    UpLeft,
}

impl SwipeDir {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Up => "up",
            Self::UpRight => "up_right",
            Self::Right => "right",
            Self::DownRight => "down_right",
            Self::Down => "down",
            Self::DownLeft => "down_left",
            Self::Left => "left",
            Self::UpLeft => "up_left",
        }
    }
}

// ---------------------------------------------------------------------------
// 読み書き

/// 設定の誤り（利用者に見せる日本語）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConfigIssues(pub Vec<String>);

impl std::fmt::Display for ConfigIssues {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0.join("\n"))
    }
}

impl BiwaConfig {
    pub fn builtin_default() -> Self {
        // 組み込みの JSON はテストで検査済み。壊れていたら作り手の誤り。
        let mut c: Self = serde_json::from_str(DEFAULT_CONFIG_JSON).expect("default_config.json must parse");
        c.normalize();
        c
    }

    /// JSON を読んで検査する（取り込み・保存ファイル共通）。
    pub fn parse(json: &str) -> Result<(Self, Vec<String>), ConfigIssues> {
        let mut c: Self = serde_json::from_str(json).map_err(|e| ConfigIssues(vec![explain_json_error(&e)]))?;
        let warnings = c.normalize();
        c.validate()?;
        Ok((c, warnings))
    }

    /// あとから増やした組み込みの構成（プリセット）を、前の版から使っている設定にも足す。
    /// 既にある ID には触れない（利用者や AI が直した中身を残す）。上限を超えるなら足さない。
    pub fn add_missing_builtin_presets(&mut self) -> bool {
        let mut added = false;
        let builtin = Self::builtin_default();
        for id in LATER_BUILTIN_PRESETS {
            if self.presets.contains_key(*id) || self.presets.len() >= MAX_PRESETS {
                continue;
            }
            if let Some(p) = builtin.presets.get(*id) {
                self.presets.insert((*id).to_owned(), p.clone());
                added = true;
            }
        }
        added
    }

    pub fn to_json(&self) -> String {
        // 直列化はこの型では失敗しない（キーは文字列、値は有限の数）。
        serde_json::to_string_pretty(self).unwrap_or_default()
    }

    pub fn action(&self, id: &str) -> Option<&ActionDef> {
        self.actions.iter().find(|a| a.id == id)
    }

    pub fn active_preset(&self) -> Option<&Preset> {
        self.presets.get(&self.active_preset_id)
    }

    /// 今のプリセットで使えるアクションか（"*" は全部）。
    pub fn action_enabled(&self, id: &str) -> bool {
        self.active_preset()
            .is_some_and(|p| p.enabled_action_ids.iter().any(|e| e == "*" || e == id))
    }

    /// AI の接続先 ID（アクションの指定か、既定）。
    pub fn resolve_llm_profile_id(&self, profile_id: Option<&str>) -> Option<String> {
        profile_id
            .map(str::to_owned)
            .or_else(|| self.default_llm_profile_id.clone())
            .or_else(|| self.profiles.llm.keys().next().cloned())
    }

    /// 予備も含めた接続先の並び（同じものは1回、最大4つ）。
    pub fn llm_chain(&self, first: &str) -> Vec<(String, LlmProfile)> {
        let mut out: Vec<(String, LlmProfile)> = Vec::new();
        let mut next = Some(first.to_owned());
        while let Some(id) = next {
            if out.len() >= MAX_FALLBACK_CHAIN || out.iter().any(|(i, _)| *i == id) {
                break;
            }
            let Some(p) = self.profiles.llm.get(&id) else { break };
            next = p.fallback_profile_id.clone();
            out.push((id, p.clone()));
        }
        out
    }

    /// 安全のための上書き（取り込んだ設定でも外への書き込みは必ず確認する等）。直した点を返す。
    pub fn normalize(&mut self) -> Vec<String> {
        let mut warnings = Vec::new();
        for a in &mut self.actions {
            match &a.spec {
                ActionSpec::McpTool { .. } => {
                    if a.guardrail.risk == Risk::ReadOnly {
                        a.guardrail.risk = Risk::ExternalWrite;
                    }
                    if !a.guardrail.confirm_before_run || !a.guardrail.preview_payload {
                        warnings.push(tr!(
                            "ai_cfg_mcp_always_confirm",
                            "「%1$s」は外部ツールへ送るため、送る前に必ず確認します",
                            a.label
                        ));
                    }
                    a.guardrail.confirm_before_run = true;
                    a.guardrail.preview_payload = true;
                }
                ActionSpec::AiPrompt { context, .. } => {
                    let sends_tabs = context.sources.iter().any(|s| matches!(s, ContextSource::OpenTabsMd { .. }));
                    if sends_tabs && !a.guardrail.confirm_before_run {
                        a.guardrail.confirm_before_run = true;
                        warnings.push(tr!(
                            "ai_cfg_tabs_confirm",
                            "「%1$s」は複数のタブを送るため、送る前に確認します",
                            a.label
                        ));
                    }
                }
                ActionSpec::Pipeline { .. } => {}
            }
        }
        warnings
    }

    pub fn validate(&self) -> Result<(), ConfigIssues> {
        let mut v = Vec::new();
        if self.schema_version != SCHEMA_VERSION {
            v.push(tr!(
                "ai_cfg_schema_version",
                "schema_version は %1$s だけ読めます（%2$s でした）",
                SCHEMA_VERSION,
                self.schema_version
            ));
        }
        if self.presets.is_empty() {
            v.push(tr!("ai_cfg_no_presets", "プリセットが1つもありません"));
        }
        if self.presets.len() > MAX_PRESETS {
            v.push(tr!(
                "ai_cfg_too_many_presets",
                "プリセットが多すぎます（%1$s まで）",
                MAX_PRESETS
            ));
        }
        if !self.presets.contains_key(&self.active_preset_id) {
            v.push(tr!(
                "ai_cfg_active_preset_missing",
                "選ばれているプリセット「%1$s」がありません",
                self.active_preset_id
            ));
        }
        if self.actions.len() > MAX_ACTIONS {
            v.push(tr!(
                "ai_cfg_too_many_actions",
                "アクションが多すぎます（%1$s まで）",
                MAX_ACTIONS
            ));
        }
        if self.profiles.llm.len() + self.profiles.mcp_servers.len() > MAX_PROFILES {
            v.push(tr!(
                "ai_cfg_too_many_profiles",
                "接続先が多すぎます（%1$s まで）",
                MAX_PROFILES
            ));
        }

        // 接続先
        for (id, p) in &self.profiles.llm {
            check_id(&mut v, &tr!("ai_cfg_what_llm", "AIの接続先"), id);
            check_name(&mut v, p.name.as_deref());
            check_secret_ref(&mut v, id, p.secret_ref.as_deref());
            if p.provider != Provider::Sample {
                check_endpoint(
                    &mut v,
                    &tr!("ai_cfg_what_llm_named", "AIの接続先「%1$s」", id),
                    &p.endpoint,
                );
            }
            check_len(
                &mut v,
                &tr!("ai_cfg_what_llm_model", "AIの接続先「%1$s」のモデル名", id),
                &p.model,
                200,
            );
            if !(1_000..=300_000).contains(&p.timeout_ms) {
                v.push(tr!(
                    "ai_cfg_llm_timeout",
                    "AIの接続先「%1$s」の待ち時間は 1000〜300000 ミリ秒にしてください",
                    id
                ));
            }
            if let Some(f) = &p.fallback_profile_id
                && !self.profiles.llm.contains_key(f)
            {
                v.push(tr!(
                    "ai_cfg_llm_fallback_missing",
                    "AIの接続先「%1$s」の予備「%2$s」がありません",
                    id,
                    f
                ));
            }
        }
        if let Some(d) = &self.default_llm_profile_id
            && !self.profiles.llm.contains_key(d)
        {
            v.push(tr!(
                "ai_cfg_default_llm_missing",
                "既定のAIの接続先「%1$s」がありません",
                d
            ));
        }
        for (id, s) in &self.profiles.mcp_servers {
            check_id(&mut v, &tr!("ai_cfg_what_mcp", "外部ツールの接続先"), id);
            check_name(&mut v, s.name.as_deref());
            check_secret_ref(&mut v, id, s.secret_ref.as_deref());
            check_endpoint(
                &mut v,
                &tr!("ai_cfg_what_mcp_named", "外部ツールの接続先「%1$s」", id),
                &s.endpoint,
            );
            if !(1_000..=300_000).contains(&s.timeout_ms) {
                v.push(tr!(
                    "ai_cfg_mcp_timeout",
                    "外部ツールの接続先「%1$s」の待ち時間は 1000〜300000 ミリ秒にしてください",
                    id
                ));
            }
            for t in &s.allowed_tools {
                check_len(&mut v, &tr!("ai_cfg_what_tool_name", "ツール名"), t, 128);
            }
        }

        // アクション
        let mut seen = HashSet::new();
        for a in &self.actions {
            check_id(&mut v, &tr!("ai_cfg_what_action", "アクション"), &a.id);
            if a.id.starts_with("builtin_") {
                v.push(tr!(
                    "ai_cfg_action_id_reserved",
                    "アクション ID「%1$s」は組み込み用の名前です（builtin_ 以外にしてください）",
                    a.id
                ));
            }
            if !seen.insert(a.id.as_str()) {
                v.push(tr!(
                    "ai_cfg_action_id_dup",
                    "アクション ID「%1$s」が2つあります",
                    a.id
                ));
            }
            check_name(&mut v, Some(&a.label));
            if a.label.trim().is_empty() {
                v.push(tr!(
                    "ai_cfg_action_name_empty",
                    "アクション「%1$s」の名前が空です",
                    a.id
                ));
            }
            check_len(&mut v, &tr!("ai_cfg_what_icon", "アイコン名"), &a.icon, 64);
            if let Some(m) = &a.guardrail.confirm_message {
                check_len(&mut v, &tr!("ai_cfg_what_confirm", "確認の文"), m, 500);
            }
            if let Some(m) = &a.output.success_text {
                check_len(&mut v, &tr!("ai_cfg_what_success", "完了の文"), m, 200);
            }
            self.validate_spec(&mut v, a);
        }

        // プリセット
        for (id, p) in &self.presets {
            check_id(&mut v, &tr!("ai_cfg_what_preset", "プリセット"), id);
            check_name(&mut v, Some(&p.name));
            check_len(
                &mut v,
                &tr!("ai_cfg_what_preset_desc", "プリセットの説明"),
                &p.description,
                500,
            );
            if !(0.25..=4.0).contains(&p.gesture_sensitivity) {
                v.push(tr!(
                    "ai_cfg_preset_sensitivity",
                    "プリセット「%1$s」のジェスチャー感度は 0.25〜4.0 にしてください",
                    p.name
                ));
            }
            for e in &p.enabled_action_ids {
                if e != "*" && !self.known_action(e) {
                    v.push(tr!(
                        "ai_cfg_preset_action_missing",
                        "プリセット「%1$s」の「%2$s」というアクションがありません",
                        p.name,
                        e
                    ));
                }
            }
        }

        // ボタン・ジェスチャー
        if let Some(qc) = self.triggers.quick_controls.as_ref().and_then(|q| q.right_edge.as_ref()) {
            if qc.columns.len() > 3 {
                v.push(tr!(
                    "ai_cfg_qc_columns",
                    "クイックコントロールは3列までです"
                ));
            }
            for e in qc.columns.iter().flatten() {
                if !self.known_action(e) {
                    v.push(tr!(
                        "ai_cfg_qc_action_missing",
                        "クイックコントロールの「%1$s」というアクションがありません",
                        e
                    ));
                }
            }
        }
        if let Some(fb) = &self.triggers.floating_button {
            for e in fb.tap.iter().chain(fb.long_press.iter()).chain(fb.swipes_6way.values()) {
                if !self.known_action(e) {
                    v.push(tr!(
                        "ai_cfg_button_action_missing",
                        "ボタンの「%1$s」というアクションがありません",
                        e
                    ));
                }
            }
        }

        if v.is_empty() {
            Ok(())
        } else {
            v.dedup();
            Err(ConfigIssues(v))
        }
    }

    fn known_action(&self, id: &str) -> bool {
        BUILTIN_ACTION_IDS.contains(&id) || self.action(id).is_some()
    }

    fn validate_spec(&self, v: &mut Vec<String>, a: &ActionDef) {
        match &a.spec {
            ActionSpec::AiPrompt { profile_id, context, prompt, .. } => {
                match self.resolve_llm_profile_id(profile_id.as_deref()) {
                    Some(p) if self.profiles.llm.contains_key(&p) => {}
                    Some(p) => v.push(tr!(
                        "ai_cfg_action_llm_missing",
                        "「%1$s」の AI の接続先「%2$s」がありません",
                        a.label,
                        p
                    )),
                    None => v.push(tr!(
                        "ai_cfg_action_no_llm",
                        "「%1$s」で使う AI の接続先がありません",
                        a.label
                    )),
                }
                check_len(
                    v,
                    &tr!("ai_cfg_what_prompt_system", "指示文（system）"),
                    &prompt.system,
                    MAX_TEXT_CHARS,
                );
                check_len(
                    v,
                    &tr!("ai_cfg_what_prompt_user", "指示文（user）"),
                    &prompt.user,
                    MAX_TEXT_CHARS,
                );
                if prompt.user.trim().is_empty() {
                    v.push(tr!(
                        "ai_cfg_prompt_empty",
                        "「%1$s」の指示文が空です",
                        a.label
                    ));
                }
                if context.max_chars == 0 || context.max_chars > MAX_CONTEXT_CHARS {
                    v.push(tr!(
                        "ai_cfg_max_chars",
                        "「%1$s」の送る文字数は 1〜%2$s にしてください",
                        a.label,
                        MAX_CONTEXT_CHARS
                    ));
                }
                if context.sources.len() > 8 {
                    v.push(tr!(
                        "ai_cfg_too_many_sources",
                        "「%1$s」の材料が多すぎます（8つまで）",
                        a.label
                    ));
                }
                for s in &context.sources {
                    match s {
                        ContextSource::OpenTabsMd { max_tabs, .. }
                            if *max_tabs == 0 || *max_tabs > MAX_TABS =>
                        {
                            v.push(tr!(
                                "ai_cfg_max_tabs",
                                "「%1$s」のタブ数は 1〜%2$s にしてください",
                                a.label,
                                MAX_TABS
                            ));
                        }
                        ContextSource::LocalRag { top_k, query, .. } => {
                            if *top_k == 0 || *top_k > 10 {
                                v.push(tr!(
                                    "ai_cfg_rag_top_k",
                                    "「%1$s」のメモ検索の件数は 1〜10 にしてください",
                                    a.label
                                ));
                            }
                            if let Some(q) = query {
                                check_len(
                                    v,
                                    &tr!("ai_cfg_what_rag_query", "メモ検索の言葉"),
                                    q,
                                    500,
                                );
                            }
                        }
                        ContextSource::Fallback { candidates } if candidates.is_empty() => {
                            v.push(tr!(
                                "ai_cfg_fallback_empty",
                                "「%1$s」の fallback の候補が空です",
                                a.label
                            ));
                        }
                        _ => {}
                    }
                }
            }
            ActionSpec::McpTool { server_id, tool_name, arguments } => {
                // 使ってよいツールに無い物は、保存は通して動かすときに止める（設定画面で外せるように）
                if !self.profiles.mcp_servers.contains_key(server_id) {
                    v.push(tr!(
                        "ai_cfg_action_mcp_missing",
                        "「%1$s」の外部ツールの接続先「%2$s」がありません",
                        a.label,
                        server_id
                    ));
                }
                check_len(v, &tr!("ai_cfg_what_tool_name", "ツール名"), tool_name, 128);
                if tool_name.trim().is_empty() {
                    v.push(tr!(
                        "ai_cfg_tool_name_empty",
                        "「%1$s」のツール名が空です",
                        a.label
                    ));
                }
                if serde_json::to_string(arguments).map_or(0, |s| s.len()) > MAX_TEXT_CHARS {
                    v.push(tr!(
                        "ai_cfg_args_too_large",
                        "「%1$s」の引数が大きすぎます",
                        a.label
                    ));
                }
            }
            ActionSpec::Pipeline { steps } => {
                if steps.is_empty() || steps.len() > MAX_PIPELINE_STEPS {
                    v.push(tr!(
                        "ai_cfg_pipeline_steps",
                        "「%1$s」の手順は 1〜%2$s 個にしてください",
                        a.label,
                        MAX_PIPELINE_STEPS
                    ));
                }
                let mut names = HashSet::new();
                for s in steps {
                    match self.action(&s.action_id) {
                        None => v.push(tr!(
                            "ai_cfg_step_missing",
                            "「%1$s」の手順「%2$s」というアクションがありません",
                            a.label,
                            s.action_id
                        )),
                        // 入れ子は無し（無限の繰り返しを作れないように）
                        Some(t) if matches!(t.spec, ActionSpec::Pipeline { .. }) => {
                            v.push(tr!(
                                "ai_cfg_step_nested",
                                "「%1$s」の手順にパイプライン「%2$s」は入れられません",
                                a.label,
                                t.label
                            ));
                        }
                        Some(_) => {}
                    }
                    if let Some(n) = &s.save_as {
                        check_id(v, "save_as", n);
                        if !names.insert(n.as_str()) {
                            v.push(tr!(
                                "ai_cfg_save_as_dup",
                                "「%1$s」の save_as「%2$s」が2つあります",
                                a.label,
                                n
                            ));
                        }
                    }
                    for (k, t) in &s.pass_inputs {
                        check_id(v, &tr!("ai_cfg_what_pass_inputs", "pass_inputs の名前"), k);
                        check_len(v, "pass_inputs", t, MAX_TEXT_CHARS);
                    }
                }
            }
        }
    }
}

fn check_id(v: &mut Vec<String>, what: &str, id: &str) {
    let ok = !id.is_empty()
        && id.len() <= MAX_ID_LEN
        && id.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'_');
    if !ok {
        v.push(tr!(
            "ai_cfg_bad_id",
            "%1$sの ID「%2$s」は英小文字・数字・_ の64文字までにしてください",
            what,
            crate::text::short(id, 40)
        ));
    }
}

fn check_name(v: &mut Vec<String>, name: Option<&str>) {
    if let Some(n) = name
        && n.chars().count() > MAX_NAME_CHARS
    {
        v.push(tr!(
            "ai_cfg_name_too_long",
            "名前「%1$s」が長すぎます（%2$s文字まで）",
            crate::text::short(n, 40),
            MAX_NAME_CHARS
        ));
    }
}

fn check_len(v: &mut Vec<String>, what: &str, s: &str, max: usize) {
    if s.chars().count() > max {
        v.push(tr!(
            "ai_cfg_too_long",
            "%1$sが長すぎます（%2$s文字まで）",
            what,
            max
        ));
    }
}

/// SecretVault の参照名の決まり（Kotlin の REF_PATTERN と同じ）。
pub fn is_valid_secret_ref(r: &str) -> bool {
    let b = r.as_bytes();
    !b.is_empty()
        && b.len() <= 64
        && (b[0].is_ascii_lowercase() || b[0].is_ascii_digit())
        && b.iter()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || matches!(c, b'.' | b'_' | b'-'))
}

fn check_secret_ref(v: &mut Vec<String>, id: &str, r: Option<&str>) {
    if let Some(r) = r
        && !is_valid_secret_ref(r)
    {
        v.push(tr!(
            "ai_cfg_bad_secret_ref",
            "「%1$s」の secret_ref は鍵の参照名（英小文字・数字・._- の64文字まで）だけを書いてください。鍵そのものは書けません",
            id
        ));
    }
}

/// 接続先のアドレスの検査。空は「未設定」として通す。
pub fn endpoint_problem(endpoint: &str) -> Option<String> {
    let e = endpoint.trim();
    if e.is_empty() {
        return None;
    }
    if e.len() > 2_000 {
        return Some(tr!("ai_endpoint_too_long", "アドレスが長すぎます"));
    }
    let Ok(url) = reqwest::Url::parse(e) else {
        return Some(tr!(
            "ai_endpoint_bad_form",
            "アドレスの形が正しくありません"
        ));
    };
    if !url.username().is_empty() || url.password().is_some() {
        return Some(tr!(
            "ai_endpoint_userinfo",
            "アドレスに利用者名やパスワードを入れないでください（鍵は別に保存します）"
        ));
    }
    if url.query_pairs().any(|(k, _)| {
        let k = k.to_ascii_lowercase();
        k.contains("key") || k.contains("token") || k.contains("secret") || k.contains("password")
    }) {
        return Some(tr!(
            "ai_endpoint_key_in_query",
            "アドレスに鍵を入れないでください（鍵は別に保存します）"
        ));
    }
    if biwa_net::guard::classify_url(&url) == biwa_net::guard::HostClass::Forbidden {
        return Some(tr!(
            "ai_endpoint_forbidden",
            "この番地（クラウドのメタデータ・リンクローカルなど）は接続先にできません"
        ));
    }
    match url.scheme() {
        "https" => None,
        "http" if url.host_str().is_some_and(is_local_host) => None,
        "http" => Some(tr!(
            "ai_endpoint_plain_http",
            "暗号化されない http は、端末内か自宅のネットワークのアドレスだけ使えます（https にしてください）"
        )),
        _ => Some(tr!(
            "ai_endpoint_scheme",
            "http か https のアドレスにしてください"
        )),
    }
}

fn check_endpoint(v: &mut Vec<String>, what: &str, endpoint: &str) {
    if let Some(p) = endpoint_problem(endpoint) {
        v.push(format!("{what}: {p}"));
    }
}

/// 端末内・自宅のネットワークのアドレスか。
pub fn is_local_host(host: &str) -> bool {
    let h = host.trim_start_matches('[').trim_end_matches(']').to_ascii_lowercase();
    if h == "localhost" || h.ends_with(".local") || h.ends_with(".lan") || h.ends_with(".home.arpa") {
        return true;
    }
    match h.parse::<IpAddr>() {
        Ok(IpAddr::V4(ip)) => ip.is_loopback() || ip.is_private() || ip.is_link_local(),
        Ok(IpAddr::V6(ip)) => {
            let first = ip.segments()[0];
            ip.is_loopback() || (first & 0xfe00) == 0xfc00 || (first & 0xffc0) == 0xfe80
        }
        Err(_) => false,
    }
}

/// serde の英語のエラーを、直す場所がわかる日本語にする。
pub fn explain_json_error(e: &serde_json::Error) -> String {
    let msg = e.to_string();
    let at = tr!(
        "ai_json_at",
        "（%1$s行目 %2$s文字目）",
        e.line(),
        e.column()
    );
    if let Some(rest) = msg.strip_prefix("unknown field `") {
        let field = rest.split('`').next().unwrap_or("");
        let lower = field.to_ascii_lowercase();
        if ["key", "token", "secret", "password", "bearer", "authorization"]
            .iter()
            .any(|k| lower.contains(k))
        {
            return tr!(
                "ai_json_secret_field",
                "「%1$s」という項目は読めません。APIキーなどの秘密は設定ファイルに入れられません（secret_ref で参照名だけを書きます）%2$s",
                field,
                at
            );
        }
        return tr!(
            "ai_json_unknown_field",
            "「%1$s」という項目は知りません。綴りを確かめてください%2$s",
            field,
            at
        );
    }
    if let Some(rest) = msg.strip_prefix("unknown variant `") {
        let val = rest.split('`').next().unwrap_or("");
        return tr!(
            "ai_json_unknown_variant",
            "「%1$s」という値は使えません%2$s",
            val,
            at
        );
    }
    if let Some(rest) = msg.strip_prefix("missing field `") {
        let field = rest.split('`').next().unwrap_or("");
        return tr!(
            "ai_json_missing_field",
            "必要な項目「%1$s」がありません%2$s",
            field,
            at
        );
    }
    match e.classify() {
        serde_json::error::Category::Syntax | serde_json::error::Category::Eof => {
            tr!("ai_json_syntax", "JSON の書き方が正しくありません%1$s", at)
        }
        _ => tr!("ai_json_other", "設定の形が正しくありません: %1$s", msg),
    }
}
