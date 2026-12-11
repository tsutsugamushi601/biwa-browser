// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 提案の機械検査: 危ない書き方（スクリプト・CSS）、対象サイトの形と広さ、リスクの等級。
//!
//! 文字の並びで調べるのは「入口の守り」。すり抜ける書き方が無いとは言えないので、
//! 最後の守りは「中身を見せて人が承認する」「いつでも元に戻せる」こと（[`super`]）。
//! そのためスクリプトは「ページの中の部品を隠す・並べ替える・文字を変える」に要る書き方だけを許す
//! 狭い作りにしている（名前の組み立て `x[k]`・大事な部品の別名・外を読み込む部品の作成は使えない）。

use biwa_i18n::tr;
use std::collections::BTreeSet;
use std::sync::OnceLock;

use regex::Regex;

pub const MAX_JS_BYTES: usize = 32 * 1024;
pub const MAX_CSS_BYTES: usize = 16 * 1024;
/// これより多くのサイトに効く物は「広い」とみなす。
const MANY_SITES: usize = 3;

/// その下の名前を1つのサイトと数えない名前（地域の共通部分や、誰でも借りられる名前）。
/// 公開サフィックス一覧の全部ではないので、載っていない物は「ふつうのサイト」と数える（人の確認が最後の守り）。
const SHARED_SUFFIXES: &[&str] = &[
    // 地域・組織の共通部分
    "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp", "ed.jp", "lg.jp", "gr.jp", "ad.jp", "co.uk", "org.uk", "ac.uk",
    "gov.uk", "me.uk", "com.au", "net.au", "org.au", "edu.au", "com.br", "co.kr", "or.kr", "com.cn", "net.cn",
    "com.tw", "com.hk", "co.nz", "co.in", "co.za", "com.sg", "com.my", "co.th", "co.id", "com.mx", "com.ar",
    "com.tr", "co.il", "com.ua", "com.vn", "com.ph",
    // 誰でも借りられる名前
    "github.io", "gitlab.io", "blogspot.com", "blogspot.jp", "appspot.com", "herokuapp.com", "vercel.app",
    "netlify.app", "pages.dev", "workers.dev", "web.app", "firebaseapp.com", "azurewebsites.net",
    "cloudfront.net", "amazonaws.com", "s3.amazonaws.com", "onrender.com", "fly.dev", "glitch.me", "repl.co",
    "wordpress.com", "tumblr.com", "wixsite.com", "weebly.com", "notion.site", "substack.com", "hatenablog.com",
    "hatenablog.jp", "fc2.com", "jimdofree.com", "jimdo.com", "ngrok.io", "ngrok-free.app", "trycloudflare.com",
];

// ---------------------------------------------------------------------------
// リスクの等級

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RiskLevel {
    /// ボタンの割り当て替え・読むだけの AI ボタン。
    Low,
    /// 外部ツールへの送信・パイプライン・特定サイトの見た目やスクリプト。
    Medium,
    /// 多くのサイト・全サイトに効くスクリプトや見た目、消す操作を含む物。
    High,
}

impl RiskLevel {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Low => "low",
            Self::Medium => "medium",
            Self::High => "high",
        }
    }

    /// 画面に見せる名前（端末の言語）。
    pub fn label_ja(self) -> String {
        match self {
            Self::Low => tr!("ai_risk_level_low", "低"),
            Self::Medium => tr!("ai_risk_level_medium", "中"),
            Self::High => tr!("ai_risk_level_high", "高"),
        }
    }
}

/// 等級と、その理由（画面にそのまま出す）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Assessment {
    pub level: RiskLevel,
    pub reasons: Vec<String>,
}

impl Assessment {
    pub fn new() -> Self {
        Self { level: RiskLevel::Low, reasons: Vec::new() }
    }

    pub fn raise(&mut self, level: RiskLevel, reason: impl Into<String>) {
        self.level = self.level.max(level);
        let r = reason.into();
        if !self.reasons.contains(&r) {
            self.reasons.push(r);
        }
    }
}

impl Default for Assessment {
    fn default() -> Self {
        Self::new()
    }
}

