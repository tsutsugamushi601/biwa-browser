// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 内蔵ヘルプ（`biwa://help/`）の訳当て。
//!
//! ヘルプの HTML は `data-i18n="キー"` の付いた空の要素を持ち、文はキーごとの JSON にある。
//! 前は画面の中の JavaScript（i18n.js と jQuery）が当てていたが、今はページを渡す前にここで当てる。
//!
//! キーの選び方（前の i18n.js と同じ）:
//! - 端末の言語の訳に文字があればそれ。
//! - 訳が `null` なら何も当てない（その言語では空のままにする印）。
//! - 訳が無い・空なら英語の訳。それも無ければ要素はそのまま。
//!
//! 訳の文は HTML として入れる（リンクや `<br>` を含む。アプリに同梱した文だけを使う）。
//! 前は要素ごとに読み込まれたので、訳の中のタグの閉じ忘れはその要素の中で閉じていた。
//! ページ全体を一度に作る今は、閉じ忘れが後ろの項目まで広がるので、訳を1つずつ整えてから入れる。
//!
//! 項目を開いて見せるリンク（`browser.html#pattern`）: `#` の後ろはアプリに届かないので、
//! ヘルプの中のリンクを `browser.html?open=pattern#pattern` に書き換え、届いた `open` の
//! `<details id="pattern">` に `open` を付けて開いた形で渡す（前は JavaScript が開いていた）。

use lol_html::html_content::ContentType;
use lol_html::{RewriteStrSettings, element, rewrite_str};
use serde_json::{Map, Value};

use crate::ContentError;

/// 訳の JSON の大きさの上限（同梱の物は数 KB）。
const MAX_JSON_BYTES: usize = 1024 * 1024;
/// ヘルプの HTML の大きさの上限（同梱の物は数 KB）。
const MAX_HTML_BYTES: usize = 1024 * 1024;

/// `html` の `data-i18n` 要素に訳を当てる。`translation_json` は端末の言語、`fallback_json` は英語。
/// JSON が読めないときは空の訳として扱う（ページは英語か空のまま出る）。
/// `open_id` は開いて見せる `<details>` の id（URL の `open`）。
pub fn localize_help_html(
    html: &str,
    translation_json: &str,
    fallback_json: &str,
    open_id: Option<&str>,
) -> Result<String, ContentError> {
    if html.len() > MAX_HTML_BYTES {
        return Err(ContentError::TooLarge(html.len()));
    }
    let translation = parse_map(translation_json);
    let fallback = parse_map(fallback_json);
    let settings =
        RewriteStrSettings::new().append_element_content_handler(element!("[data-i18n]", |el| {
            if let Some(key) = el.get_attribute("data-i18n")
                && let Some(text) = pick(&translation, &fallback, &key)
            {
                el.set_inner_content(&balanced_fragment(text), ContentType::Html);
            }
            Ok(())
        }));
    let translated =
        rewrite_str(html, settings).map_err(|e| ContentError::Rewrite(e.to_string()))?;
    // 訳で入れたリンクにも効くように、訳を当てた後でもう一度通す
    let open_id = open_id.filter(|id| is_fragment_id(id));
    let settings = RewriteStrSettings::new()
        .append_element_content_handler(element!("a[href]", |el| {
            if let Some(href) = el.get_attribute("href")
                && let Some(new_href) = with_open_param(&href)
            {
                el.set_attribute("href", &new_href)?;
            }
            Ok(())
        }))
        .append_element_content_handler(element!("details[id]", |el| {
            if open_id.is_some() && el.get_attribute("id").as_deref() == open_id {
                el.set_attribute("open", "")?;
            }
            Ok(())
        }));
    rewrite_str(&translated, settings).map_err(|e| ContentError::Rewrite(e.to_string()))
}

/// ヘルプの中のリンク `page.html#id`・`#id` を `page.html?open=id#id`・`?open=id#id` にする。
/// ほかのページ（スキーム付き・フォルダ付き・問い合わせ付き）はそのまま。
fn with_open_param(href: &str) -> Option<String> {
    let (page, id) = href.split_once('#')?;
    if !is_fragment_id(id) {
        return None;
    }
    let page_ok = page.is_empty()
        || page.strip_suffix(".html").is_some_and(|name| {
            !name.is_empty() && name.bytes().all(|b| b.is_ascii_lowercase() || b == b'_')
        });
    page_ok.then(|| format!("{page}?open={id}#{id}"))
}

fn is_fragment_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

/// 訳の HTML を1つの断片として読み直し、閉じていないタグを閉じた形にする。
fn balanced_fragment(text: &str) -> String {
    if !text.contains('<') {
        return text.to_string();
    }
    dom_query::Document::fragment(text)
        .html_root()
        .inner_html()
        .to_string()
}

