// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! ボタン・ジェスチャーの割り当て場所（決まった名前だけ受け付ける）。

use crate::config::{SwipeDir, Triggers};

/// クイックコントロールの列と、1列に置ける数。
pub const QC_COLUMNS: usize = 3;
pub const QC_SLOTS: usize = 10;

const DIRS: [SwipeDir; 8] = [
    SwipeDir::Up,
    SwipeDir::UpRight,
    SwipeDir::Right,
    SwipeDir::DownRight,
    SwipeDir::Down,
    SwipeDir::DownLeft,
    SwipeDir::Left,
    SwipeDir::UpLeft,
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Slot {
    Tap,
    LongPress,
    Swipe(SwipeDir),
    QuickControl { col: usize, slot: usize },
}

impl Slot {
    pub fn parse(s: &str) -> Option<Self> {
        let s = s.trim();
        match s {
            "floating_button.tap" => return Some(Self::Tap),
            "floating_button.long_press" => return Some(Self::LongPress),
            _ => {}
        }
        if let Some(d) = s.strip_prefix("floating_button.swipes_6way.") {
            return DIRS.into_iter().find(|x| x.as_str() == d).map(Self::Swipe);
        }
        let rest = s.strip_prefix("quick_controls.right_edge.col")?;
        let (c, n) = rest.split_once(".slot")?;
        let (col, slot) = (c.parse::<usize>().ok()?, n.parse::<usize>().ok()?);
        (col < QC_COLUMNS && slot < QC_SLOTS).then_some(Self::QuickControl { col, slot })
    }

    /// 画面に出す名前。
    pub fn label_ja(self) -> String {
        match self {
            Self::Tap => "浮かぶボタンを押す".into(),
            Self::LongPress => "浮かぶボタンを長押し".into(),
            Self::Swipe(d) => format!("浮かぶボタンを{}へはらう", dir_ja(d)),
            Self::QuickControl { col, slot } => format!("クイックコントロール {}列目の{}番目", col + 1, slot + 1),
        }
    }

    /// 今の割り当て。
    pub fn current(self, t: &Triggers) -> Option<String> {
        match self {
            Self::Tap => t.floating_button.as_ref()?.tap.clone(),
            Self::LongPress => t.floating_button.as_ref()?.long_press.clone(),
            Self::Swipe(d) => t.floating_button.as_ref()?.swipes_6way.get(&d).cloned(),
            Self::QuickControl { col, slot } => {
                t.quick_controls.as_ref()?.right_edge.as_ref()?.columns.get(col)?.get(slot).cloned()
            }
        }
    }

    /// 割り当てる。クイックコントロールで列の長さを超える番号は、その列の最後に足す。
    pub fn assign(self, t: &mut Triggers, action_id: &str) {
        let id = action_id.to_owned();
        match self {
            Self::Tap => t.floating_button.get_or_insert_with(Default::default).tap = Some(id),
            Self::LongPress => t.floating_button.get_or_insert_with(Default::default).long_press = Some(id),
            Self::Swipe(d) => {
                t.floating_button.get_or_insert_with(Default::default).swipes_6way.insert(d, id);
            }
            Self::QuickControl { col, slot } => {
                let layout = t
                    .quick_controls
                    .get_or_insert_with(Default::default)
                    .right_edge
                    .get_or_insert_with(Default::default);
                while layout.columns.len() <= col {
                    layout.columns.push(Vec::new());
                }
                let column = &mut layout.columns[col];
                if slot < column.len() {
                    column[slot] = id;
                } else {
                    column.push(id);
                }
            }
        }
    }
}

fn dir_ja(d: SwipeDir) -> &'static str {
    match d {
        SwipeDir::Up => "上",
        SwipeDir::UpRight => "右上",
        SwipeDir::Right => "右",
        SwipeDir::DownRight => "右下",
        SwipeDir::Down => "下",
        SwipeDir::DownLeft => "左下",
        SwipeDir::Left => "左",
        SwipeDir::UpLeft => "左上",
    }
}

/// AI に見せる「割り当てられる場所」の一覧。
pub fn catalog() -> Vec<String> {
    let mut v = vec![
        "floating_button.tap（浮かぶボタンを押す）".to_owned(),
        "floating_button.long_press（浮かぶボタンを長押し）".to_owned(),
    ];
    for d in DIRS {
        v.push(format!("floating_button.swipes_6way.{}（{}へはらう）", d.as_str(), dir_ja(d)));
    }
    v.push(format!(
        "quick_controls.right_edge.col0.slot0 〜 col{}.slot{}（画面の右端のクイックコントロール。col は列、slot は上からの番号。列の長さを超える番号は列の最後に足す）",
        QC_COLUMNS - 1,
        QC_SLOTS - 1
    ));
    v
}
