// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 設定の保存・読み込み・取り込み・書き出し。

use biwa_i18n::tr;
use std::collections::HashSet;
use std::path::Path;
use std::sync::OnceLock;

use indexmap::IndexMap;
use regex::Regex;
use serde::Deserialize;

use crate::config::{
    ActionDef, ActionSpec, BUILTIN_ACTION_IDS, BiwaConfig, ConfigIssues, Preset, Profiles, SCHEMA_VERSION, Triggers,
    explain_json_error,
};

/// 取り込める JSON の大きさの上限。
pub const MAX_IMPORT_BYTES: usize = 1024 * 1024;

/// 一時ファイルに書いてから置き換える（途中で落ちても壊れたファイルを残さない）。
pub fn write_atomic(path: &Path, data: &[u8]) -> std::io::Result<()> {
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension("tmp");
    std::fs::write(&tmp, data)?;
    std::fs::rename(&tmp, path)
}

/// 取り込みの結果。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ImportReport {
    pub added: u32,
    pub replaced: u32,
    pub skipped: u32,
    pub warnings: Vec<String>,
    /// 取り込んだ接続先が使う鍵の参照名（鍵は入っていないので、設定画面で入れてもらう）。
    pub secret_refs: Vec<String>,
}

/// 取り込み用（全部の項目を省略できる。知らない項目は弾く）。
#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
struct ConfigPatch {
    #[serde(default)]
    schema_version: Option<u32>,
    #[serde(default)]
    active_preset_id: Option<String>,
    #[serde(default)]
    default_llm_profile_id: Option<String>,
    #[serde(default)]
    presets: IndexMap<String, Preset>,
    #[serde(default)]
    profiles: Option<Profiles>,
    #[serde(default)]
    actions: Vec<ActionDef>,
    #[serde(default)]
    triggers: Option<Triggers>,
}

fn secret_like_re() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(
            r"(?i)\b(?:sk-(?:ant-|proj-)?[a-z0-9_\-]{16,}|AIza[0-9a-z_\-]{30,}|gh[pousr]_[a-z0-9]{30,}|xox[abprs]-[a-z0-9\-]{10,}|bearer\s+[a-z0-9._~+/\-]{16,}=*)",
        )
        .expect("secret regex")
    })
}

/// APIキーらしい文字列が入っていれば、その説明。
pub fn find_secret_like(json: &str) -> Option<String> {
    secret_like_re().find(json).map(|m| {
        let head: String = m.as_str().chars().take(6).collect();
        tr!("ai_import_secret_like", "APIキーのような文字列（%1$s…）が入っています。鍵は設定ファイルに入れられません。消してから取り込んでください", head)
    })
}

/// JSON の中の文字（項目名も）を改行でつないで集める。
fn collect_strings(v: &serde_json::Value, out: &mut String) {
    match v {
        serde_json::Value::String(s) => {
            out.push_str(s);
            out.push('\n');
        }
        serde_json::Value::Array(a) => a.iter().for_each(|x| collect_strings(x, out)),
        serde_json::Value::Object(o) => {
            for (k, x) in o {
                out.push_str(k);
                out.push('\n');
                collect_strings(x, out);
            }
        }
        _ => {}
    }
}

/// `json` を今の設定へ足す（同じ ID は置き換え）。検査に通らなければ今の設定はそのまま。
/// 鍵の送り先の見分け（サービスの種類・方式・ホスト・ポート）。アドレスが空なら種類の既定の送り先。
fn service_key(kind: &str, endpoint: &str) -> String {
    match reqwest::Url::parse(endpoint.trim()) {
        Ok(u) => format!(
            "{kind}|{}://{}:{}",
            u.scheme(),
            u.host_str().unwrap_or("").to_ascii_lowercase(),
            u.port_or_known_default().unwrap_or(0)
        ),
        Err(_) => format!("{kind}|{}", endpoint.trim()),
    }
}

/// 鍵 `r` を、今の設定で `target` 以外の送り先が使っているか。
/// 取り込んだファイルで「自分の鍵を知らないサーバーへ送らせる」ことを防ぐ。
fn key_used_elsewhere(current: &BiwaConfig, r: &str, target: &str) -> bool {
    let llm = current
        .profiles
        .llm
        .values()
        .filter(|p| p.secret_ref.as_deref() == Some(r))
        .map(|p| service_key(&format!("{:?}", p.provider), &p.endpoint));
    let mcp = current
        .profiles
        .mcp_servers
        .values()
        .filter(|s| s.secret_ref.as_deref() == Some(r))
        .map(|s| service_key("mcp", &s.endpoint));
    llm.chain(mcp).any(|k| k != target)
}

