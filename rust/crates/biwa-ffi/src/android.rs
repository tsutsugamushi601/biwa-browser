// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Android だけの JNI 入口。UniFFI（JNA）とは別に、Kotlin の `BiwaNative` から直接呼ばれる。

use std::sync::{Arc, OnceLock};

use jni::EnvUnowned;
use jni::errors::{LogErrorAndDefault, ThrowRuntimeExAndDefault};
use jni::jni_mangle;
use jni::objects::{JClass, JObject, JString};
use jni::refs::Reference;
use jni::strings::MUTF8Chars;
use jni::sys::{jboolean, jint};

use crate::adblock::fast::{UNAVAILABLE, verdict_bits};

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

// ---- 広告ブロックの近道 ----
//
// 通信のたびに呼ばれる判定は、UniFFI（JNA）を通すと受け渡しの手間が判定そのものの何倍もかかる
// （2026-12-06 実機: Rust の中だけで約25µs、UniFFI 経由で約150〜240µs）。そこで判定だけは
// Kotlin の `FastAdblock.check` から JNI で直接呼び、結果をビットの数字で返す。
// 止めるときの詳しい情報（置き換えの中身・一致したフィルタ）は、要るときだけ Kotlin が
// UniFFI の `check_network_request` で取り直す。

/// 近道が使う広告ブロック（最初に作られたコアのもの。アプリではコアは1つだけ）。
static ADBLOCK: OnceLock<Arc<biwa_adblock::Adblock>> = OnceLock::new();

pub(crate) fn register_adblock(adblock: &Arc<biwa_adblock::Adblock>) {
    let _ = ADBLOCK.set(Arc::clone(adblock));
}

/// null なら None。中身は modified UTF-8 のまま借りる（URL は ASCII なのでふつうは写さない）。
fn chars<'a>(
    env: &jni::Env<'_>,
    s: &'a JString<'a>,
) -> jni::errors::Result<Option<MUTF8Chars<'a, &'a JString<'a>>>> {
    if s.is_null() { Ok(None) } else { s.mutf8_chars(env).map(Some) }
}

/// 通信1件を調べて、`crate::adblock::fast` のビットを返す（使えなければ -1）。例外は投げない
/// （万一 Rust が panic したら 0 = 止めない、になる）。
#[jni_mangle("org.biwa.core.FastAdblock")]
#[allow(clippy::too_many_arguments)]
pub fn check<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    url: JString<'caller>,
    source_url: JString<'caller>,
    request_type: JString<'caller>,
    sec_fetch_dest: JString<'caller>,
    accept: JString<'caller>,
    is_main_frame: jboolean,
    check_mining: jboolean,
) -> jint {
    unowned_env
        .with_env(|env| -> Result<jint, jni::errors::Error> {
            let Some(adblock) = ADBLOCK.get() else {
                return Ok(UNAVAILABLE);
            };
            let read = || -> jni::errors::Result<jint> {
                let Some(url) = chars(env, &url)? else {
                    return Ok(UNAVAILABLE);
                };
                let source = chars(env, &source_url)?;
                let request_type = chars(env, &request_type)?;
                let sec_fetch_dest = chars(env, &sec_fetch_dest)?;
                let accept = chars(env, &accept)?;
                let url = url.to_str();
                let source = source.as_ref().map(|s| s.to_str());
                let request_type = request_type.as_ref().map(|s| s.to_str());
                let sec_fetch_dest = sec_fetch_dest.as_ref().map(|s| s.to_str());
                let accept = accept.as_ref().map(|s| s.to_str());
                let verdict = adblock.check(&biwa_adblock::NetworkQuery {
                    url: &url,
                    source_url: source.as_deref().unwrap_or(""),
                    request_type: request_type.as_deref(),
                    sec_fetch_dest: sec_fetch_dest.as_deref(),
                    accept: accept.as_deref(),
                    is_main_frame,
                    check_mining,
                });
                Ok(verdict_bits(&verdict))
            };
            Ok(read().unwrap_or(UNAVAILABLE))
        })
        .resolve::<LogErrorAndDefault>()
}

/// ページに現れた class・id（それぞれ改行で区切った1本の文字）から隠すセレクタを引き、改行で区切って返す
/// （無ければ空）。使えなければ null。名前の一覧を UniFFI で受け渡すと、引く手間の何百倍もかかるため。
/// class・id は空白を含まないので、改行で区切っても混ざらない。
#[jni_mangle("org.biwa.core.FastAdblock")]
pub fn hidden_selectors<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    classes: JString<'caller>,
    ids: JString<'caller>,
    exceptions: JString<'caller>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> Result<JString<'caller>, jni::errors::Error> {
            let Some(adblock) = ADBLOCK.get() else {
                return Ok(JString::default());
            };
            let classes = lines(chars(env, &classes)?);
            let ids = lines(chars(env, &ids)?);
            let exceptions = lines(chars(env, &exceptions)?);
            let found = adblock.hidden_selectors(&classes, &ids, &exceptions);
            env.new_string(found.join("\n"))
        })
        .resolve::<LogErrorAndDefault>()
}

fn lines<'a>(s: Option<MUTF8Chars<'a, &'a JString<'a>>>) -> Vec<String> {
    let Some(s) = s else { return Vec::new() };
    s.to_str().split('\n').filter(|l| !l.is_empty()).map(str::to_owned).collect()
}
