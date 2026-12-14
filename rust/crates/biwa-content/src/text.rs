// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 文字の後始末と、文字数での区切り。

/// 見えないのに AI には読める文字か（隠し命令に使われる）。
///
/// - Unicode Tag（`U+E0000..=U+E007F`）: 見えない ASCII の写し。
/// - 向きの上書き（`U+202A..=U+202E`, `U+2066..=U+2069`）: 表示と中身の順を食い違わせる。
/// - 幅ゼロの空白・語結合子（`U+200B`, `U+2060..=U+2064`, `U+FEFF`, `U+180E`）。
///
/// `U+200C`/`U+200D`（ZWNJ/ZWJ）は絵文字や他の文字体系で要るので残す。
fn is_invisible(c: char) -> bool {
    matches!(c,
        '\u{E0000}'..='\u{E007F}'
        | '\u{202A}'..='\u{202E}'
        | '\u{2066}'..='\u{2069}'
        | '\u{200B}'
        | '\u{2060}'..='\u{2064}'
        | '\u{FEFF}'
        | '\u{180E}'
    )
}

fn is_variation_selector(c: char) -> bool {
    matches!(c, '\u{FE00}'..='\u{FE0F}' | '\u{E0100}'..='\u{E01EF}')
}

/// 見えない文字を消す。異体字セレクタは1文字に1つまで残す
/// （漢字の異体字・絵文字の表示には1つで足り、2つ以上続くのは文字列の埋め込みに使われる）。
pub fn strip_invisible(s: &str) -> std::borrow::Cow<'_, str> {
    let needs = {
        let mut prev_vs = false;
        s.chars().any(|c| {
            let vs = is_variation_selector(c);
            let bad = is_invisible(c) || (vs && prev_vs);
            prev_vs = vs;
            bad
        })
    };
    if !needs {
        return std::borrow::Cow::Borrowed(s);
    }
    let mut out = String::with_capacity(s.len());
    let mut prev_vs = false;
    for c in s.chars() {
        let vs = is_variation_selector(c);
        if is_invisible(c) || (vs && prev_vs) {
            // 消した文字は「直前が異体字セレクタ」の状態を変えない（間に挟んで2つ目を通すのを防ぐ）
            continue;
        }
        prev_vs = vs;
        out.push(c);
    }
    std::borrow::Cow::Owned(out)
}

/// Markdown の空行の続きすぎ・行末の空白を整える。
pub fn tidy_markdown(md: &str) -> String {
    let mut out = String::with_capacity(md.len());
    let mut blank_run = 0usize;
    for line in md.lines() {
        let line = line.trim_end();
        if line.is_empty() {
            blank_run += 1;
            if blank_run > 1 || out.is_empty() {
                continue;
            }
        } else {
            blank_run = 0;
        }
        out.push_str(line);
        out.push('\n');
    }
    while out.ends_with('\n') {
        out.pop();
    }
    out
}

/// 文字数で切り出した1ページ。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Page {
    pub text: String,
    /// 全体の文字数（Unicode のスカラー値の数）。
    pub total_chars: u64,
    /// 続きがあるか。
    pub truncated: bool,
    /// 続きを読むときに渡す位置。
    pub next_offset: Option<u64>,
}

/// `offset` 文字目から最大 `max_chars` 文字を切り出す（0 なら残り全部）。
///
/// 途中で切るときは、切れ目の手前の後ろ3割から段落（空行）→ 改行 → 句点（。．.!?！？）の順に
/// 区切りを探して、そこで切る（文の途中で切らないため）。見つからなければ文字数ちょうどで切る。
pub fn page_chars(text: &str, offset: u64, max_chars: u64) -> Page {
    let total = text.chars().count() as u64;
    let start = offset.min(total) as usize;
    let rest_len = total as usize - start;
    let want = if max_chars == 0 {
        rest_len
    } else {
        (max_chars as usize).min(rest_len)
    };

    // 文字位置 → バイト位置
    let mut idx = text.char_indices().map(|(i, _)| i).skip(start);
    let start_b = idx.next().unwrap_or(text.len());
    if want == rest_len {
        return Page {
            text: text[start_b..].to_owned(),
            total_chars: total,
            truncated: false,
            next_offset: None,
        };
    }
    let window: &str = {
        let end_b = text[start_b..]
            .char_indices()
            .nth(want)
            .map_or(text.len(), |(i, _)| start_b + i);
        &text[start_b..end_b]
    };

    let cut_b = best_cut(window).unwrap_or(window.len());
    let piece = &window[..cut_b];
    let taken = piece.chars().count() as u64;
    Page {
        text: piece.to_owned(),
        total_chars: total,
        truncated: true,
        next_offset: Some(start as u64 + taken),
    }
}

