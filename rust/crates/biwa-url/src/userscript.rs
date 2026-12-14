// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! ユーザースクリプトの見出しを読み、どのページで動かすか決める（Yuzu の UserScript / UrlUtils を写した物）。
//!
//! ```text
//! // ==UserScript==
//! // @name     名前
//! // @include  http://example.com/*     … ワイルドカード（`*` `+` は最短一致、ほかの正規表現の記号はそのまま効く）
//! // @exclude  *://example.com/login*
//! // @match    https://*.example.com/*   … Chrome の書き方に近いもの
//! // @run-at   document-start | document-end | document-idle
//! // @unwrap                             … 関数で包まずに動かす
//! // ==/UserScript==
//! ```
//! `.tld` は「どのトップレベルドメインでも」（`example.tld` → `example.com` / `example.co.jp` など）。

use crate::{compile, is_match, maybe_contains_url_scheme};
use biwa_i18n::tr;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum RunAt {
    Start,
    #[default]
    End,
    Idle,
}

/// 見出しを読んだ結果。
#[derive(Debug, Default)]
pub struct UserScriptHeader {
    pub name: Option<String>,
    pub version: Option<String>,
    pub author: Option<String>,
    pub description: Option<String>,
    pub unwrap: bool,
    pub run_at: RunAt,
    /// 読めた `@include` / `@match`（作った正規表現。画面の一覧に出す）。
    pub include: Vec<String>,
    pub exclude: Vec<String>,
    /// 読めなかった行（確認用）。
    pub warnings: Vec<String>,
    include_re: Vec<fancy_regex::Regex>,
    exclude_re: Vec<fancy_regex::Regex>,
}

impl UserScriptHeader {
    /// スクリプトの本文から見出しを読む。見出しが無ければ空（どのページにも合わない）。
    pub fn parse(data: &str) -> Self {
        let mut h = Self::default();
        let mut lines = data.lines();
        if !lines.next().is_some_and(|l| is_marker(l, "==UserScript==")) {
            h.warnings.push(tr!(
                "us_no_header",
                "見出し（// ==UserScript==）がありません"
            ));
            return h;
        }
        for line in lines {
            match header_field(line) {
                Some((field, value)) => h.read_field(field, value, line),
                None if is_marker(line, "==/UserScript==") => return h,
                None => h
                    .warnings
                    .push(tr!("us_bad_line", "読めない行: %1$s", line)),
            }
        }
        h.warnings.push(tr!(
            "us_no_header_end",
            "見出しの終わり（// ==/UserScript==）がありません"
        ));
        h
    }

    fn read_field(&mut self, field: &str, value: Option<&str>, line: &str) {
        let field = field.to_ascii_lowercase();
        let owned = || value.map(str::to_owned);
        match field.as_str() {
            "name" => self.name = owned(),
            "version" => self.version = owned(),
            "author" => self.author = owned(),
            "description" => self.description = owned(),
            "include" => {
                if let Some(re) = value.map(include_pattern) {
                    self.push(re, true);
                }
            }
            "exclude" => {
                if let Some(re) = value.map(include_pattern) {
                    self.push(re, false);
                }
            }
            "unwrap" => self.unwrap = true,
            "run-at" => {
                self.run_at = match value {
                    Some("document-start") => RunAt::Start,
                    Some("document-idle") => RunAt::Idle,
                    _ => RunAt::End,
                }
            }
            "match" => {
                if let Some(v) = value {
                    self.push(match_pattern(v), true);
                }
            }
            _ => self
                .warnings
                .push(tr!("us_unknown_key", "知らない項目: %1$s", line)),
        }
    }

    fn push(&mut self, re: String, include: bool) {
        match compile(&re) {
            Ok(compiled) => {
                if include {
                    self.include.push(re);
                    self.include_re.push(compiled);
                } else {
                    self.exclude.push(re);
                    self.exclude_re.push(compiled);
                }
            }
            Err(e) => self.warnings.push(tr!(
                "us_bad_pattern",
                "読めないパターン %1$s: %2$s",
                re,
                e.0
            )),
        }
    }

    /// このページで動かすか（`@exclude` のどれかに合えば動かさない。`@include` のどれかに合えば動かす）。
    pub fn matches(&self, url: &str) -> bool {
        !self.exclude_re.iter().any(|re| is_match(re, url))
            && self.include_re.iter().any(|re| is_match(re, url))
    }
}

/// `// ==UserScript==` のような区切りの行か（前後と `//` の後ろの空白は無視、大文字・小文字も無視）。
fn is_marker(line: &str, marker: &str) -> bool {
    line.trim()
        .strip_prefix("//")
        .is_some_and(|rest| rest.trim().eq_ignore_ascii_case(marker))
}

/// `// @項目 値` を (項目, 値) に。値が無ければ None。
fn header_field(line: &str) -> Option<(&str, Option<&str>)> {
    let rest = line.trim_start().strip_prefix("//")?.trim_start().strip_prefix('@')?;
    let end = rest.find(char::is_whitespace).unwrap_or(rest.len());
    let (field, tail) = rest.split_at(end);
    if field.is_empty() {
        return None;
    }
    let value = tail.trim_start();
    // Java の `(?:\s+(.*))?` と同じく、後ろの空白は残す。空白だけなら値なし
    Some((field, (!value.is_empty()).then_some(value)))
}

