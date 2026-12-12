// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! URL を画面に出すための戻し方（%XX と国際化ドメイン）と、保存するための直し方。
//!
//! 画面に出すときの守り（Yuzu の Kotlin 版には無かったもの）:
//! - なりすましに使われやすい国際化ドメイン（ラテン文字とキリル文字・ギリシャ文字の混在、
//!   ラテン文字に見えるキリル文字だけの名前）は `xn--` のまま出す。
//! - %XX を戻すと制御文字・文字の向きを変える文字（U+202E など）になる部分は戻さない。

use percent_encoding::percent_decode_str;

/// URL の部品（文字の位置で切るだけ。正しさは確かめない）。
struct Parts<'a> {
    /// `https:` の `https`（無ければ None）。
    scheme: Option<&'a str>,
    /// `//` の後ろのホストなど（`//` が無ければ None）。
    authority: Option<&'a str>,
    /// ホストの後ろ、またはスキームの後ろ全部（`?` `#` の前まで）。
    path: &'a str,
    query: Option<&'a str>,
    fragment: Option<&'a str>,
}

fn split(url: &str) -> Parts<'_> {
    let (scheme, rest) = match url.find(':') {
        Some(i) if i > 0
            && url.as_bytes()[0].is_ascii_alphabetic()
            && url[..i].bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'-' | b'.')) =>
        {
            (Some(&url[..i]), &url[i + 1..])
        }
        _ => (None, url),
    };
    let (rest, fragment) = match rest.find('#') {
        Some(i) => (&rest[..i], Some(&rest[i + 1..])),
        None => (rest, None),
    };
    // WebView（WHATWG の URL）は http・https などで `\` を `/` と同じに扱う。表示もそれに合わせる
    let special = scheme.is_some_and(|s| {
        // file は `file:///道` の形（ホストが空）なので入れない
        ["http", "https", "ws", "wss", "ftp"]
            .iter()
            .any(|x| s.eq_ignore_ascii_case(x))
    });
    let after = if special {
        let trimmed = rest.trim_start_matches(['/', '\\']);
        (rest.len() - trimmed.len() >= 2).then_some(trimmed)
    } else {
        rest.strip_prefix("//")
    };
    let Some(after) = after else {
        // 開いた形（mailto: など）は `?` で分けない（Android の Uri と同じ）
        return Parts { scheme, authority: None, path: rest, query: None, fragment };
    };
    let auth_end = if special {
        after.find(['/', '\\', '?'])
    } else {
        after.find(['/', '?'])
    }
    .unwrap_or(after.len());
    let (authority, rest) = after.split_at(auth_end);
    let (path, query) = match rest.find('?') {
        Some(i) => (&rest[..i], Some(&rest[i + 1..])),
        None => (rest, None),
    };
    Parts { scheme, authority: Some(authority), path, query, fragment }
}

/// 画面に出す URL（%XX を戻し、国際化ドメインを読める字に）。Yuzu の `decodePunyCodeUrl`。
pub fn display_url(url: &str) -> String {
    let p = split(url);
    let mut out = String::with_capacity(url.len());
    if let Some(s) = p.scheme {
        out.push_str(s);
        out.push(':');
    }
    if let Some(auth) = p.authority {
        out.push_str("//");
        out.push_str(&display_authority(auth));
    }
    out.push_str(&decode_part(p.path));
    if let Some(q) = p.query {
        out.push('?');
        out.push_str(&decode_part(q));
    }
    if let Some(f) = p.fragment
        && !f.is_empty()
    {
        out.push('#');
        out.push_str(&decode_part(f));
    }
    out
}

/// 画面に出すホスト名（無ければ None）。Yuzu の `decodePunyCodeUrlHost`。
pub fn display_host(url: &str) -> Option<String> {
    let (_, host, _) = split_authority(split(url).authority?);
    (!host.is_empty()).then(|| host_to_unicode(host))
}

/// 保存用の URL（ホスト名を `xn--` の形に）。Yuzu の `toPunyCodeUrl`。直せなければそのまま。
pub fn to_ascii_url(url: &str) -> String {
    let p = split(url);
    let Some(auth) = p.authority else {
        return url.to_owned();
    };
    let (user, host, port) = split_authority(auth);
    if host.is_ascii() || host.starts_with('[') {
        return url.to_owned();
    }
    let Ok(ascii) = idna::domain_to_ascii(host) else {
        return url.to_owned();
    };
    let start = url.find(auth).unwrap_or(0);
    let mut out = String::with_capacity(url.len() + 16);
    out.push_str(&url[..start]);
    if let Some(u) = user {
        out.push_str(u);
        out.push('@');
    }
    out.push_str(&ascii);
    if let Some(port) = port {
        out.push(':');
        out.push_str(port);
    }
    out.push_str(&url[start + auth.len()..]);
    out
}

