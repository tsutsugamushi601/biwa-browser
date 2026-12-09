// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 広告ブロックの近道（Kotlin の `org.biwa.core.FastAdblock`）。
//!
//! 通信のたびに呼ばれる判定は、まとまったデータ（FlatBuffers）にせず、文字を直接受けて結果をビットの
//! 数字で返す（2026-12-06 実機: Rust の中だけで約25µs、当時の UniFFI 経由で約150〜240µs）。
//! 止めるときの詳しい情報（置き換えの中身・一致したフィルタ）は、要るときだけ Kotlin が
//! `check_network_request` で取り直す。
//! @FastNative は使わない（adblock-rust は中で Mutex を取るので、GC を止めたまま待つおそれがある）。

use std::sync::{Arc, OnceLock};

use jni::errors::LogErrorAndDefault;
use jni::objects::{JByteArray, JClass, JString};
use jni::strings::MUTF8Chars;
use jni::sys::{jboolean, jint};
use jni::{Env, NativeMethod, native_method};

use crate::adblock::fast::{UNAVAILABLE, verdict_bits};

pub(super) const METHODS: &[NativeMethod] = &[
    native_method! {
        static fn check(
            url: JString,
            source_url: JString,
            request_type: JString,
            sec_fetch_dest: JString,
            accept: JString,
            is_main_frame: jboolean,
            check_mining: jboolean,
        ) -> jint,
        error_policy = LogErrorAndDefault,
    },
    native_method! {
        static fn hidden_selectors(classes: JString, ids: JString, exceptions: JString) -> JString,
        error_policy = LogErrorAndDefault,
    },
    native_method! {
        static fn set_public_suffixes(data: jbyte[]) -> jint,
        error_policy = LogErrorAndDefault,
    },
];

/// 登録できるドメインの一覧（OkHttp の PublicSuffixDatabase の中身）を渡す。読めた規則の数（読めなければ -1）。
/// コアを作る前に呼ぶ（呼ばなくても動くが、`example.co.jp` のような所でよそのサイトの見分けが粗くなる）。
fn set_public_suffixes<'local>(
    env: &mut Env<'local>,
    _class: JClass<'local>,
    data: JByteArray<'local>,
) -> jni::errors::Result<jint> {
    let _t = crate::trace::section(c"biwa.adblock.set_public_suffixes");
    let bytes = env.convert_byte_array(&data)?;
    Ok(match biwa_adblock::domains::load_okhttp(&bytes) {
        Ok(n) => i32::try_from(n).unwrap_or(i32::MAX),
        Err(e) => {
            tracing::warn!("public suffix list not loaded: {e}");
            -1
        }
    })
}

/// 近道が使う広告ブロック（最初に作られたコアのもの。アプリではコアは1つだけ）。
static ADBLOCK: OnceLock<Arc<biwa_adblock::Adblock>> = OnceLock::new();

pub(crate) fn register_adblock(adblock: &Arc<biwa_adblock::Adblock>) {
    let _ = ADBLOCK.set(Arc::clone(adblock));
}

/// 通信1件ぶんの短い文字の入れ物（スタックに置く）。URL はほとんどこれに収まる。
const STACK_TEXT: usize = 2048;

/// Java の文字を読む。ASCII だけで [STACK_TEXT] バイトまでなら、スタックの入れ物に写して
/// ヒープの写し（GetStringUTFChars が毎回作る）を避ける。それ以外は [chars] に任せる。
// 大きな入れ物をスタックに置くのが目的なので、要素の大きさの差は気にしない
#[allow(clippy::large_enum_variant)]
enum Text<'a> {
    Null,
    Stack([u8; STACK_TEXT], usize),
    Jvm(MUTF8Chars<'a, &'a JString<'a>>),
}

