// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 手書きの JNI（設計資料「Android の Kotlin・Rust 高効率連携」の3層の作り）。
//!
//! - 第0層: `JNI_OnLoad` で Kotlin の `external fun` をまとめて登録する（RegisterNatives）。
//!   名前で探す手間が無く、外に見せる記号は `JNI_OnLoad` だけで済む。
//! - 第1層: 数字だけの軽い呼び出し（今は無い。毎回呼ばれる数字だけの判定ができたら @CriticalNative で足す）。
//! - 第2層: まとまったデータは UTF-8 の byte[] か FlatBuffers（`schema/biwa.fbs`）で1回で渡す。
//! - 第3層: 時間のかかる処理は Kotlin が Dispatchers.IO から同期で呼ぶ（取り消しは番号で）。
//!
//! 決まり:
//! - 入口はすべて `native_method!`（panic を受け止める）。エラーは [`fail::ThrowCore`] が
//!   Kotlin の `org.biwa.core.CoreException` にして投げる。
//! - Rust の物を Kotlin に預けるときは [`handle`] の番号を使う。番号を使う関数には持ち主の
//!   Kotlin の物も一緒に渡してもらう（呼んでいる間に GC で片付けられないように）。

// native_method! の中の ABI の確かめが、新しい Rust で改名された関数（fetch_update）を使っているための警告。
// jni クレートが直すまで、この中だけ止める。
#[allow(deprecated)]
mod adblock;
#[allow(clippy::all, unused_imports, unsafe_op_in_unsafe_fn, mismatched_lifetime_syntaxes)]
#[rustfmt::skip]
mod biwa_generated;
#[allow(deprecated)]
mod browse;
#[allow(deprecated)]
mod core_rt;
#[allow(deprecated, non_snake_case, dead_code, unused_variables, clippy::all)]
#[rustfmt::skip]
mod core_gen;
mod fail;
mod handle;
#[cfg(target_os = "android")]
#[allow(deprecated)]
mod platform;
mod text;

use std::ffi::c_void;
use std::sync::OnceLock;

use jni::objects::{Global, JClass};
use jni::strings::JNIStr;
use jni::sys::{JNI_ERR, JNI_VERSION_1_6, jint};
use jni::{Env, JavaVM, NativeMethod, jni_str};

pub(crate) use adblock::register_adblock;
pub(crate) use biwa_generated::fb;

/// どのスレッドからでも例外を作れるように、読み込みのときに覚えておく `org.biwa.core.CoreException`。
static CORE_EXCEPTION: OnceLock<Global<JClass<'static>>> = OnceLock::new();

/// 登録する Kotlin のクラスと、その `external fun` の一覧。
fn classes() -> [(&'static JNIStr, &'static [NativeMethod<'static>]); 6] {
    [
        (jni_str!("org/biwa/core/BiwaNative"), BIWA_NATIVE),
        (jni_str!("org/biwa/core/FastAdblock"), adblock::METHODS),
        (jni_str!("org/biwa/core/BrowseNative"), browse::METHODS),
        // 使わないクラスは R8 が消すことがある（そのときは飛ばす）。
        (jni_str!("org/biwa/core/CoreException"), &[]),
        (jni_str!("org/biwa/core/ffi/CoreNative"), core_gen::METHODS),
        (jni_str!("org/biwa/core/ffi/SinkBridge"), &[]),
    ]
}

#[cfg(target_os = "android")]
const BIWA_NATIVE: &[NativeMethod] = platform::METHODS;
#[cfg(not(target_os = "android"))]
const BIWA_NATIVE: &[NativeMethod] = &[];

/// `System.loadLibrary("biwa_core")` のときに JVM が1回だけ呼ぶ。
///
/// # Safety
/// JVM が正しい `JavaVM` を渡して呼ぶ。
#[unsafe(no_mangle)]
pub unsafe extern "system" fn JNI_OnLoad(vm: *mut jni::sys::JavaVM, _reserved: *mut c_void) -> jint {
    if vm.is_null() {
        return JNI_ERR;
    }
    // SAFETY: JVM が渡した JavaVM（null でないことは上で確かめた）。
    let vm = unsafe { JavaVM::from_raw(vm) };
    let res = vm.attach_current_thread(|env| -> jni::errors::Result<()> {
        for (name, methods) in classes() {
            register(env, name, methods);
        }
        Ok(())
    });
    match res {
        Ok(()) => JNI_VERSION_1_6,
        Err(e) => {
            load_log(&format!("JNI_OnLoad failed: {e}"));
            JNI_ERR
        }
    }
}

/// 1つのクラスを登録する。失敗しても読み込みは止めない（その関数を呼んだときに
/// UnsatisfiedLinkError になる）。理由は logcat に出す。
fn register(env: &mut Env<'_>, name: &JNIStr, methods: &[NativeMethod]) {
    let class = match env.find_class(name) {
        Ok(c) => c,
        Err(e) => {
            env.exception_clear();
            load_log(&format!("class not found: {name:?}: {e}"));
            return;
        }
    };
    if name == jni_str!("org/biwa/core/ffi/SinkBridge") {
        match env.new_global_ref(&class) {
            Ok(g) => core_rt::remember_sink_bridge(g),
            Err(e) => load_log(&format!("global ref failed: {e}")),
        }
    }
    if name == jni_str!("org/biwa/core/CoreException") {
        match env.new_global_ref(&class) {
            Ok(g) => {
                let _ = CORE_EXCEPTION.set(g);
            }
            Err(e) => load_log(&format!("global ref failed: {e}")),
        }
    }
    if methods.is_empty() {
        return;
    }
    // SAFETY: 一覧はどれも native_method! で作ったもので、名前・型の書き（シグネチャ）と
    // 関数の形が合っていることはコンパイル時に確かめてある。
    if let Err(e) = unsafe { env.register_native_methods(&class, methods) } {
        env.exception_clear();
        load_log(&format!("RegisterNatives failed for {name:?}: {e}"));
    }
}

pub(crate) fn core_exception_class() -> Option<&'static Global<JClass<'static>>> {
    CORE_EXCEPTION.get()
}

/// 読み込みのときのログ。tracing の受け口（Kotlin の LogcatSink）はまだ無いので logcat に直接書く。
#[cfg(target_os = "android")]
fn load_log(msg: &str) {
    use std::ffi::{CString, c_char, c_int};
    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }
    const ERROR: c_int = 6;
    let text = CString::new(msg.replace('\0', " ")).unwrap_or_default();
    // SAFETY: どちらも NUL で終わる文字。
    unsafe {
        __android_log_write(ERROR, c"biwa_core".as_ptr(), text.as_ptr());
    }
}

#[cfg(not(target_os = "android"))]
fn load_log(msg: &str) {
    eprintln!("biwa_core: {msg}");
}
