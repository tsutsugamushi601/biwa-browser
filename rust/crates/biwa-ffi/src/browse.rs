// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! ブラウザの細かな判定の窓口（状態を持たないので BiwaRustCore を作らずに呼べる）。
//!
//! - 「広告ブロックしないページ」の照合・利用者の一覧の読み込み・マイニング対策（biwa-adblock）
//! - 利用者の URL パターン・ユーザースクリプトの見出しと対象ページ・URL の表示（biwa-url）
//! - ブックマークの HTML の読み書き・内蔵ヘルプの訳当て（biwa-content）

use std::sync::Arc;

use biwa_adblock::legacy::LegacyMatcher;
use biwa_content::bookmark::{self, BookmarkError, BookmarkNode};
use biwa_url::userscript::{RunAt, UserScriptHeader};

use crate::error::{CoreError, UserFriendlyErrorCode};

// ---- 広告ブロックの古い一覧 ----

/// Yuzu の書式の一覧（「広告ブロックしないページ」など）を、そのままの意味で URL に当てる。
#[derive(Debug, uniffi::Object)]
pub struct LegacyUrlMatcher {
    inner: LegacyMatcher,
}

#[uniffi::export]
impl LegacyUrlMatcher {
    /// 1行1件。読めない行は飛ばす。
    #[uniffi::constructor]
    pub fn new(lines: Vec<String>) -> Arc<Self> {
        Arc::new(Self {
            inner: LegacyMatcher::new(lines.iter().map(String::as_str)),
        })
    }

    /// 合った行（無ければ null）。
    pub fn find(&self, url: String) -> Option<String> {
        self.inner.find(&url).map(str::to_owned)
    }

    /// 読めた行の数。
    pub fn rule_count(&self) -> u32 {
        u32::try_from(self.inner.len()).unwrap_or(u32::MAX)
    }
}

/// 読み込んだ文字を1行1件にする（hosts の `127.0.0.1` / `0.0.0.0` は `h` に）。
#[uniffi::export]
pub fn adblock_decode_lines(text: String, skip_comments: bool) -> Vec<String> {
    biwa_adblock::legacy::decode_lines(&text, skip_comments)
}

/// マイニング対策で止める通信か（`page_url` は出したページ。分からなければ空）。
#[uniffi::export]
pub fn mining_should_block(url: String, page_url: String) -> bool {
    biwa_adblock::mining::should_block(&url, &page_url)
}

/// 「広告ブロックを切ってください」の壁（ページにかぶさる幕）の文言らしいか。
#[uniffi::export]
pub fn adblock_is_wall_text(text: String) -> bool {
    biwa_adblock::wall::is_anti_adblock_wall(&text)
}

// ---- URL パターン ----

/// 利用者の URL パターン（ワイルドカードか `[正規表現]`）。
#[derive(Debug, uniffi::Object)]
pub struct UrlPattern {
    inner: biwa_url::pattern::UrlPattern,
}

#[uniffi::export]
impl UrlPattern {
    pub fn is_match(&self, url: String) -> bool {
        self.inner.is_match(&url)
    }

    pub fn source(&self) -> String {
        self.inner.source().to_owned()
    }
}

/// URL パターンを読む。空なら null。読めなければ InvalidPattern のエラー。
#[uniffi::export]
pub fn url_pattern_compile(source: String) -> Result<Option<Arc<UrlPattern>>, CoreError> {
    match biwa_url::pattern::UrlPattern::new(&source) {
        Ok(p) => Ok(p.map(|inner| Arc::new(UrlPattern { inner }))),
        Err(e) => Err(CoreError::user(
            UserFriendlyErrorCode::InvalidPattern,
            e.to_string(),
            "パターンを直す",
        )),
    }
}

/// 先頭がスキーム（`英数字:`）らしいか。
#[uniffi::export]
pub fn url_has_scheme(url: String) -> bool {
    biwa_url::maybe_contains_url_scheme(&url)
}

// ---- ユーザースクリプト ----

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum UserScriptRunAt {
    Start,
    End,
    Idle,
}

/// ユーザースクリプトの見出しを読んだ結果と、対象ページの判定。
#[derive(Debug, uniffi::Object)]
pub struct UserScriptMeta {
    inner: UserScriptHeader,
}

#[uniffi::export]
impl UserScriptMeta {
    #[uniffi::constructor]
    pub fn parse(data: String) -> Arc<Self> {
        Arc::new(Self {
            inner: UserScriptHeader::parse(&data),
        })
    }

