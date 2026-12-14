//! 登録できるドメイン（eTLD+1。例 `news.example.co.jp` なら `example.co.jp`）の見分け方。
//!
//! adblock-rust は「同じサイトか・よそのサイトか（third-party）」を決めるのにこれを使う。
//! adblock-rust に入っている一覧（`embedded-domain-resolver`。psl クレート）は .so で約 490 KB あるので外し、
//! アプリがもう持っている OkHttp の一覧（OkHttp 5 は assets の `PublicSuffixDatabase.list`、4 までは jar の `publicsuffixes.gz`）を
//! Kotlin から [load_okhttp] で受け取って使う。
//!
//! 一覧が届くまでは「最後の2つの区切り」で代わりに決める（`example.com` は正しく、`example.co.jp` は
//! `co.jp` になる）。adblock-rust は解決役が無いと panic するので、[install] は Engine を作る前に必ず呼ぶ。

use std::net::IpAddr;
use std::sync::{Arc, Once};

use adblock::url_parser::ResolvesDomain;
use arc_swap::ArcSwapOption;

static LIST: ArcSwapOption<SuffixList> = ArcSwapOption::const_empty();

/// adblock-rust に解決役を渡す（何度呼んでもよい）。
pub fn install() {
    static ONCE: Once = Once::new();
    ONCE.call_once(|| {
        // 2回目以降の set は Err になるだけ（このプロセスで1つ入っていればよい）
        let _ = adblock::url_parser::set_domain_resolver(Box::new(Resolver));
    });
}

/// OkHttp の PublicSuffixDatabase の中身（4バイトの長さ＋規則の行、4バイトの長さ＋例外の行）を読む。
/// 読めた規則の数を返す。
pub fn load_okhttp(data: &[u8]) -> Result<usize, &'static str> {
    let list = SuffixList::parse_okhttp(data)?;
    let n = list.len();
    LIST.store(Some(Arc::new(list)));
    install();
    Ok(n)
}

/// 一覧が届いているか（調べもの用）。
pub fn loaded() -> bool {
    LIST.load().is_some()
}

struct Resolver;

impl ResolvesDomain for Resolver {
    fn get_host_domain(&self, host: &str) -> (usize, usize) {
        if host.is_empty() {
            return (0, 0);
        }
        let list = LIST.load();
        domain_range(list.as_deref(), host)
    }

    fn is_public_suffix(&self, domain: &str) -> bool {
        if is_ip(domain) {
            return false;
        }
        let list = LIST.load();
        let labels = domain.split('.').count();
        suffix_labels(list.as_deref(), domain) >= labels
    }
}

fn is_ip(host: &str) -> bool {
    host.starts_with('[') || host.parse::<IpAddr>().is_ok()
}

/// `host` の中で登録できるドメインが占める範囲。IP や、host がまるごと公開の区切り（`co.jp` など）なら全体。
fn domain_range(list: Option<&SuffixList>, host: &str) -> (usize, usize) {
    let len = host.len();
    if is_ip(host) {
        return (0, len);
    }
    let host_trim = host.strip_suffix('.').unwrap_or(host);
    let starts: Vec<usize> = std::iter::once(0)
        .chain(host_trim.match_indices('.').map(|(i, _)| i + 1))
        .collect();
    let k = suffix_labels(list, host_trim);
    if k >= starts.len() {
        return (0, len);
    }
    (starts[starts.len() - k - 1], len)
}

/// 公開の区切り（eTLD）が右から何個の区切りでできているか。一覧に無ければ1（最後の1つ）。
fn suffix_labels(list: Option<&SuffixList>, host: &str) -> usize {
    let Some(list) = list else { return 1 };
    // 一覧は小文字。大文字が混ざっていたら小文字にしてから引く（ASCII なので位置は変わらない）
    let lowered;
    let host = if host.bytes().any(|b| b.is_ascii_uppercase()) {
        lowered = host.to_ascii_lowercase();
        lowered.as_str()
    } else {
        host
    };
    // 一覧は国際化ドメインを Unicode で持つ。xn-- の付いた区切りは戻してから引く（区切りの数は変わらない）
    let unicode;
    let host = if host.contains("xn--") {
        unicode = idna::domain_to_unicode(host).0;
        unicode.as_str()
    } else {
        host
    };
    let starts: Vec<usize> = std::iter::once(0)
        .chain(host.match_indices('.').map(|(i, _)| i + 1))
        .collect();
    let n = starts.len();
    // 長い方から見て、最初に当たった規則が勝つ（例外 `!www.ck` は `*.ck` より長いので先に当たる）
    for (i, &s) in starts.iter().enumerate() {
        let tail = &host[s..];
        if list.exceptions.contains(tail) {
            return n - i - 1;
        }
        if list.rules.contains(tail) {
            return n - i;
        }
        if i + 1 < n && list.wildcards.contains(&host[starts[i + 1]..]) {
            return n - i;
        }
    }
    1
}

