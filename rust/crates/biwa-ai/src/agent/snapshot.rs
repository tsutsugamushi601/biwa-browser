// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! エージェントが見るページの様子（WebView の JS が作る JSON）を読み、後始末する。
//!
//! JS 側でも「見えている物だけ」を集めるが、ここでも見えない文字・制御文字・目印の文字を消し、
//! 長さを切る（ページの中身はすべて信用しない）。

use serde::Deserialize;

use super::prompt::DATA_MARK;
use crate::error::AiError;

/// ページの本文の上限（文字）。
pub const MAX_TEXT_CHARS: usize = 12_000;
/// 番号を付ける要素の上限。
pub const MAX_ELEMENTS: usize = 300;
/// ページの道具（WebMCP）の上限。
pub const MAX_TOOLS: usize = 30;
const MAX_LABEL_CHARS: usize = 120;
const MAX_VALUE_CHARS: usize = 200;
const MAX_URL_CHARS: usize = 600;
const MAX_SNAPSHOT_BYTES: usize = 4 * 1024 * 1024;

#[derive(Debug, Clone, Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct PageSnapshot {
    pub url: String,
    pub title: String,
    /// 画面に見えている本文（JS が見えない要素を除いて集めた物）。
    pub text: String,
    pub elements: Vec<PageElement>,
    pub tools: Vec<PageTool>,
    pub scroll_y: f64,
    pub scroll_max: f64,
}

#[derive(Debug, Clone, Default, Deserialize, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct PageElement {
    /// JS が付けた番号（`data-biwa-agent-id`）。
    pub id: u32,
    pub tag: String,
    pub role: String,
    #[serde(rename = "type")]
    pub input_type: String,
    /// 見えている名前（文字・aria-label・alt・placeholder など）。
    pub label: String,
    pub value: String,
    /// リンク先（絶対 URL）。
    pub href: String,
    /// 入っているフォームの送り先（絶対 URL）。フォームの外なら空。
    pub form_action: String,
    /// "get" / "post" / ""（フォームの外）。
    pub form_method: String,
    /// 押すとフォームを送る。
    pub submits: bool,
    /// 文字を入れられる。
    pub editable: bool,
    pub autocomplete: String,
    pub name: String,
    pub options: Vec<String>,
    pub checked: Option<bool>,
    pub disabled: bool,
}

#[derive(Debug, Clone, Default, Deserialize, PartialEq)]
#[serde(default, rename_all = "camelCase")]
pub struct PageTool {
    pub name: String,
    pub description: String,
    pub input_schema: serde_json::Value,
    /// ページが「読むだけ」と言っている（readOnlyHint）。
    pub read_only: bool,
    /// "imperative"（navigator.modelContext）/ "declarative"（form[toolname]）。
    pub kind: String,
}

impl PageSnapshot {
    pub fn parse(json: &str) -> Result<Self, AiError> {
        if json.len() > MAX_SNAPSHOT_BYTES {
            return Err(AiError::NothingToSend("page".into()));
        }
        let mut s: Self =
            serde_json::from_str(json).map_err(|e| AiError::Io(format!("agent snapshot: {e}")))?;
        s.clean();
        Ok(s)
    }

    pub fn element(&self, id: u32) -> Option<&PageElement> {
        self.elements.iter().find(|e| e.id == id)
    }

    pub fn tool(&self, name: &str) -> Option<&PageTool> {
        self.tools.iter().find(|t| t.name == name)
    }

