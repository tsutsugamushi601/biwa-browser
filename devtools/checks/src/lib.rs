// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0
//! Biwa Browser の検査の道具（check-16kb・scan-nonfree）の共通の処理。

use regex::Regex;
use std::path::Path;
use std::sync::LazyLock;

/// 16 KB ページサイズ（Android 15 以降の要件）。
pub const PAGE: u64 = 16384;
/// ELF の PT_LOAD セグメント種別。
pub const PT_LOAD: u32 = 1;
/// 32 ビットでも 16 KB 整列を求める自前ライブラリ。
pub const OWN_LIBS: &[&str] = &["libbiwa_core.so"];

/// Google Play 依存情報ブロックの ID（DependencyInfoBlock）。
pub const DEPENDENCY_INFO_BLOCK_ID: u32 = 0x504B_4453;

/// 禁止されたプロプライエタリな Maven グループ（先頭一致）。
pub const BANNED_GROUPS: &[&str] = &[
    "com.google.firebase",
    "com.google.android.gms",
    "com.google.android.play",
    "com.google.android.datatransport",
    "com.google.android.ads",
    "com.google.mlkit",
    "com.crashlytics",
    "io.fabric",
    "com.huawei.hms",
    "com.facebook.android",
    "com.flurry",
    "com.appsflyer",
];

#[derive(Clone, Copy)]
enum Endian {
    Little,
    Big,
}

impl Endian {
    fn read_u16(self, buf: &[u8], offset: usize) -> Option<u16> {
        let bytes: [u8; 2] = buf.get(offset..offset + 2)?.try_into().ok()?;
        Some(match self {
            Self::Little => u16::from_le_bytes(bytes),
            Self::Big => u16::from_be_bytes(bytes),
        })
    }

    fn read_u32(self, buf: &[u8], offset: usize) -> Option<u32> {
        let bytes: [u8; 4] = buf.get(offset..offset + 4)?.try_into().ok()?;
        Some(match self {
            Self::Little => u32::from_le_bytes(bytes),
            Self::Big => u32::from_be_bytes(bytes),
        })
    }

    fn read_u64(self, buf: &[u8], offset: usize) -> Option<u64> {
        let bytes: [u8; 8] = buf.get(offset..offset + 8)?.try_into().ok()?;
        Some(match self {
            Self::Little => u64::from_le_bytes(bytes),
            Self::Big => u64::from_be_bytes(bytes),
        })
    }
}

/// ELF の `(ビット数, PT_LOAD の p_align の一覧)` を返す。ELF でなければエラー文字列。
pub fn load_aligns(data: &[u8]) -> Result<(u8, Vec<u64>), &'static str> {
    if data.len() < 64 || &data[..4] != b"\x7fELF" {
        return Err("ELF ではありません");
    }
    let bits: u8 = match data[4] {
        1 => 32,
        2 => 64,
        _ => return Err("ELF の種類が読めません"),
    };
    let endian = match data[5] {
        1 => Endian::Little,
        2 => Endian::Big,
        _ => return Err("ELF の種類が読めません"),
    };

    let (phoff, phentsize, phnum) = if bits == 64 {
        let phoff = endian.read_u64(data, 0x20).ok_or("ELF の種類が読めません")?;
        let phentsize = endian.read_u16(data, 0x36).ok_or("ELF の種類が読めません")?;
        let phnum = endian.read_u16(data, 0x38).ok_or("ELF の種類が読めません")?;
        (phoff, phentsize, phnum)
    } else {
        let phoff = u64::from(endian.read_u32(data, 0x1C).ok_or("ELF の種類が読めません")?);
        let phentsize = endian.read_u16(data, 0x2A).ok_or("ELF の種類が読めません")?;
        let phnum = endian.read_u16(data, 0x2C).ok_or("ELF の種類が読めません")?;
        (phoff, phentsize, phnum)
    };

    let phoff_usize = usize::try_from(phoff).map_err(|_| "プログラムヘッダが途中で切れています")?;
    let phentsize_usize = usize::from(phentsize);
    let mut aligns = Vec::new();

    for i in 0..usize::from(phnum) {
        let off = i
            .checked_mul(phentsize_usize)
            .and_then(|delta| phoff_usize.checked_add(delta))
            .ok_or("プログラムヘッダが途中で切れています")?;
        let end = off
            .checked_add(phentsize_usize)
            .ok_or("プログラムヘッダが途中で切れています")?;
        if end > data.len() {
            return Err("プログラムヘッダが途中で切れています");
        }
        let p_type = endian
            .read_u32(data, off)
            .ok_or("プログラムヘッダが途中で切れています")?;
        if p_type != PT_LOAD {
            continue;
        }
        let p_align = if bits == 64 {
            endian
                .read_u64(data, off + 0x30)
                .ok_or("プログラムヘッダが途中で切れています")?
        } else {
            u64::from(
                endian
                    .read_u32(data, off + 0x1C)
                    .ok_or("プログラムヘッダが途中で切れています")?,
            )
        };
        aligns.push(p_align);
    }

    Ok((bits, aligns))
}

