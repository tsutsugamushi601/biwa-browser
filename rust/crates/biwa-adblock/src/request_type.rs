// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 通信の種類（script・image など）を決める。
//!
//! WebView の `shouldInterceptRequest` には種類が来ない。`Sec-Fetch-Dest` があればそれを使い、
//! 無ければ（Service Worker 経由や古い WebView）`Accept` と URL の拡張子から推し量る。

/// adblock-rust が分かる種類の名前を返す。
pub fn resolve(
    explicit: Option<&str>,
    sec_fetch_dest: Option<&str>,
    accept: Option<&str>,
    url: &str,
    is_main_frame: bool,
) -> &'static str {
    if is_main_frame {
        return "document";
    }
    if let Some(t) = explicit.and_then(normalize_explicit) {
        return t;
    }
    if let Some(t) = sec_fetch_dest.and_then(from_sec_fetch_dest) {
        return t;
    }
    if let Some(t) = from_extension(url) {
        return t;
    }
    if let Some(t) = accept.and_then(from_accept) {
        return t;
    }
    "other"
}

/// 呼び出し側が種類を知っているとき（例: WebSocket）。adblock-rust の名前に揃える。
fn normalize_explicit(t: &str) -> Option<&'static str> {
    Some(match t.trim().to_ascii_lowercase().as_str() {
        "" => return None,
        "document" | "main_frame" => "document",
        "subdocument" | "sub_frame" | "iframe" | "frame" => "subdocument",
        "script" => "script",
        "stylesheet" | "style" => "stylesheet",
        "image" | "img" => "image",
        "font" => "font",
        "media" | "audio" | "video" => "media",
        "xhr" | "xmlhttprequest" | "fetch" => "xmlhttprequest",
        "websocket" => "websocket",
        "ping" | "beacon" => "ping",
        "object" => "object",
        _ => "other",
    })
}

/// https://fetch.spec.whatwg.org/#concept-request-destination の値から。
fn from_sec_fetch_dest(dest: &str) -> Option<&'static str> {
    Some(match dest.trim().to_ascii_lowercase().as_str() {
        "document" => "document",
        "iframe" | "frame" | "fencedframe" => "subdocument",
        "script" | "worker" | "sharedworker" | "serviceworker" | "audioworklet"
        | "paintworklet" | "json" => "script",
        "style" => "stylesheet",
        "image" => "image",
        "font" => "font",
        "audio" | "video" | "track" => "media",
        "object" | "embed" => "object",
        "report" => "ping",
        // "empty" は fetch()/XHR/WebSocket/beacon のどれか。XHR とみなす（広告の多くはこれ）。
        "empty" => "xmlhttprequest",
        _ => return None,
    })
}

fn from_extension(url: &str) -> Option<&'static str> {
    // ? と # より前の、最後の / より後ろだけを見る
    let path = url.split(['?', '#']).next().unwrap_or(url);
    let scheme_end = path.find("://").map_or(0, |i| i + 3);
    let path = &path[scheme_end..];
    let file = path.rsplit('/').next().filter(|_| path.contains('/'))?;
    let ext = file.rsplit_once('.')?.1.to_ascii_lowercase();
    Some(match ext.as_str() {
        "js" | "mjs" => "script",
        "css" => "stylesheet",
        "png" | "jpg" | "jpeg" | "gif" | "webp" | "avif" | "svg" | "ico" | "bmp" => "image",
        "woff" | "woff2" | "ttf" | "otf" | "eot" => "font",
        "mp4" | "webm" | "m4a" | "mp3" | "ogg" | "m3u8" | "ts" | "mpd" | "aac" | "wav" => "media",
        "html" | "htm" => "subdocument",
        _ => return None,
    })
}

fn from_accept(accept: &str) -> Option<&'static str> {
    let a = accept.to_ascii_lowercase();
    // 先頭の型ほど優先度が高い
    let first = a.split(',').next().unwrap_or("").trim();
    if first.starts_with("text/html") {
        return Some("subdocument");
    }
    if first.starts_with("text/css") {
        return Some("stylesheet");
    }
    if first.starts_with("image/") {
        return Some("image");
    }
    if first.starts_with("video/") || first.starts_with("audio/") {
        return Some("media");
    }
    if first.starts_with("application/json") || first.starts_with("application/xml") {
        return Some("xmlhttprequest");
    }
    if first.contains("javascript") || first.contains("ecmascript") {
        return Some("script");
    }
    if a.contains("image/webp") || a.contains("image/avif") || a.contains("image/apng") {
        return Some("image");
    }
    None
}
