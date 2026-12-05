// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! HTML 浄化と本文抽出。
//!
//! 1. `sanitize`: lol_html で見えない物（script・style・hidden・aria-hidden・
//!    `display:none` など）とコメントを取り除き、文字の中の見えない制御文字
//!    （Unicode Tag `U+E0000..=U+E007F` ほか）を消す。AI へ渡す前の土台。
//! 2. `extract`: 浄化した HTML から dom_smoothie（Readability 方式）で本文を選び、
//!    Markdown（AI・端末内検索用）と読みやすい HTML（リーダーモード用）にする。
//! 3. `text`: 文字単位の区切り（総文字数・続きの位置）と見えない文字の除去。
//! 4. `help`: 内蔵ヘルプの HTML に訳を当てる（画面の中の JavaScript を使わない）。

pub mod bookmark;
pub mod extract;
pub mod help;
pub mod sanitize;
pub mod text;

pub use extract::{Article, extract_article};
pub use sanitize::sanitize_html;
pub use text::{Page, page_chars, strip_invisible};

#[derive(Debug, thiserror::Error)]
pub enum ContentError {
    /// HTML を書き換えられなかった（メモリ上限など）。
    #[error("html rewrite failed: {0}")]
    Rewrite(String),
    /// 本文らしい部分が見つからなかった。
    #[error("no readable content")]
    NotReadable,
    /// HTML が大きすぎる。
    #[error("html too large ({0} bytes)")]
    TooLarge(usize),
}
