// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Android だけの JNI 入口。UniFFI（JNA）とは別に、Kotlin の `BiwaNative` から直接呼ばれる。

use jni::EnvUnowned;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::jni_mangle;
use jni::objects::{JClass, JObject};

/// OS の証明書検証器（rustls-platform-verifier）に JVM と Context を渡す。
/// HTTPS 通信の前に1回呼ぶ。2回目以降は何もしない。失敗したら Kotlin に RuntimeException を投げる。
#[jni_mangle("org.biwa.core.BiwaNative")]
pub fn init_platform_verifier<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    context: JObject<'caller>,
) -> bool {
    unowned_env
        .with_env(|env| -> Result<bool, jni::errors::Error> {
            rustls_platform_verifier::android::init_with_env(env, context)?;
            Ok(true)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}
