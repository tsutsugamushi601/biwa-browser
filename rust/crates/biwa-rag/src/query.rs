// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 検索語の正規化と、FTS5（trigram）の検索式づくり。
//!
//! - 正規化: NFKC（全角英数→半角、半角カナ→全角）＋小文字化＋いろいろな横棒を `-` にそろえる。
//!   文書側（`search_text`）にも同じ正規化をかけるので、表記ゆれの多くはここで吸収される。
//! - ハイフン回避: 語は必ず `"..."` で囲む（囲まないと `e-mail` の `-` などが演算子と解釈される）。
//!   さらにハイフンを抜いた形（`email`）も別の候補にする。
//! - 2文字以下の語: trigram の索引では引けないので LIKE で探す（日本語は2字熟語が多い）。
//! - 同義語展開: 辞書（synonyms 表）と、カタカナ語の末尾の長音（サーバー→サーバ）。

use unicode_normalization::UnicodeNormalization;

/// trigram で引ける最短の文字数。
pub const TRIGRAM_MIN: usize = 3;
/// 1つの語の候補（同義語を含む）の上限。
const MAX_ALTERNATIVES: usize = 8;
/// 検索語の数の上限。
const MAX_TERMS: usize = 8;

/// 文書・検索語の両方にかける正規化。
pub fn normalize(s: &str) -> String {
    s.nfkc()
        .map(|c| match c {
            // ハイフン・ダッシュ・マイナスの仲間（長音「ー」は別物なのでそのまま）
            '\u{2010}'..='\u{2015}' | '\u{2212}' | '\u{FE63}' | '\u{FF0D}' => '-',
            _ => c,
        })
        .flat_map(char::to_lowercase)
        .collect()
}

/// 1つの検索語と、その言い換え候補。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TermGroup {
    /// 正規化済みの候補（先頭が元の語）。重複なし。
    pub alternatives: Vec<String>,
}

impl TermGroup {
    /// どの候補も trigram で引けるか（1つでも短い候補があれば LIKE で探す）。
    pub fn fts_ok(&self) -> bool {
        self.alternatives.iter().all(|a| a.chars().count() >= TRIGRAM_MIN)
    }
}

/// 検索文を語に分ける（空白区切り）。`synonyms` は正規化済みの語から言い換えを引く。
pub fn parse_query(query: &str, synonyms: impl Fn(&str) -> Vec<String>) -> Vec<TermGroup> {
    let norm = normalize(query);
    let mut groups: Vec<TermGroup> = Vec::new();
    for raw in norm.split_whitespace() {
        // 前後の引用符・記号だけの語は捨てる
        let term = raw.trim_matches(|c: char| matches!(c, '"' | '\'' | '「' | '」' | '(' | ')'));
        if term.is_empty() || term.chars().all(|c| !c.is_alphanumeric()) {
            continue;
        }
        let mut alts = vec![term.to_owned()];
        let mut push = |s: String| {
            if !s.is_empty() && !alts.contains(&s) && alts.len() < MAX_ALTERNATIVES {
                alts.push(s);
            }
        };
        if term.contains('-') {
            push(term.replace('-', ""));
        }
        if let Some(stem) = term.strip_suffix('ー')
            && stem.chars().count() >= 2
            && stem.chars().all(is_katakana)
        {
            push(stem.to_owned());
        }
        for s in synonyms(term) {
            push(normalize(&s));
        }
        if !groups.iter().any(|g| g.alternatives[0] == alts[0]) {
            groups.push(TermGroup { alternatives: alts });
        }
        if groups.len() >= MAX_TERMS {
            break;
        }
    }
    groups
}

fn is_katakana(c: char) -> bool {
    matches!(c, '\u{30A1}'..='\u{30FA}' | 'ー')
}

/// FTS5 の語句として囲む（`"` は2つ重ねる）。
pub fn fts_phrase(s: &str) -> String {
    format!("\"{}\"", s.replace('"', "\"\""))
}

/// trigram で引ける語のグループを AND（`all = true`）か OR でつないだ MATCH 式。無ければ None。
pub fn fts_expression(groups: &[TermGroup], all: bool) -> Option<String> {
    let parts: Vec<String> = groups
        .iter()
        .filter(|g| g.fts_ok())
        .map(|g| {
            let alts: Vec<String> = g.alternatives.iter().map(|a| fts_phrase(a)).collect();
            format!("({})", alts.join(" OR "))
        })
        .collect();
    if parts.is_empty() {
        None
    } else {
        Some(parts.join(if all { " AND " } else { " OR " }))
    }
}

