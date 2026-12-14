// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! AI によるカスタマイズ。利用者の言葉から AI が「提案の JSON」を作り、ブラウザ（Rust）が
//! 形・参照先・危ない書き方を機械で調べてリスクの等級を決め、人が中身を見て承認してから反映する。
//!
//! 流れ:
//! 1. [`AiEngine::customize_propose`]（AI に頼む）か [`AiEngine::customize_preview_text`]（別の AI の返事を貼る）
//!    → 検査に通った提案を覚えて、画面用の [`Preview`] を返す。この時点では何も変えない。
//! 2. 人が承認したら [`AiEngine::customize_apply`]。今の設定に対してもう一度調べてから反映し、直前の状態を履歴へ。
//! 3. [`AiEngine::customize_undo`] で直前の状態に戻す（最大 [`MAX_HISTORY`] 回分。接続先の設定は戻さない）。
//!
//! 守り: 新しいアクションは追加だけ（今ある物は書き換えない）。割り当て場所は決まった名前だけ。
//! サイト別のスクリプト・CSS は危ない書き方を見つけたら提案ごと受け付けない（[`check`]）。
//! 反映した後の設定も、ふだんの設定と同じ検査（`BiwaConfig::validate`）に通す。

pub mod check;
pub mod prompt;
pub mod site;
pub mod slot;

#[cfg(test)]
mod tests;

use biwa_i18n::tr;
use std::collections::{HashMap, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};
use tokio_util::sync::CancellationToken;

use crate::config::{ActionDef, ActionSpec, BUILTIN_ACTION_IDS, BiwaConfig, ContextSource, Preset, Provider, Risk, Triggers, explain_json_error};
use crate::error::AiError;
use crate::llm::{Role, Turn};
use crate::run::{QuietWith, RunEvents};
use crate::{AiEngine, store};

pub use check::{Assessment, RiskLevel};
pub use site::{RunAt, SiteInjection, SiteRules, SiteScript, SiteStyle};
use slot::Slot;

/// AI の返事として読む大きさの上限。
const MAX_RAW_BYTES: usize = 256 * 1024;
const MAX_NEW_ACTIONS: usize = 10;
const MAX_TRIGGER_UPDATES: usize = 24;
const MAX_NEW_RULES: usize = 10;
/// 元に戻せる回数。
pub const MAX_HISTORY: usize = 20;
/// 承認待ちで覚えておく提案の数。
const MAX_PENDING: usize = 4;

