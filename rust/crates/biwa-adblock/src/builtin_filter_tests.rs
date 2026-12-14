// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 内蔵フィルタ（Biwa filter）の点検。フィルタを変えたら `cargo test -p biwa-adblock builtin_filter` を流す。
//!
//! - 実際のサイトの通信で「止めるべき／止めてはいけない」を確かめる一覧は、実サイトの URL を含むので公開しない
//!   （手元の開発用コピーにある）。ここでは一覧そのものの書き方だけを確かめる。
//! - 書き方の決まり（ゆるい部分一致を書かない・版を日付にする・使う部品がそろっている）を確かめる。

use std::collections::HashSet;

use adblock::lists::{ParseOptions, parse_filter};

use super::*;

const FILTER: &str = include_str!("../../../../module/adblock/src/main/assets/adblock/biwa_filter.txt");

fn rules() -> impl Iterator<Item = (usize, &'static str)> {
    FILTER
        .lines()
        .enumerate()
        .map(|(i, l)| (i + 1, l.trim()))
        .filter(|(_, l)| !l.is_empty() && !l.starts_with('!') && !l.starts_with('['))
}

fn engine() -> (tempfile::TempDir, Adblock) {
    let dir = tempfile::tempdir().unwrap();
    let ab = Adblock::open(dir.path()).unwrap();
    ab.put_list("builtin", FILTER).unwrap();
    ab.apply_config(&AdblockConfig {
        list_keys: vec!["builtin".into()],
        user_rules: String::new(),
    })
    .unwrap();
    (dir, ab)
}

fn query<'a>(url: &'a str, page: &'a str, kind: &'a str) -> NetworkQuery<'a> {
    let is_main_frame = kind == "document";
    NetworkQuery {
        url,
        source_url: if is_main_frame { "" } else { page },
        request_type: Some(match kind {
            "document" => "main_frame",
            "xhr" => "xmlhttprequest",
            other => other,
        }),
        is_main_frame,
        ..Default::default()
    }
}

#[test]
fn builtin_filter_header() {
    let header: Vec<&str> = FILTER.lines().take(10).collect();
    assert!(header.contains(&"! Title: Biwa filter"), "名前は Biwa filter");
    let version = header
        .iter()
        .find_map(|l| l.strip_prefix("! Version: "))
        .expect("! Version: が無い");
    assert!(
        version.len() == 8 && version.parse::<u32>().is_ok_and(|v| v >= 20261206),
        "版は書き換えた日付（YYYYMMDD）にする: {version}"
    );
}

#[test]
fn builtin_filter_rules_parse_and_are_strict() {
    let mut problems = Vec::new();
    let mut seen = HashSet::new();
    let names: HashSet<String> = resources::builtin()
        .into_iter()
        .flat_map(|r| std::iter::once(r.name).chain(r.aliases))
        .collect();
    for (no, rule) in rules() {
        if !seen.insert(rule) {
            problems.push(format!("{no}: 重なっている: {rule}"));
        }
        if let Err(e) = parse_filter(rule, true, ParseOptions::default()) {
            problems.push(format!("{no}: エンジンが読めない（{e}）: {rule}"));
            continue;
        }
        if let Some(pos) = rule.find("##+js(") {
            // スクリプトレットはサイトを決めて、部品集にある物だけ使う
            let name = rule[pos + 6..].split([',', ')']).next().unwrap_or("").trim();
            let name = if name.ends_with(".js") { name.to_owned() } else { format!("{name}.js") };
            if pos == 0 {
                problems.push(format!("{no}: スクリプトレットはサイトを決める: {rule}"));
            }
            if !names.contains(&name) {
                problems.push(format!("{no}: 部品集（resources.rs）に無い: {name}"));
            }
            continue;
        }
        if rule.contains("##") || rule.contains("#@#") {
            continue;
        }
        let body = rule.strip_prefix("@@").unwrap_or(rule);
        let (pattern, options) = body.split_once('$').unwrap_or((body, ""));
        if let Some(r) = options.split(',').find_map(|o| o.strip_prefix("redirect="))
            && !names.contains(r)
        {
            problems.push(format!("{no}: 置き換えの部品が無い: {r}"));
        }
        let anchored = pattern.starts_with("||") || pattern.starts_with('|');
        let path_only = pattern.starts_with('/') && pattern.len() >= 10;
        let scoped = options.split(',').any(|o| o.starts_with("domain="));
        if !(anchored || path_only || scoped) {
            problems.push(format!("{no}: ゆるすぎる（||ドメイン^ か 10 文字以上の /道/ にする）: {rule}"));
        }
    }
    assert!(problems.is_empty(), "{}", problems.join("\n"));
}

/// 内蔵の一覧だけで組むときの速さの目安（`cargo test -p biwa-adblock builtin_filter -- --nocapture`）。
#[test]
fn builtin_filter_is_quick() {
    let started = std::time::Instant::now();
    let (_d, ab) = engine();
    let built = started.elapsed();
    let q = query("https://cdn.example.jp/js/app.js", "https://news.example.jp/", "script");
    let started = std::time::Instant::now();
    for _ in 0..10_000 {
        std::hint::black_box(ab.check(&q));
    }
    let per = started.elapsed() / 10_000;
    eprintln!("内蔵フィルタ: 組み立て {built:?}, 判定1回 {per:?}");
    assert!(per < std::time::Duration::from_millis(1));
}
