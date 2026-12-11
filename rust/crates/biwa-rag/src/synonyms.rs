// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 同義語（言い換え）の組。画面では「1行に1組、語は `,`・`、`・`=`・空白で区切る」文として編集する。
//!
//! 検索の語が組のどれかに当たると、組のほかの語でも探す（`query.rs`）。

/// 初めて作った索引に入れる組。
pub(crate) const DEFAULT_SYNONYMS: &[&[&str]] = &[
    &["スマホ", "スマートフォン"],
    &["パソコン", "pc"],
    &["メール", "email"],
    &["ウェブ", "web"],
    &["アプリ", "アプリケーション"],
    &["ai", "人工知能"],
    &["ブラウザ", "browser"],
    &["ログイン", "サインイン"],
    &["インターネット", "ネット"],
    &["データベース", "db"],
    &["携帯電話", "ケータイ"],
    &["検索", "サーチ"],
];

/// 組の数の上限（多すぎると検索の語が膨らむ）。
pub const MAX_GROUPS: usize = 500;
/// 1つの組の語の数の上限。
pub const MAX_TERMS_PER_GROUP: usize = 20;
/// 1つの語の長さの上限（文字）。
pub const MAX_TERM_CHARS: usize = 40;

pub fn default_groups() -> Vec<Vec<String>> {
    DEFAULT_SYNONYMS
        .iter()
        .map(|g| g.iter().map(|s| (*s).to_owned()).collect())
        .collect()
}

/// 文を読んだ結果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SynonymText {
    pub groups: Vec<Vec<String>>,
    /// 使えなかった行（1から数えた行番号と理由。画面に出してよい日本語）。
    pub skipped: Vec<(usize, String)>,
}

/// 「1行に1組」の文を組に分ける。空行と `#` で始まる行は飛ばす。
pub fn parse_text(text: &str) -> SynonymText {
    let mut groups = Vec::new();
    let mut skipped = Vec::new();
    for (i, line) in text.lines().enumerate() {
        let no = i + 1;
        let line = line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let mut terms: Vec<String> = Vec::new();
        for t in
            line.split(|c: char| matches!(c, ',' | '、' | '，' | '=' | '＝') || c.is_whitespace())
        {
            let t = t.trim();
            if !t.is_empty() && !terms.iter().any(|x| x == t) {
                terms.push(t.to_owned());
            }
        }
        if terms.len() < 2 {
            skipped.push((
                no,
                biwa_i18n::tr!("rag_syn_too_few", "語が2つ以上ありません"),
            ));
        } else if terms.len() > MAX_TERMS_PER_GROUP {
            skipped.push((
                no,
                biwa_i18n::tr!(
                    "rag_syn_too_many_terms",
                    "語が多すぎます（%1$s個まで）",
                    MAX_TERMS_PER_GROUP
                ),
            ));
        } else if let Some(t) = terms.iter().find(|t| t.chars().count() > MAX_TERM_CHARS) {
            let head: String = t.chars().take(12).collect();
            skipped.push((
                no,
                biwa_i18n::tr!(
                    "rag_syn_term_too_long",
                    "「%1$s…」が長すぎます（%2$s文字まで）",
                    head,
                    MAX_TERM_CHARS
                ),
            ));
        } else if groups.len() >= MAX_GROUPS {
            skipped.push((
                no,
                biwa_i18n::tr!(
                    "rag_syn_too_many_groups",
                    "組が多すぎます（%1$s組まで）",
                    MAX_GROUPS
                ),
            ));
        } else {
            groups.push(terms);
        }
    }
    SynonymText { groups, skipped }
}

/// 組を「1行に1組」の文にする（`parse_text` で読み戻せる形）。
pub fn format_text(groups: &[Vec<String>]) -> String {
    let mut s = String::new();
    for g in groups {
        s.push_str(&g.join(", "));
        s.push('\n');
    }
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_separators_comments_and_errors() {
        let r = parse_text(
            "# メモ\nびわ湖, 琵琶湖\n\nスマホ、スマートフォン　携帯\nひとつだけ\nA = B = A\n",
        );
        assert_eq!(
            r.groups,
            vec![
                vec!["びわ湖".to_owned(), "琵琶湖".to_owned()],
                vec![
                    "スマホ".to_owned(),
                    "スマートフォン".to_owned(),
                    "携帯".to_owned()
                ],
                vec!["A".to_owned(), "B".to_owned()],
            ]
        );
        assert_eq!(r.skipped.len(), 1);
        assert_eq!(r.skipped[0].0, 5);
    }

    #[test]
    fn limits() {
        let long = "あ".repeat(MAX_TERM_CHARS + 1);
        let r = parse_text(&format!("{long}, い"));
        assert!(r.groups.is_empty());
        assert!(r.skipped[0].1.contains("長すぎます"));

        let many = (0..=MAX_TERMS_PER_GROUP)
            .map(|i| format!("w{i}"))
            .collect::<Vec<_>>()
            .join(",");
        assert!(parse_text(&many).groups.is_empty());

        let lines = (0..MAX_GROUPS + 3)
            .map(|i| format!("a{i}, b{i}\n"))
            .collect::<String>();
        let r = parse_text(&lines);
        assert_eq!(r.groups.len(), MAX_GROUPS);
        assert_eq!(r.skipped.len(), 3);
    }

    #[test]
    fn format_round_trips() {
        let g = default_groups();
        assert_eq!(parse_text(&format_text(&g)).groups, g);
    }
}