// ---------------------------------------------------------------------------
// 提案の形（AI が返す JSON）

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Proposal {
    #[serde(default)]
    pub summary_ja: String,
    #[serde(default)]
    pub added_actions: Vec<ActionDef>,
    #[serde(default)]
    pub trigger_updates: Vec<TriggerUpdate>,
    #[serde(default)]
    pub added_site_styles: Vec<ProposedStyle>,
    #[serde(default)]
    pub added_userscripts: Vec<ProposedScript>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TriggerUpdate {
    pub slot: String,
    pub action_id: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ProposedStyle {
    pub id: String,
    pub label: String,
    #[serde(default)]
    pub matches: Vec<String>,
    pub css: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ProposedScript {
    pub id: String,
    pub label: String,
    #[serde(default)]
    pub matches: Vec<String>,
    #[serde(default, deserialize_with = "run_at_lenient")]
    pub run_at: RunAt,
    pub js: String,
}

/// "document_idle" などの書き方も「読み込みの終わり」として読む。
fn run_at_lenient<'de, D: serde::Deserializer<'de>>(d: D) -> Result<RunAt, D::Error> {
    let s = String::deserialize(d)?;
    Ok(match s.trim() {
        "document_start" | "start" => RunAt::DocumentStart,
        _ => RunAt::DocumentEnd,
    })
}

// ---------------------------------------------------------------------------
// 画面へ返す物

/// 承認画面に見せる中身（コード・指示文）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CodeBlock {
    pub title: String,
    /// "json" / "css" / "javascript"
    pub language: String,
    pub code: String,
}

/// 承認画面の中身。`changes`・`reasons` はブラウザが調べて書いた物（AI の説明 `summary_ja` とは別）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Preview {
    pub proposal_id: String,
    pub summary_ja: String,
    pub risk: RiskLevel,
    pub reasons: Vec<String>,
    pub changes: Vec<String>,
    /// 安全のために直した点（「送る前に確認します」など）。
    pub warnings: Vec<String>,
    pub code: Vec<CodeBlock>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HistoryInfo {
    pub id: String,
    pub summary_ja: String,
    pub applied_at: u64,
    pub risk: RiskLevel,
}

// ---------------------------------------------------------------------------
// 返事の読み取りと検査（画面にも保存にも触らない）

/// AI の返事から JSON を取り出す（```json の囲みや前後の文があっても読む）。
pub fn extract_json(raw: &str) -> &str {
    let t = raw.trim();
    let t = t.strip_prefix("```json").or_else(|| t.strip_prefix("```JSON")).or_else(|| t.strip_prefix("```")).unwrap_or(t);
    let t = t.strip_suffix("```").unwrap_or(t).trim();
    match (t.find('{'), t.rfind('}')) {
        (Some(a), Some(b)) if a < b => &t[a..=b],
        _ => t,
    }
}

pub fn parse_proposal(raw: &str) -> Result<Proposal, AiError> {
    if raw.len() > MAX_RAW_BYTES {
        return Err(AiError::Customize(tr!(
            "cz_reply_too_large",
            "AIの返事が大きすぎます（256KBまで）"
        )));
    }
    let json = extract_json(raw);
    if json.is_empty() {
        return Err(AiError::Customize(tr!(
            "cz_reply_empty",
            "AIの返事が空でした"
        )));
    }
    serde_json::from_str(json).map_err(|e| {
        AiError::Customize(tr!(
            "cz_reply_unreadable",
            "AIの返事を提案として読めませんでした: %1$s",
            explain_json_error(&e)
        ))
    })
}

/// 反映した後の姿（まだ保存しない）。
#[derive(Debug, Clone)]
pub(crate) struct Planned {
    pub cfg: BiwaConfig,
    pub rules: SiteRules,
    pub changes: Vec<String>,
    pub warnings: Vec<String>,
    pub risk: Assessment,
}

fn bad(msg: impl Into<String>) -> AiError {
    AiError::Customize(msg.into())
}

fn action_name(cfg: &BiwaConfig, id: &str) -> String {
    match cfg.action(id) {
        Some(a) => tr!("cz_quoted", "「%1$s」", a.display_label()),
        None if BUILTIN_ACTION_IDS.contains(&id) => {
            tr!("cz_builtin_action", "組み込みの操作（%1$s）", id)
        }
        None => tr!("cz_quoted", "「%1$s」", id),
    }
}

/// 今のプリセットで使えるようにする（"*" なら何もしない）。足したら true。
fn enable_in_active(cfg: &mut BiwaConfig, id: &str) -> bool {
    let active = cfg.active_preset_id.clone();
    match cfg.presets.get_mut(&active) {
        Some(p) if !p.enabled_action_ids.iter().any(|e| e == "*" || e == id) => {
            p.enabled_action_ids.push(id.to_owned());
            true
        }
        _ => false,
    }
}

fn check_label(what: &str, label: &str) -> Result<(), AiError> {
    let n = label.chars().count();
    if label.trim().is_empty() || n > 80 || label.chars().any(char::is_control) {
        return Err(bad(tr!(
            "cz_label_length",
            "%1$sの名前は1〜80文字にしてください",
            what
        )));
    }
    Ok(())
}

/// 提案を今の設定へ当てはめ、検査とリスクの等級づけをする。
pub(crate) fn plan(cfg: &BiwaConfig, rules: &SiteRules, p: &Proposal, now: u64) -> Result<Planned, AiError> {
    if p.summary_ja.trim().is_empty() {
        return Err(bad(tr!(
            "cz_summary_empty",
            "変わることの説明（summary_ja）が空です"
        )));
    }
    if p.summary_ja.chars().count() > 1_000 {
        return Err(bad(tr!(
            "cz_summary_too_long",
            "変わることの説明が長すぎます（1000文字まで）"
        )));
    }
    let n_new = p.added_actions.len() + p.trigger_updates.len() + p.added_site_styles.len() + p.added_userscripts.len();
    if n_new == 0 {
        return Err(bad(tr!(
            "cz_no_changes_in_proposal",
            "提案に変えることが入っていません。言い方を変えてもう一度試してください"
        )));
    }
    if p.added_actions.len() > MAX_NEW_ACTIONS {
        return Err(bad(tr!(
            "cz_too_many_actions",
            "一度に足せるボタンは %1$s 個までです",
            MAX_NEW_ACTIONS
        )));
    }
    if p.trigger_updates.len() > MAX_TRIGGER_UPDATES {
        return Err(bad(tr!(
            "cz_too_many_triggers",
            "一度に変えられる割り当ては %1$s 個までです",
            MAX_TRIGGER_UPDATES
        )));
    }
    if p.added_site_styles.len() + p.added_userscripts.len() > MAX_NEW_RULES {
        return Err(bad(tr!(
            "cz_too_many_rules",
            "一度に足せる見た目・スクリプトは合わせて %1$s 個までです",
            MAX_NEW_RULES
        )));
    }
    if let Some(m) = store::find_secret_like(&serde_json::to_string(p).unwrap_or_default()) {
        return Err(bad(m));
    }

    let mut c = cfg.clone();
    let mut r = rules.clone();
    let mut risk = Assessment::new();
    let mut changes = Vec::new();

    // 1. ボタン（アクション）を足す
    for a in &p.added_actions {
        if BUILTIN_ACTION_IDS.contains(&a.id.as_str()) || c.action(&a.id).is_some() {
            return Err(bad(tr!(
                "cz_action_exists",
                "アクション「%1$s」はもうあります（今ある物は書き換えられません）",
                a.id
            )));
        }
        check_label(&tr!("cz_what_button", "ボタン"), &a.label)?;
        c.actions.push(a.clone());
        changes.push(tr!(
            "cz_change_add_button",
            "ボタンを追加: 「%1$s」（%2$s）",
            a.label,
            prompt::describe_spec(&a.spec)
        ));
        if enable_in_active(&mut c, &a.id) {
            changes.push(tr!(
                "cz_change_enable_quoted",
                "今のプリセットで「%1$s」を使えるようにします",
                a.label
            ));
        }
        match &a.spec {
            ActionSpec::McpTool { server_id, tool_name, .. } => {
                // 動かないボタンを作らせない（押してから「まだ設定されていません」と出るのを防ぐ）
                let server = c.profiles.mcp_servers.get(server_id);
                let name = server.map_or_else(|| server_id.clone(), |s| s.display_name(server_id));
                match server {
                    None => {
                        return Err(bad(tr!(
                            "cz_mcp_missing",
                            "「%1$s」の送り先の外部ツール「%2$s」がありません",
                            a.label,
                            server_id
                        )));
                    }
                    Some(s) if !s.configured() => {
                        return Err(bad(tr!(
                            "cz_mcp_no_endpoint",
                            "「%1$s」の送り先の外部ツール「%2$s」はアドレスが入っていません（設定 → AI → 外部ツールで入れるか、別の接続先を選んでください）",
                            a.label,
                            name
                        )));
                    }
                    Some(s) if !s.tool_allowed(tool_name) => {
                        return Err(bad(tr!(
                            "cz_mcp_tool_not_allowed",
                            "「%1$s」が使うツール「%2$s」は、外部ツール「%3$s」で使ってよいツールに入っていません",
                            a.label,
                            tool_name,
                            name
                        )));
                    }
                    Some(_) => {}
                }
                risk.raise(
                    RiskLevel::Medium,
                    tr!(
                        "cz_risk_sends_to_mcp",
                        "「%1$s」はページの内容を外部ツール（%2$s の %3$s）へ送ります（送る前に確認します）",
                        a.label,
                        name,
                        tool_name
                    ),
                )
            }
            ActionSpec::Pipeline { .. } => {
                risk.raise(
                    RiskLevel::Medium,
                    tr!(
                        "cz_risk_pipeline",
                        "「%1$s」はいくつかの処理を続けて動かします",
                        a.label
                    ),
                );
            }
            ActionSpec::AiPrompt { context, .. } => {
                if context
                    .sources
                    .iter()
                    .any(|s| matches!(s, ContextSource::OpenTabsMd { .. }))
                {
                    risk.raise(
                        RiskLevel::Low,
                        tr!(
                            "cz_risk_sends_tabs",
                            "「%1$s」は開いているタブの本文を AI へ送ります（送る前に確認します）",
                            a.label
                        ),
                    );
                }
            }
        }
        match a.guardrail.risk {
            Risk::ReadOnly => {}
            Risk::ExternalWrite => {
                risk.raise(
                    RiskLevel::Medium,
                    tr!(
                        "cz_risk_external_write",
                        "「%1$s」は外のサービスへ書き込みます",
                        a.label
                    ),
                );
            }
            Risk::Destructive => {
                risk.raise(
                    RiskLevel::High,
                    tr!(
                        "cz_risk_destructive",
                        "「%1$s」は消す・取り消せない操作を含みます",
                        a.label
                    ),
                );
            }
        }
    }

    // 2. 割り当て
    let layout = slot::Layout::of(&c);
    for u in &p.trigger_updates {
        let s = Slot::parse(&u.slot).ok_or_else(|| {
            bad(tr!(
                "cz_bad_slot",
                "割り当て場所「%1$s」は使えません",
                u.slot
            ))
        })?;
        let id = u.action_id.trim();
        if !(BUILTIN_ACTION_IDS.contains(&id) || c.action(id).is_some()) {
            return Err(bad(tr!(
                "cz_assign_missing",
                "割り当てるアクション「%1$s」がありません",
                id
            )));
        }
        let before = s.current(&c.triggers);
        if before.as_deref() == Some(id) {
            continue;
        }
        let label = s.label_ja(layout);
        let mut line = match &before {
            Some(b) => {
                risk.raise(
                    RiskLevel::Low,
                    tr!(
                        "cz_risk_replace_assignment",
                        "今の割り当てを置き換えます（元に戻せます）"
                    ),
                );
                format!("{label}: {} → {}", action_name(&c, b), action_name(&c, id))
            }
            None => tr!(
                "cz_change_assign_new",
                "%1$s: （なし）→ %2$s",
                label,
                action_name(&c, id)
            ),
        };
        // ほかの AI の返事を貼ったときなど、今のプリセットで使わない場所に来ることがある。書き込みはするが、効かないと伝える
        if !s.works_in(layout) {
            line = tr!(
                "cz_line_not_effective",
                "%1$s（今のプリセットでは効きません）",
                line
            );
            let hint = if matches!(s, Slot::Swipe(_)) && layout.full {
                tr!(
                    "cz_hint_no_diagonal",
                    "斜めへはらう動きは、下のバーの AI ボタンにはありません"
                )
            } else {
                tr!(
                    "cz_hint_slot_unused",
                    "「%1$s」は今のプリセット「%2$s」では使われません。効かせるには AI の設定でプリセットを「フルカスタマイズ」にしてください",
                    label,
                    layout.name_ja()
                )
            };
            risk.raise(RiskLevel::Low, hint);
        }
        s.assign(&mut c.triggers, id);
        changes.push(line);
        if enable_in_active(&mut c, id) {
            changes.push(tr!(
                "cz_change_enable",
                "今のプリセットで%1$sを使えるようにします",
                action_name(&c, id)
            ));
        }
    }

    // 3. サイト別の見た目
    for s in &p.added_site_styles {
        let what = tr!("cz_what_style_named", "見た目「%1$s」", s.label);
        check_label(&tr!("cz_what_style", "見た目"), &s.label)?;
        if !check::valid_rule_id(&s.id) {
            return Err(bad(tr!(
                "cz_rule_id_form",
                "%1$sの ID「%2$s」は英小文字・数字・_ で書いてください",
                what,
                s.id
            )));
        }
        if r.contains_id(&s.id) {
            return Err(bad(tr!(
                "cz_rule_id_exists",
                "%1$sの ID「%2$s」はもうあります",
                what,
                s.id
            )));
        }
        check::check_matches(&what, &s.matches, &mut risk, RiskLevel::Medium).map_err(bad)?;
        check::check_css(&what, &s.css).map_err(bad)?;
        changes.push(tr!(
            "cz_change_add_style",
            "見た目（CSS）を追加: 「%1$s」（%2$s）",
            s.label,
            s.matches.join(", ")
        ));
        r.styles.push(SiteStyle {
            id: s.id.clone(),
            label: s.label.clone(),
            matches: s.matches.clone(),
            css: s.css.clone(),
            enabled: true,
            added_at: now,
        });
    }

    // 4. サイト別のスクリプト
    for s in &p.added_userscripts {
        let what = tr!("cz_what_script_named", "スクリプト「%1$s」", s.label);
        check_label(&tr!("cz_what_script", "スクリプト"), &s.label)?;
        if !check::valid_rule_id(&s.id) {
            return Err(bad(tr!(
                "cz_rule_id_form",
                "%1$sの ID「%2$s」は英小文字・数字・_ で書いてください",
                what,
                s.id
            )));
        }
        if r.contains_id(&s.id) {
            return Err(bad(tr!(
                "cz_rule_id_exists",
                "%1$sの ID「%2$s」はもうあります",
                what,
                s.id
            )));
        }
        check::check_matches(&what, &s.matches, &mut risk, RiskLevel::Medium).map_err(bad)?;
        check::check_js(&what, &s.js).map_err(bad)?;
        let when = match s.run_at {
            RunAt::DocumentStart => tr!("cz_runs_at_start", "読み込みの始めに動く"),
            RunAt::DocumentEnd => tr!("cz_runs_at_end", "読み込みの終わりに動く"),
        };
        changes.push(tr!(
            "cz_change_add_script",
            "スクリプトを追加: 「%1$s」（%2$s、%3$s）",
            s.label,
            s.matches.join(", "),
            when
        ));
        r.scripts.push(SiteScript {
            id: s.id.clone(),
            label: s.label.clone(),
            matches: s.matches.clone(),
            run_at: s.run_at,
            js: s.js.clone(),
            enabled: true,
            added_at: now,
        });
    }
    if r.len() > site::MAX_RULES {
        return Err(bad(tr!(
            "cz_too_many_site_rules",
            "サイト別の見た目・スクリプトは合わせて %1$s 個までです。使わない物を消してください",
            site::MAX_RULES
        )));
    }
    if changes.is_empty() {
        return Err(bad(tr!(
            "cz_nothing_changes",
            "今の設定と同じなので、変えることがありません"
        )));
    }

    // 5. ふだんの設定と同じ検査
    let warnings = c.normalize();
    c.validate().map_err(|e| {
        let mut msg: Vec<String> = e.0.iter().take(5).cloned().collect();
        if e.0.len() > 5 {
            msg.push(tr!("ai_and_n_more", "ほか %1$s 件", e.0.len() - 5));
        }
        bad(tr!(
            "cz_proposal_invalid",
            "提案の中身に誤りがあります:\n%1$s",
            msg.join("\n")
        ))
    })?;
    if risk.reasons.is_empty() {
        risk.reasons.push(tr!(
            "cz_risk_minimal",
            "ボタンの割り当てか、ページを読むだけの AI ボタンだけです"
        ));
    }
    Ok(Planned {
        cfg: c,
        rules: r,
        changes,
        warnings,
        risk,
    })
}

fn preview_of(id: String, p: &Proposal, planned: &Planned) -> Preview {
    let mut code = Vec::new();
    for a in &p.added_actions {
        code.push(CodeBlock {
            title: tr!(
                "cz_code_button",
                "ボタン「%1$s」の中身（AI へ送る指示文など）",
                a.label
            ),
            language: "json".into(),
            code: serde_json::to_string_pretty(a).unwrap_or_default(),
        });
    }
    for s in &p.added_site_styles {
        code.push(CodeBlock {
            title: tr!(
                "cz_code_style",
                "見た目「%1$s」の CSS（対象: %2$s）",
                s.label,
                s.matches.join(", ")
            ),
            language: "css".into(),
            code: s.css.clone(),
        });
    }
    for s in &p.added_userscripts {
        let when = match s.run_at {
            RunAt::DocumentStart => tr!("cz_when_start", "読み込みの始め"),
            RunAt::DocumentEnd => tr!("cz_when_end", "読み込みの終わり"),
        };
        code.push(CodeBlock {
            title: tr!(
                "cz_code_script",
                "スクリプト「%1$s」の中身（対象: %2$s・%3$sに動く）",
                s.label,
                s.matches.join(", "),
                when
            ),
            language: "javascript".into(),
            code: s.js.clone(),
        });
    }
    Preview {
        proposal_id: id,
        summary_ja: p.summary_ja.trim().to_owned(),
        risk: planned.risk.level,
        reasons: planned.risk.reasons.clone(),
        changes: planned.changes.clone(),
        warnings: planned.warnings.clone(),
        code,
    }
}

// ---------------------------------------------------------------------------
// 保存（サイト別の見た目・スクリプトと、元に戻すための履歴）

#[derive(Debug, Clone, Serialize, Deserialize)]
struct Snapshot {
    active_preset_id: String,
    presets: IndexMap<String, Preset>,
    actions: Vec<ActionDef>,
    triggers: Triggers,
    rules: SiteRules,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct HistoryEntry {
    id: String,
    summary_ja: String,
    applied_at: u64,
    risk: RiskLevel,
    before: Snapshot,
}

pub(crate) struct CustomizeState {
    rules_path: PathBuf,
    history_path: PathBuf,
    rules: RwLock<Arc<SiteRules>>,
    pending: Mutex<VecDeque<(String, Proposal)>>,
    next: AtomicU64,
}

fn now_secs() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_secs())
}

impl CustomizeState {
    /// `dir`（data_dir/ai）から読む。壊れていたら脇へ退けて空から（知らせを返す）。
    pub(crate) fn open(dir: &Path) -> (Self, Vec<biwa_i18n::Msg>) {
        let rules_path = dir.join("site_rules.json");
        let mut notes = Vec::new();
        let rules = match std::fs::read_to_string(&rules_path) {
            Ok(s) => match serde_json::from_str::<SiteRules>(&s) {
                Ok(mut r) => {
                    let dropped = r.drop_invalid();
                    if !dropped.is_empty() {
                        tracing::warn!("site rules dropped: {dropped:?}");
                        notes.push(biwa_i18n::msg!(
                            "ai_site_rules_dropped",
                            "検査に通らないサイト別の見た目・スクリプトを止めました: %1$s",
                            dropped.join(", ")
                        ));
                    }
                    r
                }
                Err(e) => {
                    tracing::error!("site rules broken, resetting: {e}");
                    let _ = std::fs::rename(
                        &rules_path,
                        dir.join(format!("site_rules.json.broken-{}", now_secs())),
                    );
                    notes.push(biwa_i18n::msg!(
                        "ai_site_rules_broken",
                        "サイト別の見た目・スクリプトの保存が読めなかったので、空にしました"
                    ));
                    SiteRules::default()
                }
            },
            Err(_) => SiteRules::default(),
        };
        let state = Self {
            rules_path,
            history_path: dir.join("customize_history.json"),
            rules: RwLock::new(Arc::new(rules)),
            pending: Mutex::new(VecDeque::new()),
            next: AtomicU64::new(1),
        };
        (state, notes)
    }

    fn rules(&self) -> Arc<SiteRules> {
        Arc::clone(&self.rules.read().unwrap_or_else(|p| p.into_inner()))
    }

    fn save_rules(&self, r: SiteRules) -> Result<(), AiError> {
        let json = serde_json::to_string_pretty(&r).unwrap_or_default();
        store::write_atomic(&self.rules_path, json.as_bytes())
            .map_err(|e| AiError::Io(format!("write {}: {e}", self.rules_path.display())))?;
        *self.rules.write().unwrap_or_else(|p| p.into_inner()) = Arc::new(r);
        Ok(())
    }

    /// 履歴を読む。無ければ空。壊れていたら脇へ退けて空から（黙って上書きして消さない）。
    fn load_history(&self) -> Result<Vec<HistoryEntry>, AiError> {
        let s = match std::fs::read_to_string(&self.history_path) {
            Ok(s) => s,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
            Err(e) => return Err(AiError::Io(format!("read {}: {e}", self.history_path.display()))),
        };
        match serde_json::from_str(&s) {
            Ok(h) => Ok(h),
            Err(e) => {
                tracing::error!("customize history broken, moving aside: {e}");
                let aside = self.history_path.with_file_name(format!("customize_history.json.broken-{}", now_secs()));
                std::fs::rename(&self.history_path, &aside)
                    .map_err(|e| AiError::Io(format!("move {}: {e}", self.history_path.display())))?;
                Ok(Vec::new())
            }
        }
    }

    fn save_history(&self, mut h: Vec<HistoryEntry>) -> Result<(), AiError> {
        if h.len() > MAX_HISTORY {
            h.drain(..h.len() - MAX_HISTORY);
        }
        let json = serde_json::to_string(&h).unwrap_or_default();
        store::write_atomic(&self.history_path, json.as_bytes())
            .map_err(|e| AiError::Io(format!("write {}: {e}", self.history_path.display())))
    }

    fn remember(&self, p: Proposal) -> String {
        let n = self.next.fetch_add(1, Ordering::Relaxed);
        let nanos = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.subsec_nanos());
        let id = format!("proposal-{n}-{nanos:08x}");
        let mut q = self.pending.lock().unwrap_or_else(|p| p.into_inner());
        q.push_back((id.clone(), p));
        while q.len() > MAX_PENDING {
            q.pop_front();
        }
        id
    }

    fn take(&self, id: &str) -> Option<Proposal> {
        let mut q = self.pending.lock().unwrap_or_else(|p| p.into_inner());
        let i = q.iter().position(|(x, _)| x == id)?;
        q.remove(i).map(|(_, p)| p)
    }
}

