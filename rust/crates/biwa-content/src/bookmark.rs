// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! ブックマークの HTML（Netscape 形式。Chrome・Firefox などが書き出す物）の読み書き。
//!
//! 木の形は「親の番号つきの平らな一覧」でやり取りする（先に親、後に子の順）。
//! 読むときの決まりは Yuzu の NetscapeBookmarkParser と同じ:
//! 文書型が `<!DOCTYPE NETSCAPE-Bookmark-file-1>` で、本文の最初の `<DL>` から読む。
//! 書くときは題名と URL の `&` `<` `>` `"` を文字参照にする（Yuzu の版はそのまま書いていた）。

use base64::Engine as _;
use base64::prelude::BASE64_STANDARD;
use dom_query::{Document, NodeRef};

/// ブックマーク1件（フォルダかサイト）。
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct BookmarkNode {
    /// 親フォルダの、この一覧の中の番号（一番上なら None）。親は必ず先に出てくる。
    pub parent: Option<usize>,
    pub title: String,
    /// サイトの URL。None ならフォルダ。
    pub url: Option<String>,
    /// 足した日時（Unix 秒。分からなければ 0）。
    pub add_date: i64,
    /// サイトのアイコン（`ICON="data:image/png;base64,..."` を戻した中身）。
    pub icon: Option<Vec<u8>>,
}

impl BookmarkNode {
    pub fn is_folder(&self) -> bool {
        self.url.is_none()
    }
}

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum BookmarkError {
    #[error("ブックマークの HTML（Netscape 形式）ではありません")]
    NotNetscape,
}

const DOCTYPE: &str = "<!DOCTYPE NETSCAPE-Bookmark-file-1>";

/// ブックマークの HTML を読む。
pub fn parse_netscape(html: &str) -> Result<Vec<BookmarkNode>, BookmarkError> {
    let head = html.trim_start_matches('\u{feff}').trim_start();
    if !head
        .get(..DOCTYPE.len())
        .is_some_and(|h| h.eq_ignore_ascii_case(DOCTYPE))
    {
        return Err(BookmarkError::NotNetscape);
    }
    let doc = Document::from(html);
    let body = doc.body().ok_or(BookmarkError::NotNetscape)?;
    let root = body
        .element_children()
        .into_iter()
        .find(|n| n.has_name("dl"))
        .ok_or(BookmarkError::NotNetscape)?;
    let mut out = Vec::new();
    read_list(&root, None, &mut out, 0)?;
    Ok(out)
}

/// 深すぎる入れ子（壊れた・悪意のある文書）で止める。
const MAX_DEPTH: usize = 64;

fn read_list(
    dl: &NodeRef<'_>,
    parent: Option<usize>,
    out: &mut Vec<BookmarkNode>,
    depth: usize,
) -> Result<(), BookmarkError> {
    if depth > MAX_DEPTH {
        return Ok(());
    }
    for child in dl.element_children() {
        // `<DL><p>` の `<p>` の中に入ってしまった項目も拾う
        if child.has_name("p") {
            read_list(&child, parent, out, depth + 1)?;
            continue;
        }
        if !child.has_name("dt") {
            continue;
        }
        let parts = child.element_children();
        if let Some(h3) = parts.iter().find(|n| n.has_name("h3")) {
            let index = out.len();
            out.push(BookmarkNode {
                parent,
                title: clean_text(&h3.text()),
                url: None,
                add_date: date_attr(h3),
                icon: None,
            });
            let list = parts
                .iter()
                .find(|n| n.has_name("dl"))
                .ok_or(BookmarkError::NotNetscape)?;
            read_list(list, Some(index), out, depth + 1)?;
            continue;
        }
        if let Some(a) = parts.iter().find(|n| n.has_name("a")) {
            let url = a.attr("href").map(|h| h.trim().to_owned()).unwrap_or_default();
            if url.is_empty() {
                continue;
            }
            out.push(BookmarkNode {
                parent,
                title: clean_text(&a.text()),
                url: Some(url),
                add_date: date_attr(a),
                icon: a.attr("icon").and_then(|i| decode_icon(&i)),
            });
        }
    }
    Ok(())
}

