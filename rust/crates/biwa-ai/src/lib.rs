// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! LLM・MCP・アクション/プリセット、Web エージェント（[`agent`]）、AI カスタマイズ（[`customize`]）。
//!
//! - 設定（プリセット・アクション・接続先）は `data_dir/ai/config.json`。秘密は持たず参照名だけ。
//! - 外へ送る前の確認は Rust が依頼を出し、Kotlin の答えを待つ（[`approval`]）。
//! - AI は genai、外部ツールは rmcp（Streamable HTTP）。通信は biwa-net の reqwest を使う。

pub mod agent;
pub mod approval;
pub mod builtin_text;
pub mod config;
pub mod customize;
pub mod error;
pub mod llm;
pub mod mcp;
pub mod run;
pub mod store;
pub mod text;

use std::collections::{HashMap, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, RwLock};

use tokio_util::sync::CancellationToken;

pub use agent::{AgentAction, AgentRisk, AgentStart, AgentStep, StepStatus};
pub use approval::{ApprovalRequest, Decision};
pub use config::{BiwaConfig, ConfigIssues};
pub use error::AiError;
pub use run::{RagFn, RagSnippet, RunEvents, RunInput, RunOutcome, TabInput};
pub use store::ImportReport;

use config::{ActionDef, ActionSpec, ContextSource, LlmProfile, McpServer, OutputMode, SimpleSource};

/// アクションを動かす前に Kotlin が知りたいこと（集める材料・結果の出し方）。
#[derive(Debug, Clone, PartialEq)]
pub struct ActionInfo {
    pub id: String,
    pub label: String,
    pub icon: String,
    pub kind: String,
    pub output_mode: String,
    pub initial_state: Option<String>,
    pub allow_followup: bool,
    pub success_text: Option<String>,
    /// 選んだ文字が無いと動かない。
    pub requires_selection: bool,
    /// 選んだ文字を使う。
    pub uses_selection: bool,
    /// ページの本文（Markdown）を使う。
    pub uses_page: bool,
    /// 開いているタブの本文を何枚まで使うか（0 は使わない）。
    pub tabs_max: u32,
    pub uses_local_rag: bool,
    /// 送る前に確認が出る。
    pub confirms: bool,
    /// 今のプリセットで有効。
    pub enabled: bool,
    /// 接続先が設定済みで、すぐ使える。
    pub ready: bool,
}

/// 一覧で見せた外部ツール: (接続先のアドレス, ツール名 → 指紋)。
type SeenTools = (String, HashMap<String, String>);

pub struct AiEngine {
    path: PathBuf,
    config: RwLock<Arc<BiwaConfig>>,
    pub(crate) approvals: approval::Approvals,
    pub(crate) conversations: Mutex<VecDeque<(String, run::Conversation)>>,
    pub(crate) agents: agent::AgentSessions,
    /// AI によるカスタマイズ（サイト別の見た目・スクリプトと、元に戻す履歴）。
    pub(crate) customize: customize::CustomizeState,
    /// 設定を書き換える処理を1つずつにする。
    write_lock: Mutex<()>,
    /// 直前に画面へ見せた外部ツールの一覧（接続先 ID → (アドレス, ツール名 → 指紋)）。
    /// 人が「使ってよい」を選んで保存したとき、そのとき見た定義の指紋を覚えるのに使う。
    mcp_seen: Mutex<HashMap<String, SeenTools>>,
}