fn snapshot(cfg: &BiwaConfig, rules: &SiteRules) -> Snapshot {
    Snapshot {
        active_preset_id: cfg.active_preset_id.clone(),
        presets: cfg.presets.clone(),
        actions: cfg.actions.clone(),
        triggers: cfg.triggers.clone(),
        rules: rules.clone(),
    }
}

// ---------------------------------------------------------------------------
// AiEngine の入口

impl AiEngine {
    /// AI へ渡す指示文（system, user）。API を使わず、ほかの AI のチャットへ貼って使うときにも。
    pub fn customize_prompt(&self, instruction: &str, page_url: &str, page_title: &str) -> (String, String) {
        let cfg = self.config();
        let rules = self.customize.rules();
        (
            prompt::system_prompt(),
            prompt::user_message(&cfg, &rules, instruction, page_url, page_title),
        )
    }

    /// 提案づくりに使う接続先の鍵の参照名（SecretVault から出して customize_propose に渡す）。
    pub fn customize_secret_refs(&self) -> Vec<String> {
        let cfg = self.config();
        let Some(first) = cfg.resolve_llm_profile_id(None) else { return Vec::new() };
        let mut v: Vec<String> = cfg.llm_chain(&first).into_iter().filter_map(|(_, p)| p.secret_ref).collect();
        v.sort();
        v.dedup();
        v
    }

