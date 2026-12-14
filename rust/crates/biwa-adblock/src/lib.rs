// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 広告ブロック（Brave の adblock-rust を使う）。
//!
//! - フィルタ一覧の本文は `<data>/adblock/lists/<key>.txt`、取得時の情報は `<key>.json` に置く。
//! - 組み上げたエンジンは版付きのバイナリ（`engine.dat`）に保存し、次の起動ではそれを読むだけにする。
//!   入力（有効な一覧とその中身・利用者のルール）の指紋が合わなければ作り直す。
//! - エンジンは作り終えてから丸ごと差し替える（照合中のスレッドは古いほうを最後まで使える）。

mod cache;
pub mod domains;
pub mod legacy;
mod lists;
pub mod mining;
pub mod request_type;
mod resources;
pub mod wall;

use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;

use adblock::Engine;
use adblock::lists::{FilterFormat, FilterSet, ParseOptions};
use adblock::request::Request;
use arc_swap::ArcSwap;
use base64::Engine as _;
use base64::prelude::BASE64_STANDARD;

pub use lists::ListInfo;

#[derive(Debug, thiserror::Error)]
pub enum AdblockError {
    #[error("一覧の名前が正しくありません: {0}")]
    InvalidKey(String),
    #[error("ファイルの読み書きに失敗しました: {0}")]
    Io(#[from] std::io::Error),
    #[error(transparent)]
    Net(#[from] biwa_net::NetError),
    #[error("内部の作業が止まりました: {0}")]
    Join(String),
    #[error("フィルタの一覧ではありません（Web ページなど）")]
    NotAFilterList,
}

/// どの一覧を使うか（Kotlin の購読一覧と利用者の一覧から作る）。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AdblockConfig {
    /// 有効な一覧のキー（`put_list` / `fetch_list` で使ったもの）。順番は問わない。
    pub list_keys: Vec<String>,
    /// 利用者が書いたルール（ABP の書式。Yuzu の書式は [`legacy::rules_text`] で直してから渡す）。
    pub user_rules: String,
}

/// `apply_config` の結果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BuildReport {
    /// 入力が前回と同じで、何もしなかった。
    pub unchanged: bool,
    /// 保存しておいたバイナリから読んだ（作り直していない）。
    pub from_cache: bool,
    /// 有効なのに本文がまだ無い一覧（取得が要る）。
    pub missing_keys: Vec<String>,
    pub list_count: u32,
    pub elapsed_ms: u64,
}

/// 通信1件の問い合わせ。
#[derive(Debug, Clone, Default)]
pub struct NetworkQuery<'a> {
    pub url: &'a str,
    /// その通信を出したページの URL。分からなければ空。
    pub source_url: &'a str,
    pub request_type: Option<&'a str>,
    pub sec_fetch_dest: Option<&'a str>,
    pub accept: Option<&'a str>,
    pub is_main_frame: bool,
    /// マイニング対策（[`mining::should_block`]）も同じ問い合わせで調べる。
    pub check_mining: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct NetworkVerdict {
    pub blocked: bool,
    /// マイニング対策で止める通信か（`check_mining` のときだけ調べる）。
    pub mining_blocked: bool,
    /// 止めるときに、空の中身を返す代わりに使う置き換え（MIME と本文）。
    pub redirect: Option<(String, Vec<u8>)>,
    /// `$removeparam` で書き換えた URL（止めないとき）。
    pub rewritten_url: Option<String>,
    pub matched_filter: Option<String>,
    pub request_type: &'static str,
}

/// ページの見た目の非表示とスクリプトレット。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct CosmeticResult {
    pub hide_selectors: Vec<String>,
    pub injected_script: String,
    /// 一般ルールを当てない class/id（`hidden_selectors` へそのまま渡す）。
    pub exceptions: Vec<String>,
    /// true なら一般ルール（class/id から引くもの）を使わない。
    pub generichide: bool,
}

struct Loaded {
    engine: Engine,
    fingerprint: u64,
}

