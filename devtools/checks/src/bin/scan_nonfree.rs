// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0
//! 自由でない（プロプライエタリな）部品が入っていないかを調べる。
//!
//! 使い方: cargo run --manifest-path devtools/checks/Cargo.toml --bin scan-nonfree -- [--deps <gradle の依存の一覧.txt>]... [<.apk / .aab>]...
//!
//! - --deps: `gradlew :app:dependencies --configuration releaseRuntimeClasspath` の出力。
//!   Firebase・Google Play 開発者サービス（GMS）・Crashlytics などの Maven グループが無いこと。
//! - APK: classes*.dex の中にそれらのクラス名（Lcom/google/firebase/ など）が無いこと。
//!   さらに APK 署名ブロックに Google の依存情報ブロック（DependencyInfoBlock, id 0x504b4453）が無いこと。
//!
//! 見つかったら終了コード 1。Rust の依存のライセンスは cargo deny check が調べる。

use biwa_checks::{
    DEPENDENCY_INFO_BLOCK_ID, banned_class_prefixes, dex_name_regex, scan_deps_text,
    signing_block_ids,
};
use std::env;
use std::fs;
use std::io::{Cursor, Read};
use std::path::Path;
use std::process::ExitCode;
use zip::ZipArchive;

const USAGE: &str = "\
自由でない（プロプライエタリな）部品が入っていないかを調べる。

使い方: cargo run --manifest-path devtools/checks/Cargo.toml --bin scan-nonfree -- [--deps <gradle の依存の一覧.txt>]... [<.apk / .aab>]...

- --deps: `gradlew :app:dependencies --configuration releaseRuntimeClasspath` の出力。
  Firebase・Google Play 開発者サービス（GMS）・Crashlytics などの Maven グループが無いこと。
- APK: classes*.dex の中にそれらのクラス名（Lcom/google/firebase/ など）が無いこと。
  さらに APK 署名ブロックに Google の依存情報ブロック（DependencyInfoBlock, id 0x504b4453）が無いこと。
見つかったら終了コード 1。Rust の依存のライセンスは cargo deny check が調べる。";

fn scan_deps_file(path: &Path, problems: &mut Vec<String>) -> usize {
    let file_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or_default();
    let bytes = match fs::read(path) {
        Ok(b) => b,
        Err(e) => {
            problems.push(format!("{file_name}: {e}"));
            return 0;
        }
    };
    let text = String::from_utf8_lossy(&bytes);
    let (n, mut found) = scan_deps_text(file_name, &text);
    problems.append(&mut found);
    n
}

fn contains_bytes(haystack: &[u8], needle: &[u8]) -> bool {
    if needle.is_empty() {
        return true;
    }
    haystack.windows(needle.len()).any(|w| w == needle)
}

fn scan_apk(path: &Path, problems: &mut Vec<String>) {
    let file_name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or_default();
    let raw = match fs::read(path) {
        Ok(b) => b,
        Err(e) => {
            problems.push(format!("{file_name}: {e}"));
            return;
        }
    };
    let mut archive = match ZipArchive::new(Cursor::new(&raw)) {
        Ok(a) => a,
        Err(e) => {
            problems.push(format!("{file_name}: {e}"));
            return;
        }
    };

    let dex_re = dex_name_regex();
    let banned_classes = banned_class_prefixes();

    for i in 0..archive.len() {
        let mut entry = match archive.by_index(i) {
            Ok(e) => e,
            Err(e) => {
                problems.push(format!("{file_name}: {e}"));
                continue;
            }
        };
        let name = String::from_utf8_lossy(entry.name_raw()).into_owned();
        if dex_re.is_match(&name) {
            let mut data = Vec::new();
            if let Err(e) = entry.read_to_end(&mut data) {
                problems.push(format!("{file_name}!{name}: {e}"));
                continue;
            }
            for cls in &banned_classes {
                if contains_bytes(&data, cls.as_bytes()) {
                    problems.push(format!("{file_name}!{name}: {cls} のクラスがあります"));
                }
            }
        } else if name.starts_with("META-INF/") {
            let lower = name.to_lowercase();
            if lower.contains("firebase") || lower.contains("play-services") {
                problems.push(format!(
                    "{file_name}!{name}: Firebase / Play 開発者サービスの痕跡"
                ));
            }
        }
    }

    if path.extension().and_then(|s| s.to_str()) == Some("apk")
        && signing_block_ids(&raw).contains(&DEPENDENCY_INFO_BLOCK_ID)
    {
        problems.push(format!(
            "{file_name}: 署名ブロックに Google の依存情報（DependencyInfoBlock）があります"
        ));
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    if args.is_empty() {
        println!("{USAGE}");
        return ExitCode::from(2);
    }

    let mut problems = Vec::new();
    let mut checked = Vec::new();
    let mut it = args.iter();

    while let Some(a) = it.next() {
        if a == "--deps" {
            let raw_path = it.next().map(String::as_str).unwrap_or("");
            let p = Path::new(raw_path);
            if !p.is_file() {
                problems.push(format!("{}: 依存の一覧が見つかりません", p.display()));
                continue;
            }
            let n = scan_deps_file(p, &mut problems);
            if n == 0 {
                problems.push(format!(
                    "{}: 依存の行が1つも読めません（出力の形が違う？）",
                    p.display()
                ));
            }
            let name = p
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or_default();
            checked.push(format!("{name}（依存 {n} 行）"));
        } else {
            let p = Path::new(a);
            if !p.is_file() {
                problems.push(format!("{a}: 見つかりません"));
                continue;
            }
            scan_apk(p, &mut problems);
            let name = p
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or_default();
            checked.push(name.to_string());
        }
    }

    println!("調べた物: {}", checked.join("、"));
    if !problems.is_empty() {
        println!("非フリー部品の検査: NG（{} 件）", problems.len());
        for p in &problems {
            println!("  - {p}");
        }
        return ExitCode::from(1);
    }
    println!("非フリー部品の検査: OK");
    ExitCode::SUCCESS
}