    /// AI に提案を作ってもらい、検査して承認画面の中身を返す（まだ何も変えない）。
    #[allow(clippy::too_many_arguments)]
    pub async fn customize_propose(
        &self,
        http: &reqwest::Client,
        instruction: &str,
        page_url: &str,
        page_title: &str,
        secrets: &HashMap<String, String>,
        events: &dyn RunEvents,
        cancel: &CancellationToken,
    ) -> Result<Preview, AiError> {
        if instruction.trim().is_empty() {
            return Err(AiError::NothingToSend("instruction".into()));
        }
        let cfg = self.config();
        let first = cfg.resolve_llm_profile_id(None).ok_or_else(|| AiError::NotConfigured("AI".into()))?;
        let chain = cfg.llm_chain(&first);
        let head = chain.first().ok_or_else(|| AiError::NotConfigured(first.clone()))?;
        let raw = if head.1.provider == Provider::Sample {
            sample_proposal(&cfg, &self.customize.rules(), &head.0, instruction, page_url)
        } else {
            let (system, user) = self.customize_prompt(instruction, page_url, page_title);
            events.status(&tr!(
                "cz_status_asking",
                "AI にカスタマイズの案を作ってもらっています"
            ));
            let turns = [Turn {
                role: Role::User,
                text: user,
            }];
            let quiet = QuietWith(events);
            let (_, reply) = self.chat_with_fallback(http, &cfg, &chain, &system, &turns, secrets, &quiet, cancel).await?;
            reply
        };
        events.status(&tr!("cz_status_checking", "案を調べています"));
        self.customize_preview_text(&raw)
    }

