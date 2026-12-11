// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 見本の接続先（送信なし）でのエージェント。AI の代わりに、目的の欄に書いた手順を1行ずつ実行する。
//!
//! 例: `click 3` / `type 5 東京` / `enter 5 東京`（入れて Enter）/ `select 7 大阪` / `scroll down` /
//! `open https://…` / `back` / `tool 名前 {"q":"…"}` / `done 答え`。
//! 手順も安全ゲートを通るので、本物の AI なしで確認ダイアログや拒否を試せる。

use super::AgentAction;
use super::snapshot::PageSnapshot;

/// 目的の文から手順の行を読む（手順として読めない行は飛ばす）。
pub fn parse_script(goal: &str) -> Vec<AgentAction> {
    goal.lines().filter_map(parse_command).collect()
}

fn parse_command(line: &str) -> Option<AgentAction> {
    let line = line.trim();
    let (cmd, rest) = line.split_once(char::is_whitespace).unwrap_or((line, ""));
    let rest = rest.trim();
    let id_and = |r: &str| -> Option<(u32, String)> {
        let (id, t) = r.split_once(char::is_whitespace).unwrap_or((r, ""));
        Some((id.trim_matches(['[', ']', '#']).parse().ok()?, t.trim().to_owned()))
    };
    Some(match cmd.to_ascii_lowercase().as_str() {
        "click" => AgentAction::Click { id: id_and(rest)?.0 },
        "type" => {
            let (id, text) = id_and(rest)?;
            AgentAction::Type { id, text, enter: false }
        }
        "enter" => {
            let (id, text) = id_and(rest)?;
            AgentAction::Type { id, text, enter: true }
        }
        "select" => {
            let (id, value) = id_and(rest)?;
            AgentAction::Select { id, value, enter: false }
        }
        "scroll" => AgentAction::Scroll { down: rest != "up" },
        "open" | "navigate" if !rest.is_empty() => AgentAction::Navigate { url: rest.to_owned() },
        "back" => AgentAction::Back,
        "tool" => {
            let (name, args) = rest.split_once(char::is_whitespace).unwrap_or((rest, "{}"));
            if name.is_empty() {
                return None;
            }
            let args: serde_json::Value = serde_json::from_str(args.trim()).ok().filter(serde_json::Value::is_object)?;
            AgentAction::CallTool { name: name.to_owned(), args_json: args.to_string() }
        }
        "done" => AgentAction::Done { answer: rest.to_owned() },
        _ => return None,
    })
}

/// 手順が尽きたときの答え（見えたページのまとめ）。
pub fn summary(page: &PageSnapshot) -> String {
    let mut s = biwa_i18n::tr!(
        "ai_agent_sample_summary",
        "これは見本の動きです（AI には何も送っていません）。\n\nページ「%1$s」で、操作できる要素を %2$s 個見つけました。",
        page.title,
        page.elements.len()
    );
    if !page.tools.is_empty() {
        let names: Vec<&str> = page.tools.iter().map(|t| t.name.as_str()).collect();
        s.push('\n');
        s.push_str(&biwa_i18n::tr!(
            "ai_agent_sample_tools",
            "ページが用意した機能（WebMCP）: %1$s",
            names.join(", ")
        ));
    }
    s.push_str("\n\n");
    s.push_str(&biwa_i18n::tr!(
        "ai_sample_reply_tail",
        "本物の AI を使うには、設定の「AIの接続先」を開いてください。"
    ));
    s
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_script() {
        let s = parse_script("値段を調べる\nclick [3]\nenter 5 東京 駅\ntool search {\"q\":\"x\"}\ntool bad [1]\nscroll up\ndone おわり");
        assert_eq!(
            s,
            vec![
                AgentAction::Click { id: 3 },
                AgentAction::Type { id: 5, text: "東京 駅".into(), enter: true },
                AgentAction::CallTool { name: "search".into(), args_json: "{\"q\":\"x\"}".into() },
                AgentAction::Scroll { down: false },
                AgentAction::Done { answer: "おわり".into() },
            ]
        );
    }
}
