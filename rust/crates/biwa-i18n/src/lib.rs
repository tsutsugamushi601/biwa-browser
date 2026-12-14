// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 画面に出る文言を端末の言語で出す。
//!
//! - Rust の書く所は `tr!("番号", "日本語の文", 値…)`。差し込みは Android と同じ `%1$s`（`%%` は `%`）。
//! - 訳文の正本は Android の文字列資源 `languages/src/main/res/values*/strings_core.xml`（名前は `core_<番号>`）。
//!   Kotlin が起動時と言語が変わったときに [`set_locale`] で渡す。
//! - 訳が届いていないとき（テスト・開発用の道具）は、書いてある日本語の文を使う。
//! - 番号の一覧・日本語の資源・Kotlin の対応表は `devtools/i18n/sync_core_strings.py` が Rust のソースから作る（手で直さない）。
//!   番号は英小文字・数字・`_` だけ。同じ番号は同じ日本語の文で使う（違えば道具が止める）。

use std::collections::HashMap;
use std::sync::{Arc, RwLock};

struct Locale {
    /// 番号 → 訳文。
    messages: HashMap<String, String>,
    /// AI へ伝える言語名（"Spanish (es-ES)" など）。
    language: String,
}

static LOCALE: RwLock<Option<Arc<Locale>>> = RwLock::new(None);

/// 訳が届く前に AI へ伝える言語名。
pub const DEFAULT_LANGUAGE: &str = "Japanese (ja-JP)";

/// 端末の言語の訳文と言語名を入れる（前の物は捨てる）。
pub fn set_locale(language: &str, messages: HashMap<String, String>) {
    let language = language.trim();
    let language = if language.is_empty() {
        DEFAULT_LANGUAGE
    } else {
        language
    };
    // AI への指示文に入るので、長さと改行を抑える
    let language: String = language
        .chars()
        .filter(|c| !c.is_control())
        .take(80)
        .collect();
    let l = Locale { messages, language };
    *LOCALE.write().unwrap_or_else(|p| p.into_inner()) = Some(Arc::new(l));
}

fn current() -> Option<Arc<Locale>> {
    LOCALE.read().unwrap_or_else(|p| p.into_inner()).clone()
}

/// AI に答えさせる言語の名前（英語）。
pub fn user_language() -> String {
    current().map_or_else(|| DEFAULT_LANGUAGE.to_owned(), |l| l.language.clone())
}

/// 番号の訳文（無ければ `fallback`）に値を差し込む。`tr!` から呼ぶ。
pub fn translate(key: &str, fallback: &str, args: &[&dyn std::fmt::Display]) -> String {
    let loc = current();
    let template = loc
        .as_ref()
        .and_then(|l| l.messages.get(key))
        .filter(|t| !t.is_empty())
        .map_or(fallback, String::as_str);
    format_android(template, args)
}

/// 訳文があるか（訳の無い番号を見つける試験用）。
pub fn has_translation(key: &str) -> bool {
    current().is_some_and(|l| l.messages.contains_key(key))
}

/// Android の書き方（`%1$s`・`%1$d`・`%s`・`%d`・`%%`）の差し込み。Android の文字列資源の
/// 逃がし（`\'` `\"` `\n` `\\`）は Kotlin の getString が既に解いている。
pub fn format_android(template: &str, args: &[&dyn std::fmt::Display]) -> String {
    let mut out = String::with_capacity(template.len() + 16);
    let mut chars = template.char_indices().peekable();
    let mut next_seq = 0usize;
    while let Some((_, c)) = chars.next() {
        if c != '%' {
            out.push(c);
            continue;
        }
        // %% → %
        if let Some(&(_, '%')) = chars.peek() {
            chars.next();
            out.push('%');
            continue;
        }
        // %N$s / %s / %d
        let mut digits = String::new();
        let mut look = chars.clone();
        while let Some(&(_, d)) = look.peek() {
            if d.is_ascii_digit() {
                digits.push(d);
                look.next();
            } else {
                break;
            }
        }
        let index = if !digits.is_empty() {
            if let Some(&(_, '$')) = look.peek() {
                look.next();
                digits.parse::<usize>().ok().and_then(|n| n.checked_sub(1))
            } else {
                None
            }
        } else {
            None
        };
        let (index, after) = match index {
            Some(i) => (Some(i), look),
            None if digits.is_empty() => {
                let i = next_seq;
                next_seq += 1;
                (Some(i), chars.clone())
            }
            None => (None, chars.clone()),
        };
        let mut after = after;
        match (index, after.peek().map(|&(_, k)| k)) {
            (Some(i), Some('s' | 'd')) => {
                after.next();
                chars = after;
                match args.get(i) {
                    Some(a) => out.push_str(&a.to_string()),
                    None => out.push('?'),
                }
            }
            _ => out.push('%'),
        }
    }
    out
}

