// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 広告ブロックの窓口（Kotlin へ見せる型と変換）。中身は biwa-adblock。

use biwa_adblock::{AdblockError, BuildReport, CosmeticResult, ListInfo, NetworkVerdict};
use biwa_i18n::tr;

use crate::error::{CoreError, UserFriendlyErrorCode};

/// 通信1件の問い合わせ（WebView の shouldInterceptRequest / Service Worker から）。
#[derive(Debug, Clone)]
pub struct NetworkCheckInput {
    pub url: String,
    /// その通信を出したページ。分からなければ空文字。
    pub source_url: String,
    /// 種類が分かっていれば（例: "websocket"）。分からなければ None（下の見出しから推し量る）。
    pub request_type: Option<String>,
    /// 要求の見出し `Sec-Fetch-Dest`。
    pub sec_fetch_dest: Option<String>,
    /// 要求の見出し `Accept`。
    pub accept: Option<String>,
    pub is_main_frame: bool,
    /// マイニング対策も同じ呼び出しで調べる（Rust を呼ぶ回数と URL の読み解きを1回にするため）。
    pub check_mining: bool,
}

#[derive(Debug, Clone)]
pub struct NetworkCheckDecision {
    pub blocked: bool,
    /// マイニング対策で止める通信か（`check_mining` のときだけ調べる）。
    pub mining_blocked: bool,
    /// 止めるときに返す置き換え（無ければ空の中身を返す）。
    pub redirect_mime: Option<String>,
    pub redirect_body: Option<Vec<u8>>,
    pub rewritten_url: Option<String>,
    pub matched_filter: Option<String>,
    /// 決めた種類（ログ・確認用）。
    pub request_type: String,
}

impl From<NetworkVerdict> for NetworkCheckDecision {
    fn from(v: NetworkVerdict) -> Self {
        let (redirect_mime, redirect_body) = match v.redirect {
            Some((m, b)) => (Some(m), Some(b)),
            None => (None, None),
        };
        Self {
            blocked: v.blocked,
            mining_blocked: v.mining_blocked,
            redirect_mime,
            redirect_body,
            rewritten_url: v.rewritten_url,
            matched_filter: v.matched_filter,
            request_type: v.request_type.to_owned(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct CosmeticInjection {
    pub hide_selectors: Vec<String>,
    pub injected_script: String,
    pub generic_exceptions: Vec<String>,
    /// true なら一般ルール（ページに出てきた class/id から引くもの）を使わない。
    pub generichide: bool,
}

impl From<CosmeticResult> for CosmeticInjection {
    fn from(c: CosmeticResult) -> Self {
        Self {
            hide_selectors: c.hide_selectors,
            injected_script: c.injected_script,
            generic_exceptions: c.exceptions,
            generichide: c.generichide,
        }
    }
}

#[derive(Debug, Clone)]
pub struct FilterListInfo {
    pub key: String,
    pub url: Option<String>,
    pub title: Option<String>,
    pub homepage: Option<String>,
    pub expires_hours: Option<u32>,
    pub last_modified: Option<String>,
    pub fetched_at_ms: u64,
    pub bytes: u64,
    /// 今回の取得で中身が変わった。
    pub changed: bool,
}

impl From<ListInfo> for FilterListInfo {
    fn from(i: ListInfo) -> Self {
        Self {
            key: i.key,
            url: i.url,
            title: i.title,
            homepage: i.homepage,
            expires_hours: i.expires_hours,
            last_modified: i.last_modified,
            fetched_at_ms: i.fetched_at_ms,
            bytes: i.bytes,
            changed: i.changed,
        }
    }
}

#[derive(Debug, Clone)]
pub struct AdblockBuildReport {
    pub unchanged: bool,
    pub from_cache: bool,
    pub missing_keys: Vec<String>,
    pub list_count: u32,
    pub elapsed_ms: u64,
}

impl From<BuildReport> for AdblockBuildReport {
    fn from(r: BuildReport) -> Self {
        Self {
            unchanged: r.unchanged,
            from_cache: r.from_cache,
            missing_keys: r.missing_keys,
            list_count: r.list_count,
            elapsed_ms: r.elapsed_ms,
        }
    }
}

impl From<AdblockError> for CoreError {
    fn from(e: AdblockError) -> Self {
        match e {
            AdblockError::Net(n) => n.into(),
            AdblockError::InvalidKey(k) => CoreError::user(
                UserFriendlyErrorCode::InvalidConfigJson,
                tr!(
                    "ffi_adblock_bad_key",
                    "フィルタ一覧の名前が正しくありません（%1$s）",
                    k
                ),
                "設定を開く",
            ),
            AdblockError::NotAFilterList => CoreError::user(
                UserFriendlyErrorCode::InvalidConfigJson,
                tr!(
                    "ffi_adblock_not_list",
                    "このアドレスはフィルタの一覧ではありません（Web ページが返ってきました）"
                ),
                "アドレスを確かめる",
            ),
            AdblockError::Io(io) => CoreError::internal(format!("adblock io: {io}")),
            AdblockError::Join(j) => CoreError::internal(format!("adblock join: {j}")),
        }
    }
}

/// JNI の近道（android.rs の `FastAdblock.check`）が返す数字の作り方。Kotlin の FastAdblock と揃える。
#[cfg_attr(not(target_os = "android"), allow(dead_code))] // 使うのは android.rs だけ（テストは PC でも）
pub(crate) mod fast {
    use biwa_adblock::NetworkVerdict;

    pub(crate) const BLOCKED: i32 = 1;
    pub(crate) const MINING_BLOCKED: i32 = 1 << 1;
    pub(crate) const HAS_REDIRECT: i32 = 1 << 2;
    pub(crate) const IS_IMAGE: i32 = 1 << 3;
    /// 使えない（コアがまだ無い・文字を読めない）。Kotlin は UniFFI の判定に切り替える。
    pub(crate) const UNAVAILABLE: i32 = -1;

    pub(crate) fn verdict_bits(v: &NetworkVerdict) -> i32 {
        let mut bits = 0;
        if v.blocked {
            bits |= BLOCKED;
        }
        if v.mining_blocked {
            bits |= MINING_BLOCKED;
        }
        if v.redirect.is_some() {
            bits |= HAS_REDIRECT;
        }
        if v.request_type == "image" {
            bits |= IS_IMAGE;
        }
        bits
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        #[test]
        fn bits() {
            let v = NetworkVerdict {
                blocked: true,
                mining_blocked: true,
                redirect: Some(("text/plain".into(), vec![])),
                request_type: "image",
                ..Default::default()
            };
            assert_eq!(verdict_bits(&v), BLOCKED | MINING_BLOCKED | HAS_REDIRECT | IS_IMAGE);
            assert_eq!(verdict_bits(&NetworkVerdict::default()), 0);
        }
    }
}
