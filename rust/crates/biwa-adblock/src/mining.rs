// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 仮想通貨の採掘スクリプトを止める組み込みの一覧（設定「マイニング対策」）。
//!
//! Yuzu Browser の MiningProtector と同じ一覧・同じ読み方。広告ブロックの入り切りとは別に動く。
//! 止めるのは、ページと違うサイト（サードパーティ）から読む通信だけ。

use adblock::request::Request;

/// ホスト名がちょうど同じなら止める。
const HOSTS: &[&str] = &[
    "cnhv.co",
    "coinhive.com",
    "coin-hive.com",
    "gus.host",
    "static.reasedoper.pw",
    "mataharirama.xyz",
    "listat.biz",
    "lmodr.biz",
    "coinerra.com",
    "coin-have.com",
    "coinlab.biz",
    "papoto.com",
    "rocks.io",
    "party-nngvitbizn.now.sh",
    "cryptoloot.pro",
    "load.jsecoin.com",
    "miner.pr0gramm.com",
    "minemytraffic.com",
    "ppoi.org",
    "projectpoi.com",
    "api.inwemo.com",
    "jsccnn.com",
    "jscdndel.com",
    "coinhiveproxy.com",
    "coinnebula.com",
    "cdn.cloudcoins.co",
    "go.megabanners.cf",
    "bjorksta.men",
    "crypto.csgocpu.com",
    "noblock.pro",
    "1q2w3.me",
    "minero.pw",
    "webmine.cz",
];

/// ホスト名にこの文字列を含めば止める。
const HOST_CONTAINS: &[&str] = &[
    "jsecoin.com",
    "crypto-loot.com",
    "2giga.link",
    "afminer.com",
    "coinblind.com",
    "cloudcoins.co",
    "adminer.com",
    "ad-miner.com",
    "bitporno.com",
];

/// URL のどこかにこの文字列を含めば止める。
const URL_CONTAINS: &[&str] = &["monerominer.rocks"];

/// このホスト（とその下の名前）のこの道から始まれば止める（大文字・小文字は区別しない）。
const HOST_PATH_PREFIXES: &[&str] = &[
    "kisshentai.net/Content/js/c-hive.js",
    "kiwifarms.net/js/Jawsh/xmr/xmr.min.js",
    "anime.reactor.cc/js/ch/cryptonight.wasm",
    "cookiescript.info/libs/",
    "cookiescriptcdn.pro/libs/",
    "baiduccdn1.com/lib/",
];

/// `url` の通信を止めるか。`page_url` はその通信を出したページ（分からなければ空。別のサイト扱い）。
pub fn should_block(url: &str, page_url: &str) -> bool {
    let source = if page_url.is_empty() { url } else { page_url };
    crate::domains::install();
    let Ok(request) = Request::new(url, source, "other", "GET") else {
        return false;
    };
    matches(&request, url, !page_url.is_empty())
}

/// 読み解き済みの `request`（`url` を `page_url` か、無ければ `url` 自身を出したページとして作ったもの）で調べる。
/// 広告ブロックの判定と同じ `Request` を使い回して、URL を2回読み解かないため。
pub(crate) fn matches(request: &Request, url: &str, page_known: bool) -> bool {
    // 出したページが分からなければ別のサイトとみなす（Yuzu と同じ）
    if page_known && !request.is_third_party {
        return false;
    }
    let host = request.hostname.as_str();
    HOSTS.contains(&host)
        || HOST_CONTAINS.iter().any(|s| host.contains(s))
        || URL_CONTAINS.iter().any(|s| url.contains(s))
        || HOST_PATH_PREFIXES.iter().any(|p| starts_at_host(url, p))
}

/// `scheme://` の後ろで、ホスト名の始まりか `.` の直後から `pattern` が始まるか
/// （Yuzu の StartsWithFilter と同じ。`||pattern` に近い）。
fn starts_at_host(url: &str, pattern: &str) -> bool {
    let Some(colon) = url.find(':') else {
        return false;
    };
    // Android の schemeSpecificPart（`//host/path...`）に当たる
    let ssp = &url[colon + 1..];
    let lower = ssp.to_ascii_lowercase();
    let Some(index) = lower.find(&pattern.to_ascii_lowercase()) else {
        return false;
    };
    if index == 0 || index == 2 {
        return true;
    }
    let bytes = lower.as_bytes();
    // index は 1 以上（`https:/host` のように `/` が1つの形もある）
    !bytes[2.min(index - 1)..index - 1].contains(&b'/') && bytes[index - 1] == b'.'
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blocks_third_party_miners_only() {
        let page = "https://news.example/article";
        assert!(should_block("https://coinhive.com/lib/x.js", page));
        assert!(should_block("https://a.jsecoin.com/x.js", page));
        assert!(should_block("https://cdn.test/monerominer.rocks.js", page));
        assert!(should_block("https://www.cookiescript.info/libs/a.js", page));
        assert!(should_block("https://cookiescript.info/LIBS/a.js", page));
        // 下の名前は別のホスト（ちょうど同じときだけ）
        assert!(!should_block("https://x.coinhive.com/lib/x.js", page));
        // 道が違う
        assert!(!should_block("https://cookiescript.info/other/a.js", page));
        assert!(!should_block("https://evil.test/x/cookiescript.info/libs/a.js", page));
        // 同じサイトなら止めない
        assert!(!should_block("https://coinhive.com/lib/x.js", "https://coinhive.com/"));
        assert!(!should_block("https://example.com/app.js", page));
        assert!(!should_block("not a url", page));
        // `:` の後ろの `/` が1つでも落ちない
        for odd in ["https:/cookiescript.info/libs/a.js", "https:.cookiescript.info/libs/a.js", "https:c"] {
            let _ = should_block(odd, page);
        }
        // ページが分からないときは止める側
        assert!(should_block("https://coinhive.com/", ""));
    }
}