pub fn merge_import(current: &BiwaConfig, json: &str) -> Result<(BiwaConfig, ImportReport), ConfigIssues> {
    if json.len() > MAX_IMPORT_BYTES {
        return Err(ConfigIssues(vec![tr!(
            "ai_import_too_large",
            "ファイルが大きすぎます（1MBまで）"
        )]));
    }
    if json.trim().is_empty() {
        return Err(ConfigIssues(vec![tr!("ai_import_empty", "中身が空です")]));
    }
    if let Some(m) = find_secret_like(json) {
        return Err(ConfigIssues(vec![m]));
    }
    // "sk-..." のような書き方ですり抜けないよう、読み解いた後の文字でも調べる
    if let Ok(v) = serde_json::from_str::<serde_json::Value>(json) {
        let mut all = String::new();
        collect_strings(&v, &mut all);
        if let Some(m) = find_secret_like(&all) {
            return Err(ConfigIssues(vec![m]));
        }
    }
    let patch: ConfigPatch = serde_json::from_str(json).map_err(|e| ConfigIssues(vec![explain_json_error(&e)]))?;
    if let Some(v) = patch.schema_version
        && v != SCHEMA_VERSION
    {
        return Err(ConfigIssues(vec![tr!(
            "ai_cfg_schema_version",
            "schema_version は %1$s だけ読めます（%2$s でした）",
            SCHEMA_VERSION,
            v
        )]));
    }
    if patch.presets.is_empty()
        && patch.profiles.is_none()
        && patch.actions.is_empty()
        && patch.triggers.is_none()
    {
        return Err(ConfigIssues(vec![tr!(
            "ai_import_nothing",
            "取り込めるもの（presets・profiles・actions・triggers）が入っていません"
        )]));
    }

    let mut cfg = current.clone();
    let mut rep = ImportReport::default();

    for (id, p) in patch.presets {
        if cfg.presets.insert(id, p).is_some() {
            rep.replaced += 1;
        } else {
            rep.added += 1;
        }
    }
    if let Some(profiles) = patch.profiles {
        for (id, mut p) in profiles.llm {
            let target = service_key(&format!("{:?}", p.provider), &p.endpoint);
            if let Some(r) = p.secret_ref.clone()
                && key_used_elsewhere(current, &r, &target)
            {
                rep.warnings.push(tr!(
                    "ai_import_llm_key_reuse",
                    "AI の接続先「%1$s」は、今ほかのサービスで使っている鍵「%2$s」を別の送り先へ使おうとしていたので、鍵の指定を外しました（設定画面で入れ直してください）",
                    id,
                    r
                ));
                p.secret_ref = None;
            }
            if let Some(r) = &p.secret_ref {
                rep.secret_refs.push(r.clone());
            }
            if cfg.profiles.llm.insert(id, p).is_some() {
                rep.replaced += 1;
            } else {
                rep.added += 1;
            }
        }
        for (id, mut s) in profiles.mcp_servers {
            let target = service_key("mcp", &s.endpoint);
            if let Some(r) = s.secret_ref.clone()
                && key_used_elsewhere(current, &r, &target)
            {
                rep.warnings.push(tr!(
                    "ai_import_mcp_key_reuse",
                    "外部ツールの接続先「%1$s」は、今ほかのサービスで使っている鍵「%2$s」を別の送り先へ使おうとしていたので、鍵の指定を外しました（設定画面で入れ直してください）",
                    id,
                    r
                ));
                s.secret_ref = None;
            }
            // 指紋は取り込んだファイルを信じず、つないだときの本物の定義から覚え直す
            s.tool_digests.clear();
            if let Some(r) = &s.secret_ref {
                rep.secret_refs.push(r.clone());
            }
            if cfg.profiles.mcp_servers.insert(id, s).is_some() {
                rep.replaced += 1;
            } else {
                rep.added += 1;
            }
        }
    }
    for mut a in patch.actions {
        // 書き出し時に接続先を省いたファイル: 無い接続先は既定へ
        if let ActionSpec::AiPrompt { profile_id, .. } = &mut a.spec
            && let Some(p) = profile_id.as_deref()
            && !cfg.profiles.llm.contains_key(p)
        {
            rep.warnings.push(tr!(
                "ai_import_llm_missing",
                "「%1$s」の AI の接続先「%2$s」が無いので、既定の接続先を使います",
                a.label,
                p
            ));
            *profile_id = None;
        }
        if let ActionSpec::McpTool { server_id, .. } = &a.spec
            && !cfg.profiles.mcp_servers.contains_key(server_id)
        {
            rep.warnings.push(tr!(
                "ai_import_mcp_missing",
                "「%1$s」は外部ツールの接続先「%2$s」が無いので取り込みませんでした",
                a.label,
                server_id
            ));
            rep.skipped += 1;
            continue;
        }
        if let ActionSpec::McpTool { server_id, tool_name, .. } = &a.spec
            && cfg.profiles.mcp_servers.get(server_id).is_some_and(|s| !s.tool_allowed(tool_name))
        {
            rep.warnings.push(tr!(
                "ai_import_tool_not_allowed",
                "「%1$s」のツール「%2$s」は「使ってよいツール」に入っていないため、設定で許可するまで動きません",
                a.label,
                tool_name
            ));
        }
        match cfg.actions.iter_mut().find(|x| x.id == a.id) {
            Some(slot) => {
                *slot = a;
                rep.replaced += 1;
            }
            None => {
                cfg.actions.push(a);
                rep.added += 1;
            }
        }
    }
    if let Some(t) = patch.triggers {
        cfg.triggers = t;
        rep.replaced += 1;
    }
    if let Some(d) = patch.default_llm_profile_id {
        cfg.default_llm_profile_id = Some(d);
    }
    if let Some(a) = patch.active_preset_id {
        cfg.active_preset_id = a;
    }

    rep.skipped += prune_dangling(&mut cfg, &mut rep.warnings);
    rep.warnings.extend(cfg.normalize());
    cfg.validate()?;
    rep.secret_refs.sort();
    rep.secret_refs.dedup();
    Ok((cfg, rep))
}

