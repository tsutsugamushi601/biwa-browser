// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Markdown を検索用の小片（チャンク）に分ける。
//!
//! 見出しごとに区切り、その中で段落を目安の長さまでまとめる。長すぎる段落は文の切れ目で割る。
//! 各チャンクは直前の見出しを覚えておく（検索結果の表示と、埋め込みの文脈に使う）。

/// まとめる目安の文字数。
pub const TARGET_CHARS: usize = 500;
/// これを超える段落は文の切れ目で割る。
pub const MAX_CHARS: usize = 900;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Chunk {
    pub ord: u32,
    /// 直前の見出し（`#` は外す）。無ければ空。
    pub heading: String,
    pub text: String,
}

pub fn split_markdown(md: &str) -> Vec<Chunk> {
    let mut out = Vec::new();
    let mut heading = String::new();
    let mut buf = String::new();
    let mut buf_chars = 0usize;

    let flush = |out: &mut Vec<Chunk>, heading: &str, buf: &mut String, buf_chars: &mut usize| {
        let text = buf.trim();
        if !text.is_empty() {
            out.push(Chunk {
                ord: out.len() as u32,
                heading: heading.to_owned(),
                text: text.to_owned(),
            });
        }
        buf.clear();
        *buf_chars = 0;
    };

    for para in paragraphs(md) {
        if let Some(h) = heading_text(&para) {
            flush(&mut out, &heading, &mut buf, &mut buf_chars);
            heading = h.to_owned();
            continue;
        }
        for piece in split_long(&para) {
            let n = piece.chars().count();
            if buf_chars > 0 && buf_chars + n > TARGET_CHARS {
                flush(&mut out, &heading, &mut buf, &mut buf_chars);
            }
            if !buf.is_empty() {
                buf.push_str("\n\n");
            }
            buf.push_str(&piece);
            buf_chars += n;
        }
    }
    flush(&mut out, &heading, &mut buf, &mut buf_chars);
    out
}

/// 空行で段落に分ける。コードの囲み（```）の中の空行では分けない。
fn paragraphs(md: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut in_fence = false;
    for line in md.lines() {
        let is_fence = line.trim_start().starts_with("```");
        if is_fence {
            in_fence = !in_fence;
        }
        let blank = line.trim().is_empty();
        if blank && !in_fence {
            if !cur.trim().is_empty() {
                out.push(std::mem::take(&mut cur));
            }
            cur.clear();
            continue;
        }
        // 見出しは1行で1段落にする
        if !in_fence && !is_fence && heading_text(line).is_some() {
            if !cur.trim().is_empty() {
                out.push(std::mem::take(&mut cur));
            }
            out.push(line.to_owned());
            cur.clear();
            continue;
        }
        if !cur.is_empty() {
            cur.push('\n');
        }
        cur.push_str(line);
    }
    if !cur.trim().is_empty() {
        out.push(cur);
    }
    out
}

fn heading_text(line: &str) -> Option<&str> {
    let t = line.trim_start();
    let hashes = t.chars().take_while(|&c| c == '#').count();
    if (1..=6).contains(&hashes) && t[hashes..].starts_with(' ') {
        Some(t[hashes..].trim())
    } else {
        None
    }
}

/// 長い段落を文の切れ目（。！？.!? と改行）で MAX_CHARS 以下に割る。切れ目が無ければ文字数で割る。
fn split_long(para: &str) -> Vec<String> {
    if para.chars().count() <= MAX_CHARS {
        return vec![para.to_owned()];
    }
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut cur_n = 0usize;
    for sentence in sentences(para) {
        let n = sentence.chars().count();
        if cur_n > 0 && cur_n + n > TARGET_CHARS {
            out.push(std::mem::take(&mut cur));
            cur_n = 0;
        }
        if n > MAX_CHARS {
            // 切れ目の無い長い文は文字数で割る
            let chars: Vec<char> = sentence.chars().collect();
            for part in chars.chunks(TARGET_CHARS) {
                out.push(part.iter().collect());
            }
            continue;
        }
        cur.push_str(sentence);
        cur_n += n;
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out.into_iter().filter(|s| !s.trim().is_empty()).collect()
}

fn sentences(s: &str) -> impl Iterator<Item = &str> {
    let mut start = 0;
    let mut iter = s.char_indices().peekable();
    std::iter::from_fn(move || {
        while let Some((i, c)) = iter.next() {
            let end_mark = matches!(c, '。' | '！' | '？' | '\n')
                || (matches!(c, '.' | '!' | '?') && iter.peek().is_none_or(|(_, n)| n.is_whitespace()));
            if end_mark {
                let end = i + c.len_utf8();
                let piece = &s[start..end];
                start = end;
                return Some(piece);
            }
        }
        if start < s.len() {
            let piece = &s[start..];
            start = s.len();
            Some(piece)
        } else {
            None
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn splits_by_heading_and_keeps_heading() {
        let md = "前書き。\n\n## 一章\n\n一章の本文。\n\n## 二章\n\n二章の本文。";
        let c = split_markdown(md);
        assert_eq!(c.len(), 3);
        assert_eq!((c[0].heading.as_str(), c[0].text.as_str()), ("", "前書き。"));
        assert_eq!((c[1].heading.as_str(), c[1].text.as_str()), ("一章", "一章の本文。"));
        assert_eq!((c[2].heading.as_str(), c[2].ord), ("二章", 2));
    }

    #[test]
    fn merges_short_paragraphs_up_to_target() {
        let para = "あ".repeat(200);
        let md = [para.as_str(); 5].join("\n\n");
        let c = split_markdown(&md);
        // 200+200 ≤ 500 なので2段落ずつ
        assert_eq!(c.len(), 3);
        assert!(c.iter().all(|x| x.text.chars().filter(|&ch| ch == 'あ').count() <= 400));
    }

    #[test]
    fn splits_long_paragraph_at_sentences() {
        let sentence = format!("{}。", "い".repeat(99));
        let md = sentence.repeat(20); // 2000 文字の1段落
        let c = split_markdown(&md);
        assert!(c.len() >= 4);
        for x in &c {
            assert!(x.text.chars().count() <= TARGET_CHARS);
            assert!(x.text.ends_with('。'));
        }
        let joined: String = c.iter().map(|x| x.text.as_str()).collect();
        assert_eq!(joined, md);
    }

    #[test]
    fn keeps_code_fence_together() {
        let md = "説明\n\n```\nfn a() {}\n\nfn b() {}\n```\n\n後書き";
        let c = split_markdown(md);
        assert_eq!(c.len(), 1);
        assert!(c[0].text.contains("fn a() {}\n\nfn b() {}"));
    }

    #[test]
    fn hashtag_is_not_heading() {
        let c = split_markdown("#タグ と本文");
        assert_eq!(c[0].heading, "");
        assert_eq!(c[0].text, "#タグ と本文");
    }
}