/// 一致が無かったときの緩い検索: 各語の3文字ずつの切れ端を OR でつなぐ
/// （「琵琶湖の水位」のような区切りの無い文でも、似た部分の多いチャンクが上に来る）。
pub fn fts_trigram_fallback(groups: &[TermGroup]) -> Option<String> {
    let mut grams: Vec<String> = Vec::new();
    for g in groups {
        let chars: Vec<char> = g.alternatives[0].chars().collect();
        if chars.len() <= TRIGRAM_MIN {
            continue;
        }
        for w in chars.windows(TRIGRAM_MIN) {
            let gram: String = w.iter().collect();
            if gram.chars().any(char::is_whitespace) || grams.contains(&gram) {
                continue;
            }
            grams.push(gram);
            if grams.len() >= 32 {
                break;
            }
        }
    }
    if grams.is_empty() {
        None
    } else {
        Some(grams.iter().map(|g| fts_phrase(g)).collect::<Vec<_>>().join(" OR "))
    }
}

/// `text` の中の `term` の数。英数字だけの語は、前後が英数字でない所だけ数える
/// （「ai」が「mail」の中に当たらないように）。日本語などは部分一致で数える。
pub fn term_count(text: &str, term: &str) -> i64 {
    if term.is_empty() {
        return 0;
    }
    let word_like = term.chars().all(|c| c.is_ascii_alphanumeric());
    let mut n = 0;
    let mut from = 0;
    while let Some(i) = text[from..].find(term) {
        let start = from + i;
        let end = start + term.len();
        let ok = !word_like
            || (!text[..start].chars().next_back().is_some_and(|c| c.is_ascii_alphanumeric())
                && !text[end..].chars().next().is_some_and(|c| c.is_ascii_alphanumeric()));
        if ok {
            n += 1;
        }
        from = start + term.chars().next().map_or(1, char::len_utf8);
    }
    n
}

/// LIKE の値（`%` `_` `\` を逃がす。`ESCAPE '\'` と組で使う）。
pub fn like_pattern(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    out.push('%');
    for c in s.chars() {
        if matches!(c, '%' | '_' | '\\') {
            out.push('\\');
        }
        out.push(c);
    }
    out.push('%');
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn no_syn(_: &str) -> Vec<String> {
        Vec::new()
    }

    #[test]
    fn normalizes_width_case_and_dashes() {
        assert_eq!(normalize("ＲＵＳＴ　ｶﾀｶﾅ"), "rust カタカナ");
        assert_eq!(normalize("e‐mail－アドレス"), "e-mail-アドレス");
        assert_eq!(normalize("サーバー"), "サーバー");
    }

    #[test]
    fn hyphen_and_long_vowel_alternatives() {
        let g = parse_query("E-Mail サーバー", no_syn);
        assert_eq!(g[0].alternatives, vec!["e-mail", "email"]);
        assert_eq!(g[1].alternatives, vec!["サーバー", "サーバ"]);
        // 2文字以下の候補ができると LIKE 扱い
        let g = parse_query("データー", no_syn);
        assert_eq!(g[0].alternatives, vec!["データー", "データ"]);
        assert!(g[0].fts_ok());
        let g = parse_query("キー", no_syn);
        assert_eq!(g[0].alternatives, vec!["キー"]);
    }

    #[test]
    fn synonyms_are_added() {
        let g = parse_query("スマホ", |t| if t == "スマホ" { vec!["スマートフォン".into()] } else { vec![] });
        assert_eq!(g[0].alternatives, vec!["スマホ", "スマートフォン"]);
        assert!(g[0].fts_ok());
        // 2文字の言い換え（pc）が入るとグループごと LIKE で探す
        let g = parse_query("パソコン", |_| vec!["PC".into()]);
        assert_eq!(g[0].alternatives, vec!["パソコン", "pc"]);
        assert!(!g[0].fts_ok());
    }

    #[test]
    fn fts_expression_quotes_terms() {
        let g = parse_query("e-mail \"引用\" 規制", no_syn);
        // 「規制」は2文字なので MATCH には入らない
        assert_eq!(fts_expression(&g, true).unwrap(), "(\"e-mail\" OR \"email\")");
        assert_eq!(g.len(), 3);
        assert!(!g[2].fts_ok());
        let quoted = fts_phrase("a\"b");
        assert_eq!(quoted, "\"a\"\"b\"");
    }

    #[test]
    fn trigram_fallback_pieces() {
        let g = parse_query("琵琶湖の水位", no_syn);
        let f = fts_trigram_fallback(&g).unwrap();
        assert_eq!(f, "\"琵琶湖\" OR \"琶湖の\" OR \"湖の水\" OR \"の水位\"");
    }

    #[test]
    fn term_count_word_boundary() {
        assert_eq!(term_count("e-mail の ai と aiの機能", "ai"), 2);
        assert_eq!(term_count("mail", "ai"), 0);
        assert_eq!(term_count("水位と水位", "水位"), 2);
        assert_eq!(term_count("ああああ", "ああ"), 3);
    }

    #[test]
    fn like_escapes() {
        assert_eq!(like_pattern("50%_\\"), "%50\\%\\_\\\\%");
    }

    #[test]
    fn drops_symbol_only_terms() {
        assert!(parse_query("  - ? 「」 ", no_syn).is_empty());
    }
}