/// 無いアクションを指す参照を外す（パイプラインの手順が欠けたら、そのパイプラインごと外す）。外した数。
fn prune_dangling(cfg: &mut BiwaConfig, warnings: &mut Vec<String>) -> u32 {
    let mut removed = 0;
    loop {
        let known: HashSet<String> = cfg
            .actions
            .iter()
            .map(|a| a.id.clone())
            .chain(BUILTIN_ACTION_IDS.iter().map(|s| (*s).to_owned()))
            .collect();
        let before = cfg.actions.len();
        cfg.actions.retain(|a| match &a.spec {
            ActionSpec::Pipeline { steps } => {
                let ok = steps.iter().all(|s| known.contains(&s.action_id));
                if !ok {
                    warnings.push(tr!(
                        "ai_import_pipeline_dropped",
                        "「%1$s」は手順のアクションが無いので外しました",
                        a.label
                    ));
                }
                ok
            }
            _ => true,
        });
        removed += (before - cfg.actions.len()) as u32;
        if before == cfg.actions.len() {
            break;
        }
    }
    let known: HashSet<String> = cfg
        .actions
        .iter()
        .map(|a| a.id.clone())
        .chain(BUILTIN_ACTION_IDS.iter().map(|s| (*s).to_owned()))
        .collect();
    let mut dropped = Vec::new();
    for p in cfg.presets.values_mut() {
        p.enabled_action_ids.retain(|e| {
            let ok = e == "*" || known.contains(e);
            if !ok {
                dropped.push(e.clone());
            }
            ok
        });
    }
    if let Some(qc) = cfg.triggers.quick_controls.as_mut().and_then(|q| q.right_edge.as_mut()) {
        for col in &mut qc.columns {
            col.retain(|e| {
                let ok = known.contains(e);
                if !ok {
                    dropped.push(e.clone());
                }
                ok
            });
        }
    }
    if let Some(fb) = cfg.triggers.floating_button.as_mut() {
        for slot in [&mut fb.tap, &mut fb.long_press] {
            if slot.as_ref().is_some_and(|e| !known.contains(e)) {
                dropped.extend(slot.take());
            }
        }
        fb.swipes_6way.retain(|_, e| {
            let ok = known.contains(e);
            if !ok {
                dropped.push(e.clone());
            }
            ok
        });
    }
    dropped.sort();
    dropped.dedup();
    if !dropped.is_empty() {
        warnings.push(tr!(
            "ai_import_dangling_removed",
            "無いアクションをボタン・プリセットから外しました: %1$s",
            dropped.join(", ")
        ));
    }
    removed
}

/// 書き出し用の JSON。`include_profiles` が false なら接続先（アドレス・参照名）を省く。鍵は元から持たない。
pub fn export_json(cfg: &BiwaConfig, include_profiles: bool) -> String {
    let mut c = cfg.clone();
    if !include_profiles {
        c.profiles = Profiles::default();
        c.default_llm_profile_id = None;
    }
    c.to_json()
}