pub struct Adblock {
    dir: PathBuf,
    current: ArcSwap<Loaded>,
    build_lock: std::sync::Mutex<()>,
    builds: AtomicU64,
}

impl Adblock {
    /// `<data_dir>/adblock` を使う。中身はまだ空（`apply_config` で読み込む）。
    pub fn open(data_dir: &Path) -> Result<Self, AdblockError> {
        domains::install();
        let dir = data_dir.join("adblock");
        std::fs::create_dir_all(dir.join("lists"))?;
        cache::remove_stale_tmp(&dir);
        cache::remove_stale_tmp(&dir.join("lists"));
        Ok(Self {
            dir,
            current: ArcSwap::from_pointee(Loaded {
                engine: new_engine(),
                fingerprint: 0,
            }),
            build_lock: std::sync::Mutex::new(()),
            builds: AtomicU64::new(0),
        })
    }

    /// 一覧の本文を直接置く（アプリ内の一覧・端末のファイルから読んだもの）。
    pub fn put_list(&self, key: &str, text: &str) -> Result<ListInfo, AdblockError> {
        lists::put(&self.dir, key, text.as_bytes(), None, None, None)
    }

    /// 一覧をネットから取る（前回の ETag / Last-Modified で、変わっていなければ取り直さない）。
    pub async fn fetch_list(
        &self,
        http: &biwa_net::HttpClient,
        key: &str,
        url: &str,
        force: bool,
    ) -> Result<ListInfo, AdblockError> {
        lists::fetch(&self.dir, http, key, url, force).await
    }

    pub fn remove_list(&self, key: &str) -> Result<(), AdblockError> {
        lists::remove(&self.dir, key)
    }

    pub fn list_info(&self, key: &str) -> Result<Option<ListInfo>, AdblockError> {
        lists::info(&self.dir, key)
    }

    /// 設定に合わせてエンジンを用意する。重い（作り直しは数百ミリ秒〜）ので裏のスレッドで呼ぶこと。
    pub fn apply_config(&self, config: &AdblockConfig) -> Result<BuildReport, AdblockError> {
        let started = Instant::now();
        // 作り直しは1つずつ（同時に来たら後のほうは先のほうの結果を見て、要らなければ何もしない）
        let _guard = self.build_lock.lock().unwrap_or_else(|p| p.into_inner());

        let mut keys: Vec<&str> = config.list_keys.iter().map(String::as_str).collect();
        keys.sort_unstable();
        keys.dedup();
        let mut present = Vec::new();
        let mut missing_keys = Vec::new();
        for key in &keys {
            match lists::info(&self.dir, key)? {
                Some(info) => present.push((*key, info.content_hash)),
                None => missing_keys.push((*key).to_owned()),
            }
        }
        let fingerprint = cache::fingerprint(&present, &config.user_rules);
        let list_count = present.len() as u32;
        let report = |unchanged, from_cache, missing_keys| BuildReport {
            unchanged,
            from_cache,
            missing_keys,
            list_count,
            elapsed_ms: started.elapsed().as_millis() as u64,
        };

        if self.current.load().fingerprint == fingerprint {
            return Ok(report(true, true, missing_keys));
        }

        let cache_path = self.dir.join("engine.dat");
        if let Some(engine) = cache::load(&cache_path, fingerprint) {
            self.swap(engine, fingerprint);
            tracing::info!(ms = started.elapsed().as_millis() as u64, "adblock engine loaded from cache");
            return Ok(report(false, true, missing_keys));
        }

        let mut set = FilterSet::new(false);
        for (key, _) in &present {
            let Some(bytes) = lists::read_text(&self.dir, key)? else {
                continue;
            };
            let text = String::from_utf8_lossy(&bytes).into_owned();
            let format = if lists::looks_like_hosts(&text) {
                FilterFormat::Hosts
            } else {
                FilterFormat::Standard
            };
            set.add_filter_list(text, ParseOptions { format, ..Default::default() });
        }
        if !config.user_rules.trim().is_empty() {
            set.add_filter_list(config.user_rules.clone(), ParseOptions::default());
        }
        let mut engine = Engine::new_with_filter_set(set);
        engine.use_resources(resources::builtin());
        if let Err(e) = cache::save(&cache_path, fingerprint, &engine.serialize()) {
            // 保存できなくても今回は動く。次の起動で作り直すだけ。
            tracing::warn!("adblock cache save failed: {e}");
        }
        self.swap(engine, fingerprint);
        tracing::info!(
            lists = list_count,
            ms = started.elapsed().as_millis() as u64,
            "adblock engine rebuilt"
        );
        Ok(report(false, false, missing_keys))
    }

