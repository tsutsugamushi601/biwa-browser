// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Rust の物を Kotlin に預ける番号（`Arc` の生ポインタを jlong にしたもの）。
//!
//! Kotlin 側は `org.biwa.core.NativeHandle` が番号を持ち、持ち主が GC で片付けられたあと
//! （PhantomReference）に `free` を1回だけ呼ぶ。番号を使う関数には持ち主も一緒に渡してもらうので、
//! 呼んでいる途中で片付けられることはない（JNI の引数は呼び終わるまで GC の根になる）。

use std::sync::Arc;

use jni::sys::jlong;

use super::fail::{Fail, Res};

/// 預ける。返した番号は [`release`] で1回だけ返してもらう。
pub(crate) fn into_handle<T: Send + Sync + 'static>(value: T) -> jlong {
    Arc::into_raw(Arc::new(value)) as jlong
}

/// 番号から借りる。
///
/// # Safety
/// `handle` は同じ型 `T` で [`into_handle`] が返し、まだ [`release`] していないもの。
/// 呼んでいる間は持ち主の Kotlin の物が生きている（引数で渡されている）こと。
pub(crate) unsafe fn borrow<'a, T>(handle: jlong) -> Res<&'a T> {
    if handle == 0 {
        return Err(Fail::State("closed native handle".into()));
    }
    // SAFETY: 呼び出し側の約束どおり、生きている Arc<T> の中身を指す。
    Ok(unsafe { &*(handle as *const T) })
}

/// 預けた物を返してもらう（0 なら何もしない）。
///
/// # Safety
/// `handle` は同じ型 `T` で [`into_handle`] が返したもので、これが最初で最後の [`release`]。
pub(crate) unsafe fn release<T>(handle: jlong) {
    if handle != 0 {
        // SAFETY: 呼び出し側の約束どおり、into_raw した Arc をここで1回だけ戻す。
        drop(unsafe { Arc::from_raw(handle as *const T) });
    }
}