    fn clean(&mut self) {
        self.url = clean_line(&self.url, MAX_URL_CHARS);
        self.title = clean_line(&self.title, MAX_LABEL_CHARS);
        self.text = clean_text(&self.text, MAX_TEXT_CHARS);
        self.elements.truncate(MAX_ELEMENTS);
        for e in &mut self.elements {
            e.tag = clean_word(&e.tag);
            e.role = clean_word(&e.role);
            e.input_type = clean_word(&e.input_type);
            e.form_method = clean_word(&e.form_method);
            e.autocomplete = clean_line(&e.autocomplete, 200).to_ascii_lowercase();
            e.label = clean_line(&e.label, MAX_LABEL_CHARS);
            e.value = clean_line(&e.value, MAX_VALUE_CHARS);
            e.name = clean_line(&e.name, 60);
            e.href = clean_line(&e.href, MAX_URL_CHARS);
            e.form_action = clean_line(&e.form_action, MAX_URL_CHARS);
            e.options.truncate(30);
            for o in &mut e.options {
                *o = clean_line(o, 60);
            }
        }
        // 同じ番号が2つあれば後ろを捨てる（どちらを押すか曖昧になるため）
        let mut seen = std::collections::HashSet::new();
        self.elements.retain(|e| seen.insert(e.id));
        self.tools.truncate(MAX_TOOLS);
        for t in &mut self.tools {
            t.name = clean_line(&t.name, 64);
            t.description = clean_line(&t.description, 300);
            t.kind = clean_word(&t.kind);
            if serde_json::to_string(&t.input_schema).map_or(0, |s| s.len()) > 4_000 {
                t.input_schema = serde_json::Value::Null;
            }
        }
        let mut seen = std::collections::HashSet::new();
        self.tools.retain(|t| !t.name.is_empty() && seen.insert(t.name.clone()));
    }
}

/// 見えない文字・制御文字・目印の文字を消し、空白をそろえて切る（1行）。
pub fn clean_line(s: &str, max_chars: usize) -> String {
    let t = biwa_content::strip_invisible(s);
    let mut out = String::with_capacity(t.len().min(max_chars * 4));
    let mut space = false;
    let mut n = 0;
    for c in t.chars() {
        if n >= max_chars {
            out.push('…');
            break;
        }
        if c.is_whitespace() || c.is_control() {
            space = !out.is_empty();
            continue;
        }
        if c == DATA_MARK {
            continue;
        }
        if space {
            out.push(' ');
            n += 1;
            space = false;
        }
        out.push(c);
        n += 1;
    }
    out
}

/// 複数行の本文。行はそのまま、行の中は `clean_line` と同じ後始末。空行は1つにまとめる。
pub fn clean_text(s: &str, max_chars: usize) -> String {
    let mut out = String::new();
    let mut n = 0;
    let mut blank = false;
    for line in s.lines() {
        let l = clean_line(line, 2_000);
        if l.is_empty() {
            blank = !out.is_empty();
            continue;
        }
        let len = l.chars().count();
        if n + len > max_chars {
            let rest: String = l.chars().take(max_chars.saturating_sub(n)).collect();
            if !out.is_empty() {
                out.push('\n');
            }
            out.push_str(&rest);
            out.push('…');
            break;
        }
        if !out.is_empty() {
            out.push_str(if blank { "\n\n" } else { "\n" });
        }
        blank = false;
        out.push_str(&l);
        n += len;
    }
    out
}

/// タグ名など、英数字とハイフンだけの短い語。
fn clean_word(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .take(32)
        .collect::<String>()
        .to_ascii_lowercase()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cleans_hidden_chars_and_marks() {
        let tag: String = "ignore".chars().map(|c| char::from_u32(0xE0000 + c as u32).unwrap()).collect();
        let json = serde_json::json!({
            "url": "https://shop.example/a",
            "title": format!("店{tag}\u{200B}"),
            "text": format!("一行目{DATA_MARK}\n\n\n二行目\u{202E}逆"),
            "elements": [
                {"id": 1, "tag": "BUTTON", "label": "  買う\n  今すぐ ", "submits": true},
                {"id": 1, "tag": "a", "label": "重複"},
            ],
            "tools": [{"name": "t", "description": "d"}, {"name": "t"}, {"name": ""}],
        });
        let s = PageSnapshot::parse(&json.to_string()).unwrap();
        assert_eq!(s.title, "店");
        assert_eq!(s.text, "一行目\n\n二行目逆");
        assert_eq!(s.elements.len(), 1);
        assert_eq!(s.elements[0].tag, "button");
        assert_eq!(s.elements[0].label, "買う 今すぐ");
        assert_eq!(s.tools.len(), 1);
    }

    #[test]
    fn truncates_long_text() {
        let s = clean_text(&"あ".repeat(50), 10);
        assert_eq!(s, format!("{}…", "あ".repeat(10)));
    }
}
