// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Yuzu Browser の「ブラックリスト / ホワイトリスト」（利用者が自分で書く1行1件の書式）を
//! Adblock Plus の書式へ直す。
//!
//! Yuzu の書式（LegacyDecoder と同じ読み方）:
//! - `[正規表現]` … URL に正規表現で当てる
//! - `h ホスト` / `host ホスト` / `0.0.0.0 ホスト`（hosts ファイルの形）… そのホストとその下
//! - `c 文字列` … ホスト名にその文字列を含む
//! - `http(s)://ホスト/` … そのホストとその下
//! - それ以外 … URL のどこかにその文字列を含む

/// 1行を ABP のネットワークフィルタへ。直せない・空の行は None。
pub fn to_abp(line: &str) -> Option<String> {
    let line = line.trim();
    if line.len() <= 2 || line.starts_with('#') {
        return None;
    }
    if line.starts_with('[') && line.ends_with(']') {
        let re = &line[1..line.len() - 1];
        // ABP は `$` の後ろをオプションとして読むので、`$` を含む正規表現は形を変えられない
        if re.is_empty() || re.contains('$') {
            return None;
        }
        return Some(format!("/{re}/"));
    }
    if let Some((head, rest)) = line.split_once(' ') {
        let rest = rest.trim();
        if !rest.is_empty() {
            if head == "h" || head == "host" || is_ipv4(head) {
                return valid_host(rest).then(|| format!("||{rest}^"));
            }
            if head == "c" {
                if rest.contains(['/', '$', ' ']) {
                    return None;
                }
                return Some(format!("/^[a-z][a-z0-9+.-]*:\\/\\/[^\\/]*{}/", regex_escape(rest)));
            }
        }
    }
    if let Some(host) = line
        .strip_prefix("http://")
        .or_else(|| line.strip_prefix("https://"))
        .map(|h| h.strip_suffix('/').unwrap_or(h))
        && valid_host(host)
    {
        return Some(format!("||{host}^"));
    }
    if line.contains(' ') {
        return None;
    }
    // 文字列を含む。ABP で意味を持つ記号があれば正規表現に逃がす
    if line.contains(['*', '^', '|', '$', '#', '@', '!']) || line.starts_with('/') {
        return Some(format!("/{}/", regex_escape(line)));
    }
    Some(line.to_owned())
}

/// 利用者のブロック一覧・許可一覧をまとめて ABP の文字列にする。
pub fn rules_text<'a>(
    deny: impl IntoIterator<Item = &'a str>,
    allow: impl IntoIterator<Item = &'a str>,
) -> String {
    let mut out = String::new();
    for rule in deny.into_iter().filter_map(to_abp) {
        out.push_str(&rule);
        out.push('\n');
    }
    for rule in allow.into_iter().filter_map(to_abp) {
        out.push_str("@@");
        out.push_str(&rule);
        out.push('\n');
    }
    out
}

fn is_ipv4(s: &str) -> bool {
    let parts: Vec<&str> = s.split('.').collect();
    parts.len() == 4 && parts.iter().all(|p| !p.is_empty() && p.len() <= 3 && p.bytes().all(|b| b.is_ascii_digit()))
}

fn valid_host(h: &str) -> bool {
    !h.is_empty()
        && h.len() <= 253
        && h.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-' | b'_'))
}

fn regex_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len() * 2);
    for c in s.chars() {
        if "\\.+*?()|[]{}^$/".contains(c) {
            out.push('\\');
        }
        out.push(c);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn converts_each_form() {
        assert_eq!(to_abp("h ads.example.com").as_deref(), Some("||ads.example.com^"));
        assert_eq!(to_abp("0.0.0.0 ads.example.com").as_deref(), Some("||ads.example.com^"));
        assert_eq!(to_abp("https://ads.example.com/").as_deref(), Some("||ads.example.com^"));
        assert_eq!(to_abp("[^https?://x\\.test/ad]").as_deref(), Some("/^https?://x\\.test/ad/"));
        assert_eq!(to_abp("/banner/").as_deref(), Some("/\\/banner\\//"));
        assert_eq!(to_abp("adserver").as_deref(), Some("adserver"));
        assert_eq!(
            to_abp("c track").as_deref(),
            Some("/^[a-z][a-z0-9+.-]*:\\/\\/[^\\/]*track/")
        );
        assert_eq!(to_abp("[ad$]"), None);
        assert_eq!(to_abp("  "), None);
        assert_eq!(to_abp("h bad host"), None);
    }

    #[test]
    fn builds_text() {
        let t = rules_text(["h ads.test"], ["https://ok.test/"]);
        assert_eq!(t, "||ads.test^\n@@||ok.test^\n");
    }
}