impl AiEngine {
    /// `data_dir/ai` を開く。設定が壊れていたら脇へ退けて初期状態から（知らせを返す）。
    pub fn open(data_dir: &Path) -> Result<(Self, Vec<biwa_i18n::Msg>), AiError> {
        let dir = data_dir.join("ai");
        std::fs::create_dir_all(&dir).map_err(|e| AiError::Io(format!("create {}: {e}", dir.display())))?;
        let path = dir.join("config.json");
        let mut notes = Vec::new();
        let cfg = match std::fs::read_to_string(&path) {
            Ok(s) => match BiwaConfig::parse(&s) {
                Ok((mut c, _)) => {
                    c.add_missing_builtin_presets();
                    // 前の版の日本語固定の指示文を、端末の言語で答える今の既定にする（保存は次に書くとき）
                    builtin_text::upgrade_legacy_prompts(&mut c);
                    c
                }
                Err(e) => {
                    tracing::error!("ai config broken, resetting: {e}");
                    let ts = std::time::SystemTime::now()
                        .duration_since(std::time::UNIX_EPOCH)
                        .map_or(0, |d| d.as_secs());
                    let _ = std::fs::rename(&path, dir.join(format!("config.json.broken-{ts}")));
                    notes.push(biwa_i18n::msg!(
                        "ai_config_reset",
                        "AIの設定が読めなかったので、初期状態に戻しました"
                    ));
                    BiwaConfig::builtin_default()
                }
            },
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => BiwaConfig::builtin_default(),
            Err(e) => return Err(AiError::Io(format!("read {}: {e}", path.display()))),
        };
        let (customize, more) = customize::CustomizeState::open(&dir);
        notes.extend(more);
        let engine = Self {
            path,
            config: RwLock::new(Arc::new(cfg)),
            approvals: approval::Approvals::open(dir.join("grants.json")),
            conversations: Mutex::new(VecDeque::new()),
            agents: agent::AgentSessions::default(),
            customize,
            write_lock: Mutex::new(()),
            mcp_seen: Mutex::new(HashMap::new()),
        };
        Ok((engine, notes))
    }

    pub fn config(&self) -> Arc<BiwaConfig> {
        Arc::clone(&self.config.read().unwrap_or_else(|p| p.into_inner()))
    }