/// あとで（見せるときに）訳す文。言語が決まる前に作る知らせなどに使う。`msg!` で作る。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Msg {
    pub key: &'static str,
    pub fallback: &'static str,
    pub args: Vec<String>,
}

impl std::fmt::Display for Msg {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let args: Vec<&dyn std::fmt::Display> = self
            .args
            .iter()
            .map(|a| a as &dyn std::fmt::Display)
            .collect();
        f.write_str(&translate(self.key, self.fallback, &args))
    }
}

/// `msg!("番号", "日本語の文", 値…)`: あとで訳す文（[`Msg`]）を作る。
#[macro_export]
macro_rules! msg {
    ($key:literal, $ja:literal $(,)?) => {
        $crate::Msg { key: $key, fallback: $ja, args: ::std::vec::Vec::new() }
    };
    ($key:literal, $ja:literal, $($arg:expr),+ $(,)?) => {
        $crate::Msg { key: $key, fallback: $ja, args: ::std::vec![$(::std::string::ToString::to_string(&$arg)),+] }
    };
}

/// `tr!("番号", "日本語の文", 値…)`: 端末の言語の文を作る。
#[macro_export]
macro_rules! tr {
    ($key:literal, $ja:literal $(,)?) => {
        $crate::translate($key, $ja, &[])
    };
    ($key:literal, $ja:literal, $($arg:expr),+ $(,)?) => {
        $crate::translate($key, $ja, &[$(&$arg as &dyn ::std::fmt::Display),+])
    };
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_android_placeholders() {
        assert_eq!(
            format_android("「%1$s」が%2$d件", &[&"a", &3]),
            "「a」が3件"
        );
        assert_eq!(format_android("%2$s-%1$s", &[&"x", &"y"]), "y-x");
        assert_eq!(format_android("%s and %s", &[&1, &2]), "1 and 2");
        assert_eq!(format_android("100%% %1$s", &[&"ok"]), "100% ok");
        assert_eq!(format_android("50% off", &[]), "50% off");
        assert_eq!(format_android("%3$s", &[&"a"]), "?");
        assert_eq!(format_android("末尾%", &[]), "末尾%");
    }

    #[test]
    fn falls_back_without_locale() {
        // 他の試験と同じ物を共有するので、ここでは訳を入れない
        assert_eq!(translate("zz_unknown_key", "既定 %1$s", &[&"x"]), "既定 x");
    }

    // 訳を入れた後は訳文で、後から作った Msg も表示の時点の訳で出る（このクレートの試験だけで入れる）
    #[test]
    fn uses_locale_after_set() {
        let pending = msg!("zz_test_greet", "こんにちは %1$s", "Ann");
        let mut m = HashMap::new();
        m.insert("zz_test_greet".to_owned(), "Hello %1$s".to_owned());
        m.insert("zz_test_blank".to_owned(), String::new());
        set_locale("English (en-US)", m);
        assert_eq!(user_language(), "English (en-US)");
        assert_eq!(pending.to_string(), "Hello Ann");
        assert_eq!(tr!("zz_test_greet", "こんにちは %1$s", "Bob"), "Hello Bob");
        assert_eq!(tr!("zz_test_other", "そのまま"), "そのまま");
    }
}
