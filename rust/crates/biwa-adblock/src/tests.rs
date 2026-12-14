// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

use super::*;

const LIST: &str = "[Adblock Plus 2.0]
! Title: Test list
! Expires: 2 days
||ads.example.com^
||tracker.test^$third-party
/banner/*$image
||noop.test/script.js$script,redirect=noop.js
||gif.test^$image,redirect=1x1.gif
@@||ads.example.com/allowed^
example.org##.ad-box
example.org##+js(set-constant, adsEnabled, false)
##.generic-ad
example.org#@#.generic-ad
";

fn store() -> (tempfile::TempDir, Adblock) {
    let dir = tempfile::tempdir().unwrap();
    let ab = Adblock::open(dir.path()).unwrap();
    (dir, ab)
}

fn q<'a>(url: &'a str, source: &'a str) -> NetworkQuery<'a> {
    NetworkQuery {
        url,
        source_url: source,
        ..Default::default()
    }
}

fn config(keys: &[&str]) -> AdblockConfig {
    AdblockConfig {
        list_keys: keys.iter().map(|s| (*s).to_owned()).collect(),
        user_rules: String::new(),
    }
}

#[test]
fn blocks_and_allows() {
    let (_d, ab) = store();
    let info = ab.put_list("abp_1", LIST).unwrap();
    assert_eq!(info.title.as_deref(), Some("Test list"));
    assert_eq!(info.expires_hours, Some(48));
    ab.apply_config(&config(&["abp_1"])).unwrap();

    let page = "https://news.test/";
    assert!(ab.check(&q("https://ads.example.com/x.js", page)).blocked);
    assert!(!ab.check(&q("https://ads.example.com/allowed", page)).blocked);
    assert!(!ab.check(&q("https://news.test/app.js", page)).blocked);
    // third-party だけ止める
    assert!(ab.check(&q("https://tracker.test/p", page)).blocked);
    assert!(!ab.check(&q("https://tracker.test/p", "https://tracker.test/")).blocked);
    // 種類の推定（拡張子）で $image が効く
    assert!(ab.check(&q("https://cdn.test/banner/a.png", page)).blocked);
    assert!(!ab.check(&q("https://cdn.test/banner/a.js", page)).blocked);
}

#[test]
fn redirect_uses_builtin_resources() {
    let (_d, ab) = store();
    ab.put_list("l", LIST).unwrap();
    ab.apply_config(&config(&["l"])).unwrap();
    let v = ab.check(&q("https://noop.test/script.js", "https://news.test/"));
    assert!(v.blocked);
    let (mime, body) = v.redirect.expect("redirect");
    assert_eq!(mime, "application/javascript");
    assert!(String::from_utf8(body).unwrap().contains("function"));

    let v = ab.check(&q("https://gif.test/p.gif", "https://news.test/"));
    let (mime, body) = v.redirect.expect("gif redirect");
    assert_eq!(mime, "image/gif");
    assert!(body.starts_with(b"GIF89a"));
}

#[test]
fn cosmetic_and_scriptlets() {
    let (_d, ab) = store();
    ab.put_list("l", LIST).unwrap();
    ab.apply_config(&config(&["l"])).unwrap();
    let c = ab.cosmetic("https://www.example.org/page");
    assert!(c.hide_selectors.contains(&".ad-box".to_owned()), "{c:?}");
    assert!(c.injected_script.contains("biwaSetConstant(\"adsEnabled\", \"false\")"), "{}", c.injected_script);
    assert!(c.injected_script.contains("function biwaSetConstant"));
    assert!(c.exceptions.contains(&".generic-ad".to_owned()));

    // 一般ルールは class から引く。例外のあるサイトでは出ない
    let classes = vec!["generic-ad".to_owned()];
    assert_eq!(ab.hidden_selectors(&classes, &[], &[]), vec![".generic-ad".to_owned()]);
    assert!(ab.hidden_selectors(&classes, &[], &c.exceptions).is_empty());

    let other = ab.cosmetic("https://other.test/");
    assert!(other.injected_script.is_empty());
}

#[test]
fn scriptlet_arguments_cannot_break_out() {
    let (_d, ab) = store();
    ab.put_list("l", "x.test##+js(set-constant, a\", \"b\"); alert(1); //, true)\n").unwrap();
    ab.apply_config(&config(&["l"])).unwrap();
    let js = ab.cosmetic("https://x.test/").injected_script;
    assert!(!js.contains("alert(1); //\","), "{js}");
}

#[test]
fn second_start_reads_cache() {
    let dir = tempfile::tempdir().unwrap();
    {
        let ab = Adblock::open(dir.path()).unwrap();
        ab.put_list("l", LIST).unwrap();
        let r = ab.apply_config(&config(&["l"])).unwrap();
        assert!(!r.from_cache && !r.unchanged);
        // 同じ設定をもう一度 → 何もしない
        let r = ab.apply_config(&config(&["l"])).unwrap();
        assert!(r.unchanged);
        assert_eq!(ab.generation(), 1);
    }
    // 起動し直し（新しい Adblock）→ 保存したバイナリから読む
    let ab = Adblock::open(dir.path()).unwrap();
    let r = ab.apply_config(&config(&["l"])).unwrap();
    assert!(r.from_cache && !r.unchanged, "{r:?}");
    assert!(ab.check(&q("https://ads.example.com/x", "https://news.test/")).blocked);
    // 置き換え部品も戻っている
    assert!(ab.check(&q("https://noop.test/script.js", "https://news.test/")).redirect.is_some());

    // 利用者のルールが変われば作り直す
    let mut cfg = config(&["l"]);
    cfg.user_rules = "||mine.test^\n".into();
    let r = ab.apply_config(&cfg).unwrap();
    assert!(!r.from_cache);
    assert!(ab.check(&q("https://mine.test/a", "https://news.test/")).blocked);
}

#[test]
fn broken_cache_is_rebuilt() {
    let dir = tempfile::tempdir().unwrap();
    {
        let ab = Adblock::open(dir.path()).unwrap();
        ab.put_list("l", LIST).unwrap();
        ab.apply_config(&config(&["l"])).unwrap();
    }
    let path = dir.path().join("adblock/engine.dat");
    let mut data = std::fs::read(&path).unwrap();
    let n = data.len();
    data[n - 10] ^= 0xff;
    std::fs::write(&path, &data).unwrap();
    let ab = Adblock::open(dir.path()).unwrap();
    let r = ab.apply_config(&config(&["l"])).unwrap();
    assert!(!r.from_cache);
    assert!(ab.check(&q("https://ads.example.com/x", "https://news.test/")).blocked);
}

#[test]
fn missing_lists_are_reported_and_keys_checked() {
    let (_d, ab) = store();
    let r = ab.apply_config(&config(&["nothing_yet"])).unwrap();
    assert_eq!(r.missing_keys, vec!["nothing_yet".to_owned()]);
    assert!(matches!(ab.put_list("../evil", "x"), Err(AdblockError::InvalidKey(_))));
    assert!(matches!(ab.put_list("", "x"), Err(AdblockError::InvalidKey(_))));
    assert!(matches!(
        ab.put_list("page", "\u{feff}  <!DOCTYPE html><html>"),
        Err(AdblockError::NotAFilterList)
    ));
}

#[test]
fn hosts_lists_are_detected() {
    let (_d, ab) = store();
    ab.put_list("h", "# hosts\n127.0.0.1 localhost\n0.0.0.0 ads.hosts.test\n0.0.0.0 t.hosts.test\n")
        .unwrap();
    ab.apply_config(&config(&["h"])).unwrap();
    assert!(ab.check(&q("https://ads.hosts.test/x", "https://news.test/")).blocked);
    assert!(!ab.check(&q("https://ok.hosts.test/x", "https://news.test/")).blocked);
}

#[test]
fn swap_while_checking_from_threads() {
    let (_d, ab) = store();
    ab.put_list("l", LIST).unwrap();
    ab.apply_config(&config(&["l"])).unwrap();
    let ab = std::sync::Arc::new(ab);
    let handles: Vec<_> = (0..4)
        .map(|_| {
            let ab = ab.clone();
            std::thread::spawn(move || {
                for _ in 0..2000 {
                    assert!(ab.check(&q("https://ads.example.com/x", "https://news.test/")).blocked);
                }
            })
        })
        .collect();
    for i in 0..5 {
        let mut cfg = config(&["l"]);
        cfg.user_rules = format!("||rule{i}.test^\n");
        ab.apply_config(&cfg).unwrap();
    }
    for h in handles {
        h.join().unwrap();
    }
}

#[test]
fn adblock_version_matches_lockfile() {
    let lock = include_str!("../../../Cargo.lock");
    let needle = format!("name = \"adblock\"\nversion = \"{}\"", cache::ADBLOCK_VERSION);
    assert!(lock.replace("\r\n", "\n").contains(&needle), "cache::ADBLOCK_VERSION を Cargo.lock に合わせる");
}

/// 実際の EasyList を取って組む（`cargo test -- --ignored`）。
#[tokio::test]
#[ignore]
async fn fetches_real_list() {
    let (_d, ab) = store();
    let http = biwa_net::HttpClient::new().unwrap();
    let info = ab
        .fetch_list(&http, "easylist", "https://easylist.to/easylist/easylist.txt", false)
        .await
        .unwrap();
    assert!(info.bytes > 100_000 && info.changed);
    let again = ab
        .fetch_list(&http, "easylist", "https://easylist.to/easylist/easylist.txt", false)
        .await
        .unwrap();
    assert!(!again.changed);
    let t = std::time::Instant::now();
    ab.apply_config(&config(&["easylist"])).unwrap();
    eprintln!("build: {:?}", t.elapsed());
    assert!(ab.check(&q("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "https://news.test/")).blocked);
}

#[test]
fn temp_files_do_not_collide_or_linger() {
    let dir = tempfile::tempdir().unwrap();
    let lists = dir.path().join("adblock/lists");
    std::fs::create_dir_all(&lists).unwrap();
    let stale = lists.join("old.txt.1.0.tmp");
    std::fs::write(&stale, b"half").unwrap();
    let f = std::fs::File::options().write(true).open(&stale).unwrap();
    f.set_modified(std::time::SystemTime::now() - std::time::Duration::from_secs(3600)).unwrap();
    drop(f);
    let fresh = lists.join("writing.txt.1.1.tmp");
    std::fs::write(&fresh, b"in progress").unwrap();
    let ab = std::sync::Arc::new(Adblock::open(dir.path()).unwrap());
    // 同じ名前の一覧を何本も同時に書いても、本文と情報がそろって残る
    let handles: Vec<_> = (0..8)
        .map(|_| {
            let ab = ab.clone();
            std::thread::spawn(move || ab.put_list("same", LIST).unwrap())
        })
        .collect();
    for h in handles {
        h.join().unwrap();
    }
    // 古い書きかけは消え、今書いている（新しい）物は残る。自分の一時ファイルは残らない
    assert!(!stale.exists());
    assert!(fresh.exists());
    std::fs::remove_file(&fresh).unwrap();
    let names: Vec<String> = std::fs::read_dir(&lists)
        .unwrap()
        .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
        .collect();
    assert!(names.iter().all(|n| !n.ends_with(".tmp")), "{names:?}");
    assert_eq!(ab.list_info("same").unwrap().unwrap().title.as_deref(), Some("Test list"));
}

#[test]
fn mining_in_same_query_matches_standalone() {
    let (_dir, ab) = store();
    let cases = [
        ("https://coinhive.com/lib.js", "https://news.example/"),
        ("https://coinhive.com/lib.js", "https://coinhive.com/"),
        ("https://coinhive.com/lib.js", ""),
        ("https://news.example/a.js", "https://news.example/"),
        ("https://x.kiwifarms.net/js/Jawsh/xmr/xmr.min.js", "https://other.test/"),
    ];
    for (url, page) in cases {
        let v = ab.check(&NetworkQuery {
            check_mining: true,
            ..q(url, page)
        });
        assert_eq!(v.mining_blocked, mining::should_block(url, page), "{url} from {page:?}");
    }
    assert!(mining::should_block(cases[0].0, cases[0].1));
    // 頼まなければ調べない
    assert!(!ab.check(&q(cases[0].0, cases[0].1)).mining_blocked);
}