// ---------------------------------------------------------------------------
// 対象サイト

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SchemeRule {
    Any,
    Http,
    Https,
}

/// 対象サイトの1つ。
/// - `example.com` … example.com と www.example.com
/// - `*.example.com` … example.com とその下の名前すべて
/// - `https://example.com:8443/news/*` … https だけ・8443 番だけ・/news/ で始まるパスだけ
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SitePattern {
    /// 全サイト（`*`・`*://*/*`・`<all_urls>`）。
    pub any_host: bool,
    pub host: String,
    /// `*.` を付けた（下の名前すべて）。
    pub subdomains: bool,
    pub scheme: SchemeRule,
    pub port: Option<u16>,
    /// 「/」で始まるパスの頭（空なら全部）。
    pub path_prefix: String,
}

impl SitePattern {
    pub fn parse(raw: &str) -> Result<Self, String> {
        let t = raw.trim();
        if t.is_empty() {
            return Err(tr!("cz_site_empty_item", "対象サイトに空の項目があります"));
        }
        if t.len() > 300 {
            return Err(tr!("cz_site_too_long", "対象サイトの書き方が長すぎます"));
        }
        let all = |scheme, path_prefix| Self {
            any_host: true,
            host: String::new(),
            subdomains: true,
            scheme,
            port: None,
            path_prefix,
        };
        if t == "*" || t == "<all_urls>" {
            return Ok(all(SchemeRule::Any, String::new()));
        }
        let (scheme, rest) = match t.split_once("://") {
            Some((s, rest)) => match s.to_ascii_lowercase().as_str() {
                "*" => (SchemeRule::Any, rest),
                "http" => (SchemeRule::Http, rest),
                "https" => (SchemeRule::Https, rest),
                _ => {
                    return Err(tr!(
                        "cz_site_scheme",
                        "対象サイト「%1$s」は http・https だけ使えます",
                        t
                    ));
                }
            },
            None => (SchemeRule::Any, t),
        };
        let (host_port, path) = match rest.find('/') {
            Some(i) => (&rest[..i], &rest[i..]),
            None => (rest, ""),
        };
        let host_port = host_port.to_ascii_lowercase();
        let (host, port) = match host_port.rsplit_once(':') {
            Some((h, p)) => {
                let port = p.parse::<u16>().map_err(|_| {
                    tr!(
                        "cz_site_port",
                        "対象サイト「%1$s」の番号（:の後ろ）が正しくありません",
                        t
                    )
                })?;
                (h.to_owned(), Some(port))
            }
            None => (host_port, None),
        };
        let path_prefix = path.trim_end_matches('*').to_owned();
        if path_prefix.contains('*') {
            return Err(tr!(
                "cz_site_path_star",
                "対象サイト「%1$s」の「*」はパスの最後にだけ書けます",
                t
            ));
        }
        let path_prefix = if path_prefix == "/" { String::new() } else { path_prefix };
        if host == "*" {
            return Ok(all(scheme, path_prefix));
        }
        let (host, subdomains) = match host.strip_prefix("*.") {
            Some(h) => (h.to_owned(), true),
            None => (host, false),
        };
        if host.contains('*') {
            return Err(tr!(
                "cz_site_host_star",
                "対象サイト「%1$s」の「*」は名前の先頭（*.example.com）にだけ書けます",
                t
            ));
        }
        if !host.is_ascii() {
            return Err(tr!(
                "cz_site_punycode",
                "対象サイト「%1$s」は xn-- で始まる形で書いてください",
                t
            ));
        }
        let ok_chars = host.chars().all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-');
        if host.is_empty() || !ok_chars || host.split('.').any(str::is_empty) {
            return Err(tr!(
                "cz_site_bad_host",
                "対象サイト「%1$s」の名前の形が正しくありません",
                t
            ));
        }
        Ok(Self { any_host: false, host, subdomains, scheme, port, path_prefix })
    }

