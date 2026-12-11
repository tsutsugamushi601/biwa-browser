// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! ボタン・ジェスチャーの割り当て場所（決まった名前だけ受け付ける）。

use crate::config::{BiwaConfig, SwipeDir, Triggers, UiMode};
use biwa_i18n::tr;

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

/// 今のプリセットで、割り当てが実物のボタンに写されるか。
/// Android 側（AiPresetApplier）の写し方と同じ決まり:
/// - 下のバーの AI ボタンは、シンプルなら「押す＝AI メニュー・長押し＝tap の割り当て」、
///   フルなら「押す・長押し・上下左右へはらう」（斜めは無い）
/// - クイックコントロールは、プリセットで入れたときだけ
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Layout {
    pub full: bool,
    pub quick_control: bool,
}

impl Layout {
    pub fn of(cfg: &BiwaConfig) -> Self {
        let p = cfg.active_preset();
        let full = p.is_some_and(|p| p.ui_mode == UiMode::FullCustom);
        let quick_control = p.and_then(|p| p.features.quick_control).unwrap_or(full);
        Self { full, quick_control }
    }

    /// プリセットの名前（画面・AI への説明用）。
    pub fn name_ja(self) -> String {
        if self.full {
            tr!("cz_layout_full", "フルカスタマイズ")
        } else {
            tr!("cz_layout_simple", "シンプル")
        }
    }
}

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

    /// 今のプリセットで実物のボタンに写されるか。
    pub fn works_in(self, l: Layout) -> bool {
        match self {
            Self::Tap => true,
            Self::LongPress => l.full,
            Self::Swipe(d) => l.full && matches!(d, SwipeDir::Up | SwipeDir::Down | SwipeDir::Left | SwipeDir::Right),
            Self::QuickControl { .. } => l.quick_control,
        }
    }

    /// 画面に出す名前（実物の操作で言う。シンプルでは tap の割り当ては長押しで動く）。
    pub fn label_ja(self, l: Layout) -> String {
        match self {
            Self::Tap if !l.full => tr!("cz_slot_long_press", "AI ボタンを長押し"),
            Self::Tap => tr!("cz_slot_tap", "AI ボタンを押す"),
            Self::LongPress => tr!("cz_slot_long_press", "AI ボタンを長押し"),
            Self::Swipe(d) => tr!("cz_slot_swipe", "AI ボタンを%1$sへはらう", dir_ja(d)),
            Self::QuickControl { col, slot } => tr!(
                "cz_slot_qc",
                "クイックコントロール %1$s列目の%2$s番目",
                col + 1,
                slot + 1
            ),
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

fn dir_ja(d: SwipeDir) -> String {
    match d {
        SwipeDir::Up => tr!("cz_dir_up", "上"),
        SwipeDir::UpRight => tr!("cz_dir_up_right", "右上"),
        SwipeDir::Right => tr!("cz_dir_right", "右"),
        SwipeDir::DownRight => tr!("cz_dir_down_right", "右下"),
        SwipeDir::Down => tr!("cz_dir_down", "下"),
        SwipeDir::DownLeft => tr!("cz_dir_down_left", "左下"),
        SwipeDir::Left => tr!("cz_dir_left", "左"),
        SwipeDir::UpLeft => tr!("cz_dir_up_left", "左上"),
    }
}

/// AI に見せる「割り当てられる場所」の一覧（今のプリセットで実際に効く所だけ）。
pub fn catalog(l: Layout) -> Vec<String> {
    let mut v = vec![format!(
        "floating_button.tap (bottom bar: {})",
        Slot::Tap.label_ja(l)
    )];
    if Slot::LongPress.works_in(l) {
        v.push(format!(
            "floating_button.long_press (bottom bar: {})",
            Slot::LongPress.label_ja(l)
        ));
    }
    for d in DIRS {
        let s = Slot::Swipe(d);
        if s.works_in(l) {
            v.push(format!(
                "floating_button.swipes_6way.{} (bottom bar: {})",
                d.as_str(),
                s.label_ja(l)
            ));
        }
    }
    if l.quick_control {
        v.push(format!(
            "quick_controls.right_edge.col0.slot0 to col{}.slot{} (the quick control at the right edge of the screen; col is the column, slot is the position from the top; a slot beyond the column length is appended to the end of the column)",
            QC_COLUMNS - 1,
            QC_SLOTS - 1
        ));
    }
    v
}
