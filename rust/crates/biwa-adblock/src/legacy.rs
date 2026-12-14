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

/// Yuzu の書式の1行を、そのままの意味で URL に当てる部品（「広告ブロックしないページ」の判定に使う）。
///
/// ABP へ直す [`to_abp`] と違い、Yuzu の LegacyDecoder の読み方をそのまま写す:
/// - `[正規表現]` … URL 全体が正規表現に合う（Java の `matches()` と同じく全体一致）
/// - `h ホスト` / `host ホスト` / `IPv4 ホスト` … ホスト名がちょうど同じ
/// - `c 文字列` … ホスト名にその文字列を含む
/// - `http(s)://ホスト/` … URL がその文字列とちょうど同じ
/// - それ以外 … URL のどこかにその文字列を含む
#[derive(Debug)]
enum LegacyRule {
    Regex(fancy_regex::Regex),
    Host(String),
    HostContains(String),
    Exact(String),
    Contains(String),
}

/// [`LegacyRule`] をまとめて持ち、どれかに合うか調べる。
#[derive(Debug, Default)]
pub struct LegacyMatcher {
    rules: Vec<(LegacyRule, String)>,
}

impl LegacyMatcher {
    /// 1行ずつ読む。読めない行（短すぎる・正しくない正規表現）は飛ばす。
    pub fn new<'a>(lines: impl IntoIterator<Item = &'a str>) -> Self {
        let rules = lines
            .into_iter()
            .filter_map(|line| parse_legacy(line).map(|r| (r, line.to_owned())))
            .collect();
        Self { rules }
    }

    pub fn len(&self) -> usize {
        self.rules.len()
    }

    pub fn is_empty(&self) -> bool {
        self.rules.is_empty()
    }

    /// 合った最初の行（無ければ None）。
    pub fn find(&self, url: &str) -> Option<&str> {
        if self.rules.is_empty() {
            return None;
        }
        let host = host_of(url);
        self.rules
            .iter()
            .find(|(rule, _)| match rule {
                LegacyRule::Regex(re) => re.is_match(url).unwrap_or(false),
                LegacyRule::Host(h) => host.as_deref() == Some(h.as_str()),
                LegacyRule::HostContains(s) => match &host {
                    Some(h) => h.contains(s.as_str()),
                    None => url.contains(s.as_str()),
                },
                LegacyRule::Exact(s) => url == s,
                LegacyRule::Contains(s) => url.contains(s.as_str()),
            })
            .map(|(_, line)| line.as_str())
    }
}

fn parse_legacy(line: &str) -> Option<LegacyRule> {
    if line.chars().count() <= 2 {
        return None;
    }
    if line.starts_with('[') && line.ends_with(']') {
        let re = &line[1..line.len() - 1];
        return match fancy_regex::Regex::new(&format!("\\A(?:{re})\\z")) {
            Ok(re) => Some(LegacyRule::Regex(re)),
            Err(e) => {
                tracing::warn!("skip legacy regex rule: {e}");
                None
            }
        };
    }
    if let Some(space) = line.find(' ')
        && space > 0
    {
        let head = &line[..space];
        let rest = &line[space + 1..];
        if (is_ipv4(head) && !rest.is_empty()) || head == "h" || head == "host" {
            return Some(LegacyRule::Host(rest.to_owned()));
        }
        if head == "c" {
            return Some(LegacyRule::HostContains(rest.to_owned()));
        }
    }
    if let Some(host) = line
        .strip_prefix("http://")
        .or_else(|| line.strip_prefix("https://"))
        .map(|h| h.strip_suffix('/').unwrap_or(h))
        && !host.is_empty()
        && host
            .bytes()
            .all(|b| b.is_ascii_digit() || b.is_ascii_lowercase() || matches!(b, b'.' | b'-'))
    {
        return Some(LegacyRule::Exact(line.to_owned()));
    }
    Some(LegacyRule::Contains(line.to_owned()))
}

/// URL のホスト名（Android の `Uri.getHost()` と同じく、無ければ None。IPv6 の角かっこは外す）。
pub(crate) fn host_of(url: &str) -> Option<String> {
    let parsed = url::Url::parse(url).ok()?;
    parsed.host_str().filter(|h| !h.is_empty()).map(|h| {
        h.strip_prefix('[')
            .and_then(|h| h.strip_suffix(']'))
            .unwrap_or(h)
            .to_owned()
    })
}

/// 読み込んだ文字（hosts ファイル・利用者の一覧）を1行1件にする（Yuzu の AdBlockDecoder と同じ）。
/// - 前後の空白を除き、空の行は捨てる
/// - `skip_comments` なら `#` か `//` で始まる行を捨てる
/// - `127.0.0.1` / `0.0.0.0` で始まる行は、その部分を `h` に置き換える（hosts の形）
pub fn decode_lines(text: &str, skip_comments: bool) -> Vec<String> {
    text.lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .filter(|l| !(skip_comments && (l.starts_with('#') || l.starts_with("//"))))
        .map(|l| {
            if l.starts_with("127.0.0.1") {
                l.replace("127.0.0.1", "h")
            } else if l.starts_with("0.0.0.0") {
                l.replace("0.0.0.0", "h")
            } else {
                l.to_owned()
            }
        })
        .collect()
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
    fn legacy_matcher_keeps_yuzu_meaning() {
        let m = LegacyMatcher::new([
            "h ads.example.com",
            "c track",
            "https://exact.test/",
            "[^https://re\\.test/(a|b)$]",
            "/banner/",
            "ab",
            "[(unclosed]",
        ]);
        assert_eq!(m.len(), 5);
        assert_eq!(m.find("https://ads.example.com/x"), Some("h ads.example.com"));
        // ホストはちょうど同じときだけ（下の名前は別）
        assert_eq!(m.find("https://sub.ads.example.com/x"), None);
        assert_eq!(m.find("https://cdn.tracker.test/"), Some("c track"));
        assert_eq!(m.find("https://exact.test/"), Some("https://exact.test/"));
        assert_eq!(m.find("https://exact.test/page"), None);
        assert_eq!(m.find("https://re.test/a"), Some("[^https://re\\.test/(a|b)$]"));
        assert_eq!(m.find("https://re.test/ab"), None);
        assert_eq!(m.find("https://x.test/banner/1.png"), Some("/banner/"));
        assert_eq!(m.find("https://x.test/"), None);
    }

    #[test]
    fn decodes_hosts_lines() {
        let lines = decode_lines("# c\n127.0.0.1 ads.test\n  0.0.0.0 x.test \n\n// note\nplain", true);
        assert_eq!(lines, ["h ads.test", "h x.test", "plain"]);
        assert_eq!(decode_lines("# kept", false), ["# kept"]);
    }

    #[test]
    fn builds_text() {
        let t = rules_text(["h ads.test"], ["https://ok.test/"]);
        assert_eq!(t, "||ads.test^\n@@||ok.test^\n");
    }
}