    fn swap(&self, engine: Engine, fingerprint: u64) {
        self.current.store(Arc::new(Loaded {
            engine,
            fingerprint,
        }));
        self.builds.fetch_add(1, Ordering::Relaxed);
    }

    /// エンジンを差し替えた回数（テスト・診断用）。
    pub fn generation(&self) -> u64 {
        self.builds.load(Ordering::Relaxed)
    }

    /// 通信を止めるか決める。どのスレッドからでも呼べる（速い。ロックなし）。
    pub fn check(&self, q: &NetworkQuery<'_>) -> NetworkVerdict {
        let request_type =
            request_type::resolve(q.request_type, q.sec_fetch_dest, q.accept, q.url, q.is_main_frame);
        let mut verdict = NetworkVerdict {
            request_type,
            ..Default::default()
        };
        let source = if q.source_url.is_empty() { q.url } else { q.source_url };
        let Ok(request) = Request::new(q.url, source, request_type, "GET") else {
            return verdict;
        };
        if q.check_mining {
            verdict.mining_blocked = mining::matches(&request, q.url, !q.source_url.is_empty());
        }
        let loaded = self.current.load();
        let result = loaded.engine.check_network_request(&request);
        verdict.blocked = result.should_block();
        verdict.matched_filter = result
            .filter
            .as_ref()
            .and_then(|f| f.raw_line.clone());
        if verdict.blocked {
            verdict.redirect = result.redirect.as_deref().and_then(decode_data_url);
        } else {
            verdict.rewritten_url = result.rewritten_url;
        }
        verdict
    }

    /// ページを開くときの見た目の非表示とスクリプトレット。
    pub fn cosmetic(&self, url: &str) -> CosmeticResult {
        let loaded = self.current.load();
        let r = loaded.engine.url_cosmetic_resources(url);
        let mut hide_selectors: Vec<String> = r.hide_selectors.into_iter().collect();
        hide_selectors.sort_unstable();
        let mut exceptions: Vec<String> = r.exceptions.into_iter().collect();
        exceptions.sort_unstable();
        CosmeticResult {
            hide_selectors,
            injected_script: r.injected_script,
            exceptions,
            generichide: r.generichide,
        }
    }

    /// ページに現れた class / id から、隠すべきセレクタを引く（一般ルール）。
    pub fn hidden_selectors(
        &self,
        classes: &[String],
        ids: &[String],
        exceptions: &[String],
    ) -> Vec<String> {
        let exceptions: HashSet<String> = exceptions.iter().cloned().collect();
        let loaded = self.current.load();
        loaded
            .engine
            .hidden_class_id_selectors(classes, ids, &exceptions)
    }
}

fn new_engine() -> Engine {
    domains::install();
    let mut engine = Engine::default();
    engine.use_resources(resources::builtin());
    engine
}

/// `data:<mime>;base64,<本文>` を分ける。
fn decode_data_url(url: &str) -> Option<(String, Vec<u8>)> {
    let rest = url.strip_prefix("data:")?;
    let (mime, b64) = rest.split_once(";base64,")?;
    let body = BASE64_STANDARD.decode(b64).ok()?;
    Some((mime.to_owned(), body))
}

#[cfg(test)]
mod tests;
#[cfg(test)]
mod builtin_filter_tests;
