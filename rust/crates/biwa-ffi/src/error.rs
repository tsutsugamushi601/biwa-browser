// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Kotlin へ返すエラー。技術的な詳しさではなく「何が起きたか」と「次に押すボタン」を返す。

use biwa_i18n::tr;
use biwa_net::NetError;

/// 画面での案内の出し分けに使う種類。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UserFriendlyErrorCode {
    MissingApiKey,
    NetworkOffline,
    /// 証明書が正しくない・期限切れなど、安全な接続を確かめられなかった。
    InsecureConnection,
    /// アドレスの形が正しくない。
    InvalidUrl,
    RateLimitedOrQuota,
    ModelTimeoutOrError,
    InvalidConfigJson,
    /// ページから本文を取り出せなかった（リーダーモード・保存）。
    ContentNotReadable,
    UnsafeAgentActionBlocked,
    /// 利用者が書いた URL パターン・正規表現が読めない。
    InvalidPattern,
    InternalError,
}

#[derive(Debug, thiserror::Error)]
pub enum CoreError {
    /// 項目名を `message` にすると Kotlin の Exception.message と衝突するので `user_message`。
    #[error("{user_message}")]
    UserFacing {
        code: UserFriendlyErrorCode,
        user_message: String,
        suggested_action: String,
    },
    /// cancel_task か、呼び出し側（Kotlin のコルーチン）の取り消しで止まった。案内は出さない。
    #[error("取り消しました")]
    Cancelled,
}

impl CoreError {
    pub fn user(
        code: UserFriendlyErrorCode,
        message: impl Into<String>,
        action: impl Into<String>,
    ) -> Self {
        Self::UserFacing {
            code,
            user_message: message.into(),
            suggested_action: action.into(),
        }
    }

    pub fn internal(detail: impl std::fmt::Display) -> Self {
        tracing::error!("internal error: {detail}");
        Self::user(
            UserFriendlyErrorCode::InternalError,
            biwa_i18n::tr!("ffi_internal", "内部でエラーが起きました"),
            "再試行",
        )
    }
}

impl From<NetError> for CoreError {
    fn from(e: NetError) -> Self {
        use UserFriendlyErrorCode as C;
        tracing::warn!("network error: {e}");
        match e {
            NetError::InvalidUrl(_) => Self::user(
                C::InvalidUrl,
                tr!("ffi_net_invalid_url", "アドレスの形が正しくありません"),
                "アドレスを確かめる",
            ),
            NetError::Tls(_) => Self::user(
                C::InsecureConnection,
                tr!(
                    "ffi_net_tls",
                    "安全な接続を確かめられませんでした（証明書に問題があります）"
                ),
                "外部ブラウザで開く",
            ),
            NetError::Timeout => Self::user(
                C::NetworkOffline,
                tr!("ffi_net_timeout", "時間内に応答がありませんでした"),
                "再試行",
            ),
            NetError::Status(code) => Self::user(
                C::NetworkOffline,
                tr!(
                    "ffi_net_status",
                    "サーバーがエラーを返しました（%1$s）。アドレスが変わったかもしれません",
                    code
                ),
                "再試行",
            ),
            NetError::TooLarge => Self::user(
                C::NetworkOffline,
                tr!(
                    "ffi_net_too_large",
                    "データが大きすぎるため受け取りをやめました"
                ),
                "アドレスを確かめる",
            ),
            NetError::Connect(_) | NetError::Other(_) => Self::user(
                C::NetworkOffline,
                tr!(
                    "ffi_net_connect",
                    "つながりませんでした。通信の状態を確かめてください"
                ),
                "再試行",
            ),
            NetError::Build(detail) => Self::internal(detail),
        }
    }
}

/// Kotlin 側のコールバック（StreamEventSink）が失敗したとき。Rust の作業は止めず、記録して続ける。
#[derive(Debug, thiserror::Error)]
pub enum CallbackError {
    #[error("callback failed: {reason}")]
    Failed { reason: String },
}