/// `user@host:port` を分ける。
fn split_authority(auth: &str) -> (Option<&str>, &str, Option<&str>) {
    let (user, hostport) = match auth.rfind('@') {
        Some(i) => (Some(&auth[..i]), &auth[i + 1..]),
        None => (None, auth),
    };
    let port_at = if hostport.starts_with('[') {
        hostport.find("]:").map(|i| i + 1)
    } else {
        hostport.rfind(':')
    };
    match port_at {
        Some(i) => (user, &hostport[..i], Some(&hostport[i + 1..])),
        None => (user, hostport, None),
    }
}

fn display_authority(auth: &str) -> String {
    let (user, host, port) = split_authority(auth);
    let mut out = String::with_capacity(auth.len());
    if let Some(u) = user {
        // 利用者名は %XX を戻さない（`%2F` などを戻すと、ホストの前が道や別のホストに見える）
        out.push_str(u);
        out.push('@');
    }
    out.push_str(&host_to_unicode(host));
    if let Some(port) = port {
        out.push(':');
        out.push_str(port);
    }
    out
}

/// ホスト名を読める字に（ラベルごと。なりすましに使われやすいラベルは `xn--` のまま）。
fn host_to_unicode(host: &str) -> String {
    if !host.to_ascii_lowercase().contains("xn--") {
        return host.to_owned();
    }
    let labels: Vec<&str> = host.split('.').collect();
    let tld_is_ascii_only = labels.last().is_some_and(|l| !l.to_ascii_lowercase().starts_with("xn--"));
    labels
        .iter()
        .map(|label| {
            if !label.to_ascii_lowercase().starts_with("xn--") {
                return (*label).to_owned();
            }
            let (unicode, result) = idna::domain_to_unicode(label);
            if result.is_err() || is_confusable(&unicode, tld_is_ascii_only) {
                (*label).to_owned()
            } else {
                unicode
            }
        })
        .collect::<Vec<_>>()
        .join(".")
}

#[derive(PartialEq, Clone, Copy)]
enum Script {
    Latin,
    Cyrillic,
    Greek,
    Other,
}

fn script_of(c: char) -> Option<Script> {
    match c {
        'a'..='z' | 'A'..='Z' | '\u{00C0}'..='\u{024F}' => Some(Script::Latin),
        '\u{0400}'..='\u{052F}' => Some(Script::Cyrillic),
        '\u{0370}'..='\u{03FF}' => Some(Script::Greek),
        '0'..='9' | '-' => None,
        _ => Some(Script::Other),
    }
}

/// ラテン文字に見えるキリル文字（а с е о р х у і ј ѕ һ ԁ ԛ ԝ ӏ к м н т в）。
const LATIN_LOOKALIKE_CYRILLIC: &str = "асеорхуіјѕһԁԛԝӏкмнтв";

/// なりすましに使われやすいラベルか。
fn is_confusable(label: &str, tld_is_ascii: bool) -> bool {
    let mut seen: Option<Script> = None;
    let mut only_lookalike_cyrillic = true;
    for c in label.chars() {
        if c.is_control() || is_bidi_control(c) {
            return true;
        }
        let Some(s) = script_of(c) else { continue };
        if s != Script::Cyrillic || !LATIN_LOOKALIKE_CYRILLIC.contains(c) {
            only_lookalike_cyrillic = false;
        }
        match seen {
            None => seen = Some(s),
            Some(prev) if prev == s => {}
            // ラテン文字・キリル文字・ギリシャ文字の混在だけを止める（日本語と英字の混在などは通す）
            Some(prev) => {
                let lgc = |x: Script| matches!(x, Script::Latin | Script::Cyrillic | Script::Greek);
                if lgc(prev) && lgc(s) {
                    return true;
                }
            }
        }
    }
    seen == Some(Script::Cyrillic) && only_lookalike_cyrillic && tld_is_ascii
}

fn is_bidi_control(c: char) -> bool {
    matches!(c, '\u{200E}' | '\u{200F}' | '\u{061C}' | '\u{202A}'..='\u{202E}' | '\u{2066}'..='\u{2069}')
}

/// %XX を戻す。UTF-8 として正しくない・制御文字や向きを変える文字になるなら戻さない。
fn decode_part(s: &str) -> String {
    if !s.contains('%') {
        return s.to_owned();
    }
    match percent_decode_str(s).decode_utf8() {
        Ok(d) if !d.chars().any(|c| c.is_control() || is_bidi_control(c)) => d.into_owned(),
        _ => s.to_owned(),
    }
}
