// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Kotlin から呼ぶ唯一の窓口（libbiwa_core.so）。
//!
//! 決まり:
//! - FFI 境界を越えてパニックさせない。公開関数は Result で返す（リリースは panic = "abort"）。
//! - 重い作業・通信は共有の tokio ランタイムで動かす（Kotlin では suspend fun になる）。

uniffi::setup_scaffolding!("biwa_core");

mod adblock;
#[cfg(target_os = "android")]
mod android;
mod error;
mod logging;
mod tasks;

use std::path::PathBuf;
use std::sync::{Arc, OnceLock};
use std::time::Duration;

use tokio::runtime::Runtime;

pub use adblock::{
    AdblockBuildReport, CosmeticInjection, FilterListInfo, NetworkCheckDecision, NetworkCheckInput,
};
pub use error::{CallbackError, CoreError, UserFriendlyErrorCode};
pub use logging::NativeLogSink;
use tasks::{TaskRegistry, run_on_runtime};

/// プロセスで1つだけの tokio ランタイム（捨てない。捨てると作業中のスレッドで止まる恐れがあるため）。
fn runtime() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("biwa-core")
            .enable_all()
            .build()
            // ランタイムが作れないのはスレッドが作れないほどの異常。続けようがない。
            .expect("failed to start tokio runtime")
    })
}

/// エージェントの操作の危険度（Phase 5 で使う。StreamEventSink の型として今から定義しておく）。
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum AgentActionRisk {
    SafeAuto,
    RequiresHumanApproval {
        reason: String,
        target_origin: String,
    },
    BlockedPolicyViolation {
        reason: String,
    },
}

/// 少しずつ届く結果（AI の文章など）の受け口。Kotlin 側で実装する。
#[uniffi::export(callback_interface)]
pub trait StreamEventSink: Send + Sync {
    fn on_token(&self, task_id: String, delta: String) -> Result<(), CallbackError>;
    fn on_tool_call(
        &self,
        task_id: String,
        tool_name: String,
        risk: AgentActionRisk,
    ) -> Result<(), CallbackError>;
    fn on_complete(&self, task_id: String, final_text: String) -> Result<(), CallbackError>;
    fn on_error(
        &self,
        task_id: String,
        code: UserFriendlyErrorCode,
        message: String,
        suggested_action: String,
    ) -> Result<(), CallbackError>;
}

/// 接続確認の結果。
#[derive(Debug, Clone, uniffi::Record)]
pub struct ConnectionCheck {
    pub status: u16,
    pub http_version: String,
    pub body_bytes: u64,
    pub elapsed_ms: u64,
}

#[derive(uniffi::Object)]
pub struct BiwaRustCore {
    data_dir: PathBuf,
    cache_dir: PathBuf,
    http: biwa_net::HttpClient,
    tasks: Arc<TaskRegistry>,
    adblock: Arc<biwa_adblock::Adblock>,
}

#[uniffi::export]
impl BiwaRustCore {
    /// 初期化。`data_dir`・`cache_dir` は無ければ作る。Android では先に
    /// `BiwaNative.initPlatformVerifier(context)` を呼んでおくこと（HTTPS に要る）。
    #[uniffi::constructor]
    pub fn new(
        data_dir: String,
        cache_dir: String,
        log_sink: Box<dyn NativeLogSink>,
    ) -> Result<Arc<Self>, CoreError> {
        logging::install(log_sink);
        let data_dir = PathBuf::from(data_dir);
        let cache_dir = PathBuf::from(cache_dir);
        for dir in [&data_dir, &cache_dir] {
            std::fs::create_dir_all(dir)
                .map_err(|e| CoreError::internal(format!("create {}: {e}", dir.display())))?;
        }
        let http = {
            let _enter = runtime().enter();
            biwa_net::HttpClient::new()?
        };
        let adblock = Arc::new(biwa_adblock::Adblock::open(&data_dir)?);
        tracing::info!("BiwaRustCore {} ready", env!("CARGO_PKG_VERSION"));
        Ok(Arc::new(Self {
            data_dir,
            cache_dir,
            http,
            tasks: Arc::new(TaskRegistry::default()),
            adblock,
        }))
    }

    /// Rust コアの版。
    pub fn version(&self) -> String {
        env!("CARGO_PKG_VERSION").to_owned()
    }

    pub fn data_dir(&self) -> String {
        self.data_dir.display().to_string()
    }

    pub fn cache_dir(&self) -> String {
        self.cache_dir.display().to_string()
    }

    /// 動いている作業を取り消す。該当する作業があれば true。
    pub fn cancel_task(&self, task_id: String) -> bool {
        let found = self.tasks.cancel(&task_id);
        tracing::debug!(task_id, found, "cancel_task");
        found
    }

    /// 動いている（取り消せる）作業の数。
    pub fn active_task_count(&self) -> u32 {
        self.tasks.active_count() as u32
    }

    /// `url` へ GET して、つながるか・安全な接続かを確かめる（本文は捨てる）。
    pub async fn check_connection(&self, url: String) -> Result<ConnectionCheck, CoreError> {
        let http = self.http.clone();
        run_on_runtime(async move {
            let r = http.probe(&url).await?;
            tracing::info!(status = r.status, version = %r.http_version, ms = r.elapsed_ms, "check_connection");
            Ok(ConnectionCheck {
                status: r.status,
                http_version: r.http_version,
                body_bytes: r.body_bytes,
                elapsed_ms: r.elapsed_ms,
            })
        })
        .await
    }

