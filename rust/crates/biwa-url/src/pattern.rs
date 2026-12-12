// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 利用者の URL パターン（Yuzu の FastMatcherFactory と WebUtils.makeUrlPatternWithThrow を写した物）。
//!
//! 書き方:
//! - `[正規表現]` … そのまま正規表現（URL のどこかに合えばよい）
//! - それ以外はワイルドカード: `*` 何文字でも、`+` 1文字以上、`?` 1文字、`#` 数字1文字。
//!   `\` を前に置くとその記号そのもの。ほかの記号は文字どおり。
//! - 先頭が `*.` なら「どの下の名前でも」（`*.example.com` → `www.example.com` など）。
//!   `http*://` は `http://` と `https://` の両方。
//! - スキームが無ければ、どのスキームでも合う（`example.com/*` → `https://example.com/...`）。
//!   パターンは URL の先頭から当てる。

use crate::{PatternError, compile, is_match, maybe_contains_url_scheme};

/// 作り終えた URL パターン。
#[derive(Debug)]
pub struct UrlPattern {
    source: String,
    regex: fancy_regex::Regex,
}

impl UrlPattern {
    /// パターンを読む。空なら None、読めなければ Err。
    pub fn new(source: &str) -> Result<Option<Self>, PatternError> {
        let Some(re) = to_regex(source) else {
            return Ok(None);
        };
        Ok(Some(Self {
            source: source.to_owned(),
            regex: compile(&re)?,
        }))
    }

    /// 利用者が書いたままのパターン。
    pub fn source(&self) -> &str {
        &self.source
    }

    /// 作った正規表現（確認用）。
    pub fn regex(&self) -> &str {
        self.regex.as_str()
    }

    pub fn is_match(&self, url: &str) -> bool {
        is_match(&self.regex, url)
    }
}

/// パターンを正規表現の文字にする（空なら None）。
pub fn to_regex(source: &str) -> Option<String> {
    if source.is_empty() {
        return None;
    }
    if source.len() >= 2 && source.starts_with('[') && source.ends_with(']') {
        return Some(source[1..source.len() - 1].to_owned());
    }
    let mut p = wildcard_to_regex(source);
    if p.starts_with(".*\\.") {
        // Yuzu と同じく `.*\` の3文字を「`.` と `/` を含まない並び」に置き換える
        // （残る `.` は任意の1文字。`*.example.com` が `www.example.com` に合う）
        p = format!("{NO_DOT_OR_SLASH}{}", &p[3..]);
    } else if let Some(i) = p.find("://.*\\.") {
        p = format!("{}://{NO_DOT_OR_SLASH}\\.{}", &p[..i], &p[i + "://.*\\.".len()..]);
    }
    if p.len() >= 10
        && let Some(rest) = p.strip_prefix("http.*://")
    {
        p = format!("https?://{rest}");
    }
    // `http*://` は Yuzu ではスキームが2つ要る形になり、どの URL にも合わなかった。スキームとして扱う
    Some(if maybe_contains_url_scheme(&p) || p.starts_with("https?://") {
        format!("^{p}")
    } else {
        format!("^[A-Za-z0-9_]+://{p}")
    })
}

/// Java の `((?![./]).)*` と同じ（`.` と `/` と改行以外の並び）。
const NO_DOT_OR_SLASH: &str = "[^./\\n]*";

/// ワイルドカードを正規表現にする（Yuzu の FastMatcherFactory.fastCompile）。
pub fn wildcard_to_regex(item: &str) -> String {
    let mut out = String::with_capacity(item.len() * 2);
    // `\` の直後の記号を文字そのものにするとき、ここまで戻して書き直す
    let mut mark = 0;
    let mut escape = false;
    for c in item.chars() {
        match c {
            '#' | '?' | '*' | '+' if escape => {
                out.truncate(mark);
                out.push(c);
            }
            '#' => out.push_str("[0-9]"),
            '?' => out.push('.'),
            '*' => out.push_str(".*"),
            '+' => out.push_str(".+"),
            '\\' => {
                escape = true;
                out.push('\\');
                mark = out.len();
                out.push('\\');
                continue;
            }
            '.' | '^' | '$' | '|' | '(' | ')' | '{' | '}' | '[' | ']' => {
                out.push('\\');
                out.push(c);
            }
            _ => out.push(c),
        }
        escape = false;
    }
    out
}
