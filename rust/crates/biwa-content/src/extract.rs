// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! dom_smoothie（Readability 方式）による本文抽出。

use dom_smoothie::{Config, Readability, ReadabilityError, TextMode};

use crate::ContentError;
use crate::sanitize::sanitize_html;
use crate::text::{strip_invisible, tidy_markdown};

/// 抽出した記事。
#[derive(Debug, Clone)]
pub struct Article {
    pub title: String,
    pub byline: Option<String>,
    pub site_name: Option<String>,
    pub excerpt: Option<String>,
    pub lang: Option<String>,
    pub published_time: Option<String>,
    /// 本文の Markdown（AI・端末内検索用）。
    pub markdown: String,
    /// 本文の HTML（リーダーモード用。script などは含まない。相対 URL は絶対 URL に直してある）。
    pub html: String,
}

/// 生の HTML から本文を取り出す。`base_url` は http(s) の絶対 URL なら相対リンクの解決に使う。
pub fn extract_article(raw_html: &str, base_url: &str) -> Result<Article, ContentError> {
    let clean = sanitize_html(raw_html)?;
    let url = (base_url.starts_with("http://") || base_url.starts_with("https://")).then_some(base_url);
    let cfg = Config {
        text_mode: TextMode::Markdown,
        // 日本語は1文字の情報量が多いので、本文とみなす下限を英語より下げる
        char_threshold: 250,
        // 浄化で落とし切れなかった「読み上げ専用」の文字なども落とす
        strict_visibility: true,
        // 巨大なページで時間がかかりすぎないように
        max_elements_to_parse: 200_000,
        ..Config::default()
    };
    let mut r = match Readability::new(clean.as_str(), url, Some(cfg.clone())) {
        Ok(r) => r,
        // URL の形が変でも本文は取れる
        Err(ReadabilityError::BadDocumentURL) => Readability::new(clean.as_str(), None, Some(cfg))
            .map_err(|_| ContentError::NotReadable)?,
        Err(_) => return Err(ContentError::NotReadable),
    };
    let a = r.parse().map_err(|e| {
        tracing::debug!("readability: {e}");
        ContentError::NotReadable
    })?;
    let markdown = tidy_markdown(&strip_invisible(&a.text_content));
    // リンク1つだけのような「本文の無いページ」は読めない扱い
    if visible_chars(&markdown) < MIN_TEXT_CHARS {
        return Err(ContentError::NotReadable);
    }
    let clean_opt = |s: Option<String>| {
        s.map(|v| strip_invisible(v.trim()).into_owned())
            .filter(|v| !v.is_empty())
    };
    let site_name = clean_opt(a.site_name);
    Ok(Article {
        title: clean_title(&strip_invisible(a.title.trim()), site_name.as_deref()),
        byline: clean_opt(a.byline),
        site_name,
        excerpt: clean_opt(a.excerpt),
        lang: clean_opt(a.lang),
        published_time: clean_opt(a.published_time),
        markdown,
        html: strip_invisible(&a.content).into_owned(),
    })
}

/// 本文とみなす最低の文字数。
const MIN_TEXT_CHARS: usize = 10;

/// Markdown のうち読める文字の数（リンク先 URL・記号・空白を数えない）。
fn visible_chars(md: &str) -> usize {
    let mut n = 0;
    let mut rest = md;
    while let Some(i) = rest.find("](") {
        n += count_text(&rest[..i]);
        rest = rest[i + 2..].find(')').map_or("", |j| &rest[i + 2 + j + 1..]);
    }
    n + count_text(rest)
}

fn count_text(s: &str) -> usize {
    s.chars()
        .filter(|c| !c.is_whitespace() && !matches!(c, '#' | '*' | '_' | '`' | '[' | ']' | '|' | '-' | '>' | '!'))
        .count()
}

/// 題名の区切り（後ろにサイト名が付く形）。
const TITLE_SEPARATORS: &[&str] = &[" | ", " ｜ ", "｜", " - ", " – ", " — ", " :: ", " « ", " » "];

/// 「記事名 | サイト名」からサイト名を外す。
///
/// dom_smoothie（Readability.js と同じ）は区切りの前が3語以上のときだけ外すが、日本語は
/// 空白で語を区切らないので外れない。後ろがサイト名と同じか、前より短い（30文字まで）なら外す。
fn clean_title(title: &str, site_name: Option<&str>) -> String {
    let found = TITLE_SEPARATORS
        .iter()
        .filter_map(|sep| title.rfind(sep).map(|i| (i, *sep)))
        .max_by_key(|(i, _)| *i);
    let Some((i, sep)) = found else {
        return title.to_owned();
    };
    let head = title[..i].trim();
    let tail = title[i + sep.len()..].trim();
    let (hn, tn) = (head.chars().count(), tail.chars().count());
    let is_site = site_name.is_some_and(|s| s.trim() == tail);
    if !head.is_empty() && (is_site || (hn >= 6 && tn <= 30 && tn < hn)) {
        head.to_owned()
    } else {
        title.to_owned()
    }
}

#[cfg(test)]
mod tests;
