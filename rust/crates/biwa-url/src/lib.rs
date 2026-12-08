// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! URL の照合と表示。Kotlin（Yuzu Browser 由来）で書かれていた純粋な処理をここへ移した。
//!
//! - [`pattern`] … 利用者の URL パターン（`*` `?` `#` `+` のワイルドカードか `[正規表現]`）。
//!   サイト別設定（PatternUrl）で、ページを開くたびに当てる。
//! - [`userscript`] … ユーザースクリプトの見出し（`// ==UserScript==`）の読み取りと、対象ページの判定。
//! - [`display`] … 国際化ドメイン（IDN）と %XX の、画面に出すための戻し方・保存のための直し方。
//!
//! 正規表現は fancy-regex（Java の書き方に近く、先読み・後方参照も読める。暴走は回数の上限で止まる）。

pub mod display;
pub mod pattern;
pub mod tracking;
pub mod userscript;

/// 利用者が書いたパターンが読めなかった。
#[derive(Debug, thiserror::Error)]
#[error("パターンを読めません: {0}")]
pub struct PatternError(pub String);

/// 正規表現を作る。`find` で使う（どこかに合えばよい）。
pub(crate) fn compile(re: &str) -> Result<fancy_regex::Regex, PatternError> {
    fancy_regex::Regex::new(re).map_err(|e| PatternError(e.to_string()))
}

/// どこかに合うか。上限を超えるほど時間のかかる照合は「合わない」とみなす。
pub(crate) fn is_match(re: &fancy_regex::Regex, text: &str) -> bool {
    match re.is_match(text) {
        Ok(m) => m,
        Err(e) => {
            tracing::warn!("pattern match aborted: {e}");
            false
        }
    }
}

/// 先頭が `英数字と_の並び` + `:` か（Yuzu の maybeContainsUrlScheme）。
pub fn maybe_contains_url_scheme(s: &str) -> bool {
    let n = s.bytes().take_while(|b| b.is_ascii_alphanumeric() || *b == b'_').count();
    n > 0 && s.as_bytes().get(n) == Some(&b':')
}
