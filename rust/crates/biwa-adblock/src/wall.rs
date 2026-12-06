// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 「広告ブロックを切ってください」の壁（ページにかぶさる幕）の文言か見分ける。
//!
//! ページ側のスクリプトが、画面を覆っている幕の文字を集めて送ってくる。ここではその文字が
//! 広告ブロック対策の壁らしいかだけを決める（消すかどうかは利用者に聞く）。
//! 「広告ブロック」を指す言葉と、「切って・許可して・見つけた」などの言葉の両方があるときだけ壁とする。
//! Cookie の同意やメールの登録の幕、「パーソナライズ広告を許可」だけの幕は壁にしない。

/// 長すぎる文字は本文の一部とみなして壁にしない（幕の文言はふつう短い）。
const MAX_CHARS: usize = 4000;

/// 広告ブロックを指す日本語（大文字小文字・空白を除いた形で探す）。
const ADBLOCK_JA: &[&str] = &[
    "広告ブロック",
    "広告ブロッカ",
    "広告ブロッキ",
    "アドブロック",
    "アドブロッカ",
    "広告を非表示にする",
    "広告非表示",
    "広告除去",
    "広告をブロック",
];

/// 広告ブロックを指す英語（前が英字でないところだけ。"roadblock" は外す）。
const ADBLOCK_EN: &[&str] = &["adblock", "ad block", "ads block", "content blocker", "ublock"];

/// 切って・許可して・見つけた、などの日本語。
const ASK_JA: &[&str] = &[
    "無効", "オフ", "解除", "停止", "許可", "ホワイトリスト", "除外", "検出", "検知", "使用", "利用", "お使い", "外して",
    "切って", "止めて", "外す",
];

/// 切って・許可して・見つけた、などの英語。
const ASK_EN: &[&str] = &[
    "disable",
    "turn off",
    "switch off",
    "deactivate",
    "whitelist",
    "allowlist",
    "allow ads",
    "pause",
    "detected",
    "are using",
    "you're using",
    "youre using",
];

/// 広告ブロック対策の壁の文言らしいか。
pub fn is_anti_adblock_wall(text: &str) -> bool {
    if text.chars().count() > MAX_CHARS {
        return false;
    }
    let ja = normalize_ja(text);
    let en = normalize_en(text);
    let adblock = ADBLOCK_JA.iter().any(|w| ja.contains(w)) || ADBLOCK_EN.iter().any(|w| contains_word(&en, w));
    if !adblock {
        return false;
    }
    ASK_JA.iter().any(|w| ja.contains(w)) || ASK_EN.iter().any(|w| contains_word(&en, w))
}

/// 全角の英数字を半角にして小文字にする。
fn fold_char(c: char) -> char {
    let c = match c {
        '\u{FF01}'..='\u{FF5E}' => char::from_u32(c as u32 - 0xFEE0).unwrap_or(c),
        '\u{3000}' => ' ',
        _ => c,
    };
    c.to_ascii_lowercase()
}

/// 日本語用: 空白・区切りの記号を消す（「広告 ブロック」「広告・ブロック」も拾う）。
fn normalize_ja(text: &str) -> String {
    text.chars()
        .map(fold_char)
        .filter(|c| !c.is_whitespace() && !matches!(c, '-' | '_' | '・' | '･'))
        .collect()
}

/// 英語用: 区切り（空白・ハイフン・下線）を1つの空白にする（"ad-block" は "ad block"）。
fn normalize_en(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut space = false;
    for c in text.chars().map(fold_char) {
        if c.is_whitespace() || c == '-' || c == '_' {
            space = true;
            continue;
        }
        if space && !out.is_empty() {
            out.push(' ');
        }
        space = false;
        out.push(if c == '’' { '\'' } else { c });
    }
    out
}

/// `word` が、前が英字でない位置にあるか。
fn contains_word(text: &str, word: &str) -> bool {
    text.match_indices(word)
        .any(|(i, _)| !text[..i].chars().next_back().is_some_and(|c| c.is_ascii_alphabetic()))
}

#[cfg(test)]
mod tests {
    use super::is_anti_adblock_wall;

    #[test]
    fn walls() {
        for t in [
            "当サイトでの広告表示の許可をお願いします\n当サイトは広告収入により運営されています。広告ブロックの解除にご協力いただけますと幸いです。",
            "広告ブロッカーを検出しました。無効にしてからページを再読み込みしてください。",
            "アドブロックをオフにしてください",
            "広告 ブロック 機能を 停止 して ご覧ください",
            "ＡｄＢｌｏｃｋを無効にしてください",
            "We've detected that you're using an ad blocker. Please disable it to continue.",
            "Please whitelist our site in your AdBlock settings",
            "Ad-Blocker Detected! Please turn off your ad-blocker.",
            "It looks like you’re using uBlock Origin. Please pause it on this site.",
        ] {
            assert!(is_anti_adblock_wall(t), "should be a wall: {t}");
        }
    }

    #[test]
    fn not_walls() {
        for t in [
            "当サイトはCookieを使用しています。同意する",
            "パーソナライズされた広告を許可しますか？ 同意する / 管理する",
            "メールマガジンに登録して最新情報を受け取りましょう",
            "おすすめの広告ブロックアプリ3選",
            "There is a roadblock ahead. Please turn off the engine.",
            "Subscribe to continue reading. Already a subscriber? Sign in",
            "",
        ] {
            assert!(!is_anti_adblock_wall(t), "should not be a wall: {t}");
        }
    }

    #[test]
    fn long_text_is_content() {
        let mut t = "広告ブロックを無効にしてください。".to_owned();
        t.push_str(&"本文".repeat(3000));
        assert!(!is_anti_adblock_wall(&t));
    }
}
