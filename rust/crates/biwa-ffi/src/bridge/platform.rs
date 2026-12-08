// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Android だけの入口（Kotlin の `org.biwa.core.BiwaNative`）。

use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JClass, JObject};
use jni::{Env, NativeMethod, native_method};

pub(super) const METHODS: &[NativeMethod] = &[native_method! {
    static fn init_platform_verifier(context: android.content.Context) -> jboolean,
    error_policy = ThrowRuntimeExAndDefault,
}];

/// OS の証明書検証器（rustls-platform-verifier）に JVM と Context を渡す。
/// HTTPS 通信の前に1回呼ぶ。2回目以降は何もしない。失敗したら Kotlin に RuntimeException を投げる。
fn init_platform_verifier<'local>(
    env: &mut Env<'local>,
    _class: JClass<'local>,
    context: JObject<'local>,
) -> jni::errors::Result<bool> {
    rustls_platform_verifier::android::init_with_env(env, context)?;
    Ok(true)
}