    /// 提案の JSON（AI の返事をそのまま貼った物でもよい）を検査して、承認画面の中身を返す。
    pub fn customize_preview_text(&self, raw: &str) -> Result<Preview, AiError> {
        let p = parse_proposal(raw)?;
        let planned = plan(&self.config(), &self.customize.rules(), &p, now_secs())?;
        let id = self.customize.remember(p.clone());
        tracing::info!(proposal = %id, risk = planned.risk.level.as_str(), "customize preview");
        Ok(preview_of(id, &p, &planned))
    }

    /// 承認しなかった提案を捨てる。
    pub fn customize_discard(&self, proposal_id: &str) -> bool {
        self.customize.take(proposal_id).is_some()
    }

    /// 承認した提案を反映する。今の設定に対してもう一度調べ、直前の状態を履歴に残す。
    pub fn customize_apply(&self, proposal_id: &str) -> Result<String, AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        let p = self.customize.take(proposal_id).ok_or_else(|| {
            bad(tr!(
                "cz_proposal_not_found",
                "この案は見つかりません（時間がたったか、もう使いました）。もう一度作ってください"
            ))
        })?;
        let cfg = self.config();
        let rules = self.customize.rules();
        let planned = plan(&cfg, &rules, &p, now_secs())?;
        let mut h = self.customize.load_history()?;
        h.push(HistoryEntry {
            id: proposal_id.to_owned(),
            summary_ja: p.summary_ja.trim().to_owned(),
            applied_at: now_secs(),
            risk: planned.risk.level,
            before: snapshot(&cfg, &rules),
        });
        // 先に履歴を書く（途中で止まっても元に戻せるように）。途中で失敗したら書いた物を戻す
        let old_history = self.customize.load_history()?;
        self.customize.save_history(h)?;
        if let Err(e) = self.customize.save_rules(planned.rules) {
            let _ = self.customize.save_history(old_history);
            return Err(e);
        }
        if let Err(e) = self.commit(planned.cfg) {
            let _ = self.customize.save_rules((*rules).clone());
            let _ = self.customize.save_history(old_history);
            return Err(e);
        }
        tracing::info!(proposal = %proposal_id, risk = planned.risk.level.as_str(), "customize applied");
        Ok(p.summary_ja.trim().to_owned())
    }

    /// 直前のカスタマイズを取り消す。戻した物の説明（履歴が無ければ None）。接続先の設定は戻さない。
    pub fn customize_undo(&self) -> Result<Option<String>, AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        let mut h = self.customize.load_history()?;
        let Some(last) = h.pop() else { return Ok(None) };
        let mut c = (*self.config()).clone();
        let b = last.before;
        c.presets = b.presets;
        c.actions = b.actions;
        c.triggers = b.triggers;
        if c.presets.contains_key(&b.active_preset_id) {
            c.active_preset_id = b.active_preset_id;
        } else if !c.presets.contains_key(&c.active_preset_id)
            && let Some(k) = c.presets.keys().next().cloned()
        {
            c.active_preset_id = k;
        }
        c.normalize();
        c.validate().map_err(|e| {
            bad(tr!(
                "cz_undo_failed",
                "元に戻せませんでした（その後に接続先を消したかもしれません）: %1$s",
                e.0.join(" / ")
            ))
        })?;
        let old_rules = self.customize.rules();
        self.customize.save_rules(b.rules)?;
        if let Err(e) = self.commit(c) {
            let _ = self.customize.save_rules((*old_rules).clone());
            return Err(e);
        }
        self.customize.save_history(h)?;
        tracing::info!(entry = %last.id, "customize undone");
        Ok(Some(last.summary_ja))
    }

    /// 元に戻せる変更（新しい順）。
    pub fn customize_history(&self) -> Vec<HistoryInfo> {
        self.customize
            .load_history()
            .unwrap_or_default()
            .into_iter()
            .rev()
            .map(|e| HistoryInfo { id: e.id, summary_ja: e.summary_ja, applied_at: e.applied_at, risk: e.risk })
            .collect()
    }

    pub fn site_rules(&self) -> Arc<SiteRules> {
        self.customize.rules()
    }

    /// サイト別の見た目・スクリプトを止める・動かす。見つかったら true。
    pub fn site_rule_set_enabled(&self, id: &str, enabled: bool) -> Result<bool, AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        let mut r = (*self.customize.rules()).clone();
        let mut found = false;
        for s in r.styles.iter_mut().filter(|s| s.id == id) {
            s.enabled = enabled;
            found = true;
        }
        for s in r.scripts.iter_mut().filter(|s| s.id == id) {
            s.enabled = enabled;
            found = true;
        }
        if found {
            self.customize.save_rules(r)?;
        }
        Ok(found)
    }

    /// サイト別の見た目・スクリプトを消す（履歴に残すので元に戻せる）。見つかったら true。
    pub fn site_rule_remove(&self, id: &str) -> Result<bool, AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        let rules = self.customize.rules();
        let Some(label) = rules.label_of(id).map(str::to_owned) else { return Ok(false) };
        let mut r = (*rules).clone();
        r.styles.retain(|s| s.id != id);
        r.scripts.retain(|s| s.id != id);
        let mut h = self.customize.load_history()?;
        h.push(HistoryEntry {
            id: format!("remove-{id}"),
            summary_ja: tr!("cz_history_removed", "「%1$s」を消しました", label),
            applied_at: now_secs(),
            risk: RiskLevel::Low,
            before: snapshot(&self.config(), &rules),
        });
        let old_history = self.customize.load_history()?;
        self.customize.save_history(h)?;
        if let Err(e) = self.customize.save_rules(r) {
            let _ = self.customize.save_history(old_history);
            return Err(e);
        }
        Ok(true)
    }

    /// `url` のページへ差し込む JS（見た目・スクリプト）。
    pub fn site_injection(&self, url: &str) -> SiteInjection {
        self.customize.rules().injection_for(url)
    }
}