    /// 設定を書き換える（検査に通ったら保存して入れ替える）。
    fn update<T>(&self, f: impl FnOnce(&mut BiwaConfig) -> Result<T, AiError>) -> Result<T, AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        let mut cfg = (*self.config()).clone();
        let out = f(&mut cfg)?;
        cfg.normalize();
        cfg.validate()?;
        self.commit(cfg)?;
        Ok(out)
    }

    fn commit(&self, cfg: BiwaConfig) -> Result<(), AiError> {
        store::write_atomic(&self.path, cfg.to_json().as_bytes())
            .map_err(|e| AiError::Io(format!("write {}: {e}", self.path.display())))?;
        *self.config.write().unwrap_or_else(|p| p.into_inner()) = Arc::new(cfg);
        Ok(())
    }

    pub fn config_json(&self) -> String {
        self.config().to_json()
    }

    pub fn apply_preset(&self, preset_id: &str) -> Result<(), AiError> {
        self.update(|c| {
            if !c.presets.contains_key(preset_id) {
                return Err(AiError::InvalidConfig(ConfigIssues(vec![biwa_i18n::tr!(
                    "ai_preset_missing",
                    "プリセット「%1$s」がありません",
                    preset_id
                )])));
            }
            c.active_preset_id = preset_id.to_owned();
            Ok(())
        })
    }

    pub fn import_json(&self, json: &str) -> Result<ImportReport, AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        let (cfg, rep) = store::merge_import(&self.config(), json)?;
        self.commit(cfg)?;
        Ok(rep)
    }

    pub fn export_json(&self, include_profiles: bool) -> String {
        store::export_json(&self.config(), include_profiles)
    }

    /// 初期状態に戻す（「許可」の記録は残す。消すのは clear_grants）。
    pub fn reset(&self) -> Result<(), AiError> {
        let _w = self.write_lock.lock().unwrap_or_else(|p| p.into_inner());
        self.commit(BiwaConfig::builtin_default())
    }

    pub fn set_llm_profile(&self, id: &str, p: LlmProfile) -> Result<(), AiError> {
        self.update(|c| {
            c.profiles.llm.insert(id.to_owned(), p);
            Ok(())
        })
    }

    pub fn set_default_llm_profile(&self, id: &str) -> Result<(), AiError> {
        self.update(|c| {
            c.default_llm_profile_id = Some(id.to_owned());
            Ok(())
        })
    }

    /// 外部ツールの接続先を保存する。使ってよいツールの指紋は、直前に見せた一覧（同じアドレスのとき）から付け、
    /// 一覧を見ていないツールは前に覚えた指紋を引き継ぐ（アドレスが変わったら引き継がない）。
    pub fn set_mcp_server(&self, id: &str, mut s: McpServer) -> Result<(), AiError> {
        let seen = self.mcp_seen.lock().unwrap_or_else(|p| p.into_inner()).get(id).cloned();
        self.update(|c| {
            let old = c.profiles.mcp_servers.get(id);
            let same_endpoint = |e: &str| e.trim() == s.endpoint.trim();
            let mut digests = std::collections::BTreeMap::new();
            for tool in &s.allowed_tools {
                let fresh = seen
                    .as_ref()
                    .filter(|(e, _)| same_endpoint(e))
                    .and_then(|(_, m)| m.get(tool).cloned());
                let kept = old
                    .filter(|o| same_endpoint(&o.endpoint))
                    .and_then(|o| o.tool_digests.get(tool).cloned());
                if let Some(d) = fresh.or(kept) {
                    digests.insert(tool.clone(), d);
                }
            }
            s.tool_digests = digests;
            c.profiles.mcp_servers.insert(id.to_owned(), s);
            Ok(())
        })
    }

    /// まだ指紋を覚えていなかったツールの指紋を覚える（最初に呼んだときの定義を正とする）。
    pub(crate) fn learn_tool_digest(&self, server_id: &str, endpoint: &str, tool: &str, digest: &str) {
        let r = self.update(|c| {
            if let Some(s) = c.profiles.mcp_servers.get_mut(server_id)
                && s.endpoint.trim() == endpoint.trim()
                && s.tool_allowed(tool)
            {
                s.tool_digests.entry(tool.to_owned()).or_insert_with(|| digest.to_owned());
            }
            Ok(())
        });
        if let Err(e) = r {
            tracing::warn!("could not save mcp tool digest: {e}");
        }
    }

    /// プリセットで使うアクションを置き換える。
    pub fn set_preset_actions(&self, preset_id: &str, ids: Vec<String>) -> Result<(), AiError> {
        self.update(|c| {
            let p = c.presets.get_mut(preset_id).ok_or_else(|| {
                AiError::InvalidConfig(ConfigIssues(vec![biwa_i18n::tr!(
                    "ai_preset_missing",
                    "プリセット「%1$s」がありません",
                    preset_id
                )]))
            })?;
            p.enabled_action_ids = ids;
            Ok(())
        })
    }

    pub fn resolve_approval(&self, request_id: &str, d: Decision) -> bool {
        self.approvals.resolve(request_id, d)
    }

    pub fn clear_grants(&self) {
        self.approvals.clear_grants();
    }

    pub fn grant_count(&self) -> usize {
        self.approvals.grant_count()
    }

    /// アクションが使う鍵の参照名（予備の接続先・パイプラインの手順も含む）。
    pub fn required_secret_refs(&self, action_id: &str) -> Result<Vec<String>, AiError> {
        let cfg = self.config();
        let a = cfg.action(action_id).ok_or_else(|| AiError::UnknownAction(action_id.to_owned()))?;
        let mut refs = Vec::new();
        let mut visit = |a: &ActionDef| match &a.spec {
            ActionSpec::AiPrompt { profile_id, .. } => {
                if let Some(first) = cfg.resolve_llm_profile_id(profile_id.as_deref()) {
                    refs.extend(cfg.llm_chain(&first).into_iter().filter_map(|(_, p)| p.secret_ref));
                }
            }
            ActionSpec::McpTool { server_id, .. } => {
                refs.extend(cfg.profiles.mcp_servers.get(server_id).and_then(|s| s.secret_ref.clone()));
            }
            ActionSpec::Pipeline { .. } => {}
        };
        visit(a);
        if let ActionSpec::Pipeline { steps } = &a.spec {
            for s in steps {
                if let Some(sub) = cfg.action(&s.action_id) {
                    visit(sub);
                }
            }
        }
        refs.sort();
        refs.dedup();
        Ok(refs)
    }

    /// 接続先の鍵の参照名（接続テスト用）。
    pub fn llm_secret_refs(&self, profile_id: &str) -> Vec<String> {
        self.config()
            .profiles
            .llm
            .get(profile_id)
            .and_then(|p| p.secret_ref.clone())
            .into_iter()
            .collect()
    }

    pub fn actions(&self) -> Vec<ActionInfo> {
        let cfg = self.config();
        cfg.actions.iter().map(|a| describe(&cfg, a)).collect()
    }

    pub fn action_info(&self, id: &str) -> Option<ActionInfo> {
        let cfg = self.config();
        cfg.action(id).map(|a| describe(&cfg, a))
    }

    pub async fn list_mcp_tools(
        &self,
        http: &reqwest::Client,
        server_id: &str,
        secrets: &HashMap<String, String>,
        cancel: &CancellationToken,
    ) -> Result<Vec<mcp::ToolInfo>, AiError> {
        let cfg = self.config();
        let s = cfg
            .profiles
            .mcp_servers
            .get(server_id)
            .ok_or_else(|| AiError::NotConfigured(server_id.to_owned()))?;
        let label = s.name.clone().unwrap_or_else(|| server_id.to_owned());
        let token = s.secret_ref.as_ref().and_then(|r| secrets.get(r)).map(String::as_str);
        let tools = mcp::list_tools(http, &label, s, token, cancel).await?;
        let digests = tools.iter().map(|t| (t.name.clone(), t.digest.clone())).collect();
        self.mcp_seen
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .insert(server_id.to_owned(), (s.endpoint.clone(), digests));
        Ok(tools)
    }
}

