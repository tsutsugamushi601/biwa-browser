// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! フィルタ一覧の本文と、その取得情報の保存。

use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use adblock::lists::{ExpiresInterval, read_list_metadata};
use serde::{Deserialize, Serialize};

use crate::AdblockError;
use crate::cache::{FNV_OFFSET, fnv1a, write_atomic};

/// 1つの一覧の大きさの上限（大きな一覧でも数 MB）。
const MAX_LIST_BYTES: usize = 32 * 1024 * 1024;

/// 一覧の情報（購読画面に出す・次の更新時期を決める）。
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ListInfo {
    pub key: String,
    pub url: Option<String>,
    pub title: Option<String>,
    pub homepage: Option<String>,
    /// 一覧に書かれた更新間隔（時間）。書かれていなければ None。
    pub expires_hours: Option<u32>,
    pub etag: Option<String>,
    pub last_modified: Option<String>,
    /// 最後に取得（または確認）した時刻（UNIX ミリ秒）。
    pub fetched_at_ms: u64,
    pub bytes: u64,
    pub content_hash: u64,
    /// 今回の取得で中身が変わった（`fetch_list` だけが立てる）。
    #[serde(skip)]
    pub changed: bool,
}

fn check_key(key: &str) -> Result<(), AdblockError> {
    let ok = !key.is_empty()
        && key.len() <= 64
        && key.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-');
    if ok { Ok(()) } else { Err(AdblockError::InvalidKey(key.to_owned())) }
}

fn paths(dir: &Path, key: &str) -> (PathBuf, PathBuf) {
    let lists = dir.join("lists");
    (lists.join(format!("{key}.txt")), lists.join(format!("{key}.json")))
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

pub(crate) fn info(dir: &Path, key: &str) -> Result<Option<ListInfo>, AdblockError> {
    check_key(key)?;
    let (txt, meta) = paths(dir, key);
    if !txt.exists() {
        return Ok(None);
    }
    let Ok(raw) = fs::read(&meta) else {
        return Ok(None);
    };
    Ok(serde_json::from_slice(&raw).ok())
}

pub(crate) fn read_text(dir: &Path, key: &str) -> Result<Option<Vec<u8>>, AdblockError> {
    check_key(key)?;
    match fs::read(paths(dir, key).0) {
        Ok(b) => Ok(Some(b)),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e.into()),
    }
}

pub(crate) fn put(
    dir: &Path,
    key: &str,
    body: &[u8],
    url: Option<&str>,
    etag: Option<String>,
    last_modified: Option<String>,
) -> Result<ListInfo, AdblockError> {
    check_key(key)?;
    if body.len() > MAX_LIST_BYTES {
        return Err(biwa_net::NetError::TooLarge.into());
    }
    if looks_like_html(body) {
        return Err(AdblockError::NotAFilterList);
    }
    let (txt, meta) = paths(dir, key);
    let content_hash = fnv1a(body, FNV_OFFSET);
    let previous = info(dir, key)?;
    let text = String::from_utf8_lossy(body);
    let md = read_list_metadata(&text);
    let info = ListInfo {
        key: key.to_owned(),
        url: url.map(str::to_owned),
        title: md.title,
        homepage: md.homepage,
        expires_hours: md.expires.map(|e| match e {
            ExpiresInterval::Hours(h) => u32::from(h),
            ExpiresInterval::Days(d) => u32::from(d) * 24,
        }),
        etag,
        last_modified,
        fetched_at_ms: now_ms(),
        bytes: body.len() as u64,
        content_hash,
        changed: previous.is_none_or(|p| p.content_hash != content_hash),
    };
    // 本文を先に書く（情報だけ新しくて本文が古い、を作らない）
    write_atomic(&txt, body)?;
    write_atomic(&meta, &serde_json::to_vec(&info).unwrap_or_default())?;
    Ok(info)
}

pub(crate) async fn fetch(
    dir: &Path,
    http: &biwa_net::HttpClient,
    key: &str,
    url: &str,
    force: bool,
) -> Result<ListInfo, AdblockError> {
    check_key(key)?;
    let previous = if force { None } else { info(dir, key)? };
    // 前回と URL が違えば、条件付きにしない
    let previous = previous.filter(|p| p.url.as_deref() == Some(url));
    let outcome = http
        .fetch_conditional(
            url,
            previous.as_ref().and_then(|p| p.etag.as_deref()),
            previous.as_ref().and_then(|p| p.last_modified.as_deref()),
            MAX_LIST_BYTES,
        )
        .await?;
    match outcome {
        biwa_net::FetchOutcome::NotModified => {
            // 304 は前回の情報があるときしか起きない（条件を付けたときだけ）
            let mut info = previous.unwrap_or_default();
            info.fetched_at_ms = now_ms();
            info.changed = false;
            let (_, meta) = paths(dir, key);
            write_atomic(&meta, &serde_json::to_vec(&info).unwrap_or_default())?;
            Ok(info)
        }
        biwa_net::FetchOutcome::Fetched {
            body,
            etag,
            last_modified,
        } => {
            let dir = dir.to_owned();
            let key = key.to_owned();
            let url = url.to_owned();
            // ハッシュと書き込みは数 MB あるので裏のスレッドで
            tokio::task::spawn_blocking(move || put(&dir, &key, &body, Some(&url), etag, last_modified))
                .await
                .map_err(|e| AdblockError::Join(e.to_string()))?
        }
    }
}

pub(crate) fn remove(dir: &Path, key: &str) -> Result<(), AdblockError> {
    check_key(key)?;
    let (txt, meta) = paths(dir, key);
    for p in [txt, meta] {
        match fs::remove_file(&p) {
            Ok(()) => {}
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => return Err(e.into()),
        }
    }
    Ok(())
}

/// Web ページ（HTML）を一覧と取り違えていないか。
fn looks_like_html(body: &[u8]) -> bool {
    let body = body.strip_prefix(b"\xEF\xBB\xBF".as_slice()).unwrap_or(body);
    let start = body.iter().position(|b| !b.is_ascii_whitespace()).unwrap_or(body.len());
    body[start..].starts_with(b"<")
}

/// hosts ファイルの形（`0.0.0.0 host` が並ぶ）か。最初の 200 行の多数決で決める。
pub(crate) fn looks_like_hosts(text: &str) -> bool {
    let mut hosts = 0;
    let mut other = 0;
    for line in text
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty() && !l.starts_with('#') && !l.starts_with('!') && !l.starts_with('['))
        .take(200)
    {
        let first = line.split_whitespace().next().unwrap_or("");
        let has_second = line.split_whitespace().nth(1).is_some();
        if has_second && matches!(first, "0.0.0.0" | "127.0.0.1" | "::" | "::1" | "0") {
            hosts += 1;
        } else {
            other += 1;
        }
    }
    hosts > 0 && hosts >= other
}