/// 窓の後ろ3割の中で一番後ろの区切り（区切り文字の直後のバイト位置）。
fn best_cut(window: &str) -> Option<usize> {
    let n = window.chars().count();
    if n < 10 {
        return None;
    }
    let min_chars = n * 7 / 10;
    let min_b = window.char_indices().nth(min_chars).map_or(window.len(), |(i, _)| i);
    let tail = &window[min_b..];
    if let Some(p) = tail.rfind("\n\n") {
        return Some(min_b + p + 2);
    }
    if let Some(p) = tail.rfind('\n') {
        return Some(min_b + p + 1);
    }
    tail.char_indices()
        .rfind(|(_, c)| matches!(c, '。' | '．' | '！' | '？' | '!' | '?' | '.'))
        .map(|(i, c)| min_b + i + c.len_utf8())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_tag_chars_and_bidi() {
        let hidden: String = "ignore".chars().map(|c| char::from_u32(0xE0000 + c as u32).unwrap()).collect();
        let s = format!("こんにちは{hidden}世界\u{202E}abc\u{200B}");
        assert_eq!(strip_invisible(&s), "こんにちは世界abc");
    }

    #[test]
    fn keeps_single_variation_selector_and_zwj() {
        // 葛 + IVS（1つは残す）、家族の絵文字（ZWJ は残す）
        let s = "葛\u{E0100}👨\u{200D}👩";
        assert_eq!(strip_invisible(s), s);
        // 異体字セレクタの連続は2つ目以降を消す（間に Tag 文字を挟んでも同じ）
        assert_eq!(strip_invisible("a\u{FE0F}\u{FE01}\u{E0041}\u{FE02}"), "a\u{FE0F}");
    }

    #[test]
    fn borrowed_when_clean() {
        assert!(matches!(strip_invisible("ふつうの文"), std::borrow::Cow::Borrowed(_)));
    }

    #[test]
    fn page_whole_and_offset() {
        let p = page_chars("あいうえお", 0, 0);
        assert_eq!((p.text.as_str(), p.total_chars, p.truncated, p.next_offset), ("あいうえお", 5, false, None));
        let p = page_chars("あいうえお", 2, 0);
        assert_eq!(p.text, "うえお");
        let p = page_chars("あいうえお", 9, 3);
        assert_eq!((p.text.as_str(), p.truncated), ("", false));
    }

    #[test]
    fn page_cuts_at_sentence() {
        let text = "一つ目の文です。二つ目の文です。三つ目の文です。";
        let p = page_chars(text, 0, 20);
        assert!(p.truncated);
        assert_eq!(p.text, "一つ目の文です。二つ目の文です。");
        let next = page_chars(text, p.next_offset.unwrap(), 20);
        assert_eq!(next.text, "三つ目の文です。");
        assert!(!next.truncated);
    }

    #[test]
    fn page_cuts_at_paragraph() {
        let text = format!("{}\n\n{}", "あ".repeat(18), "い".repeat(30));
        let p = page_chars(&text, 0, 25);
        assert_eq!(p.text, format!("{}\n\n", "あ".repeat(18)));
        assert_eq!(p.next_offset, Some(20));
    }

    #[test]
    fn tidy_collapses_blank_lines() {
        assert_eq!(tidy_markdown("\n\n# 見出し  \n\n\n\n本文\n\n"), "# 見出し\n\n本文");
    }
}