#[derive(Default)]
struct Uses {
    requires_selection: bool,
    selection: bool,
    page: bool,
    tabs: u32,
    rag: bool,
    ready: bool,
}

fn uses_of(cfg: &BiwaConfig, a: &ActionDef, u: &mut Uses) {
    match &a.spec {
        ActionSpec::AiPrompt { profile_id, context, prompt, .. } => {
            let mut only_selection = true;
            for s in &context.sources {
                match s {
                    ContextSource::Selection => u.selection = true,
                    ContextSource::CurrentPageMd => {
                        u.page = true;
                        only_selection = false;
                    }
                    ContextSource::Fallback { candidates } => {
                        for c in candidates {
                            match c {
                                SimpleSource::Selection => u.selection = true,
                                SimpleSource::CurrentPageMd => {
                                    u.page = true;
                                    only_selection = false;
                                }
                            }
                        }
                    }
                    ContextSource::OpenTabsMd { max_tabs, .. } => {
                        u.tabs = u.tabs.max(*max_tabs);
                        only_selection = false;
                    }
                    ContextSource::LocalRag { optional, .. } => {
                        u.rag = true;
                        if !optional {
                            only_selection = false;
                        }
                    }
                }
            }
            if text::var_names(&prompt.user).iter().chain(text::var_names(&prompt.system).iter()).any(|v| v == "selection") {
                u.selection = true;
            }
            if only_selection && u.selection {
                u.requires_selection = true;
            }
            u.ready &= cfg
                .resolve_llm_profile_id(profile_id.as_deref())
                .is_some_and(|id| cfg.llm_chain(&id).iter().any(|(_, p)| p.configured()));
        }
        ActionSpec::McpTool { server_id, tool_name, arguments } => {
            let json = serde_json::to_string(arguments).unwrap_or_default();
            let names = text::var_names(&json);
            if names.iter().any(|v| v == "input.content") {
                u.selection = true;
                u.page = true;
            }
            if names.iter().any(|v| v == "selection") {
                u.selection = true;
            }
            u.ready &= cfg
                .profiles
                .mcp_servers
                .get(server_id)
                .is_some_and(|s| s.configured() && s.tool_allowed(tool_name));
        }
        ActionSpec::Pipeline { steps } => {
            for s in steps {
                if let Some(sub) = cfg.action(&s.action_id) {
                    uses_of(cfg, sub, u);
                }
            }
        }
    }
}

fn describe(cfg: &BiwaConfig, a: &ActionDef) -> ActionInfo {
    let mut u = Uses { ready: true, ..Default::default() };
    uses_of(cfg, a, &mut u);
    let confirms = a.guardrail.confirm_before_run
        || match &a.spec {
            ActionSpec::Pipeline { steps } => steps
                .iter()
                .filter_map(|s| cfg.action(&s.action_id))
                .any(|s| s.guardrail.confirm_before_run),
            _ => false,
        };
    // パイプラインは「材料が選んだ文字だけ」の判定を手順ごとにしない（最初の手順に任せる）
    let requires_selection = u.requires_selection && !matches!(a.spec, ActionSpec::Pipeline { .. });
    ActionInfo {
        id: a.id.clone(),
        label: a.display_label(),
        icon: a.icon.clone(),
        kind: a.spec.kind().to_owned(),
        output_mode: if a.output.mode == OutputMode::PipeOnly { OutputMode::Toast } else { a.output.mode }
            .as_str()
            .to_owned(),
        initial_state: a.output.initial_state.map(|s| s.as_str().to_owned()),
        allow_followup: a.output.allow_followup,
        success_text: a.display_success_text(),
        requires_selection,
        uses_selection: u.selection,
        uses_page: u.page,
        tabs_max: u.tabs,
        uses_local_rag: u.rag,
        confirms,
        enabled: cfg.action_enabled(&a.id),
        ready: u.ready,
    }
}

#[cfg(test)]
mod tests;