    /// `host` の終わりに合う、いちばん長い共通の名前。
    fn shared_suffix_of(host: &str) -> Option<&'static str> {
        SHARED_SUFFIXES
            .iter()
            .filter(|s| host == **s || host.strip_suffix(**s).is_some_and(|p| p.ends_with('.')))
            .max_by_key(|s| s.len())
            .copied()
    }

    /// 全サイト、または「com」「co.jp」「github.io」のような多くのサイトに共通の名前。
    pub fn is_broad(&self) -> bool {
        if self.any_host {
            return true;
        }
        if !self.host.contains('.') {
            return self.host != "localhost";
        }
        Self::shared_suffix_of(&self.host) == Some(self.host.as_str())
    }

    /// 1つのサイトとして数える名前（example.co.jp・example.com・me.github.io）。
    pub fn site_key(&self) -> String {
        if self.any_host {
            return "*".into();
        }
        let labels: Vec<&str> = self.host.split('.').collect();
        let suffix_labels = Self::shared_suffix_of(&self.host).map_or(1, |s| s.split('.').count());
        let keep = (suffix_labels + 1).min(labels.len());
        labels[labels.len() - keep..].join(".")
    }

    pub fn matches(&self, scheme: &str, host: &str, port: u16, path: &str) -> bool {
        let scheme_ok = match self.scheme {
            SchemeRule::Any => true,
            SchemeRule::Http => scheme == "http",
            SchemeRule::Https => scheme == "https",
        };
        let host_ok = self.any_host
            || host == self.host
            || if self.subdomains {
                host.strip_suffix(&self.host).is_some_and(|p| p.ends_with('.'))
            } else {
                host.strip_prefix("www.") == Some(self.host.as_str())
            };
        let port_ok = self.port.is_none_or(|p| p == port);
        scheme_ok && host_ok && port_ok && (self.path_prefix.is_empty() || path.starts_with(&self.path_prefix))
    }
}

/// 対象サイトの一覧を読み、広さを調べる。`what` は「スクリプト「〜」」のような名前。
pub fn check_matches(what: &str, matches: &[String], risk: &mut Assessment, base: RiskLevel) -> Result<Vec<SitePattern>, String> {
    if matches.is_empty() {
        return Err(tr!(
            "cz_matches_empty",
            "%1$sの対象サイトが空です（全サイトにしたいときも、はっきり書く必要があります）",
            what
        ));
    }
    if matches.len() > 20 {
        return Err(tr!(
            "cz_matches_too_many",
            "%1$sの対象サイトが多すぎます（20まで）",
            what
        ));
    }
    let pats = matches.iter().map(|m| SitePattern::parse(m)).collect::<Result<Vec<_>, _>>()?;
    let sites: BTreeSet<String> = pats.iter().map(SitePattern::site_key).collect();
    let shown: Vec<&str> = sites.iter().map(String::as_str).take(4).collect();
    if pats.iter().any(SitePattern::is_broad) {
        risk.raise(
            RiskLevel::High,
            tr!(
                "cz_risk_all_sites",
                "%1$sが全サイト（または多くのサイト）に効きます",
                what
            ),
        );
    } else if sites.len() > MANY_SITES {
        risk.raise(
            RiskLevel::High,
            tr!(
                "cz_risk_many_sites",
                "%1$sが%2$sつのサイトに効きます（%3$s…）",
                what,
                sites.len(),
                shown.join(", ")
            ),
        );
    } else {
        risk.raise(
            base,
            tr!(
                "cz_risk_runs_on",
                "%1$sが %2$s で動きます",
                what,
                shown.join(", ")
            ),
        );
    }
    Ok(pats)
}

/// `url` が対象サイトに合うか（http・https だけ）。
pub fn url_matches(pats: &[SitePattern], url: &str) -> bool {
    let Ok(u) = reqwest::Url::parse(url) else { return false };
    let scheme = u.scheme();
    if !matches!(scheme, "http" | "https") {
        return false;
    }
    let Some(host) = u.host_str() else { return false };
    let host = host.to_ascii_lowercase();
    let port = u.port_or_known_default().unwrap_or(0);
    pats.iter().any(|p| p.matches(scheme, &host, port, u.path()))
}