/// `.so` 1 件の検査結果。
#[derive(Debug, PartialEq, Eq)]
pub enum SoCheckOutcome {
    Ok,
    Warn(String),
    Ng(String),
}

impl SoCheckOutcome {
    /// 表示用の 2 文字ラベルを返す。
    pub fn label(&self) -> &'static str {
        match self {
            Self::Ok => "OK",
            Self::Warn(_) => "注意",
            Self::Ng(_) => "NG",
        }
    }
}

/// `.so` のバイト列を 16 KB 整列の観点で検査する。
pub fn check_so_bytes(name: &str, data: &[u8]) -> SoCheckOutcome {
    let (bits, aligns) = match load_aligns(data) {
        Ok(v) => v,
        Err(e) => return SoCheckOutcome::Ng(format!("{name}: {e}")),
    };
    let worst = aligns.into_iter().min().unwrap_or(0);
    let file_name = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("");
    let must = bits == 64 || OWN_LIBS.contains(&file_name);
    if worst < PAGE {
        let msg = format!("{name}: {bits}bit, PT_LOAD の整列が {worst}（{PAGE} 未満）");
        if must {
            return SoCheckOutcome::Ng(msg);
        }
        return SoCheckOutcome::Warn(msg);
    }
    SoCheckOutcome::Ok
}

/// Gradle 依存行にマッチする正規表現。
pub fn dep_line_regex() -> &'static Regex {
    static RE: LazyLock<Regex> = LazyLock::new(|| {
        Regex::new(r"^[-+\\| ]*([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+)(?::([^\s]+))?")
            .expect("valid dep_line regex")
    });
    &RE
}

/// dex ファイル名にマッチする正規表現。
pub fn dex_name_regex() -> &'static Regex {
    static RE: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"^(?:base/dex/)?classes\d*\.dex$").expect("valid dex regex"));
    &RE
}

/// Maven グループが禁止リストに一致するかを判定する。
pub fn is_banned_group(group: &str) -> bool {
    BANNED_GROUPS.iter().any(|&g| {
        group == g
            || (group.starts_with(g) && group.as_bytes().get(g.len()) == Some(&b'.'))
    })
}

/// Gradle 依存ツリーテキストを検査し、`(読み取れた行数, 検出した問題一覧)` を返す。
pub fn scan_deps_text(file_name: &str, text: &str) -> (usize, Vec<String>) {
    let re = dep_line_regex();
    let mut n = 0;
    let mut problems = Vec::new();
    for line in text.lines() {
        if !line.contains("---") {
            continue;
        }
        let Some(caps) = re.captures(line) else {
            continue;
        };
        n += 1;
        let group = &caps[1];
        let artifact = &caps[2];
        if is_banned_group(group) {
            problems.push(format!("{file_name}: 依存 {group}:{artifact}"));
        }
    }
    (n, problems)
}