    /// 少しずつ返す仕組みの確認用。`text` を数文字ずつ `interval_ms` ごとに `sink.on_token` へ送り、
    /// 最後に `on_complete` を呼ぶ。`cancel_task(task_id)` で途中で止められる（そのときは Cancelled を返す）。
    pub async fn run_echo_stream(
        &self,
        task_id: String,
        text: String,
        interval_ms: u32,
        sink: Box<dyn StreamEventSink>,
    ) -> Result<(), CoreError> {
        // ランタイムへ渡す前に登録する（呼んだ直後の cancel_task も効くように）
        let guard = self.tasks.register(&task_id);
        run_on_runtime(async move {
            let token = guard.token();
            let chars: Vec<char> = text.chars().collect();
            for chunk in chars.chunks(3) {
                let delta: String = chunk.iter().collect();
                tokio::select! {
                    biased;
                    _ = token.cancelled() => return Err(CoreError::Cancelled),
                    _ = tokio::time::sleep(Duration::from_millis(u64::from(interval_ms))) => {}
                }
                if sink.on_token(task_id.clone(), delta).is_err() {
                    // 受け口が壊れているなら続けても届かない。
                    return Err(CoreError::internal("stream sink failed"));
                }
            }
            if token.is_cancelled() {
                return Err(CoreError::Cancelled);
            }
            drop(guard);
            let _ = sink.on_complete(task_id, text);
            Ok(())
        })
        .await
    }

    // ---- 広告ブロック ----

    /// 使う一覧と利用者のルールを決めて、エンジンを用意する。前回と同じなら何もしない。
    /// 入力が同じなら保存済みのバイナリから読むので速い（2回目以降の起動）。
    pub async fn adblock_apply_config(
        &self,
        list_keys: Vec<String>,
        user_rules: String,
    ) -> Result<AdblockBuildReport, CoreError> {
        let ab = Arc::clone(&self.adblock);
        run_on_runtime(async move {
            let config = biwa_adblock::AdblockConfig {
                list_keys,
                user_rules,
            };
            tokio::task::spawn_blocking(move || ab.apply_config(&config))
                .await
                .map_err(|e| CoreError::internal(format!("adblock build: {e}")))?
                .map(Into::into)
                .map_err(Into::into)
        })
        .await
    }

    /// 一覧をネットから取って保存する（変わっていなければ取り直さない。`force` で必ず取る）。
    /// 反映は `adblock_apply_config` で。
    pub async fn adblock_fetch_list(
        &self,
        key: String,
        url: String,
        force: bool,
    ) -> Result<FilterListInfo, CoreError> {
        let ab = Arc::clone(&self.adblock);
        let http = self.http.clone();
        run_on_runtime(async move {
            let info = ab.fetch_list(&http, &key, &url, force).await?;
            tracing::info!(key, changed = info.changed, bytes = info.bytes, "adblock list fetched");
            Ok(info.into())
        })
        .await
    }

    /// 一覧の本文を直接置く（アプリ内の一覧・端末のファイル）。裏のスレッドから呼ぶこと。
    pub fn adblock_put_list(&self, key: String, text: String) -> Result<FilterListInfo, CoreError> {
        Ok(self.adblock.put_list(&key, &text)?.into())
    }

    pub fn adblock_remove_list(&self, key: String) -> Result<(), CoreError> {
        Ok(self.adblock.remove_list(&key)?)
    }

    pub fn adblock_list_info(&self, key: String) -> Result<Option<FilterListInfo>, CoreError> {
        Ok(self.adblock.list_info(&key)?.map(Into::into))
    }

    /// Yuzu の書式の利用者リスト（ブロック・許可）を ABP の書式へ直す。
    pub fn adblock_legacy_rules(&self, deny: Vec<String>, allow: Vec<String>) -> String {
        biwa_adblock::legacy::rules_text(
            deny.iter().map(String::as_str),
            allow.iter().map(String::as_str),
        )
    }

    /// 通信を止めるか決める。どのスレッドからでも呼べる（速い）。
    pub fn check_network_request(&self, input: NetworkCheckInput) -> NetworkCheckDecision {
        self.adblock
            .check(&biwa_adblock::NetworkQuery {
                url: &input.url,
                source_url: &input.source_url,
                request_type: input.request_type.as_deref(),
                sec_fetch_dest: input.sec_fetch_dest.as_deref(),
                accept: input.accept.as_deref(),
                is_main_frame: input.is_main_frame,
            })
            .into()
    }

    /// ページを開くときに隠す要素とスクリプトレット。
    pub fn get_cosmetic_resources(&self, url: String) -> CosmeticInjection {
        self.adblock.cosmetic(&url).into()
    }

    /// ページに現れた class / id から、隠すセレクタを引く。
    pub fn resolve_dynamic_selectors(
        &self,
        classes: Vec<String>,
        ids: Vec<String>,
        exceptions: Vec<String>,
    ) -> Vec<String> {
        self.adblock.hidden_selectors(&classes, &ids, &exceptions)
    }
}

#[cfg(test)]
mod tests;