// ---------------------------------------------------------------------------
// 危ない書き方（文字の並び）

fn compile(rules: &[(&str, &'static str)]) -> Vec<(Regex, &'static str)> {
    rules.iter().map(|(p, why)| (Regex::new(p).expect("customize regex"), *why)).collect()
}

fn js_rules() -> &'static [(Regex, &'static str)] {
    static R: OnceLock<Vec<(Regex, &'static str)>> = OnceLock::new();
    R.get_or_init(|| {
        compile(&[
            (r"\bfetch\b|XMLHttpRequest|WebSocket|EventSource|RTCPeerConnection|WebTransport|sendBeacon", "外との通信"),
            (r"\bimport\b|importScripts|\bWorker\b|SharedWorker|serviceWorker", "外のプログラムの読み込み"),
            (r"\bcookie|cookieStore", "Cookie の読み書き"),
            (r"localStorage|sessionStorage|indexedDB|\bcaches\b", "サイトの保存データの読み書き"),
            (r"\beval\b|\bFunction\b|constructor|set(?:Timeout|Interval)\s*\(\s*['`\x22]", "文字からプログラムを作る書き方"),
            (
                r"document\s*\.\s*write|innerHTML|outerHTML|insertAdjacentHTML|createContextualFragment|DOMParser|srcdoc",
                "HTML の文字を直接差し込む書き方（textContent を使ってください）",
            ),
            (r"\bnew\s+(?:Image|Audio)\b", "画像・音を使って外へ送る書き方"),
            (
                r"\.\s*(?:src|href|action|formAction|srcset|ping|poster|data|codebase|background)\s*=[^=]",
                "読み込み先・移動先の書き換え",
            ),
            (r"setAttribute|setAttributeNS|\battributes\b", "部品の属性の書き換え（classList・textContent を使ってください）"),
            (
                r"location\s*(?:\.\s*(?:href|search|pathname|host|hostname|protocol|port|hash)\s*)?=[^=]|location\s*\.\s*(?:assign|replace)\b",
                "別のページへの移動",
            ),
            (r"\bopen\s*\(|\.\s*open\b|\bsubmit\b|requestSubmit", "新しい画面を開く・フォームを送る"),
            (r"postMessage|opener|contentWindow|contentDocument|defaultView|\bframes\b", "ほかの画面とのやりとり"),
            (
                r"navigator\s*\.\s*(?:credentials|clipboard|geolocation|share|mediaDevices|usb|bluetooth|serial|hid|storage)",
                "端末・アカウントの情報への接続",
            ),
            (
                r"fromCharCode|fromCodePoint|\batob\b|\bbtoa\b|decodeURI|\bunescape\b|\\x[0-9A-Fa-f]{2}|\\u\{?[0-9A-Fa-f]",
                "中身を隠した書き方",
            ),
            (r"\bReflect\b|\bProxy\b|getOwnPropertyDescriptor|__proto__|\bbind\s*\(|\bapply\s*\(|\.\s*call\s*\(", "仕組みの抜け道になる書き方"),
            (
                r"cssText|setProperty|insertRule|styleSheets|adoptedStyleSheets|CSSStyleSheet|replaceSync|\.\s*sheet\b|\.\s*style\s*=[^=]|\.\s*(?:background\w*|listStyle\w*|borderImage\w*|content|cursor|mask\w*|webkitMask\w*|filter|shapeOutside)\s*=[^=]",
                "見た目から外の画像を読み込める書き方（見た目はサイト別の CSS を使ってください）",
            ),
            (
                r"\.\s*(?:tagName|nodeName|localName|head)\b|getRootNode|ownerDocument",
                "見た目の部品を探して書き換える書き方",
            ),
            (r"://|['`\x22]\s*//", "外のアドレス"),
            (r"(?i)url\s*\(|@import|javascript\s*:", "外の画像・CSS・アドレスの読み込み"),
        ])
    })
}

fn css_rules() -> &'static [(Regex, &'static str)] {
    static R: OnceLock<Vec<(Regex, &'static str)>> = OnceLock::new();
    R.get_or_init(|| {
        compile(&[
            (r"(?i)@import", "外の CSS の読み込み"),
            (r"(?i)url\s*\(", "外の画像・フォントの読み込み（data:image だけ使えます）"),
            (r"(?i)image-set\s*\(|\bimage\s*\(|cross-fade\s*\(|\belement\s*\(", "外の画像の読み込み"),
            (r"(?i)expression\s*\(|javascript\s*:|-moz-binding|behavior\s*:", "CSS からプログラムを動かす古い書き方"),
            (r"\\", "「\\」で中身を隠した書き方"),
            (r"(?i)<\s*/?\s*(?:style|script)", "HTML の書き込み"),
            (r"://", "外のアドレス"),
        ])
    })
}

/// 見つかった危ない書き方（最初の1つ）。
fn first_hit(code: &str, rules: &[(Regex, &'static str)]) -> Option<(String, &'static str)> {
    rules.iter().find_map(|(re, why)| {
        re.find(code).map(|m| {
            let hit: String = m.as_str().trim().chars().take(30).collect();
            (hit, *why)
        })
    })
}

// ---------------------------------------------------------------------------
// 危ない書き方（スクリプトの形）

/// 文字列・テンプレート・コメント・正規表現の中身を空白にした写し（位置は同じ）。
/// 閉じていない文字列などがあれば None（読めない物は通さない）。
fn code_only(js: &str) -> Option<(String, Vec<(usize, usize)>)> {
    let b = js.as_bytes();
    let mut out = b.to_vec();
    let mut strs: Vec<(usize, usize)> = Vec::new();
    let blank = |out: &mut Vec<u8>, from: usize, to: usize| {
        for c in &mut out[from..to] {
            if *c != b'\n' {
                *c = b' ';
            }
        }
    };
    // テンプレートの ${ } の中は式なので、その深さを覚える
    let mut tmpl_depth: Vec<usize> = Vec::new();
    let mut brace = 0usize;
    let mut last_sig = b'(';
    let mut i = 0;
    while i < b.len() {
        let c = b[i];
        match c {
            b'\'' | b'"' => {
                let start = i + 1;
                i += 1;
                loop {
                    match b.get(i) {
                        None | Some(b'\n') => return None,
                        Some(b'\\') => i += 2,
                        Some(&q) if q == c => break,
                        _ => i += 1,
                    }
                }
                blank(&mut out, start, i);
                strs.push((start, i));
                last_sig = c;
                i += 1;
            }
            b'`' => {
                // テンプレートの文字の部分（${ で式へ）
                let start = i + 1;
                i += 1;
                loop {
                    match b.get(i) {
                        None => return None,
                        Some(b'\\') => i += 2,
                        Some(b'`') => break,
                        Some(b'$') if b.get(i + 1) == Some(&b'{') => break,
                        _ => i += 1,
                    }
                }
                blank(&mut out, start, i.min(b.len()));
                strs.push((start, i.min(b.len())));
                if b.get(i) == Some(&b'$') {
                    brace += 1;
                    tmpl_depth.push(brace);
                    i += 2;
                    last_sig = b'{';
                } else {
                    last_sig = b'`';
                    i += 1;
                }
            }
            b'}' if tmpl_depth.last() == Some(&brace) => {
                // 式が終わってテンプレートの文字へ戻る
                tmpl_depth.pop();
                brace -= 1;
                let start = i + 1;
                i += 1;
                loop {
                    match b.get(i) {
                        None => return None,
                        Some(b'\\') => i += 2,
                        Some(b'`') => break,
                        Some(b'$') if b.get(i + 1) == Some(&b'{') => break,
                        _ => i += 1,
                    }
                }
                blank(&mut out, start, i.min(b.len()));
                strs.push((start, i.min(b.len())));
                if b.get(i) == Some(&b'$') {
                    brace += 1;
                    tmpl_depth.push(brace);
                    i += 2;
                } else {
                    i += 1;
                }
                last_sig = b'`';
            }
            b'/' if b.get(i + 1) == Some(&b'/') => {
                let start = i;
                while i < b.len() && b[i] != b'\n' {
                    i += 1;
                }
                blank(&mut out, start, i);
            }
            b'/' if b.get(i + 1) == Some(&b'*') => {
                let start = i;
                let end = js[i + 2..].find("*/")? + i + 4;
                blank(&mut out, start, end);
                i = end;
            }
            b'/' if b"(,=:[!&|?{};+-*%<>~^".contains(&last_sig) => {
                // 正規表現
                let start = i + 1;
                i += 1;
                let mut class = false;
                loop {
                    match b.get(i) {
                        None | Some(b'\n') => return None,
                        Some(b'\\') => i += 2,
                        Some(b'[') => {
                            class = true;
                            i += 1;
                        }
                        Some(b']') => {
                            class = false;
                            i += 1;
                        }
                        Some(b'/') if !class => break,
                        _ => i += 1,
                    }
                }
                blank(&mut out, start, i);
                i += 1;
                last_sig = b'/';
            }
            _ => {
                if c == b'{' {
                    brace += 1;
                } else if c == b'}' {
                    brace = brace.saturating_sub(1);
                }
                if !c.is_ascii_whitespace() {
                    last_sig = if c.is_ascii_alphanumeric() || c == b'_' || c == b'$' { b'a' } else { c };
                }
                i += 1;
            }
        }
    }
    String::from_utf8(out).ok().map(|s| (s, strs))
}

/// 作ってよい部品（外を読み込まない物だけ）。
const ALLOWED_TAGS: &[&str] = &[
    "div", "span", "p", "b", "strong", "em", "i", "u", "small", "mark", "ul", "ol", "li", "section", "label", "br",
    "hr", "h1", "h2", "h3", "h4", "h5", "h6", "details", "summary", "table", "thead", "tbody", "tr", "td", "th",
    "button", "code", "pre", "blockquote",
];

fn shape_hit(js: &str) -> Result<(), String> {
    let (code, strs) = code_only(js).ok_or_else(|| {
        tr!(
            "cz_js_unclosed",
            "閉じていない文字列・コメントがあり、読めません"
        )
    })?;
    let cb = code.as_bytes();

    // 0. 文字列の中で style を探す（<style> 部品を探して中身を書き換える書き方を止める）
    static STYLE: OnceLock<Regex> = OnceLock::new();
    let style = STYLE.get_or_init(|| Regex::new(r"(?i)\bstyle\b").expect("style regex"));
    if strs
        .iter()
        .any(|&(a, b)| js.get(a..b).is_some_and(|s| style.is_match(s)))
    {
        return Err(tr!(
            "cz_js_style_lookup",
            "見た目の部品（style）を探して書き換える書き方（見た目はサイト別の CSS を使ってください）"
        ));
    }
    let next_sig = |from: usize| cb[from..].iter().position(|c| !c.is_ascii_whitespace()).map(|p| from + p);
    let prev_sig = |to: usize| cb[..to].iter().rposition(|c| !c.is_ascii_whitespace());

    // 1. x[...] は数字だけ（名前を組み立てて呼ぶ書き方を止める）
    static IDX: OnceLock<Regex> = OnceLock::new();
    let idx = IDX.get_or_init(|| Regex::new(r"[\w$)\]]\s*\[").expect("idx regex"));
    for m in idx.find_iter(&code) {
        let rest = code[m.end()..].trim_start();
        let digits = rest.bytes().take_while(u8::is_ascii_digit).count();
        if digits == 0 || !rest[digits..].trim_start().starts_with(']') {
            let at: String = js[m.start()..].chars().take(20).collect();
            return Err(tr!(
                "cz_js_computed_name",
                "名前を組み立てて呼ぶ書き方（[ ] の中は数字だけ使えます）（「%1$s」）",
                at.trim()
            ));
        }
    }

    // 2. 大事な部品は「名前.何か」の形でだけ使う（別の名前に移さない）
    static WORD: OnceLock<Regex> = OnceLock::new();
    let word = WORD.get_or_init(|| Regex::new(r"\b(?:window|globalThis|self|document|navigator|location)\b").expect("word regex"));
    for m in word.find_iter(&code) {
        let is_property = prev_sig(m.start()).is_some_and(|p| cb[p] == b'.');
        let used_as_object = next_sig(m.end()).is_some_and(|p| cb[p] == b'.');
        if !is_property && !used_as_object {
            return Err(tr!(
                "cz_js_alias_global",
                "大事な部品「%1$s」を別の名前に移す・そのまま渡す書き方",
                m.as_str()
            ));
        }
    }

    // 3. this（呼び出し方によってはページ全体を指す）
    static THIS: OnceLock<Regex> = OnceLock::new();
    if THIS
        .get_or_init(|| Regex::new(r"\bthis\b").expect("this regex"))
        .is_match(&code)
    {
        return Err(tr!(
            "cz_js_this",
            "this を使う書き方（引数の部品を使ってください）"
        ));
    }

    // 4. 部品を作るのは決まった種類だけ（外を読み込む部品は作らない）
    static CREATE: OnceLock<Regex> = OnceLock::new();
    let create = CREATE.get_or_init(|| Regex::new(r"createElement(NS)?\s*\(").expect("create regex"));
    for m in create.find_iter(&code) {
        let lit = js[m.end()..].trim_start();
        let tag = lit
            .strip_prefix(['\'', '"'])
            .and_then(|s| s.split_once(['\'', '"']))
            .map(|(t, _)| t.trim().to_ascii_lowercase());
        let ok = !m.as_str().contains("NS") && tag.as_deref().is_some_and(|t| ALLOWED_TAGS.contains(&t));
        if !ok {
            let at: String = js[m.start()..].chars().take(30).collect();
            return Err(tr!(
                "cz_js_bad_element",
                "作れない部品（%1$s など）（「%2$s」）",
                ALLOWED_TAGS[..6].join(", "),
                at.trim()
            ));
        }
    }
    Ok(())
}

/// スクリプトの検査。危なければ理由。
pub fn check_js(what: &str, js: &str) -> Result<(), String> {
    if js.trim().is_empty() {
        return Err(tr!("cz_empty", "%1$sの中身が空です", what));
    }
    if js.len() > MAX_JS_BYTES {
        return Err(tr!(
            "cz_js_too_large",
            "%1$sが大きすぎます（32KBまで）",
            what
        ));
    }
    if js.contains('\0') {
        return Err(tr!("cz_js_nul", "%1$sに読めない文字が入っています", what));
    }
    if let Some((hit, why)) = first_hit(js, js_rules()) {
        return Err(tr!(
            "cz_forbidden_at",
            "%1$sに使えない書き方があります: %2$s（「%3$s」）",
            what,
            why_text(why),
            hit
        ));
    }
    shape_hit(js).map_err(|why| {
        tr!(
            "cz_forbidden",
            "%1$sに使えない書き方があります: %2$s",
            what,
            why
        )
    })
}

/// `url(data:image/...)` だけは許すので、先に取り除いてから調べる。
fn strip_data_images(css: &str) -> String {
    static RE: OnceLock<Regex> = OnceLock::new();
    let re = RE.get_or_init(|| {
        Regex::new(r#"(?i)url\(\s*(?:"data:image/[a-z0-9.+-]+[;,][^"\\]*"|'data:image/[a-z0-9.+-]+[;,][^'\\]*'|data:image/[a-z0-9.+-]+[;,][^)'"\\\s]*)\s*\)"#)
            .expect("data url regex")
    });
    re.replace_all(css, "none").into_owned()
}

pub fn check_css(what: &str, css: &str) -> Result<(), String> {
    if css.trim().is_empty() {
        return Err(tr!("cz_empty", "%1$sの中身が空です", what));
    }
    if css.len() > MAX_CSS_BYTES {
        return Err(tr!(
            "cz_css_too_large",
            "%1$sが大きすぎます（16KBまで）",
            what
        ));
    }
    let rest = strip_data_images(css);
    match first_hit(&rest, css_rules()) {
        Some((hit, why)) => Err(tr!(
            "cz_forbidden_at",
            "%1$sに使えない書き方があります: %2$s（「%3$s」）",
            what,
            why_text(why),
            hit
        )),
        None => Ok(()),
    }
}

/// 規則の表の理由（日本語のまま照らし合わせに使う）を、画面に見せる文にする。
/// 表そのもの（どの書き方を止めるか）は変えない。
fn why_text(why: &str) -> String {
    match why {
        "外との通信" => tr!("cz_why_network", "外との通信"),
        "外のプログラムの読み込み" => {
            tr!("cz_why_load_program", "外のプログラムの読み込み")
        }
        "Cookie の読み書き" => tr!("cz_why_cookie", "Cookie の読み書き"),
        "サイトの保存データの読み書き" => {
            tr!("cz_why_storage", "サイトの保存データの読み書き")
        }
        "文字からプログラムを作る書き方" => {
            tr!("cz_why_eval", "文字からプログラムを作る書き方")
        }
        "HTML の文字を直接差し込む書き方（textContent を使ってください）" => {
            tr!(
                "cz_why_html_inject",
                "HTML の文字を直接差し込む書き方（textContent を使ってください）"
            )
        }
        "画像・音を使って外へ送る書き方" => {
            tr!("cz_why_beacon_media", "画像・音を使って外へ送る書き方")
        }
        "読み込み先・移動先の書き換え" => {
            tr!("cz_why_set_url", "読み込み先・移動先の書き換え")
        }
        "部品の属性の書き換え（classList・textContent を使ってください）" => {
            tr!(
                "cz_why_set_attribute",
                "部品の属性の書き換え（classList・textContent を使ってください）"
            )
        }
        "別のページへの移動" => tr!("cz_why_navigate", "別のページへの移動"),
        "新しい画面を開く・フォームを送る" => {
            tr!("cz_why_open_submit", "新しい画面を開く・フォームを送る")
        }
        "ほかの画面とのやりとり" => tr!("cz_why_cross_window", "ほかの画面とのやりとり"),
        "端末・アカウントの情報への接続" => {
            tr!("cz_why_device_api", "端末・アカウントの情報への接続")
        }
        "中身を隠した書き方" => tr!("cz_why_obfuscation", "中身を隠した書き方"),
        "仕組みの抜け道になる書き方" => {
            tr!("cz_why_reflection", "仕組みの抜け道になる書き方")
        }
        "見た目から外の画像を読み込める書き方（見た目はサイト別の CSS を使ってください）" =>
        {
            tr!(
                "cz_why_style_js",
                "見た目から外の画像を読み込める書き方（見た目はサイト別の CSS を使ってください）"
            )
        }
        "見た目の部品を探して書き換える書き方" => {
            tr!("cz_why_dom_walk", "見た目の部品を探して書き換える書き方")
        }
        "外のアドレス" => tr!("cz_why_external_url", "外のアドレス"),
        "外の画像・CSS・アドレスの読み込み" => {
            tr!("cz_why_external_load", "外の画像・CSS・アドレスの読み込み")
        }
        "外の CSS の読み込み" => tr!("cz_why_css_import", "外の CSS の読み込み"),
        "外の画像・フォントの読み込み（data:image だけ使えます）" => {
            tr!(
                "cz_why_css_url",
                "外の画像・フォントの読み込み（data:image だけ使えます）"
            )
        }
        "外の画像の読み込み" => tr!("cz_why_css_image", "外の画像の読み込み"),
        "CSS からプログラムを動かす古い書き方" => {
            tr!("cz_why_css_script", "CSS からプログラムを動かす古い書き方")
        }
        "「\\」で中身を隠した書き方" => {
            tr!("cz_why_css_escape", "「\\」で中身を隠した書き方")
        }
        "HTML の書き込み" => tr!("cz_why_css_html", "HTML の書き込み"),
        other => other.to_owned(),
    }
}

/// サイト別の見た目・スクリプトの ID（英小文字・数字・_、1〜64文字）。
pub fn valid_rule_id(id: &str) -> bool {
    !id.is_empty() && id.len() <= 64 && id.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_')
}
