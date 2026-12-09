// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! AI・外部ツールのエラー。FFI 側で「何が起きたか」と「次に押すボタン」へ直す。

use crate::config::ConfigIssues;

#[derive(Debug, thiserror::Error)]
pub enum AiError {
    /// 接続先のアドレス・モデル名がまだ無い。
    #[error("not configured: {0}")]
    NotConfigured(String),
    /// 鍵が要るのに無い。
    #[error("missing key for {0}")]
    MissingKey(String),
    /// 鍵が違う・期限切れ（401/403）。
    #[error("auth failed for {0}")]
    AuthFailed(String),
    #[error("rate limited")]
    RateLimited,
    #[error("timeout")]
    Timeout,
    #[error("network: {0}")]
    Network(String),
    /// AI がエラーを返した（モデル名の誤り・中身の拒否など）。
    #[error("model error: {0}")]
    Model(String),
    /// AI が安全のために答えを断った（止まった理由が「内容の制限」。途中まで答えていても）。
    /// 予備の接続先へは回さない（断られた頼みごとを、通る AI を探して通さないため）。
    #[error("refused by {0}")]
    Refused(String),
    /// AI の窓口が HTTP のエラーで断った。`reason` は窓口が返した説明（あれば。鍵は伏せてある）。
    #[error("service error from {label} (status {status}): {}", reason.as_deref().unwrap_or("-"))]
    Service { label: String, status: u16, reason: Option<String> },
    /// 外部ツールが失敗を返した。
    #[error("tool error: {0}")]
    Tool(String),
    /// 使ってよい一覧に無いツールなど。
    #[error("blocked: {0}")]
    Blocked(String),
    /// 外部ツールの定義（説明・入力の形）が、許可したときから変わった（承認後のすり替え）。中身はツール名。
    #[error("tool changed: {0}")]
    ToolChanged(String),
    #[error("invalid config: {0}")]
    InvalidConfig(ConfigIssues),
    #[error("unknown action: {0}")]
    UnknownAction(String),
    /// 送る中身が無い（文字を選んでいない等）。
    #[error("nothing to send: {0}")]
    NothingToSend(String),
    /// 利用者が「キャンセル」を選んだ・取り消した。
    #[error("cancelled")]
    Cancelled,
    /// エージェントを始められない・続けられない（文はそのまま画面に出す）。
    #[error("agent: {0}")]
    Agent(String),
    /// AI のカスタマイズ案を受け付けない（文はそのまま画面に出す）。
    #[error("customize: {0}")]
    Customize(String),
    #[error("io: {0}")]
    Io(String),
}

impl From<ConfigIssues> for AiError {
    fn from(e: ConfigIssues) -> Self {
        Self::InvalidConfig(e)
    }
}

impl AiError {
    /// 予備の接続先に切り替えて続けてよい失敗か。
    pub fn can_fall_back(&self) -> bool {
        matches!(
            self,
            Self::NotConfigured(_)
                | Self::MissingKey(_)
                | Self::AuthFailed(_)
                | Self::RateLimited
                | Self::Timeout
                | Self::Network(_)
                | Self::Model(_)
                | Self::Service { .. }
        )
    }
}
