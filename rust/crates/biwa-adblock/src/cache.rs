// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 組み上げたエンジンの保存（版付きのバイナリ）。
//!
//! 形: `BIWAADB\0` + 形式の版(u32 LE) + 入力の指紋(u64 LE) + 本体の長さ(u64 LE) + 本体（adblock-rust の serialize）。
//! 本体には adblock-rust 自身の版と検査値も入っている。どこかが合わなければ読まずに作り直す。

use std::fs;
use std::io::Write;
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};

use adblock::Engine;

const MAGIC: &[u8; 8] = b"BIWAADB\0";
/// ここの形か、エンジンの作り方（置き換え部品など）を変えたら上げる。
const FORMAT_VERSION: u32 = 1;
/// adblock-rust の版。上げたら作り直させる（Cargo.toml と揃える。tests で確かめている）。
pub(crate) const ADBLOCK_VERSION: &str = "0.13.6";
const HEADER_LEN: usize = 8 + 4 + 8 + 8;

/// 64 ビットの FNV-1a（版をまたいでも同じ値になる、簡単なハッシュ）。
pub(crate) fn fnv1a(data: &[u8], mut h: u64) -> u64 {
    for b in data {
        h ^= u64::from(*b);
        h = h.wrapping_mul(0x0000_0100_0000_01b3);
    }
    h
}

pub(crate) const FNV_OFFSET: u64 = 0xcbf2_9ce4_8422_2325;

/// 有効な一覧（キーと本文の指紋）と利用者のルールから、入力の指紋を作る。
pub(crate) fn fingerprint(lists: &[(&str, u64)], user_rules: &str) -> u64 {
    let mut h = fnv1a(&FORMAT_VERSION.to_le_bytes(), FNV_OFFSET);
    h = fnv1a(ADBLOCK_VERSION.as_bytes(), h);
    for (key, content) in lists {
        h = fnv1a(key.as_bytes(), h);
        h = fnv1a(&[0], h);
        h = fnv1a(&content.to_le_bytes(), h);
    }
    h = fnv1a(&[1], h);
    h = fnv1a(user_rules.as_bytes(), h);
    // 0 は「まだ何も読んでいない」の印に使うので避ける
    if h == 0 { 1 } else { h }
}

/// 指紋が合えば読み込む。合わない・壊れている・無いときは None（作り直す）。
pub(crate) fn load(path: &Path, fingerprint: u64) -> Option<Engine> {
    let data = fs::read(path).ok()?;
    if data.len() < HEADER_LEN || &data[..8] != MAGIC {
        return None;
    }
    let version = u32::from_le_bytes(data[8..12].try_into().ok()?);
    let fp = u64::from_le_bytes(data[12..20].try_into().ok()?);
    let len = u64::from_le_bytes(data[20..28].try_into().ok()?) as usize;
    if version != FORMAT_VERSION || fp != fingerprint || data.len() - HEADER_LEN != len {
        return None;
    }
    crate::domains::install();
    let mut engine = Engine::default();
    if let Err(e) = engine.deserialize(&data[HEADER_LEN..]) {
        tracing::warn!("adblock cache unreadable, rebuilding: {e:?}");
        return None;
    }
    engine.use_resources(crate::resources::builtin());
    Some(engine)
}

/// 一時ファイルに書いてから名前を変える（途中で落ちても壊れたファイルを残さない）。
pub(crate) fn save(path: &Path, fingerprint: u64, payload: &[u8]) -> std::io::Result<()> {
    let mut buf = Vec::with_capacity(HEADER_LEN + payload.len());
    buf.extend_from_slice(MAGIC);
    buf.extend_from_slice(&FORMAT_VERSION.to_le_bytes());
    buf.extend_from_slice(&fingerprint.to_le_bytes());
    buf.extend_from_slice(&(payload.len() as u64).to_le_bytes());
    buf.extend_from_slice(payload);
    write_atomic(path, &buf)
}

/// 一時ファイルに書いてから名前を替える。一時ファイルの名前は書くたびに変える
/// （`<key>.txt` と `<key>.json` を同時に書いても混ざらないように）。
pub(crate) fn write_atomic(path: &Path, data: &[u8]) -> std::io::Result<()> {
    static SEQ: AtomicU64 = AtomicU64::new(0);
    let mut name = path.file_name().unwrap_or_default().to_os_string();
    name.push(format!(".{}.{}.tmp", std::process::id(), SEQ.fetch_add(1, Ordering::Relaxed)));
    let tmp = path.with_file_name(name);
    let result = (|| {
        let mut f = fs::File::create(&tmp)?;
        f.write_all(data)?;
        f.sync_all()?;
        drop(f);
        fs::rename(&tmp, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    result
}

/// 前に途中で止まって残った一時ファイルを消す（開くときに1回）。
/// 今まさに書いている途中の物を消さないよう、しばらく前の物だけ。
pub(crate) fn remove_stale_tmp(dir: &Path) {
    const STALE: std::time::Duration = std::time::Duration::from_secs(10 * 60);
    let Ok(entries) = fs::read_dir(dir) else { return };
    for e in entries.flatten() {
        if !e.file_name().to_string_lossy().ends_with(".tmp") {
            continue;
        }
        let old = e
            .metadata()
            .and_then(|m| m.modified())
            .ok()
            .and_then(|t| t.elapsed().ok())
            .is_some_and(|age| age > STALE);
        if old {
            let _ = fs::remove_file(e.path());
        }
    }
}