/// dex の中で検査する禁止クラス接頭辞（`Lcom/google/firebase/` 等）の一覧を返す。
pub fn banned_class_prefixes() -> Vec<String> {
    BANNED_GROUPS
        .iter()
        .map(|g| format!("L{}/", g.replace('.', "/")))
        .collect()
}

/// APK 署名ブロックの中の id の一覧を返す（ブロックが無ければ空）。
pub fn signing_block_ids(raw: &[u8]) -> Vec<u32> {
    let Some(eocd) = raw.windows(4).rposition(|w| w == b"PK\x05\x06") else {
        return Vec::new();
    };
    let Some(cd_bytes) = raw.get(eocd + 16..eocd + 20) else {
        return Vec::new();
    };
    let Ok(cd_arr): Result<[u8; 4], _> = cd_bytes.try_into() else {
        return Vec::new();
    };
    let cd_offset = u32::from_le_bytes(cd_arr) as usize;
    if cd_offset < 32
        || cd_offset > raw.len()
        || &raw[cd_offset - 16..cd_offset] != b"APK Sig Block 42"
    {
        return Vec::new();
    }
    let Ok(size_arr): Result<[u8; 8], _> = raw[cd_offset - 24..cd_offset - 16].try_into() else {
        return Vec::new();
    };
    let size = u64::from_le_bytes(size_arr);
    let Some(start_u64) = (cd_offset as u64).checked_sub(size).and_then(|v| v.checked_sub(8)) else {
        return Vec::new();
    };
    let Ok(start) = usize::try_from(start_u64) else {
        return Vec::new();
    };

    let mut pos = start.saturating_add(8);
    let end = cd_offset - 24;
    let mut ids = Vec::new();

    while pos + 12 <= end {
        let Ok(len_arr): Result<[u8; 8], _> = raw[pos..pos + 8].try_into() else {
            break;
        };
        let Ok(id_arr): Result<[u8; 4], _> = raw[pos + 8..pos + 12].try_into() else {
            break;
        };
        let length = u64::from_le_bytes(len_arr);
        let ident = u32::from_le_bytes(id_arr);
        ids.push(ident);
        let Some(next) = length
            .checked_add(8)
            .and_then(|step| usize::try_from(step).ok())
            .and_then(|step| pos.checked_add(step))
        else {
            break;
        };
        if next <= pos {
            break;
        }
        pos = next;
    }

    ids
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_elf64_le(p_aligns: &[u64]) -> Vec<u8> {
        let phoff: u64 = 64;
        let phentsize: u16 = 56;
        let phnum: u16 = p_aligns.len() as u16;
        let mut buf = vec![0u8; 64 + usize::from(phnum) * usize::from(phentsize)];
        buf[..4].copy_from_slice(b"\x7fELF");
        buf[4] = 2; // 64-bit
        buf[5] = 1; // little-endian
        buf[0x20..0x28].copy_from_slice(&phoff.to_le_bytes());
        buf[0x36..0x38].copy_from_slice(&phentsize.to_le_bytes());
        buf[0x38..0x3A].copy_from_slice(&phnum.to_le_bytes());
        for (i, &align) in p_aligns.iter().enumerate() {
            let off = 64 + i * usize::from(phentsize);
            buf[off..off + 4].copy_from_slice(&PT_LOAD.to_le_bytes());
            buf[off + 0x30..off + 0x38].copy_from_slice(&align.to_le_bytes());
        }
        buf
    }

    fn make_elf32_be(p_aligns: &[u32]) -> Vec<u8> {
        let phoff: u32 = 64;
        let phentsize: u16 = 32;
        let phnum: u16 = p_aligns.len() as u16;
        let mut buf = vec![0u8; 64 + usize::from(phnum) * usize::from(phentsize)];
        buf[..4].copy_from_slice(b"\x7fELF");
        buf[4] = 1; // 32-bit
        buf[5] = 2; // big-endian
        buf[0x1C..0x20].copy_from_slice(&phoff.to_be_bytes());
        buf[0x2A..0x2C].copy_from_slice(&phentsize.to_be_bytes());
        buf[0x2C..0x2E].copy_from_slice(&phnum.to_be_bytes());
        for (i, &align) in p_aligns.iter().enumerate() {
            let off = 64 + i * usize::from(phentsize);
            buf[off..off + 4].copy_from_slice(&PT_LOAD.to_be_bytes());
            buf[off + 0x1C..off + 0x20].copy_from_slice(&align.to_be_bytes());
        }
        buf
    }

    #[test]
    fn test_load_aligns_elf64_and_elf32() {
        let elf64 = make_elf64_le(&[16384, 65536]);
        assert_eq!(load_aligns(&elf64), Ok((64, vec![16384, 65536])));

        let elf32 = make_elf32_be(&[4096, 16384]);
        assert_eq!(load_aligns(&elf32), Ok((32, vec![4096, 16384])));

        assert_eq!(load_aligns(b"not an elf"), Err("ELF ではありません"));
    }

    #[test]
    fn test_check_so_bytes_rules() {
        let ok64 = make_elf64_le(&[16384]);
        assert_eq!(check_so_bytes("libfoo.so", &ok64), SoCheckOutcome::Ok);

        let bad64 = make_elf64_le(&[4096]);
        assert!(matches!(
            check_so_bytes("libfoo.so", &bad64),
            SoCheckOutcome::Ng(_)
        ));

        // 32bit のサードパーティは Warn、自前ライブラリは Ng
        let small32 = make_elf32_be(&[4096]);
        assert!(matches!(
            check_so_bytes("libthirdparty.so", &small32),
            SoCheckOutcome::Warn(_)
        ));
        assert!(matches!(
            check_so_bytes("app.apk!lib/armeabi-v7a/libbiwa_core.so", &small32),
            SoCheckOutcome::Ng(_)
        ));
    }

    #[test]
    fn test_signing_block_ids() {
        // 2 つのエントリ (id: 0x7109871a, 0x504b4453) を持つダミー APK 署名ブロック
        let mut entries = Vec::new();
        for (id, payload_len) in [(0x7109_871Au32, 4u64), (DEPENDENCY_INFO_BLOCK_ID, 2u64)] {
            let entry_len = 4 + payload_len;
            entries.extend_from_slice(&entry_len.to_le_bytes());
            entries.extend_from_slice(&id.to_le_bytes());
            entries.extend(std::iter::repeat_n(0xAAu8, payload_len as usize));
        }
        // APK Signing Block v2 format:
        // size_of_block (8) | pairs | size_of_block (8) | "APK Sig Block 42" (16)
        let block_size = (entries.len() + 8 + 16) as u64;
        let mut raw = Vec::new();
        raw.extend_from_slice(&block_size.to_le_bytes());
        raw.extend_from_slice(&entries);
        raw.extend_from_slice(&block_size.to_le_bytes());
        raw.extend_from_slice(b"APK Sig Block 42");
        let cd_offset = raw.len() as u32;
        // EOCD (最小 22 バイト): PK\x05\x06 + 12 bytes + cd_offset(4) + 2 bytes
        raw.extend_from_slice(b"PK\x05\x06");
        raw.extend(std::iter::repeat_n(0u8, 12));
        raw.extend_from_slice(&cd_offset.to_le_bytes());
        raw.extend_from_slice(&[0u8, 0u8]);

        let ids = signing_block_ids(&raw);
        assert_eq!(ids, vec![0x7109_871A, DEPENDENCY_INFO_BLOCK_ID]);
    }

    #[test]
    fn test_scan_deps_text() {
        let sample = "\
+--- androidx.core:core-ktx:1.13.0
|    +--- com.google.firebase:firebase-analytics:22.0.0
\\--- com.google.android.gms.ads:play-services-ads:23.0.0
not a dep line
";
        let (n, problems) = scan_deps_text("deps.txt", sample);
        assert_eq!(n, 3);
        assert_eq!(
            problems,
            vec![
                "deps.txt: 依存 com.google.firebase:firebase-analytics",
                "deps.txt: 依存 com.google.android.gms.ads:play-services-ads",
            ]
        );
    }
}
