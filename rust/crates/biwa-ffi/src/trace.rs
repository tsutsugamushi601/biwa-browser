// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Rust の処理時間を Perfetto（ATrace）に出す。Kotlin の `BiwaProbe.span`（android.os.Trace）と
//! 同じ時間の目盛りに並ぶので、Kotlin → Rust → WebView の流れを1枚で見られる。
//!
//! - 記録していないとき（ふだん）は `ATrace_isEnabled` を1回見るだけで何もしない。
//! - 同じスレッドで始まって終わる処理は [`section`]、await をまたぐ処理は [`async_section`]
//!   （スレッドが変わってもよい。API 29 から。それより古い端末では何もしない）。
//! - 名前は `c"biwa.…"` の固定の文字にする（毎回の文字の確保をしない）。
//!
//! 記録の仕方: Perfetto の設定で `atrace_apps: "org.biwa.browser"`（debug 版は `.debug` 付き）を入れる。

use std::ffi::CStr;

#[cfg(target_os = "android")]
mod sys {
    use std::ffi::{CStr, c_char, c_int, c_void};
    use std::sync::OnceLock;

    #[link(name = "android")]
    unsafe extern "C" {
        // API 23 から（minSdk 26 なので直接つなぐ）
        pub fn ATrace_isEnabled() -> bool;
        pub fn ATrace_beginSection(name: *const c_char);
        pub fn ATrace_endSection();
    }

    #[link(name = "dl")]
    unsafe extern "C" {
        fn dlopen(filename: *const c_char, flag: c_int) -> *mut c_void;
        fn dlsym(handle: *mut c_void, symbol: *const c_char) -> *mut c_void;
    }
    const RTLD_NOW: c_int = 2;

    type CookieFn = unsafe extern "C" fn(*const c_char, i32);
    type CounterFn = unsafe extern "C" fn(*const c_char, i64);

    /// API 29 からの関数。直接つなぐと古い端末で .so の読み込みごと失敗するので、あれば探して使う。
    pub struct Api29 {
        pub begin_async: CookieFn,
        pub end_async: CookieFn,
        pub set_counter: CounterFn,
    }

    pub fn api29() -> Option<&'static Api29> {
        static API: OnceLock<Option<Api29>> = OnceLock::new();
        API.get_or_init(|| {
            // SAFETY: libandroid.so はもう読み込まれている（上で直接つないでいる）。見つからなければ null。
            unsafe {
                let lib = dlopen(c"libandroid.so".as_ptr(), RTLD_NOW);
                if lib.is_null() {
                    return None;
                }
                let find = |name: &CStr| {
                    let p = dlsym(lib, name.as_ptr());
                    (!p.is_null()).then_some(p)
                };
                let begin = find(c"ATrace_beginAsyncSection")?;
                let end = find(c"ATrace_endAsyncSection")?;
                let counter = find(c"ATrace_setCounter")?;
                // SAFETY: NDK の宣言どおりの形の関数。
                Some(Api29 {
                    begin_async: std::mem::transmute::<*mut c_void, CookieFn>(begin),
                    end_async: std::mem::transmute::<*mut c_void, CookieFn>(end),
                    set_counter: std::mem::transmute::<*mut c_void, CounterFn>(counter),
                })
            }
        })
        .as_ref()
    }
}

/// 同じスレッドで始まって終わる区間。落とすと終わる。
#[must_use = "変数に入れておかないと、すぐに区間が終わる"]
pub(crate) struct Section {
    #[cfg(target_os = "android")]
    began: bool,
}

/// 区間を始める（`let _t = trace::section(c"biwa.…");`）。
#[inline]
pub(crate) fn section(name: &'static CStr) -> Section {
    #[cfg(target_os = "android")]
    {
        // SAFETY: NUL で終わる固定の文字。
        let began = unsafe { sys::ATrace_isEnabled() };
        if began {
            unsafe { sys::ATrace_beginSection(name.as_ptr()) };
        }
        Section { began }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = name;
        Section {}
    }
}

impl Drop for Section {
    #[inline]
    fn drop(&mut self) {
        #[cfg(target_os = "android")]
        if self.began {
            // SAFETY: 同じスレッドで begin した区間を閉じる。
            unsafe { sys::ATrace_endSection() };
        }
    }
}

/// await をまたいでよい区間（スレッドが変わってもよい）。落とすと終わる。
#[must_use = "変数に入れておかないと、すぐに区間が終わる"]
pub(crate) struct AsyncSection {
    #[cfg(target_os = "android")]
    began: Option<(&'static CStr, i32)>,
}

/// await をまたぐ区間を始める（`let _t = trace::async_section(c"biwa.…");`）。
pub(crate) fn async_section(name: &'static CStr) -> AsyncSection {
    #[cfg(target_os = "android")]
    {
        use std::sync::atomic::{AtomicI32, Ordering};
        static NEXT: AtomicI32 = AtomicI32::new(1);
        // SAFETY: 読むだけ。
        if !unsafe { sys::ATrace_isEnabled() } {
            return AsyncSection { began: None };
        }
        let Some(api) = sys::api29() else {
            return AsyncSection { began: None };
        };
        let cookie = NEXT.fetch_add(1, Ordering::Relaxed);
        // SAFETY: NUL で終わる固定の文字。
        unsafe { (api.begin_async)(name.as_ptr(), cookie) };
        AsyncSection { began: Some((name, cookie)) }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = name;
        AsyncSection {}
    }
}

impl Drop for AsyncSection {
    fn drop(&mut self) {
        #[cfg(target_os = "android")]
        if let (Some((name, cookie)), Some(api)) = (self.began, sys::api29()) {
            // SAFETY: begin と同じ名前と番号で閉じる。
            unsafe { (api.end_async)(name.as_ptr(), cookie) };
        }
    }
}

/// 数の推移（Perfetto の counter）。記録していないとき・API 28 以前は何もしない。
#[allow(dead_code)]
pub(crate) fn counter(name: &'static CStr, value: i64) {
    #[cfg(target_os = "android")]
    {
        // SAFETY: 読むだけ。
        if unsafe { sys::ATrace_isEnabled() }
            && let Some(api) = sys::api29()
        {
            // SAFETY: NUL で終わる固定の文字。
            unsafe { (api.set_counter)(name.as_ptr(), value) };
        }
    }
    #[cfg(not(target_os = "android"))]
    let _ = (name, value);
}
