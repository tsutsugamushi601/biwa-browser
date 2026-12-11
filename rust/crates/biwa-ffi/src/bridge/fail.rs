// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 手書き JNI の失敗と、それを Kotlin の例外にする決まり。
//!
//! - [`CoreError`] → `org.biwa.core.CoreException`（UserFacing / Cancelled）。画面の案内に使う。
//! - JNI の失敗・閉じた番号 → `IllegalStateException`（作りの誤り）。
//! - panic → 落とさず `CoreException.UserFacing(INTERNAL_ERROR)`。中身は logcat へ。

use std::any::Any;
use std::panic::{AssertUnwindSafe, catch_unwind};

use jni::errors::{Error as JniError, ErrorPolicy};
use jni::objects::{JThrowable, JValue};
use jni::{Env, jni_sig, jni_str};

use crate::error::{CoreError, UserFriendlyErrorCode};

/// 手書き JNI の関数が返す失敗。
#[derive(Debug)]
pub(crate) enum Fail {
    /// JNI の呼び出しが失敗した（Java の例外が出ていれば、それがそのまま Kotlin に届く）。
    Jni(JniError),
    /// 利用者に見せるエラー・取り消し。
    Core(CoreError),
    /// Kotlin から渡された値がおかしい（閉じた番号・読めないデータ）。
    State(String),
}

impl From<JniError> for Fail {
    fn from(e: JniError) -> Self {
        Self::Jni(e)
    }
}

impl From<CoreError> for Fail {
    fn from(e: CoreError) -> Self {
        Self::Core(e)
    }
}

pub(crate) type Res<T> = Result<T, Fail>;

/// 手書き JNI の入口すべてに使う決まり（`native_method!` の `error_policy`）。
pub(crate) struct ThrowCore;

impl<T: Default> ErrorPolicy<T, Fail> for ThrowCore {
    type Captures<'unowned_env_local: 'native_method, 'native_method> = ();

    fn on_error<'unowned_env_local: 'native_method, 'native_method>(
        env: &mut Env<'unowned_env_local>,
        _cap: &mut Self::Captures<'unowned_env_local, 'native_method>,
        err: Fail,
    ) -> jni::errors::Result<T> {
        if env.exception_check() {
            // もう Java の例外が出ている（Kotlin のコールバックが投げたなど）。それを届ける。
            return Ok(T::default());
        }
        match err {
            Fail::Core(e) => throw_core(env, &e),
            Fail::Jni(e) => {
                tracing::error!("jni call failed: {e}");
                throw_state(env, &format!("jni: {e}"));
            }
            Fail::State(msg) => throw_state(env, &msg),
        }
        Ok(T::default())
    }

    fn on_panic<'unowned_env_local: 'native_method, 'native_method>(
        env: &mut Env<'unowned_env_local>,
        _cap: &mut Self::Captures<'unowned_env_local, 'native_method>,
        payload: Box<dyn Any + Send + 'static>,
    ) -> jni::errors::Result<T> {
        tracing::error!("panic in native method: {}", panic_message(payload));
        if !env.exception_check() {
            throw_core(
                env,
                &CoreError::user(
                    UserFriendlyErrorCode::InternalError,
                    biwa_i18n::tr!("ffi_internal", "内部でエラーが起きました"),
                    "再試行",
                ),
            );
        }
        Ok(T::default())
    }
}

fn panic_message(payload: Box<dyn Any + Send + 'static>) -> String {
    match payload.downcast::<&'static str>() {
        Ok(s) => (*s).to_owned(),
        Err(payload) => match payload.downcast::<String>() {
            Ok(s) => *s,
            Err(payload) => {
                // 中身を捨てるときに panic することもあるので、そのときは捨てずに置いておく。
                if let Err(p) = catch_unwind(AssertUnwindSafe(|| drop(payload))) {
                    std::mem::forget(p);
                }
                "non-string panic payload".to_owned()
            }
        },
    }
}

/// Kotlin の `UserFriendlyErrorCode` の並び（ordinal）。順番を変えるときは Kotlin も合わせる。
pub(super) fn code_index(code: UserFriendlyErrorCode) -> i32 {
    use UserFriendlyErrorCode as C;
    match code {
        C::MissingApiKey => 0,
        C::NetworkOffline => 1,
        C::InsecureConnection => 2,
        C::InvalidUrl => 3,
        C::RateLimitedOrQuota => 4,
        C::ModelTimeoutOrError => 5,
        C::InvalidConfigJson => 6,
        C::ContentNotReadable => 7,
        C::UnsafeAgentActionBlocked => 8,
        C::InvalidPattern => 9,
        C::InternalError => 10,
    }
}

/// `CoreException.fromNative(code, message, action)` で例外を作って投げる（code が -1 なら取り消し）。
fn throw_core(env: &mut Env<'_>, e: &CoreError) {
    let (code, message, action) = match e {
        CoreError::UserFacing {
            code,
            user_message,
            suggested_action,
        } => (code_index(*code), user_message.as_str(), suggested_action.as_str()),
        CoreError::Cancelled => (-1, "", ""),
    };
    let made = (|| -> jni::errors::Result<()> {
        let class = super::core_exception_class().ok_or(JniError::NullPtr("CoreException"))?;
        let message = env.new_string(message)?;
        let action = env.new_string(action)?;
        let ex = env
            .call_static_method(
                class,
                jni_str!("fromNative"),
                jni_sig!((code: jint, message: JString, action: JString) -> org.biwa.core.CoreException),
                &[JValue::Int(code), JValue::Object(&message), JValue::Object(&action)],
            )?
            .l()?;
        let ex = env.cast_local::<JThrowable>(ex)?;
        env.throw(ex)
    })();
    match made {
        // throw は成功しても「例外が出ている」という Err を返す。
        Ok(()) | Err(JniError::JavaException) if env.exception_check() => {}
        _ => {
            if !env.exception_check() {
                throw_state(env, &e.to_string());
            }
        }
    }
}

fn throw_state(env: &mut Env<'_>, msg: &str) {
    let _ = env.throw_new(jni_str!("java/lang/IllegalStateException"), jni::strings::JNIString::from(msg));
}
