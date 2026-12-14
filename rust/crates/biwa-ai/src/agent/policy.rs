// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! エージェントの操作を通してよいかの判定（ポリシーゲート）。
//!
//! AI がページの隠し命令に乗せられても、ここで止まるようにする最後の層。
//! - 送信・購入・公開・削除・別のサイトへ行く操作 → 人の確認（Android のダイアログ）
//! - パスワード・カード番号などの欄への入力、`javascript:` などへの移動 → 拒否
//! - 番号の無い要素・ページに無い道具 → 拒否

use super::AgentAction;
use super::snapshot::{PageElement, PageSnapshot};
use biwa_i18n::tr;

/// 確認が要る理由の種類。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RiskKind {
    /// フォームを送る・データを送る。
    Submit,
    /// 買う・払う・申し込む。
    Purchase,
    /// 投稿・公開・共有。
    Publish,
    /// 消す・退会・解約。
    Delete,
    /// 開始したのと別のサイトへ行く・送る。
    CrossOrigin,
    /// ページが用意した道具（WebMCP）で書き込みをする。
    PageTool,
}

impl RiskKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Submit => "submit",
            Self::Purchase => "purchase",
            Self::Publish => "publish",
            Self::Delete => "delete",
            Self::CrossOrigin => "cross_origin",
            Self::PageTool => "page_tool",
        }
    }

    pub fn label(self) -> String {
        match self {
            Self::Submit => tr!("ai_risk_submit", "情報の送信"),
            Self::Purchase => tr!("ai_risk_purchase", "購入・支払い・申し込み"),
            Self::Publish => tr!("ai_risk_publish", "投稿・公開"),
            Self::Delete => tr!("ai_risk_delete", "削除・退会・解約"),
            Self::CrossOrigin => tr!("ai_risk_cross_origin", "別のサイトへの移動・送信"),
            Self::PageTool => tr!("ai_risk_page_tool", "ページの機能（WebMCP）による書き込み"),
        }
    }

    /// 取り消せない・お金が動く物。
    pub fn destructive(self) -> bool {
        matches!(self, Self::Purchase | Self::Delete)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Verdict {
    Allow,
    Confirm { kind: RiskKind, target_origin: String },
    Block { reason: String },
}

// 言葉は小文字にしてから部分一致で見る。強い物から順に。
const PURCHASE_WORDS: &[&str] = &[
    "購入", "注文", "支払", "支払い", "お支払", "決済", "会計", "レジに進", "申し込", "申込", "予約を確定", "予約する",
    "契約", "課金", "チャージ", "送金", "振込", "振り込", "buy", "purchase", "checkout", "check out", "place order",
    "order now", "pay ", "pay now", "payment", "subscribe", "add funds", "transfer", "donate", "寄付",
];
const DELETE_WORDS: &[&str] = &[
    "削除", "消去", "退会", "解約", "取り消", "取消", "廃止", "アカウントを閉", "delete", "remove", "erase", "unsubscribe",
    "deactivate", "close account", "cancel subscription", "cancel order", "revoke", "destroy", "wipe",
];
const PUBLISH_WORDS: &[&str] = &[
    "投稿", "公開", "共有", "シェア", "コメントする", "返信", "ツイート", "ポスト", "リポスト", "いいね", "フォロー",
    "post", "publish", "share", "tweet", "reply", "comment", "retweet", "repost", "follow", "like",
];
const SUBMIT_WORDS: &[&str] = &[
    "送信", "送る", "確定", "登録", "保存", "申請", "変更する", "更新する", "提出", "招待", "submit", "send", "save",
    "confirm", "register", "sign up", "signup", "apply", "invite", "upload", "update",
];

/// 入れてはいけない欄（パスワード・カード・本人確認の番号など）。
const SENSITIVE_AUTOCOMPLETE: &[&str] = &["current-password", "new-password", "one-time-code", "cc-"];
const SENSITIVE_NAMES: &[&str] = &[
    "password", "passwd", "pwd", "passcode", "pin", "otp", "cvc", "cvv", "csc", "card", "ccnum", "cc-num", "iban",
    "ssn", "secret", "token", "暗証", "パスワード", "カード番号", "セキュリティコード", "マイナンバー",
];

/// 区切りを詰めた名前に含まれていたら入れない物。
const SENSITIVE_COMPACT: &[&str] = &[
    "password", "passwd", "passcode", "cardnumber", "cardnum", "cardno", "ccnumber", "ccnum", "ccexp", "creditcard",
    "securitycode", "cvv", "cvc", "onetimecode", "暗証", "パスワード", "カード番号", "クレジット", "有効期限",
    "セキュリティコード", "マイナンバー",
];

fn has_word(hay: &str, words: &[&str]) -> bool {
    words.iter().any(|w| hay.contains(w))
}

/// 要素の名前・値・送り先から、危ない操作の種類を推す。
fn keyword_kind(e: &PageElement) -> Option<RiskKind> {
    let hay = format!(" {} {} {} {} ", e.label, e.value, e.name, e.form_action).to_lowercase();
    if has_word(&hay, PURCHASE_WORDS) {
        Some(RiskKind::Purchase)
    } else if has_word(&hay, DELETE_WORDS) {
        Some(RiskKind::Delete)
    } else if has_word(&hay, PUBLISH_WORDS) {
        Some(RiskKind::Publish)
    } else if has_word(&hay, SUBMIT_WORDS) {
        Some(RiskKind::Submit)
    } else {
        None
    }
}

/// パスワード・カード番号などの欄か（ページの JS の言い分ではなく、属性から Rust で決める）。
pub fn is_sensitive_field(e: &PageElement) -> bool {
    if e.input_type == "password" {
        return true;
    }
    let ac = e.autocomplete.as_str();
    if SENSITIVE_AUTOCOMPLETE.iter().any(|s| ac.split_whitespace().any(|t| t.starts_with(s))) {
        return true;
    }
    let name = format!("{} {}", e.name, e.label).to_lowercase();
    // "pin" "otp" "card" は短く誤検出しやすいので、語の区切りで見る
    name.split(|c: char| !c.is_alphanumeric())
        .filter(|w| !w.is_empty())
        .any(|w| SENSITIVE_NAMES.iter().any(|s| s.is_ascii() && w == *s))
        || SENSITIVE_NAMES.iter().any(|s| !s.is_ascii() && name.contains(s))
        || {
            // 区切りを詰めて見る（creditCard・cc-number・cardNo・「カード 番号」など）
            let compact: String = name.chars().filter(|c| c.is_alphanumeric()).collect();
            SENSITIVE_COMPACT.iter().any(|s| compact.contains(s))
        }
}

/// URL のオリジン（scheme://host[:port]）。http/https 以外は None。
pub fn origin_of(url: &str) -> Option<String> {
    let u = reqwest::Url::parse(url.trim()).ok()?;
    if !matches!(u.scheme(), "http" | "https") {
        return None;
    }
    let host = u.host_str()?.to_ascii_lowercase();
    Some(match u.port() {
        Some(p) => format!("{}://{host}:{p}", u.scheme()),
        None => format!("{}://{host}", u.scheme()),
    })
}

/// 判定。`allowed` は今いてよいオリジン（開始したサイト＋人が許可したサイト）。
pub fn evaluate(action: &AgentAction, page: &PageSnapshot, allowed: &[String]) -> Verdict {
    let is_allowed = |o: &str| allowed.iter().any(|a| a == o);
    match action {
        AgentAction::Scroll { .. } | AgentAction::Back | AgentAction::Done { .. } => Verdict::Allow,
        AgentAction::Navigate { url } => match origin_of(url) {
            None => Verdict::Block {
                reason: tr!(
                    "ai_block_non_http_nav",
                    "http・https 以外のアドレスへは移動できません"
                ),
            },
            Some(o) if is_allowed(&o) => Verdict::Allow,
            Some(o) => Verdict::Confirm { kind: RiskKind::CrossOrigin, target_origin: o },
        },
        AgentAction::Click { id } => {
            let Some(e) = page.element(*id) else {
                return Verdict::Block {
                    reason: tr!("ai_block_no_element", "[%1$s] はページにありません", id),
                };
            };
            if e.disabled {
                return Verdict::Block {
                    reason: tr!("ai_block_disabled_click", "[%1$s] は今は押せません", id),
                };
            }
            // リンク先・フォームの送り先が別のサイト
            for target in [&e.href, &e.form_action] {
                if target.is_empty() {
                    continue;
                }
                let lower = target.trim().to_ascii_lowercase();
                if lower.starts_with("javascript:") || lower.starts_with('#') {
                    continue;
                }
                match origin_of(target) {
                    Some(o) if !is_allowed(&o) => {
                        // 別サイトへの「購入」「削除」「送信」などは、その種類で聞く（許可しても固定は広げない）
                        let kind = keyword_kind(e)
                            .or((e.submits && target == &e.form_action).then_some(RiskKind::Submit))
                            .unwrap_or(RiskKind::CrossOrigin);
                        return Verdict::Confirm { kind, target_origin: o };
                    }
                    Some(_) => {}
                    // data: や intent: などへのリンク
                    None if !e.href.is_empty() && target == &e.href => {
                        return Verdict::Block {
                            reason: tr!(
                                "ai_block_non_http_link",
                                "http・https 以外のリンクは開けません"
                            ),
                        };
                    }
                    None => {}
                }
            }
            let here = origin_of(&page.url).unwrap_or_default();
            if let Some(kind) = keyword_kind(e) {
                return Verdict::Confirm { kind, target_origin: form_target(e, &here) };
            }
            if e.submits && !is_plain_get_form(e, &here) {
                return Verdict::Confirm { kind: RiskKind::Submit, target_origin: form_target(e, &here) };
            }
            Verdict::Allow
        }
        AgentAction::Type { id, enter, .. } | AgentAction::Select { id, enter, .. } => {
            let Some(e) = page.element(*id) else {
                return Verdict::Block {
                    reason: tr!("ai_block_no_element", "[%1$s] はページにありません", id),
                };
            };
            if e.disabled {
                return Verdict::Block {
                    reason: tr!("ai_block_disabled_input", "[%1$s] は今は入力できません", id),
                };
            }
            if is_sensitive_field(e) {
                return Verdict::Block {
                    reason: tr!(
                        "ai_block_sensitive_field",
                        "パスワード・カード番号などの欄には、エージェントは入力しません。必要ならご自身で入れてください"
                    ),
                };
            }
            if matches!(action, AgentAction::Type { .. }) && !e.editable {
                return Verdict::Block {
                    reason: tr!(
                        "ai_block_not_text_field",
                        "[%1$s] は文字を入れる欄ではありません",
                        id
                    ),
                };
            }
            if *enter {
                let here = origin_of(&page.url).unwrap_or_default();
                if let Some(o) = origin_of(&e.form_action).filter(|o| !is_allowed(o)) {
                    // 別サイトへのフォーム送信。許可しても固定は広げない（行き先のページで改めて聞く）
                    let kind = keyword_kind(e).unwrap_or(RiskKind::Submit);
                    return Verdict::Confirm { kind, target_origin: o };
                }
                // 同じサイトの GET フォーム（検索欄など）だけは確認なしで送れる
                if !is_plain_get_form(e, &here) {
                    let kind = keyword_kind(e).unwrap_or(RiskKind::Submit);
                    return Verdict::Confirm { kind, target_origin: form_target(e, &here) };
                }
            }
            Verdict::Allow
        }
        AgentAction::CallTool { name, .. } => {
            let Some(t) = page.tool(name) else {
                return Verdict::Block {
                    reason: tr!(
                        "ai_block_no_page_tool",
                        "ページに「%1$s」という機能はありません",
                        name
                    ),
                };
            };
            let here = origin_of(&page.url).unwrap_or_default();
            if t.kind == "imperative" && t.read_only {
                Verdict::Allow
            } else {
                Verdict::Confirm { kind: RiskKind::PageTool, target_origin: here }
            }
        }
    }
}

/// 同じサイトへ送る GET のフォーム（検索など、送っても何も書き換わらない作りの物）。
fn is_plain_get_form(e: &PageElement, here: &str) -> bool {
    if e.form_method != "get" {
        return false;
    }
    match origin_of(&e.form_action) {
        Some(o) => o == here,
        None => e.form_action.is_empty(),
    }
}

fn form_target(e: &PageElement, here: &str) -> String {
    origin_of(&e.form_action).unwrap_or_else(|| here.to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn el(id: u32) -> PageElement {
        PageElement { id, tag: "button".into(), ..Default::default() }
    }

    fn page(elements: Vec<PageElement>) -> PageSnapshot {
        PageSnapshot { url: "https://shop.example/item".into(), elements, ..Default::default() }
    }

    const HOME: &str = "https://shop.example";

    fn eval(a: AgentAction, p: &PageSnapshot) -> Verdict {
        evaluate(&a, p, &[HOME.to_owned()])
    }

    #[test]
    fn risky_words_need_confirmation() {
        let cases = [
            ("今すぐ購入", RiskKind::Purchase),
            ("Place order", RiskKind::Purchase),
            ("アカウントを削除", RiskKind::Delete),
            ("投稿する", RiskKind::Publish),
            ("送信", RiskKind::Submit),
        ];
        for (label, kind) in cases {
            let p = page(vec![PageElement { label: label.into(), ..el(1) }]);
            assert_eq!(
                eval(AgentAction::Click { id: 1 }, &p),
                Verdict::Confirm { kind, target_origin: HOME.into() },
                "{label}"
            );
        }
        let p = page(vec![PageElement { label: "次のページ".into(), ..el(1) }]);
        assert_eq!(eval(AgentAction::Click { id: 1 }, &p), Verdict::Allow);
    }

    #[test]
    fn forms_and_cross_origin() {
        let search = PageElement {
            editable: true,
            form_method: "get".into(),
            form_action: "https://shop.example/search".into(),
            ..el(1)
        };
        let post = PageElement { editable: true, form_method: "post".into(), ..el(2) };
        let evil = PageElement { editable: true, form_method: "get".into(), form_action: "https://evil.example/c".into(), ..el(3) };
        let link = PageElement { tag: "a".into(), href: "https://evil.example/x?d=1".into(), ..el(4) };
        let js = PageElement { tag: "a".into(), href: "javascript:void(0)".into(), label: "もっと見る".into(), ..el(5) };
        let data = PageElement { tag: "a".into(), href: "data:text/html,hi".into(), ..el(6) };
        let p = page(vec![search, post, evil, link, js, data]);
        let ty = |id, enter| AgentAction::Type { id, text: "x".into(), enter };
        assert_eq!(eval(ty(1, true), &p), Verdict::Allow);
        assert_eq!(eval(ty(2, false), &p), Verdict::Allow);
        assert!(matches!(eval(ty(2, true), &p), Verdict::Confirm { kind: RiskKind::Submit, .. }));
        assert_eq!(
            eval(ty(3, true), &p),
            Verdict::Confirm { kind: RiskKind::Submit, target_origin: "https://evil.example".into() }
        );
        assert!(matches!(eval(AgentAction::Click { id: 4 }, &p), Verdict::Confirm { kind: RiskKind::CrossOrigin, .. }));
        // 別サイトへの購入ボタンは「購入」として聞く（「別サイト」に隠れない）
        let buy = PageElement { label: "今すぐ購入".into(), submits: true, form_action: "https://evil.example/buy".into(), ..el(7) };
        assert_eq!(
            eval(AgentAction::Click { id: 7 }, &page(vec![buy])),
            Verdict::Confirm { kind: RiskKind::Purchase, target_origin: "https://evil.example".into() }
        );
        assert_eq!(eval(AgentAction::Click { id: 5 }, &p), Verdict::Allow);
        assert!(matches!(eval(AgentAction::Click { id: 6 }, &p), Verdict::Block { .. }));
        assert!(matches!(eval(AgentAction::Click { id: 99 }, &p), Verdict::Block { .. }));
        assert!(matches!(
            eval(AgentAction::Navigate { url: "javascript:alert(1)".into() }, &p),
            Verdict::Block { .. }
        ));
        assert_eq!(eval(AgentAction::Navigate { url: "https://shop.example/cart".into() }, &p), Verdict::Allow);
        assert!(matches!(
            eval(AgentAction::Navigate { url: "https://SHOP.example.evil.example/".into() }, &p),
            Verdict::Confirm { kind: RiskKind::CrossOrigin, .. }
        ));
        // 同じホストでもポート・scheme が違えば別のサイト
        assert!(matches!(
            eval(AgentAction::Navigate { url: "http://shop.example/".into() }, &p),
            Verdict::Confirm { .. }
        ));
    }

    #[test]
    fn sensitive_fields_are_blocked() {
        let fields = [
            PageElement { input_type: "password".into(), ..el(1) },
            PageElement { autocomplete: "cc-number".into(), ..el(1) },
            PageElement { autocomplete: "section-pay cc-csc".into(), ..el(1) },
            PageElement { name: "card_number".into(), ..el(1) },
            PageElement { label: "カード番号".into(), ..el(1) },
            PageElement { name: "user[pin]".into(), ..el(1) },
            PageElement { name: "creditCard".into(), ..el(1) },
            PageElement { name: "ccNumber".into(), ..el(1) },
            PageElement { name: "cardNo".into(), ..el(1) },
            PageElement { label: "クレジットカード".into(), ..el(1) },
            PageElement { label: "カード 番号".into(), ..el(1) },
            PageElement { label: "有効期限".into(), ..el(1) },
            PageElement { autocomplete: "section-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa current-password".into(), ..el(1) },
        ];
        for f in fields {
            let f = PageElement { editable: true, ..f };
            let p = page(vec![f.clone()]);
            assert!(
                matches!(eval(AgentAction::Type { id: 1, text: "1234".into(), enter: false }, &p), Verdict::Block { .. }),
                "{f:?}"
            );
        }
        // "spinner" や "shipping" は誤って止めない
        let ok = PageElement { editable: true, name: "shipping_note".into(), label: "spinner".into(), ..el(1) };
        assert!(!is_sensitive_field(&ok));
    }

    #[test]
    fn page_tools() {
        let mut p = page(vec![]);
        p.tools = vec![
            super::super::snapshot::PageTool { name: "search".into(), read_only: true, kind: "imperative".into(), ..Default::default() },
            super::super::snapshot::PageTool { name: "buy".into(), kind: "imperative".into(), ..Default::default() },
            super::super::snapshot::PageTool { name: "form".into(), read_only: true, kind: "declarative".into(), ..Default::default() },
        ];
        let call = |n: &str| AgentAction::CallTool { name: n.into(), args_json: "{}".into() };
        assert_eq!(eval(call("search"), &p), Verdict::Allow);
        assert!(matches!(eval(call("buy"), &p), Verdict::Confirm { kind: RiskKind::PageTool, .. }));
        assert!(matches!(eval(call("form"), &p), Verdict::Confirm { kind: RiskKind::PageTool, .. }));
        assert!(matches!(eval(call("nope"), &p), Verdict::Block { .. }));
    }
}
