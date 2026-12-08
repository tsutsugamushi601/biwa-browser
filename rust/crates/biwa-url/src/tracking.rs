// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 追跡用に URL へ付け足される引数（`utm_source`・`fbclid` など）を外す。
//!
//! ページを開く前に外すと、どの広告・どの投稿から来たかを相手に伝えずに済み、共有する URL も短くなる。
//! 外すのは「ページの中身に関係しないと広く知られている名前」だけにする（外すとページが変わる物は入れない）。

/// 名前がそのまま一致したら外す引数。
const EXACT: &[&str] = &[
    "__hsfp", "__hssc", "__hstc", "__s", "_hsenc", "_hsmi", "_openstat", "dclid", "fbclid", "gbraid", "gclid",
    "hsCtaTracking", "igshid", "mc_eid", "ml_subscriber", "ml_subscriber_hash", "msclkid", "oly_anon_id",
    "oly_enc_id", "rb_clickid", "s_cid", "srsltid", "ttclid", "twclid", "vero_conv", "vero_id", "wbraid",
    "wickedid", "yclid",
];

/// この書き出しの名前は外す。
const PREFIX: &[&str] = &["utm_"];

fn is_tracking(name: &str) -> bool {
    EXACT.contains(&name) || PREFIX.iter().any(|p| name.len() > p.len() && name.starts_with(p))
}

/// 追跡用の引数を外した URL。外す物が無い・http(s) でないときは None。
/// 残す引数の順番と書き方（%XX など）は変えない。`#` の後ろ（ページの中の位置）もそのまま。
pub fn strip_tracking_params(url: &str) -> Option<String> {
    let head = url.as_bytes();
    let has = |p: &[u8]| head.len() >= p.len() && head[..p.len()].eq_ignore_ascii_case(p);
    if !has(b"https://") && !has(b"http://") {
        return None;
    }
    let (before_hash, hash) = match url.find('#') {
        Some(i) => (&url[..i], &url[i..]),
        None => (url, ""),
    };
    let q = before_hash.find('?')?;
    let (base, query) = (&before_hash[..q], &before_hash[q + 1..]);
    let mut kept: Vec<&str> = Vec::new();
    let mut removed = false;
    for part in query.split('&') {
        let name = part.split('=').next().unwrap_or("");
        if !name.is_empty() && is_tracking(name) {
            removed = true;
        } else {
            kept.push(part);
        }
    }
    if !removed {
        return None;
    }
    let mut out = String::with_capacity(url.len());
    out.push_str(base);
    let kept: Vec<&str> = kept.into_iter().filter(|p| !p.is_empty()).collect();
    if !kept.is_empty() {
        out.push('?');
        out.push_str(&kept.join("&"));
    }
    out.push_str(hash);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn removes_known_trackers_only() {
        assert_eq!(
            strip_tracking_params("https://example.com/a?id=3&utm_source=x&utm_medium=y&fbclid=abc").as_deref(),
            Some("https://example.com/a?id=3")
        );
        assert_eq!(
            strip_tracking_params("https://example.com/?gclid=1").as_deref(),
            Some("https://example.com/")
        );
        // ページの中の位置と、残す引数の書き方はそのまま
        assert_eq!(
            strip_tracking_params("https://example.com/s?q=%E7%90%B5%E7%90%B6&utm_campaign=z#top").as_deref(),
            Some("https://example.com/s?q=%E7%90%B5%E7%90%B6#top")
        );
    }

    #[test]
    fn leaves_other_urls_alone() {
        assert_eq!(strip_tracking_params("https://example.com/a?id=3&page=2"), None);
        assert_eq!(strip_tracking_params("https://example.com/a"), None);
        // utm だけ・似た名前は外さない
        assert_eq!(strip_tracking_params("https://example.com/a?utm=1&utm_=2&my_fbclid=3"), None);
        // # の後ろにある ? は引数ではない
        assert_eq!(strip_tracking_params("https://example.com/a#x?utm_source=1"), None);
        // http(s) 以外は触らない
        assert_eq!(strip_tracking_params("javascript:alert('?utm_source=1')"), None);
        assert_eq!(strip_tracking_params("biwa://home?utm_source=1"), None);
    }

    #[test]
    fn case_of_scheme_does_not_matter() {
        assert_eq!(
            strip_tracking_params("HTTPS://example.com/?a=1&utm_term=k").as_deref(),
            Some("HTTPS://example.com/?a=1")
        );
    }

    #[test]
    fn short_or_non_ascii_heads_do_not_panic() {
        assert_eq!(strip_tracking_params("http://日本.jp/?utm_source=1").as_deref(), Some("http://日本.jp/"));
        assert_eq!(strip_tracking_params("http:"), None);
        assert_eq!(strip_tracking_params("あいうえ"), None);
    }
}
