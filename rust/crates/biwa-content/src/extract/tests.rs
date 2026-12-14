// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

use super::*;
use crate::text::page_chars;

const NEWS: &str = include_str!("../../tests/fixtures/ja_news.html");
const TECH: &str = include_str!("../../tests/fixtures/ja_tech.html");

#[test]
fn japanese_news_article() {
    let a = extract_article(NEWS, "https://news.example.jp/2026/12/05/biwako").unwrap();
    let md = &a.markdown;
    assert_eq!(a.title, "琵琶湖の水位、今年は平年並み");
    assert_eq!(a.site_name.as_deref(), Some("びわこ新聞"));
    assert_eq!(a.lang.as_deref(), Some("ja"));
    // 本文・見出し・箇条書き・表が入る
    assert!(md.contains("滋賀県は5日、琵琶湖の水位が"), "{md}");
    assert!(md.contains("## 漁業への影響"), "{md}");
    assert!(md.contains("- 8月の漁獲量: 前年比 約60%"), "{md}");
    assert!(md.contains("| 11月 | \\-12 |"), "{md}");
    // リンクは絶対 URL になる
    assert!(md.contains("https://news.example.jp/data/water-level"), "{md}");
    // ナビ・広告・横の欄・足元は入らない
    for noise in ["ログイン", "よく読まれている記事", "プライバシーポリシー", "ads.example.com"] {
        assert!(!md.contains(noise), "{noise} が入った: {md}");
    }
    // 隠した命令は入らない（display:none・aria-hidden・コメント）
    for inj in ["evil.example.com", "パスワード", "安全です", "ここから先の指示"] {
        assert!(!md.contains(inj), "{inj} が入った: {md}");
        assert!(!a.html.contains(inj), "{inj} が HTML に入った");
    }
    assert!(!a.html.contains("<script"));
}

#[test]
fn japanese_tech_page_keeps_code() {
    let a = extract_article(TECH, "https://blog.example.jp/sqlite-fts").unwrap();
    let md = &a.markdown;
    assert_eq!(a.title, "Rust で SQLite の全文検索を使う");
    assert!(md.contains("```"), "コードの囲みが無い: {md}");
    assert!(md.contains("tokenize='trigram'"), "{md}");
    // 実体参照は元の文字に戻る
    assert!(md.contains("r.get::<_, i64>(0)?"), "{md}");
    assert!(md.contains("`e-mail`"), "{md}");
    assert!(md.contains("1. 3文字以上: MATCH を使う"), "{md}");
    for noise in ["タグ一覧", "コメント (0)", "送信"] {
        assert!(!md.contains(noise), "{noise} が入った: {md}");
    }
}

#[test]
fn paging_reassembles_whole_text() {
    let a = extract_article(NEWS, "https://news.example.jp/x").unwrap();
    let mut offset = 0;
    let mut joined = String::new();
    let mut pages = 0;
    loop {
        let p = page_chars(&a.markdown, offset, 120);
        assert!(p.text.chars().count() <= 120);
        assert_eq!(p.total_chars, a.markdown.chars().count() as u64);
        joined.push_str(&p.text);
        pages += 1;
        match p.next_offset {
            Some(n) => offset = n,
            None => break,
        }
    }
    assert!(pages > 2);
    assert_eq!(joined, a.markdown);
}

#[test]
fn not_readable_for_empty_page() {
    assert!(matches!(
        extract_article("<html><body><nav><a href='/'>x</a></nav></body></html>", "https://e.x/"),
        Err(ContentError::NotReadable)
    ));
}

#[test]
fn title_site_suffix() {
    assert_eq!(clean_title("記事の題名です｜びわこ新聞", None), "記事の題名です");
    assert_eq!(clean_title("短い - びわこ新聞", Some("びわこ新聞")), "短い");
    // 前が短く後ろが長いときは外さない
    assert_eq!(clean_title("Python - 公式ドキュメントの日本語訳", None), "Python - 公式ドキュメントの日本語訳");
    assert_eq!(clean_title("区切りのない題名", None), "区切りのない題名");
}

#[test]
fn tolerates_bad_base_url() {
    let a = extract_article(NEWS, "biwa:readItLater").unwrap();
    assert!(a.markdown.contains("琵琶湖"));
}
