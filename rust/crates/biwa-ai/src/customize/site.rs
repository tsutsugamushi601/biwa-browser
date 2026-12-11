// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! サイト別の見た目（CSS）とスクリプトの保存と、ページへ差し込む JS の組み立て。
//! 保存は `data_dir/ai/site_rules.json`。読み込むたびに検査し直し、通らない物は捨てる。

use biwa_i18n::tr;
use serde::{Deserialize, Serialize};

use super::check::{self, SitePattern};

/// 保存できる数の上限（見た目とスクリプトの合計）。
pub const MAX_RULES: usize = 100;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RunAt {
    /// 読み込みの始め（ページの部品ができる前）。
    DocumentStart,
    /// 読み込みの終わり。
    #[default]
    DocumentEnd,
}

impl RunAt {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::DocumentStart => "document_start",
            Self::DocumentEnd => "document_end",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SiteStyle {
    pub id: String,
    pub label: String,
    pub matches: Vec<String>,
    pub css: String,
    #[serde(default = "yes")]
    pub enabled: bool,
    /// 追加した時刻（UNIX 秒）。
    #[serde(default)]
    pub added_at: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SiteScript {
    pub id: String,
    pub label: String,
    pub matches: Vec<String>,
    #[serde(default)]
    pub run_at: RunAt,
    pub js: String,
    #[serde(default = "yes")]
    pub enabled: bool,
    #[serde(default)]
    pub added_at: u64,
}

fn yes() -> bool {
    true
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SiteRules {
    #[serde(default)]
    pub styles: Vec<SiteStyle>,
    #[serde(default)]
    pub scripts: Vec<SiteScript>,
}

impl SiteRules {
    pub fn len(&self) -> usize {
        self.styles.len() + self.scripts.len()
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }

    pub fn contains_id(&self, id: &str) -> bool {
        self.styles.iter().any(|s| s.id == id) || self.scripts.iter().any(|s| s.id == id)
    }

    pub fn label_of(&self, id: &str) -> Option<&str> {
        self.styles
            .iter()
            .find(|s| s.id == id)
            .map(|s| s.label.as_str())
            .or_else(|| self.scripts.iter().find(|s| s.id == id).map(|s| s.label.as_str()))
    }

    /// 1つずつ検査する。通らない物の説明を返す（空なら全部よい）。
    pub fn problems(&self) -> Vec<String> {
        let mut v = Vec::new();
        let mut risk = check::Assessment::new();
        for s in &self.styles {
            let what = tr!("cz_what_style_named", "見た目「%1$s」", s.label);
            if !check::valid_rule_id(&s.id) {
                v.push(tr!(
                    "cz_rule_id_bad",
                    "%1$sの ID「%2$s」の形が正しくありません",
                    what,
                    s.id
                ));
            }
            if let Err(e) = check::check_matches(&what, &s.matches, &mut risk, check::RiskLevel::Medium) {
                v.push(e);
            }
            if let Err(e) = check::check_css(&what, &s.css) {
                v.push(e);
            }
        }
        for s in &self.scripts {
            let what = tr!("cz_what_script_named", "スクリプト「%1$s」", s.label);
            if !check::valid_rule_id(&s.id) {
                v.push(tr!(
                    "cz_rule_id_bad",
                    "%1$sの ID「%2$s」の形が正しくありません",
                    what,
                    s.id
                ));
            }
            if let Err(e) = check::check_matches(&what, &s.matches, &mut risk, check::RiskLevel::Medium) {
                v.push(e);
            }
            if let Err(e) = check::check_js(&what, &s.js) {
                v.push(e);
            }
        }
        if self.len() > MAX_RULES {
            v.push(tr!(
                "cz_site_rules_max",
                "サイト別の見た目・スクリプトは合わせて %1$s 個までです",
                MAX_RULES
            ));
        }
        v
    }

    /// 検査に通らない物を外す（ファイルを手で書き換えられた時の守り）。外した物の名前を返す。
    pub fn drop_invalid(&mut self) -> Vec<String> {
        let mut dropped = Vec::new();
        self.styles.retain(|s| {
            let one = SiteRules { styles: vec![s.clone()], scripts: vec![] };
            let ok = one.problems().is_empty();
            if !ok {
                dropped.push(s.label.clone());
            }
            ok
        });
        self.scripts.retain(|s| {
            let one = SiteRules { styles: vec![], scripts: vec![s.clone()] };
            let ok = one.problems().is_empty();
            if !ok {
                dropped.push(s.label.clone());
            }
            ok
        });
        self.styles.truncate(MAX_RULES);
        self.scripts.truncate(MAX_RULES.saturating_sub(self.styles.len()));
        dropped
    }

    /// `url` のページへ差し込む JS。見た目はページの始めと終わりの両方（同じ物を置き換えるので2回でもよい）。
    pub fn injection_for(&self, url: &str) -> SiteInjection {
        let mut out = SiteInjection::default();
        let pats = |m: &[String]| m.iter().filter_map(|x| SitePattern::parse(x).ok()).collect::<Vec<_>>();
        let css: Vec<&str> = self
            .styles
            .iter()
            .filter(|s| s.enabled && check::url_matches(&pats(&s.matches), url))
            .map(|s| s.css.as_str())
            .collect();
        if !css.is_empty() {
            let js = style_js(&css.join("\n"));
            out.start_js.push(js.clone());
            out.end_js.push(js);
        }
        for s in self.scripts.iter().filter(|s| s.enabled && check::url_matches(&pats(&s.matches), url)) {
            let js = script_js(&s.id, &s.js);
            match s.run_at {
                RunAt::DocumentStart => out.start_js.push(js),
                RunAt::DocumentEnd => out.end_js.push(js),
            }
        }
        out
    }
}

/// ページへ差し込む JS（WebView の evaluateJavascript でそのまま動かす）。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SiteInjection {
    pub start_js: Vec<String>,
    pub end_js: Vec<String>,
}

fn js_string(s: &str) -> String {
    // JSON の文字列は JS の文字列としても読める。U+2028/2029 も serde_json が逃がす。
    serde_json::to_string(s).unwrap_or_else(|_| "\"\"".into())
}

/// 見た目: 1つの <style> にまとめて入れる（何度呼んでも1つ）。
fn style_js(css: &str) -> String {
    format!(
        "(function(){{try{{var d=document,id='biwa-ai-site-style',s=d.getElementById(id);\
if(!s){{s=d.createElement('style');s.id=id;(d.head||d.documentElement).appendChild(s);}}\
s.textContent={};}}catch(e){{}}}})();",
        js_string(css)
    )
}

/// 外と通じる名前を、スクリプトの中では使えないように覆う（検査に加えた2つ目の守り。完全な隔離ではない）。
const SHADOWED: &str = "fetch,XMLHttpRequest,WebSocket,EventSource,RTCPeerConnection,WebTransport,\
localStorage,sessionStorage,indexedDB,caches,cookieStore,Image,Audio,open,opener,postMessage,importScripts,\
Worker,SharedWorker";

/// 中は strict モード（this がページ全体を指さない）。
fn script_js(id: &str, js: &str) -> String {
    format!(
        "(function({SHADOWED}){{try{{(function(){{'use strict';\n{js}\n}})();}}catch(e){{console.warn('biwa site script',{},e);}}}})();",
        js_string(id)
    )
}