/// 1本の文字に並べた行を、並べ替えた位置の表で二分探索する（行ごとに文字を持つより小さい）。
struct Lines {
    text: String,
    spans: Vec<(u32, u32)>,
}

impl Lines {
    fn new(text: String) -> Self {
        let mut spans: Vec<(u32, u32)> = Vec::new();
        let mut start = 0usize;
        for (i, b) in text.bytes().enumerate() {
            if b == b'\n' {
                if i > start {
                    spans.push((start as u32, i as u32));
                }
                start = i + 1;
            }
        }
        if start < text.len() {
            spans.push((start as u32, text.len() as u32));
        }
        spans.sort_unstable_by(|a, b| span(&text, *a).cmp(span(&text, *b)));
        Lines { text, spans }
    }

    fn contains(&self, s: &str) -> bool {
        self.spans.binary_search_by(|sp| span(&self.text, *sp).cmp(s)).is_ok()
    }
}

fn span(text: &str, (a, b): (u32, u32)) -> &str {
    &text[a as usize..b as usize]
}

struct SuffixList {
    rules: Lines,
    wildcards: Lines,
    exceptions: Lines,
}

impl SuffixList {
    fn len(&self) -> usize {
        self.rules.spans.len() + self.wildcards.spans.len() + self.exceptions.spans.len()
    }

    fn parse_okhttp(data: &[u8]) -> Result<Self, &'static str> {
        fn block(data: &[u8], at: usize) -> Result<(&[u8], usize), &'static str> {
            let head = data.get(at..at + 4).ok_or("短すぎる")?;
            let n = u32::from_be_bytes([head[0], head[1], head[2], head[3]]) as usize;
            let body = data.get(at + 4..at + 4 + n).ok_or("長さが合わない")?;
            Ok((body, at + 4 + n))
        }
        let (rules, next) = block(data, 0)?;
        let (exceptions, _) = block(data, next)?;
        let rules = std::str::from_utf8(rules).map_err(|_| "UTF-8 でない")?;
        let exceptions = std::str::from_utf8(exceptions).map_err(|_| "UTF-8 でない")?;
        let mut plain = String::with_capacity(rules.len());
        let mut wild = String::new();
        for line in rules.split('\n').filter(|l| !l.is_empty()) {
            if let Some(rest) = line.strip_prefix("*.") {
                wild.push_str(rest);
                wild.push('\n');
            } else {
                plain.push_str(line);
                plain.push('\n');
            }
        }
        let list = SuffixList {
            rules: Lines::new(plain),
            wildcards: Lines::new(wild),
            exceptions: Lines::new(exceptions.to_owned()),
        };
        if list.rules.spans.is_empty() {
            return Err("規則が無い");
        }
        Ok(list)
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// 試験用の小さな一覧（OkHttp と同じ形）。
    pub(crate) fn sample() -> Vec<u8> {
        let rules = "com\njp\nco.jp\n*.ck\n東京.jp\nck\n";
        let ex = "www.ck\n";
        let mut v = Vec::new();
        v.extend_from_slice(&(rules.len() as u32).to_be_bytes());
        v.extend_from_slice(rules.as_bytes());
        v.extend_from_slice(&(ex.len() as u32).to_be_bytes());
        v.extend_from_slice(ex.as_bytes());
        v
    }

    fn dom<'a>(list: Option<&SuffixList>, host: &'a str) -> &'a str {
        let (a, b) = domain_range(list, host);
        &host[a..b]
    }

    #[test]
    fn registrable_domains() {
        let list = SuffixList::parse_okhttp(&sample()).unwrap();
        let l = Some(&list);
        assert_eq!(dom(l, "news.example.co.jp"), "example.co.jp");
        assert_eq!(dom(l, "News.Example.CO.JP"), "Example.CO.JP");
        assert_eq!(dom(l, "example.com"), "example.com");
        assert_eq!(dom(l, "a.b.example.com"), "example.com");
        // ワイルドカードと例外
        assert_eq!(dom(l, "a.b.ck"), "a.b.ck");
        assert_eq!(dom(l, "www.ck"), "www.ck");
        // 一覧に無い区切りは最後の1つが区切り
        assert_eq!(dom(l, "x.example.unknown"), "example.unknown");
        // 公開の区切りそのもの・IP は全体
        assert_eq!(dom(l, "co.jp"), "co.jp");
        assert_eq!(dom(l, "127.0.0.1"), "127.0.0.1");
        // 国際化ドメイン（xn--）は Unicode に戻して引く
        let tokyo = idna::domain_to_ascii("東京.jp").unwrap();
        let host = format!("a.example.{tokyo}");
        assert_eq!(dom(l, &host), format!("example.{tokyo}"));
    }

    #[test]
    fn fallback_without_list() {
        assert_eq!(dom(None, "news.example.com"), "example.com");
        assert_eq!(dom(None, "localhost"), "localhost");
    }

    #[test]
    fn rejects_broken_data() {
        assert!(SuffixList::parse_okhttp(&[0, 0, 0, 9, b'a']).is_err());
        assert!(SuffixList::parse_okhttp(&[]).is_err());
    }
}
