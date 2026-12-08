// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 文字とデータの受け渡し。
//!
//! - 短い文字（URL など）は JString のまま。
//! - 長い文字（HTML など）は Kotlin が UTF-8 の byte[] にして渡し、Rust も byte[] で返す
//!   （JString の modified UTF-8 との変換を両側で省く）。
//! - 一覧・入れ子の物は FlatBuffers（`schema/biwa.fbs`）の byte[]。

use jni::Env;
use jni::objects::{JByteArray, JString};

use super::fail::{Fail, Res};

/// JString を読む（null なら None）。
pub(crate) fn opt_string(env: &Env<'_>, s: &JString<'_>) -> Res<Option<String>> {
    if s.is_null() {
        Ok(None)
    } else {
        Ok(Some(s.try_to_string(env)?))
    }
}

/// JString を読む（null は空として扱う）。
pub(crate) fn string(env: &Env<'_>, s: &JString<'_>) -> Res<String> {
    Ok(opt_string(env, s)?.unwrap_or_default())
}

/// 返す文字（None なら null）。
pub(crate) fn new_opt_string<'local>(
    env: &mut Env<'local>,
    s: Option<&str>,
) -> Res<JString<'local>> {
    match s {
        Some(s) => Ok(env.new_string(s)?),
        None => Ok(JString::default()),
    }
}

/// byte[] をそのまま読む（null は空）。
pub(crate) fn bytes(env: &Env<'_>, b: &JByteArray<'_>) -> Res<Vec<u8>> {
    if b.is_null() {
        return Ok(Vec::new());
    }
    Ok(env.convert_byte_array(b)?)
}

/// UTF-8 の byte[] を文字として読む（null は空）。
pub(crate) fn utf8(env: &Env<'_>, b: &JByteArray<'_>) -> Res<String> {
    String::from_utf8(bytes(env, b)?).map_err(|e| Fail::State(format!("not utf-8: {e}")))
}

/// byte[] を作って返す。
pub(crate) fn new_bytes<'local>(env: &mut Env<'local>, b: &[u8]) -> Res<JByteArray<'local>> {
    Ok(env.byte_array_from_slice(b)?)
}

/// 文字の一覧を FlatBuffers の StringList にする。
pub(crate) fn string_list<S: AsRef<str>>(items: &[S]) -> Vec<u8> {
    let mut b = flatbuffers::FlatBufferBuilder::with_capacity(64 + items.iter().map(|s| s.as_ref().len() + 8).sum::<usize>());
    let offsets: Vec<_> = items.iter().map(|s| b.create_string(s.as_ref())).collect();
    let items = b.create_vector(&offsets);
    let root = super::fb::StringList::create(&mut b, &super::fb::StringListArgs { items: Some(items) });
    b.finish(root, None);
    b.finished_data().to_vec()
}

/// FlatBuffers の StringList を読む。
pub(crate) fn read_string_list(data: &[u8]) -> Res<Vec<String>> {
    if data.is_empty() {
        return Ok(Vec::new());
    }
    let list = flatbuffers::root::<super::fb::StringList>(data)
        .map_err(|e| Fail::State(format!("bad StringList: {e}")))?;
    Ok(list.items().map(|v| v.iter().map(str::to_owned).collect()).unwrap_or_default())
}