fn parse_map(json: &str) -> Map<String, Value> {
    if json.len() > MAX_JSON_BYTES {
        return Map::new();
    }
    match serde_json::from_str::<Value>(json) {
        Ok(Value::Object(map)) => map,
        _ => Map::new(),
    }
}

fn pick<'a>(
    translation: &'a Map<String, Value>,
    fallback: &'a Map<String, Value>,
    key: &str,
) -> Option<&'a str> {
    match translation.get(key) {
        Some(Value::Null) => None,
        Some(Value::String(s)) if !s.is_empty() => Some(s),
        _ => fallback
            .get(key)
            .and_then(Value::as_str)
            .filter(|s| !s.is_empty()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const PAGE: &str = r#"<h1 class="head" data-i18n="title"></h1><details id="pattern"><summary data-i18n="pattern"></summary><p data-i18n="info"></p></details><p data-i18n="comment"></p><p>固定</p>"#;

    #[test]
    fn translation_wins_and_english_fills_the_gaps() {
        let out = localize_help_html(
            PAGE,
            r#"{"title": "ヘルプ", "pattern": ""}"#,
            r#"{"title": "Help", "pattern": "Pattern", "info": "See <a href=\"browser.html#pattern\">here</a>"}"#,
            None,
        )
        .unwrap();
        assert!(out.contains(r#"<h1 class="head" data-i18n="title">ヘルプ</h1>"#));
        assert!(out.contains(r#"<summary data-i18n="pattern">Pattern</summary>"#));
        assert!(out.contains(
            r#"<p data-i18n="info">See <a href="browser.html?open=pattern#pattern">here</a></p>"#
        ));
        assert!(out.contains("<p>固定</p>"));
        assert!(out.contains(r#"<details id="pattern">"#));
    }

    #[test]
    fn null_in_translation_keeps_the_element_empty() {
        let out = localize_help_html(
            PAGE,
            r#"{"comment": null}"#,
            r#"{"comment": "English"}"#,
            None,
        )
        .unwrap();
        assert!(out.contains(r#"<p data-i18n="comment"></p>"#));
    }

    #[test]
    fn missing_or_broken_json_leaves_the_page_as_is() {
        let out = localize_help_html(PAGE, "{}", "not json", None).unwrap();
        assert_eq!(out, PAGE);
        let out = localize_help_html(PAGE, "[1, 2]", "", None).unwrap();
        assert_eq!(out, PAGE);
    }

    #[test]
    fn non_string_values_fall_back_to_english() {
        let out =
            localize_help_html(PAGE, r#"{"title": 3}"#, r#"{"title": "Help"}"#, None).unwrap();
        assert!(out.contains(">Help</h1>"));
    }

    #[test]
    fn open_id_opens_only_that_details() {
        let page = r#"<details id="a"><summary>A</summary></details><details id="b"><summary>B</summary></details>"#;
        let out = localize_help_html(page, "{}", "{}", Some("b")).unwrap();
        assert!(out.contains(r#"<details id="a">"#));
        assert!(out.contains(r#"<details id="b" open="">"#));
        // id に使えない文字の open は無視する
        let out = localize_help_html(page, "{}", "{}", Some("b\"><script>")).unwrap();
        assert!(!out.contains("open"));
    }

    #[test]
    fn only_help_links_get_the_open_param() {
        assert_eq!(
            with_open_param("browser.html#pattern").as_deref(),
            Some("browser.html?open=pattern#pattern")
        );
        assert_eq!(
            with_open_param("#ad_block").as_deref(),
            Some("?open=ad_block#ad_block")
        );
        assert_eq!(with_open_param("browser.html"), None);
        assert_eq!(with_open_param("https://example.com/a.html#x"), None);
        assert_eq!(with_open_param("../a.html#x"), None);
        assert_eq!(with_open_param("a.html?x=1#y"), None);
        assert_eq!(with_open_param("a.html#bad id"), None);
    }

    #[test]
    fn unclosed_tags_in_a_translation_stay_inside_their_element() {
        let page =
            r#"<p data-i18n="a"></p><details id="x"><summary data-i18n="b"></summary></details>"#;
        let out = localize_help_html(
            page,
            r#"{"a": "see <a href=\"regex.html\">spec<br>more", "b": "B"}"#,
            "{}",
            None,
        )
        .unwrap();
        assert!(
            out.contains(r#"<p data-i18n="a">see <a href="regex.html">spec<br>more</a></p>"#),
            "{out}"
        );
        assert!(
            out.contains(r#"<summary data-i18n="b">B</summary>"#),
            "{out}"
        );
    }

    #[test]
    fn too_large_html_is_refused() {
        let big = "a".repeat(MAX_HTML_BYTES + 1);
        assert!(matches!(
            localize_help_html(&big, "{}", "{}", None),
            Err(ContentError::TooLarge(_))
        ));
    }
}