/// 空白をまとめて前後を切る（Jsoup の `text()` と同じ）。
fn clean_text(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn date_attr(n: &NodeRef<'_>) -> i64 {
    n.attr("add_date")
        .and_then(|d| d.trim().parse::<i64>().ok())
        .unwrap_or(0)
}

/// `data:image/png;base64,....` の中身（大きすぎる物・読めない物は捨てる）。
fn decode_icon(icon: &str) -> Option<Vec<u8>> {
    const MAX_ICON_BYTES: usize = 256 * 1024;
    let rest = icon.trim().strip_prefix("data:")?;
    let (meta, data) = rest.split_once(',')?;
    if !meta.ends_with(";base64") || data.len() > MAX_ICON_BYTES * 4 / 3 + 4 {
        return None;
    }
    let cleaned: String = data.chars().filter(|c| !c.is_whitespace()).collect();
    BASE64_STANDARD.decode(cleaned).ok().filter(|b| !b.is_empty())
}

/// ブックマークを HTML に書く（`nodes` は [`parse_netscape`] と同じ形。親が先）。
pub fn write_netscape(nodes: &[BookmarkNode]) -> String {
    let mut children: Vec<Vec<usize>> = vec![Vec::new(); nodes.len()];
    let mut top = Vec::new();
    for (i, n) in nodes.iter().enumerate() {
        match n.parent {
            Some(p) if p < i && nodes[p].is_folder() => children[p].push(i),
            _ => top.push(i),
        }
    }
    let mut out = String::from(
        "<!DOCTYPE NETSCAPE-Bookmark-file-1>\n\
         <!-- This is an automatically generated file.\n     \
         It will be read and overwritten.\n     \
         DO NOT EDIT! -->\n\
         <META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n\
         <TITLE>Bookmarks</TITLE>\n\
         <H1>Bookmarks</H1>\n\
         <DL><p>\n",
    );
    write_items(nodes, &children, &top, 1, &mut out);
    out.push_str("</DL><p>\n");
    out
}

fn write_items(nodes: &[BookmarkNode], children: &[Vec<usize>], items: &[usize], depth: usize, out: &mut String) {
    for &i in items {
        let n = &nodes[i];
        let indent = "    ".repeat(depth);
        let date = n.add_date;
        match &n.url {
            Some(url) => {
                out.push_str(&format!(
                    "{indent}<DT><A HREF=\"{}\" ADD_DATE=\"{date}\" LAST_VISIT=\"{date}\" LAST_MODIFIED=\"{date}\">{}</A>\n",
                    escape(url),
                    escape(&n.title)
                ));
            }
            None => {
                out.push_str(&format!(
                    "{indent}<DT><H3 ADD_DATE=\"{date}\" LAST_MODIFIED=\"{date}\">{}</H3>\n{indent}<DL><p>\n",
                    escape(&n.title)
                ));
                write_items(nodes, children, &children[i], depth + 1, out);
                out.push_str(&format!("{indent}</DL><p>\n"));
            }
        }
    }
}

fn escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            _ => out.push(c),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const CHROME: &str = r#"<!DOCTYPE NETSCAPE-Bookmark-file-1>
<!-- This is an automatically generated file. -->
<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
<TITLE>Bookmarks</TITLE>
<H1>Bookmarks</H1>
<DL><p>
    <DT><H3 ADD_DATE="1700000000" PERSONAL_TOOLBAR_FOLDER="true">Bar  folder</H3>
    <DL><p>
        <DT><A HREF="https://example.com/" ADD_DATE="1700000001" ICON="data:image/png;base64,iVBORw0KGgo=">Example &amp; Co</A>
        <DT><H3>Empty</H3>
        <DL><p>
        </DL><p>
    </DL><p>
    <DT><A HREF="https://日本.jp/">日本</A>
    <DT><A HREF="">no url</A>
    <DT><A HREF="javascript:void(0)">bm</A>
</DL><p>
"#;

    #[test]
    fn reads_chrome_export() {
        let nodes = parse_netscape(CHROME).unwrap();
        let titles: Vec<_> = nodes.iter().map(|n| (n.parent, n.title.as_str(), n.is_folder())).collect();
        assert_eq!(
            titles,
            [
                (None, "Bar folder", true),
                (Some(0), "Example & Co", false),
                (Some(0), "Empty", true),
                (None, "日本", false),
                (None, "bm", false),
            ]
        );
        assert_eq!(nodes[0].add_date, 1_700_000_000);
        assert_eq!(nodes[1].url.as_deref(), Some("https://example.com/"));
        assert_eq!(nodes[1].icon.as_deref(), Some(&b"\x89PNG\r\n\x1a\n"[..]));
    }

    #[test]
    fn rejects_other_html() {
        assert_eq!(parse_netscape("<html><body><dl></dl>"), Err(BookmarkError::NotNetscape));
        assert_eq!(parse_netscape("<!DOCTYPE NETSCAPE-Bookmark-file-1><p>x"), Err(BookmarkError::NotNetscape));
    }

    #[test]
    fn round_trip_escapes() {
        let nodes = vec![
            BookmarkNode { title: "A <b>\"&".into(), ..Default::default() },
            BookmarkNode {
                parent: Some(0),
                title: "x</A><script>".into(),
                url: Some("https://x.test/?a=1&b=\"2\"".into()),
                add_date: 5,
                icon: None,
            },
            BookmarkNode { title: "top".into(), url: Some("https://t.test/".into()), ..Default::default() },
        ];
        let html = write_netscape(&nodes);
        assert!(html.contains("<H3 ADD_DATE=\"0\" LAST_MODIFIED=\"0\">A &lt;b&gt;&quot;&amp;</H3>"));
        assert!(!html.contains("<script>"));
        assert_eq!(parse_netscape(&html).unwrap(), nodes);
    }
}