/// `@include` / `@exclude` の値を正規表現に（Yuzu の makeUrlPattern）。
fn include_pattern(value: &str) -> String {
    let converted = value
        .replace('?', "\\?")
        .replace('.', "\\.")
        .replace('*', ".*?")
        .replace('+', ".+?");
    // `*://` で始まるものはスキームを書いたものとして扱う（Yuzu ではスキームが2つ要る形になり、
    // どのページにも合わなかった）
    let with_scheme = if maybe_contains_url_scheme(&converted) || converted.starts_with(".*?://") {
        format!("^{converted}")
    } else {
        format!("^[A-Za-z0-9_]+://{converted}")
    };
    // スキームを付けてから `.tld` を置き換える（`example.tld/*` のようにスキームを省いた形でも効くように）
    replace_tld(with_scheme)
}

/// `@match` の値を正規表現に（Yuzu の UserScript.readData の match の分）。
fn match_pattern(value: &str) -> String {
    let mut p = value
        .replace('?', "\\?")
        .replace('.', "\\.")
        .replace('*', ".*")
        .replace('+', ".+")
        .replace("://.*\\.", "://[^./\\n]*\\.");
    if let Some(rest) = p.strip_prefix(".*://") {
        p = format!("https?://{rest}");
    }
    replace_tld(format!("^{p}"))
}

/// `scheme://host\.tld/...` の `\.tld` を「どのトップレベルドメインでも」に置き換える（最初の1つ）。
fn replace_tld(p: String) -> String {
    if !p.to_ascii_lowercase().contains(".tld") {
        return p;
    }
    // Yuzu の `^([^:]+://[^/]+)\\.tld(/.*)?$` と同じ
    let Some(sep) = p.find("://") else {
        return p;
    };
    if p[..sep].is_empty() || p[..sep].contains(':') {
        return p;
    }
    let host_end = p[sep + 3..].find('/').map_or(p.len(), |i| sep + 3 + i);
    let host = &p[sep + 3..host_end];
    let Some(base) = host.strip_suffix("\\.tld") else {
        return p;
    };
    if base.is_empty() || p[host_end..].contains('\n') {
        return p;
    }
    format!("{}{base}(.[a-z]{{1,6}}){{1,3}}{}", &p[..sep + 3], &p[host_end..])
}

#[cfg(test)]
mod tests {
    use super::*;

    const SCRIPT: &str = "// ==UserScript==\n\
        // @name        Test  \n\
        // @version 1.0\n\
        // @include     http://example.com/*\n\
        // @include     *://*.example.tld/*\n\
        // @exclude     *://example.com/login*\n\
        // @match       *://*.match.test/a/*\n\
        // @run-at      document-start\n\
        // @unwrap\n\
        // @bogus x\n\
        // ==/UserScript==\n\
        alert(1);";

    #[test]
    fn parses_header() {
        let h = UserScriptHeader::parse(SCRIPT);
        assert_eq!(h.name.as_deref(), Some("Test  "));
        assert_eq!(h.version.as_deref(), Some("1.0"));
        assert_eq!(h.run_at, RunAt::Start);
        assert!(h.unwrap);
        assert_eq!(h.include.len(), 3);
        assert_eq!(h.exclude.len(), 1);
        assert_eq!(h.include[0], "^http://example\\.com/.*?");
        assert_eq!(h.include[2], "^https?://[^./\\n]*\\.match\\.test/a/.*");
        assert_eq!(h.warnings.len(), 1);
    }

    #[test]
    fn matches_pages() {
        let h = UserScriptHeader::parse(SCRIPT);
        assert!(h.matches("http://example.com/top"));
        assert!(!h.matches("http://example.com/login?x"));
        assert!(h.matches("https://www.example.co.jp/"));
        assert!(h.matches("https://www.example.com/x"));
        assert!(h.matches("https://m.match.test/a/b"));
        assert!(!h.matches("https://m.match.test/b/"));
        assert!(!h.matches("https://other.test/"));
    }

    #[test]
    fn missing_header_matches_nothing() {
        let h = UserScriptHeader::parse("alert(1)");
        assert!(h.name.is_none());
        assert!(!h.matches("https://example.com/"));
        let h = UserScriptHeader::parse("  //  ==userscript==  \n// @include *\n");
        assert_eq!(h.include.len(), 1);
        assert!(h.matches("https://any.test/"));
        assert_eq!(h.warnings.len(), 1);
    }

    #[test]
    fn tld() {
        assert_eq!(replace_tld("^https?://www\\.google\\.tld/.*".into()), "^https?://www\\.google(.[a-z]{1,6}){1,3}/.*");
        assert_eq!(replace_tld("^x\\.tld".into()), "^x\\.tld");
        let h = UserScriptHeader::parse("// ==UserScript==\n// @include example.tld/*\n// ==/UserScript==");
        assert!(h.matches("https://example.co.jp/a"));
    }
}
