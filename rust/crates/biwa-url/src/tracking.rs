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