    pub fn name(&self) -> Option<String> {
        self.inner.name.clone()
    }

    pub fn version(&self) -> Option<String> {
        self.inner.version.clone()
    }

    pub fn author(&self) -> Option<String> {
        self.inner.author.clone()
    }

    pub fn description(&self) -> Option<String> {
        self.inner.description.clone()
    }

    pub fn unwrap(&self) -> bool {
        self.inner.unwrap
    }

    pub fn run_at(&self) -> UserScriptRunAt {
        match self.inner.run_at {
            RunAt::Start => UserScriptRunAt::Start,
            RunAt::End => UserScriptRunAt::End,
            RunAt::Idle => UserScriptRunAt::Idle,
        }
    }

    /// 読めた `@include` / `@match`（作った正規表現）。
    pub fn include(&self) -> Vec<String> {
        self.inner.include.clone()
    }

    pub fn exclude(&self) -> Vec<String> {
        self.inner.exclude.clone()
    }

    /// 読めなかった行（確認用）。
    pub fn warnings(&self) -> Vec<String> {
        self.inner.warnings.clone()
    }

    /// このページで動かすか。
    pub fn matches(&self, url: String) -> bool {
        self.inner.matches(&url)
    }
}

// ---- 内蔵ヘルプ ----

/// 内蔵ヘルプ（`biwa://help/`）の HTML に訳を当てる。`translation_json` は端末の言語の訳、
/// `fallback_json` は英語の訳。読めない JSON は空の訳として扱う。
/// `open_id` は開いて見せる項目（URL の `open`）。
#[uniffi::export]
pub fn help_localize_html(
    html: String,
    translation_json: String,
    fallback_json: String,
    open_id: Option<String>,
) -> Result<String, CoreError> {
    Ok(biwa_content::help::localize_help_html(
        &html,
        &translation_json,
        &fallback_json,
        open_id.as_deref(),
    )?)
}

// ---- URL の表示 ----

/// 画面に出す URL（%XX を戻し、国際化ドメインを読める字に。なりすましに使われやすい名前は xn-- のまま）。
#[uniffi::export]
pub fn url_for_display(url: String) -> String {
    biwa_url::display::display_url(&url)
}

/// 画面に出すホスト名（無ければ null）。
#[uniffi::export]
pub fn url_host_for_display(url: String) -> Option<String> {
    biwa_url::display::display_host(&url)
}

/// 保存用の URL（ホスト名を xn-- の形に）。
#[uniffi::export]
pub fn url_to_ascii(url: String) -> String {
    biwa_url::display::to_ascii_url(&url)
}

// ---- ブックマークの HTML ----

/// ブックマーク1件（親の番号つきの平らな一覧で受け渡す。親が先）。
#[derive(Debug, Clone, uniffi::Record)]
pub struct NetscapeBookmark {
    /// 親フォルダの番号（一番上なら null）。
    pub parent: Option<u32>,
    pub title: String,
    /// null ならフォルダ。
    pub url: Option<String>,
    /// 足した日時（Unix 秒）。
    pub add_date: i64,
    /// アイコンの画像（PNG など）。
    pub icon: Option<Vec<u8>>,
}

/// ブックマークの HTML（Netscape 形式）を読む。
#[uniffi::export]
pub fn bookmark_parse_netscape(html: String) -> Result<Vec<NetscapeBookmark>, CoreError> {
    let nodes = bookmark::parse_netscape(&html).map_err(|e| match e {
        BookmarkError::NotNetscape => CoreError::user(
            UserFriendlyErrorCode::ContentNotReadable,
            e.to_string(),
            "ブラウザが書き出した HTML を選ぶ",
        ),
    })?;
    Ok(nodes
        .into_iter()
        .map(|n| NetscapeBookmark {
            parent: n.parent.map(|p| u32::try_from(p).unwrap_or(u32::MAX)),
            title: n.title,
            url: n.url,
            add_date: n.add_date,
            icon: n.icon,
        })
        .collect())
}

/// ブックマークを HTML（Netscape 形式）に書く。
#[uniffi::export]
pub fn bookmark_write_netscape(items: Vec<NetscapeBookmark>) -> String {
    let nodes: Vec<BookmarkNode> = items
        .into_iter()
        .map(|n| BookmarkNode {
            parent: n.parent.map(|p| p as usize),
            title: n.title,
            url: n.url,
            add_date: n.add_date,
            icon: n.icon,
        })
        .collect();
    bookmark::write_netscape(&nodes)
}