impl Text<'_> {
    fn read<'a>(env: &Env<'_>, s: &'a JString<'a>) -> jni::errors::Result<Text<'a>> {
        if s.is_null() {
            return Ok(Text::Null);
        }
        let raw = env.get_raw();
        let js = s.as_raw();
        // SAFETY: env は今のスレッドの JNIEnv、js は呼び出しの間だけ生きている参照。
        // GetStringLength・GetStringUTFLength は例外を出さない。GetStringUTFRegion は
        // 範囲が文字の長さの内なら例外を出さず、len バイトを buf に書く（終わりの 0 は書かない）。
        unsafe {
            let utf16 = ((**raw).v1_1.GetStringLength)(raw, js);
            let len = ((**raw).v1_1.GetStringUTFLength)(raw, js);
            if utf16 >= 0 && len >= 0 && (len as usize) <= STACK_TEXT && len == utf16 {
                // ASCII だけのときだけ UTF-16 の長さと modified UTF-8 の長さが同じになる
                // （0 は modified UTF-8 で 2 バイトになるので、ここには来ない）
                let mut buf = [0u8; STACK_TEXT];
                ((**raw).v1_2.GetStringUTFRegion)(raw, js, 0, utf16, buf.as_mut_ptr().cast());
                return Ok(Text::Stack(buf, len as usize));
            }
        }
        chars(env, s).map(|c| c.map_or(Text::Null, Text::Jvm))
    }

    fn as_str(&self) -> Option<std::borrow::Cow<'_, str>> {
        match self {
            Text::Null => None,
            // ASCII だけだと確かめたので、UTF-8 として正しい
            Text::Stack(buf, len) => std::str::from_utf8(&buf[..*len]).ok().map(std::borrow::Cow::Borrowed),
            Text::Jvm(c) => Some(c.to_str()),
        }
    }
}

/// null なら None。中身は modified UTF-8 のまま借りる（URL は ASCII なのでふつうは写さない）。
fn chars<'a>(
    env: &Env<'_>,
    s: &'a JString<'a>,
) -> jni::errors::Result<Option<MUTF8Chars<'a, &'a JString<'a>>>> {
    if s.is_null() { Ok(None) } else { s.mutf8_chars(env).map(Some) }
}

/// 通信1件を調べて、`crate::adblock::fast` のビットを返す（使えなければ -1）。例外は投げない
/// （万一 Rust が panic したら 0 = 止めない、になる）。
#[allow(clippy::too_many_arguments)]
fn check<'local>(
    env: &mut Env<'local>,
    _class: JClass<'local>,
    url: JString<'local>,
    source_url: JString<'local>,
    request_type: JString<'local>,
    sec_fetch_dest: JString<'local>,
    accept: JString<'local>,
    is_main_frame: jboolean,
    check_mining: jboolean,
) -> jni::errors::Result<jint> {
    let _t = crate::trace::section(c"biwa.adblock.check");
    let Some(adblock) = ADBLOCK.get() else {
        return Ok(UNAVAILABLE);
    };
    let read = || -> jni::errors::Result<jint> {
        let url = Text::read(env, &url)?;
        let Some(url) = url.as_str() else {
            return Ok(UNAVAILABLE);
        };
        let source = Text::read(env, &source_url)?;
        let request_type = Text::read(env, &request_type)?;
        let sec_fetch_dest = Text::read(env, &sec_fetch_dest)?;
        let accept = Text::read(env, &accept)?;
        let source = source.as_str();
        let request_type = request_type.as_str();
        let sec_fetch_dest = sec_fetch_dest.as_str();
        let accept = accept.as_str();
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
}

/// ページに現れた class・id（それぞれ改行で区切った1本の文字）から隠すセレクタを引き、改行で区切って返す
/// （無ければ空）。使えなければ null。class・id は空白を含まないので、改行で区切っても混ざらない。
fn hidden_selectors<'local>(
    env: &mut Env<'local>,
    _class: JClass<'local>,
    classes: JString<'local>,
    ids: JString<'local>,
    exceptions: JString<'local>,
) -> jni::errors::Result<JString<'local>> {
    let _t = crate::trace::section(c"biwa.adblock.hidden_selectors");
    let Some(adblock) = ADBLOCK.get() else {
        return Ok(JString::default());
    };
    let classes = lines(chars(env, &classes)?);
    let ids = lines(chars(env, &ids)?);
    let exceptions = lines(chars(env, &exceptions)?);
    let found = adblock.hidden_selectors(&classes, &ids, &exceptions);
    env.new_string(found.join("\n"))
}

fn lines<'a>(s: Option<MUTF8Chars<'a, &'a JString<'a>>>) -> Vec<String> {
    let Some(s) = s else { return Vec::new() };
    s.to_str().split('\n').filter(|l| !l.is_empty()).map(str::to_owned).collect()
}