// ---------------------------------------------------------------------------
// 見本の接続先（通信しない）での案

fn sample_proposal(cfg: &BiwaConfig, rules: &SiteRules, profile_id: &str, instruction: &str, page_url: &str) -> String {
    let host = reqwest::Url::parse(page_url)
        .ok()
        .filter(|u| matches!(u.scheme(), "http" | "https"))
        .and_then(|u| u.host_str().map(str::to_ascii_lowercase));
    let looks = [
        "文字",
        "見た目",
        "色",
        "CSS",
        "css",
        "大き",
        "読みやす",
        "暗",
        "隠",
        "font",
        "text",
        "color",
        "colour",
        "style",
        "dark",
        "hide",
        "bigger",
        "larger",
        "read",
    ];
    let free_id = |base: &str, taken: &dyn Fn(&str) -> bool| {
        let mut n = 1;
        while taken(&format!("{base}_{n}")) {
            n += 1;
        }
        format!("{base}_{n}")
    };
    let v = match host {
        Some(h) if looks.iter().any(|w| instruction.contains(w)) => {
            serde_json::json!({
                "summary_ja": tr!("cz_sample_style_summary", "%1$s の文字を少し大きく、行の間を広くして読みやすくします（見本の案です）", h),
                "added_site_styles": [{
                    "id": free_id("sample_readable", &|x: &str| rules.contains_id(x)),
                    "label": tr!("cz_sample_style_label", "読みやすくする（見本）"),
                    "matches": [h],
                    "css": "body { font-size: 112% !important; line-height: 1.7 !important; }"
                }]
            })
        }
        _ => {
            let aid = free_id("sample_bullet_summary", &|x: &str| cfg.action(x).is_some());
            // 今のプリセットで効く場所にする（シンプルは AI ボタンの長押し）
            let layout = slot::Layout::of(cfg);
            let (slot_name, slot) = if layout.full {
                ("floating_button.swipes_6way.right", Slot::Swipe(crate::config::SwipeDir::Right))
            } else {
                ("floating_button.tap", Slot::Tap)
            };
            serde_json::json!({
                "summary_ja": tr!("cz_sample_action_summary", "「箇条書き要約」ボタンを作り、%1$sと動くようにします（見本の案です）", slot.label_ja(layout)),
                "added_actions": [{
                    "id": aid,
                    "label": tr!("cz_sample_action_label", "箇条書き要約（見本）"),
                    "icon": "auto_awesome",
                    "spec": {
                        "type": "ai_prompt",
                        "profile_id": profile_id,
                        "context": { "sources": [{ "kind": "fallback", "candidates": ["selection", "current_page_md"] }], "max_chars": 12000, "truncate": "head_tail" },
                        "prompt": { "system": "Answer concisely in {{user.language}}.", "user": "Summarize the following as 3 to 5 bullet points.\n{{context.primary}}" },
                        "streaming": true
                    },
                    "guardrail": { "risk": "read_only", "confirm_before_run": false, "redact_pii": true },
                    "output": { "mode": "floating_card", "allow_followup": true }
                }],
                "trigger_updates": [{ "slot": slot_name, "action_id": aid }]
            })
        }
    };
    v.to_string()
}
