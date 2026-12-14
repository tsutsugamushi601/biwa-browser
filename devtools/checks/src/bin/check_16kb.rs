// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0
//! 16 KB ページの端末で .so が読めるかを確かめる（Android 15 以降の要件）。
//!
//! 使い方: cargo run --manifest-path devtools/checks/Cargo.toml --bin check-16kb -- <.so / .apk / .aab / .aar / フォルダ> ...
//!
//! - 64 ビットの .so（arm64-v8a・x86_64）は、読み込む区画（PT_LOAD）の整列が 16384 以上であること。
//!   32 ビットは要件の外なので知らせるだけ（libbiwa_core.so は 32 ビットでも 16 KB を求める）。
//! - APK に圧縮せずに入れた .so は、ファイルの中の位置も 16384 の倍数であること（zipalign -P 16）。
//!
//! どれかが外れたら終了コード 1。

use biwa_checks::{PAGE, SoCheckOutcome, check_so_bytes};
use std::collections::BTreeSet;
use std::env;
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use zip::{CompressionMethod, ZipArchive};

const USAGE: &str = "\
16 KB ページの端末で .so が読めるかを確かめる（Android 15 以降の要件）。

使い方: cargo run --manifest-path devtools/checks/Cargo.toml --bin check-16kb -- <.so / .apk / .aab / .aar / フォルダ> ...

- 64 ビットの .so（arm64-v8a・x86_64）は、読み込む区画（PT_LOAD）の整列が 16384 以上であること。
  32 ビットは要件の外なので知らせるだけ（libbiwa_core.so は 32 ビットでも 16 KB を求める）。
- APK に圧縮せずに入れた .so は、ファイルの中の位置も 16384 の倍数であること（zipalign -P 16）。
どれかが外れたら終了コード 1。";

fn is_target_ext(path: &Path) -> bool {
    matches!(
        path.extension().and_then(|s| s.to_str()),
        Some("so" | "apk" | "aab" | "aar")
    )
}

fn collect_dir(dir: &Path, out: &mut BTreeSet<PathBuf>, problems: &mut Vec<String>) {
    let entries = match fs::read_dir(dir) {
        Ok(e) => e,
        Err(e) => {
            problems.push(format!("{}: {e}", dir.display()));
            return;
        }
    };
    for entry in entries {
        let Ok(entry) = entry else {
            continue;
        };
        let path = entry.path();
        if path.is_dir() {
            collect_dir(&path, out, problems);
        } else if is_target_ext(&path) {
            out.insert(path);
        }
    }
}

fn check_so(name: &str, data: &[u8], problems: &mut Vec<String>) -> &'static str {
    let outcome = check_so_bytes(name, data);
    match &outcome {
        SoCheckOutcome::Ok => {}
        SoCheckOutcome::Warn(msg) => {
            println!("  注意 {msg}（32 ビットは要件の外）");
        }
        SoCheckOutcome::Ng(msg) => {
            problems.push(msg.clone());
        }
    }
    outcome.label()
}

fn check_archive(path: &Path, problems: &mut Vec<String>) -> usize {
    let file = match File::open(path) {
        Ok(f) => f,
        Err(e) => {
            problems.push(format!("{}: {e}", path.display()));
            return 0;
        }
    };
    let mut archive = match ZipArchive::new(file) {
        Ok(a) => a,
        Err(e) => {
            problems.push(format!("{}: {e}", path.display()));
            return 0;
        }
    };

    let file_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or_default();
    let is_apk = path.extension().and_then(|s| s.to_str()) == Some("apk");
    let mut n = 0;

    for i in 0..archive.len() {
        let mut entry = match archive.by_index(i) {
            Ok(e) => e,
            Err(e) => {
                problems.push(format!("{file_name}: {e}"));
                continue;
            }
        };
        let entry_name = String::from_utf8_lossy(entry.name_raw()).into_owned();
        if !entry_name.ends_with(".so") {
            continue;
        }
        n += 1;
        let data_start = entry.data_start();
        let is_stored = entry.compression() == CompressionMethod::Stored;
        let disp_name = format!("{file_name}!{entry_name}");

        let mut data = Vec::new();
        let mut state = match entry.read_to_end(&mut data) {
            Ok(_) => check_so(&disp_name, &data, problems),
            Err(e) => {
                problems.push(format!("{disp_name}: {e}"));
                "NG"
            }
        };

        if is_apk && is_stored {
            match data_start {
                Some(off) if off.is_multiple_of(PAGE) => {}
                Some(off) => {
                    problems.push(format!(
                        "{disp_name}: 圧縮なしで入っているのに、位置 {off} が {PAGE} の倍数ではありません（zipalign -P 16）"
                    ));
                    state = "NG";
                }
                None => {
                    problems.push(format!("{disp_name}: 中身の位置が読めません"));
                    state = "NG";
                }
            }
        }
        println!("  {state:<2} {disp_name}");
    }
    n
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    if args.is_empty() {
        println!("{USAGE}");
        return ExitCode::from(2);
    }

    let mut problems = Vec::new();
    let mut files = BTreeSet::new();

    for a in &args {
        let p = Path::new(a);
        if p.is_dir() {
            collect_dir(p, &mut files, &mut problems);
        } else if p.is_file() {
            files.insert(p.to_path_buf());
        } else {
            problems.push(format!("{a}: 見つかりません"));
        }
    }

    let mut count = 0;
    for f in &files {
        if f.extension().and_then(|s| s.to_str()) == Some("so") {
            count += 1;
            let disp = f.display().to_string();
            let state = match fs::read(f) {
                Ok(data) => check_so(&disp, &data, &mut problems),
                Err(e) => {
                    problems.push(format!("{disp}: {e}"));
                    "NG"
                }
            };
            println!("  {state:<2} {disp}");
        } else {
            count += check_archive(f, &mut problems);
        }
    }

    if count == 0 {
        problems.push("調べる .so が1つもありません".to_string());
    }
    println!();
    if !problems.is_empty() {
        println!("16 KB 整列: NG（{} 件）", problems.len());
        for p in &problems {
            println!("  - {p}");
        }
        return ExitCode::from(1);
    }
    println!("16 KB 整列: OK（.so {count} 個）");
    ExitCode::SUCCESS
}
