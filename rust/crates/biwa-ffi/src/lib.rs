// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Kotlin から呼ぶ唯一の窓口（libbiwa_core.so）。
//!
//! 決まり:
//! - FFI 境界を越えてパニックさせない。公開関数は Result で返す（万一の panic は入口で受け止める。リリースも panic = "unwind"）。
//! - 重い作業・通信は共有の tokio ランタイムで動かす（Kotlin では suspend fun になる）。

mod adblock;
mod ai;
mod bridge;
mod content;
mod error;
mod logging;
mod tasks;
mod trace;

use std::path::{Path, PathBuf};
use std::sync::{Arc, OnceLock};
use std::time::Duration;

use tokio::runtime::Runtime;

pub use adblock::{
    AdblockBuildReport, CosmeticInjection, FilterListInfo, NetworkCheckDecision, NetworkCheckInput,
};
pub use content::{
    EmbeddingSettings, ExtractedArticle, RagDocument, RagIndexReport, RagSearchResult, RagStats,
    ReaderView, SearchHit, SynonymsReport,
};
pub use ai::{
    AgentSessionInfo, AgentStepResult, AiActionInfo, AiApprovalDecision, AiApprovalRequest, AiConfigSummary, AiImportReport, AiLlmProfile, AiMcpServer,
    AiMcpTool, AiPresetInfo, AiRunInput, AiRunResult, AiTabInput, AiTriggerLayout,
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

/// 重い同期の作業（HTML の解析・SQLite）を tokio の blocking スレッドで動かす。
async fn blocking<T: Send + 'static>(
    f: impl FnOnce() -> Result<T, CoreError> + Send + 'static,
) -> Result<T, CoreError> {
    tokio::task::spawn_blocking(f)
        .await
        .map_err(|e| CoreError::internal(format!("blocking task: {e}")))?
}

/// 端末内検索の DB を開く。壊れていて開けなければ脇へ退けて作り直す（検索の索引は作り直せる）。
fn open_rag(data_dir: &Path) -> Result<biwa_rag::RagStore, CoreError> {
    let dir = data_dir.join("rag");
    match biwa_rag::RagStore::open(&dir) {
        Ok(s) => Ok(s),
        Err(e) => {
            tracing::error!("rag open failed, moving the database aside: {e}");
            let ts = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |d| d.as_secs());
            for suffix in ["", "-wal", "-shm"] {
                let from = dir.join(format!("rag.db{suffix}"));
                if from.exists() {
                    let _ = std::fs::rename(&from, dir.join(format!("rag.db{suffix}.broken-{ts}")));
                }
            }
            Ok(biwa_rag::RagStore::open(&dir)?)
        }
    }
}

/// エージェントの操作の危険度（`StreamEventSink::on_tool_call` で、安全ゲートの判定を知らせる）。
/// `reason` は確認の種類（"submit" / "purchase" / "publish" / "delete" / "cross_origin" / "page_tool"）。
#[derive(Debug, Clone, PartialEq, Eq)]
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
pub trait StreamEventSink: Send + Sync {
    fn on_token(&self, task_id: String, delta: String) -> Result<(), CallbackError>;
    fn on_tool_call(
        &self,
        task_id: String,
        tool_name: String,
        risk: AgentActionRisk,
    ) -> Result<(), CallbackError>;
    fn on_complete(&self, task_id: String, final_text: String) -> Result<(), CallbackError>;
    /// 進み具合（「1/2：要点まとめ」「予備の接続先に切り替えます」など）。
    fn on_status(&self, task_id: String, text: String) -> Result<(), CallbackError>;
    /// 送る前の確認。画面で聞いて `resolve_approval(request.request_id, 答え)` を呼ぶこと。
    fn on_approval_request(&self, task_id: String, request: AiApprovalRequest) -> Result<(), CallbackError>;
    fn on_error(
        &self,
        task_id: String,
        code: UserFriendlyErrorCode,
        message: String,
        suggested_action: String,
    ) -> Result<(), CallbackError>;
}

/// 接続確認の結果。
#[derive(Debug, Clone)]
pub struct ConnectionCheck {
    pub status: u16,
    pub http_version: String,
    pub body_bytes: u64,
    pub elapsed_ms: u64,
}

pub struct BiwaRustCore {
    data_dir: PathBuf,
    cache_dir: PathBuf,
    http: biwa_net::HttpClient,
    tasks: Arc<TaskRegistry>,
    adblock: Arc<biwa_adblock::Adblock>,
    rag: Arc<biwa_rag::RagStore>,
    ai: Arc<biwa_ai::AiEngine>,
    /// 起動時の知らせ（設定を初期状態に戻した等）。1回だけ渡す。
    ai_notices: std::sync::Mutex<Vec<biwa_i18n::Msg>>,
}

impl BiwaRustCore {
    /// 初期化。`data_dir`・`cache_dir` は無ければ作る。Android では先に
    /// `BiwaNative.initPlatformVerifier(context)` を呼んでおくこと（HTTPS に要る）。
    pub fn new(
        data_dir: String,
        cache_dir: String,
        log_sink: Box<dyn NativeLogSink>,
    ) -> Result<Arc<Self>, CoreError> {
        let _t = crate::trace::section(c"biwa.core.new");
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
        bridge::register_adblock(&adblock);
        let rag = Arc::new(open_rag(&data_dir)?);
        let (ai, ai_notices) = biwa_ai::AiEngine::open(&data_dir)?;
        tracing::info!("BiwaRustCore {} ready", env!("CARGO_PKG_VERSION"));
        Ok(Arc::new(Self {
            data_dir,
            cache_dir,
            http,
            tasks: Arc::new(TaskRegistry::default()),
            adblock,
            rag,
            ai: Arc::new(ai),
            ai_notices: std::sync::Mutex::new(ai_notices),
        }))
    }

    /// 画面の言語を入れる。`language` は AI へ伝える言語名（英語。例 "Spanish (es-ES)"）、
    /// `messages` は番号 → 訳文（Android の文字列資源 core_<番号>）。起動時と言語が変わったときに呼ぶ。
    pub fn set_ui_locale(
        &self,
        language: String,
        messages: std::collections::HashMap<String, String>,
    ) {
        biwa_i18n::set_locale(&language, messages);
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
        let _t = crate::trace::async_section(c"biwa.core.check_connection");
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
        let _t = crate::trace::async_section(c"biwa.core.adblock_apply_config");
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
        let _t = crate::trace::async_section(c"biwa.core.adblock_fetch_list");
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
        let _t = crate::trace::section(c"biwa.core.adblock_put_list");
        Ok(self.adblock.put_list(&key, &text)?.into())
    }

    pub fn adblock_remove_list(&self, key: String) -> Result<(), CoreError> {
        Ok(self.adblock.remove_list(&key)?)
    }

    /// Yuzu の書式の利用者リスト（ブロック・許可）を ABP の書式へ直す。
    pub fn adblock_legacy_rules(&self, deny: Vec<String>, allow: Vec<String>) -> String {
        let _t = crate::trace::section(c"biwa.core.adblock_legacy_rules");
        biwa_adblock::legacy::rules_text(
            deny.iter().map(String::as_str),
            allow.iter().map(String::as_str),
        )
    }

    /// 通信を止めるか決める。どのスレッドからでも呼べる（速い）。
    pub fn check_network_request(&self, input: NetworkCheckInput) -> NetworkCheckDecision {
        let _t = crate::trace::section(c"biwa.core.check_network_request");
        self.adblock
            .check(&biwa_adblock::NetworkQuery {
                url: &input.url,
                source_url: &input.source_url,
                request_type: input.request_type.as_deref(),
                sec_fetch_dest: input.sec_fetch_dest.as_deref(),
                accept: input.accept.as_deref(),
                is_main_frame: input.is_main_frame,
                check_mining: input.check_mining,
            })
            .into()
    }

    /// ページを開くときに隠す要素とスクリプトレット。
    pub fn get_cosmetic_resources(&self, url: String) -> CosmeticInjection {
        let _t = crate::trace::section(c"biwa.core.get_cosmetic_resources");
        self.adblock.cosmetic(&url).into()
    }

    /// ページに現れた class / id から、隠すセレクタを引く。
    pub fn resolve_dynamic_selectors(
        &self,
        classes: Vec<String>,
        ids: Vec<String>,
        exceptions: Vec<String>,
    ) -> Vec<String> {
        let _t = crate::trace::section(c"biwa.core.resolve_dynamic_selectors");
        self.adblock.hidden_selectors(&classes, &ids, &exceptions)
    }

    // ---- 本文抽出・浄化 ----

    /// ページの HTML から本文を Markdown で取り出す（AI に渡す用）。`offset` 文字目から最大
    /// `max_chars` 文字（0 なら全部）。続きは `next_offset` で取り直す。
    pub async fn extract_article_markdown(
        &self,
        raw_html: String,
        base_url: String,
        max_chars: u64,
        offset: u64,
    ) -> Result<ExtractedArticle, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.extract_article_markdown");
        run_on_runtime(async move {
            let a = blocking(move || Ok(biwa_content::extract_article(&raw_html, &base_url)?)).await?;
            let p = biwa_content::page_chars(&a.markdown, offset, max_chars);
            Ok(ExtractedArticle {
                title: a.title,
                byline: a.byline,
                site_name: a.site_name,
                excerpt: a.excerpt,
                lang: a.lang,
                markdown: p.text,
                total_chars: p.total_chars,
                truncated: p.truncated,
                next_offset: p.next_offset,
            })
        })
        .await
    }

    /// リーダーモード用に、ページの HTML から本文の HTML を取り出す。
    pub async fn extract_reader_view(
        &self,
        raw_html: String,
        base_url: String,
    ) -> Result<ReaderView, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.extract_reader_view");
        run_on_runtime(async move {
            let a = blocking(move || Ok(biwa_content::extract_article(&raw_html, &base_url)?)).await?;
            Ok(ReaderView {
                title: a.title,
                byline: a.byline,
                site_name: a.site_name,
                html: a.html,
            })
        })
        .await
    }

    /// AI のエージェントへ渡す前に、見えない要素・コメント・見えない文字を取り除く。
    /// 裏のスレッドから呼ぶこと。
    pub fn sanitize_dom_for_agent(&self, raw_html: String) -> Result<String, CoreError> {
        let _t = crate::trace::section(c"biwa.core.sanitize_dom_for_agent");
        Ok(biwa_content::sanitize_html(&raw_html)?)
    }

    // ---- 端末内検索（ハイブリッド RAG）----

    /// Markdown の文書を保存する（同じ `doc_id` は置き換え）。`embedding` があれば意味の検索の準備もする。
    pub async fn rag_index_document(
        &self,
        doc_id: String,
        url: String,
        title: String,
        markdown: String,
        embedding: Option<EmbeddingSettings>,
    ) -> Result<RagIndexReport, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.rag_index_document");
        let (rag, http) = (Arc::clone(&self.rag), self.http.clone());
        run_on_runtime(async move {
            let doc = biwa_rag::DocumentInput { doc_id, url, title, markdown };
            index_doc(rag, http, doc, embedding).await
        })
        .await
    }

    /// ページの HTML から本文を取り出して保存する（「後で読む」用）。題名が取れなければ `fallback_title`。
    pub async fn rag_index_html(
        &self,
        doc_id: String,
        url: String,
        raw_html: String,
        fallback_title: String,
        embedding: Option<EmbeddingSettings>,
    ) -> Result<RagIndexReport, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.rag_index_html");
        let (rag, http) = (Arc::clone(&self.rag), self.http.clone());
        run_on_runtime(async move {
            let base = url.clone();
            let a = blocking(move || Ok(biwa_content::extract_article(&raw_html, &base)?)).await?;
            let title = if a.title.is_empty() { fallback_title } else { a.title };
            let doc = biwa_rag::DocumentInput { doc_id, url, title, markdown: a.markdown };
            index_doc(rag, http, doc, embedding).await
        })
        .await
    }

    /// 保存した文書を、言葉と意味の両方で探して RRF でまとめる。`query_embedding` を渡せばそれを、
    /// `embedding` を渡せば検索文を埋め込んで意味の検索に使う。どちらも無ければ言葉だけ。
    /// `rrf_k` は 0 以下なら既定の 10。
    pub async fn hybrid_search(
        &self,
        query: String,
        query_embedding: Option<Vec<f32>>,
        embedding: Option<EmbeddingSettings>,
        top_k: u32,
        rrf_k: f32,
    ) -> Result<RagSearchResult, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.hybrid_search");
        let (rag, http) = (Arc::clone(&self.rag), self.http.clone());
        run_on_runtime(async move {
            let cfg = embedding.map(biwa_rag::EmbeddingConfig::from);
            let opts = biwa_rag::SearchOptions {
                top_k,
                rrf_k: if rrf_k > 0.0 { rrf_k } else { biwa_rag::SearchOptions::default().rrf_k },
            };
            let out = biwa_rag::search(rag, &http, query, query_embedding, cfg.as_ref(), opts).await?;
            Ok(RagSearchResult {
                hits: out.hits.into_iter().map(Into::into).collect(),
                used_vector: out.used_vector,
                notice: out.vector_error.map(content::notice),
            })
        })
        .await
    }

    /// 意味の検索の準備がまだのチャンクに、最大 `limit` 件まで埋め込みを付ける。付けた数を返す。
    pub async fn rag_embed_missing(
        &self,
        embedding: EmbeddingSettings,
        limit: u32,
    ) -> Result<u32, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.rag_embed_missing");
        let (rag, http) = (Arc::clone(&self.rag), self.http.clone());
        run_on_runtime(async move {
            let cfg = biwa_rag::EmbeddingConfig::from(embedding);
            Ok(biwa_rag::embed_missing(rag, &http, &cfg, limit).await?)
        })
        .await
    }

    pub async fn rag_delete_document(&self, doc_id: String) -> Result<bool, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.delete_document(&doc_id)?))).await
    }

    pub async fn rag_document_ids(&self) -> Result<Vec<String>, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.document_ids()?))).await
    }

    /// 設定から作る埋め込みの名前（`rag_stats().vector_model` と比べて、作り直しが要るか決める）。
    pub fn embedding_model_key(&self, embedding: EmbeddingSettings) -> String {
        biwa_rag::EmbeddingConfig::from(embedding).model_key()
    }

    pub async fn rag_stats(&self) -> Result<RagStats, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.stats()?.into()))).await
    }

    /// 意味の検索の準備（埋め込み）を全部捨てる（モデルを替えたとき）。
    pub async fn rag_reset_vectors(&self) -> Result<(), CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.reset_vectors()?))).await
    }

    /// 保存したページの一覧（新しい順）。
    pub async fn rag_documents(&self) -> Result<Vec<RagDocument>, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.documents()?.into_iter().map(Into::into).collect()))).await
    }

    /// 同義語を「1行に1組（語は `,`・`、`・空白で区切る）」の文で返す。
    pub async fn rag_synonyms_text(&self) -> Result<String, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(biwa_rag::synonyms::format_text(&rag.synonym_groups()?)))).await
    }

    /// 同義語を文から読んで置き換える。使えなかった行は保存せず、理由を返す。
    pub async fn rag_set_synonyms_text(&self, text: String) -> Result<SynonymsReport, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || {
            let parsed = biwa_rag::synonyms::parse_text(&text);
            rag.set_synonym_groups(&parsed.groups)?;
            Ok(SynonymsReport {
                groups: parsed.groups.len() as u32,
                skipped: parsed
                    .skipped
                    .into_iter()
                    .map(|(line, reason)| {
                        biwa_i18n::tr!("ffi_synonym_line", "%1$s行目: %2$s", line, reason)
                    })
                    .collect(),
            })
        }))
        .await
    }

    /// 初めの同義語（「元に戻す」用）を文で返す。
    pub fn rag_default_synonyms_text(&self) -> String {
        biwa_rag::synonyms::format_text(&biwa_rag::synonyms::default_groups())
    }

    // ---- AI・外部ツール・プリセット ----

    /// 今の設定のまとめ（プリセット・アクション・接続先・ボタンの割り当て）。
    pub fn ai_summary(&self) -> AiConfigSummary {
        ai::summary(&self.ai)
    }

    /// 起動時の知らせ（設定が壊れていて初期状態に戻した等）。1回だけ返す。
    pub fn ai_take_notices(&self) -> Vec<String> {
        std::mem::take(&mut *self.ai_notices.lock().unwrap_or_else(|p| p.into_inner()))
            .into_iter()
            .map(|m| m.to_string())
            .collect()
    }

    /// 設定の JSON 全体（鍵は入っていない。参照名だけ）。実機テストが中身を確かめるのに使う。
    pub fn ai_config_json(&self) -> String {
        self.ai.config_json()
    }

    pub fn ai_apply_preset(&self, preset_id: String) -> Result<AiConfigSummary, CoreError> {
        self.ai.apply_preset(&preset_id)?;
        Ok(self.ai_summary())
    }

    /// JSON を取り込む（同じ ID は置き換え）。検査に通らなければ何も変えずにエラー。
    pub fn ai_import_config(&self, json: String) -> Result<AiImportReport, CoreError> {
        let r = self.ai.import_json(&json)?;
        Ok(AiImportReport {
            added: r.added,
            replaced: r.replaced,
            skipped: r.skipped,
            warnings: r.warnings,
            secret_refs: r.secret_refs,
            summary: self.ai_summary(),
        })
    }

    /// 書き出す JSON。鍵は入らない。`include_profiles` が false なら接続先も省く。
    pub fn ai_export_config(&self, include_profiles: bool) -> String {
        self.ai.export_json(include_profiles)
    }

    pub fn ai_reset_config(&self) -> Result<AiConfigSummary, CoreError> {
        self.ai.reset()?;
        Ok(self.ai_summary())
    }

    /// AI の接続先を足す・置き換える。
    pub fn ai_set_llm_profile(&self, profile: AiLlmProfile) -> Result<AiConfigSummary, CoreError> {
        let p = ai::to_llm_profile(&profile)?;
        self.ai.set_llm_profile(&profile.id, p)?;
        Ok(self.ai_summary())
    }

    /// アクションが接続先を書かないときに使う AI の接続先。
    pub fn ai_set_default_llm_profile(&self, profile_id: String) -> Result<AiConfigSummary, CoreError> {
        self.ai.set_default_llm_profile(&profile_id)?;
        Ok(self.ai_summary())
    }

    pub fn ai_set_mcp_server(&self, server: AiMcpServer) -> Result<AiConfigSummary, CoreError> {
        self.ai.set_mcp_server(&server.id, ai::to_mcp_server(&server))?;
        Ok(self.ai_summary())
    }

    pub fn ai_set_preset_actions(&self, preset_id: String, action_ids: Vec<String>) -> Result<AiConfigSummary, CoreError> {
        self.ai.set_preset_actions(&preset_id, action_ids)?;
        Ok(self.ai_summary())
    }

    /// アドレスの検査（設定画面で入力中に使う）。問題が無ければ null。
    pub fn ai_endpoint_problem(&self, endpoint: String) -> Option<String> {
        biwa_ai::config::endpoint_problem(&endpoint)
    }

    /// アクションが使う鍵の参照名（予備の接続先・パイプラインの手順の分も）。
    pub fn ai_required_secret_refs(&self, action_id: String) -> Result<Vec<String>, CoreError> {
        Ok(self.ai.required_secret_refs(&action_id)?)
    }

    pub fn ai_action_info(&self, action_id: String) -> Option<AiActionInfo> {
        self.ai.action_info(&action_id).map(Into::into)
    }

    /// 「許可」の記録を全部消す（次からまた確認する）。
    pub fn ai_clear_grants(&self) {
        self.ai.clear_grants();
    }

    /// 送る前の確認への答え。待っている確認があれば true。
    pub fn resolve_approval(&self, request_id: String, decision: AiApprovalDecision) -> bool {
        self.ai.resolve_approval(&request_id, decision.into())
    }

    /// アクションを動かす。文字は `sink.on_token`、確認は `sink.on_approval_request` へ届く。
    /// `cancel_task(task_id)` で止められる（そのときは Cancelled）。
    pub async fn run_action_stream(
        &self,
        task_id: String,
        input: AiRunInput,
        sink: Box<dyn StreamEventSink>,
    ) -> Result<AiRunResult, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.run_action_stream");
        let guard = self.tasks.register(&task_id);
        let (engine, http, rag) = (Arc::clone(&self.ai), self.http.clone(), Arc::clone(&self.rag));
        run_on_runtime(async move {
            let token = guard.token();
            let run = biwa_ai::RunInput {
                task_id: task_id.clone(),
                action_id: input.action_id,
                page_url: input.page_url,
                page_title: input.page_title,
                selection: input.selection,
                page_markdown: input.page_markdown,
                tabs: input
                    .tabs
                    .into_iter()
                    .map(|t| biwa_ai::TabInput { title: t.title, url: t.url, markdown: t.markdown })
                    .collect(),
                secrets: input.secrets,
                rag: Some(ai::rag_fn(rag, http.clone(), input.embedding)),
            };
            let events = ai::SinkEvents { task_id: task_id.clone(), sink };
            let r = engine.run_action(http.reqwest(), run, &events, &token).await;
            drop(guard);
            finish(&events, r.map_err(CoreError::from)).map(|o| AiRunResult {
                text: o.text,
                output_mode: o.output_mode.as_str().to_owned(),
                success_text: o.success_text,
                followup_ready: o.followup_ready,
            })
        })
        .await
    }

    /// 前の結果（`parent_task_id`）に続けて質問する。
    pub async fn run_followup_stream(
        &self,
        task_id: String,
        parent_task_id: String,
        question: String,
        secrets: std::collections::HashMap<String, String>,
        sink: Box<dyn StreamEventSink>,
    ) -> Result<String, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.run_followup_stream");
        let guard = self.tasks.register(&task_id);
        let (engine, http) = (Arc::clone(&self.ai), self.http.clone());
        run_on_runtime(async move {
            let token = guard.token();
            let events = ai::SinkEvents { task_id: task_id.clone(), sink };
            let r = engine
                .run_followup(http.reqwest(), &task_id, &parent_task_id, &question, &secrets, &events, &token)
                .await;
            drop(guard);
            finish(&events, r.map_err(CoreError::from))
        })
        .await
    }

    /// 接続テスト。返ってきた短い文を返す。
    pub async fn ai_test_llm_profile(
        &self,
        profile_id: String,
        secrets: std::collections::HashMap<String, String>,
    ) -> Result<String, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.ai_test_llm_profile");
        let (engine, http) = (Arc::clone(&self.ai), self.http.clone());
        run_on_runtime(async move {
            let token = tokio_util::sync::CancellationToken::new();
            Ok(engine.test_llm_profile(http.reqwest(), &profile_id, &secrets, &token).await?)
        })
        .await
    }

    /// 接続先が今使えるモデル名の一覧（会話に使える物だけ）。`provider` は "gemini" などの種類名。
    /// 設定を保存する前に呼べるよう、接続先の中身と鍵をそのまま受け取る。
    pub async fn ai_list_models(
        &self,
        provider: String,
        endpoint: String,
        api_key: Option<String>,
    ) -> Result<Vec<String>, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.ai_list_models");
        let provider = biwa_ai::config::Provider::parse(&provider)
            .ok_or_else(|| biwa_ai::AiError::NotConfigured(format!("provider {provider}")))?;
        let http = self.http.clone();
        run_on_runtime(async move {
            Ok(biwa_ai::llm::list_models(http.reqwest(), provider, &endpoint, api_key.as_deref()).await?)
        })
        .await
    }

    /// 接続テストで使う鍵の参照名。
    pub fn ai_llm_secret_refs(&self, profile_id: String) -> Vec<String> {
        self.ai.llm_secret_refs(&profile_id)
    }

    // ---- Web エージェント（Phase 5）----

    /// エージェントを始める。`start_url` のサイトに固定する（http・https だけ）。
    pub fn agent_start(&self, goal: String, start_url: String) -> Result<AgentSessionInfo, CoreError> {
        let _t = crate::trace::section(c"biwa.core.agent_start");
        let s = self.ai.agent_start(&goal, &start_url)?;
        Ok(AgentSessionInfo {
            session_id: s.session_id,
            origin: s.origin,
            max_steps: s.max_steps,
            sample: s.sample,
            secret_refs: s.secret_refs,
        })
    }

    /// 次の1手を決める。`snapshot_json` は隔離した WebView で agent.js が作ったページの様子。
    /// 危ない操作は `sink.on_approval_request` で確認が来る（毎回。「許可」も今回だけ）。
    /// `cancel_task(task_id)` で止められる（そのときは Cancelled）。
    pub async fn agent_step(
        &self,
        task_id: String,
        session_id: String,
        snapshot_json: String,
        secrets: std::collections::HashMap<String, String>,
        sink: Box<dyn StreamEventSink>,
    ) -> Result<AgentStepResult, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.agent_step");
        let guard = self.tasks.register(&task_id);
        let (engine, http) = (Arc::clone(&self.ai), self.http.clone());
        run_on_runtime(async move {
            let token = guard.token();
            let events = ai::SinkEvents { task_id: task_id.clone(), sink };
            let r = engine.agent_step(http.reqwest(), &session_id, &snapshot_json, &secrets, &events, &token).await;
            drop(guard);
            match r {
                Ok(s) => Ok(s.into()),
                Err(e) => {
                    let e = CoreError::from(e);
                    if let CoreError::UserFacing { code, user_message, suggested_action } = &e {
                        let _ = events.sink.on_error(task_id, *code, user_message.clone(), suggested_action.clone());
                    }
                    Err(e)
                }
            }
        })
        .await
    }

    /// 実行した操作の結果を返す（次の手を考える材料）。
    pub fn agent_report(&self, session_id: String, ok: bool, result: String) -> Result<(), CoreError> {
        Ok(self.ai.agent_report(&session_id, ok, &result)?)
    }

    /// エージェントを終える。覚えていた中身を捨てる。
    pub fn agent_end(&self, session_id: String) -> bool {
        self.ai.agent_end(&session_id)
    }

    // ---- AI によるカスタマイズ ----

    /// カスタマイズ案づくりに使う接続先の鍵の参照名（SecretVault から出して customize_propose に渡す）。
    pub fn customize_secret_refs(&self) -> Vec<String> {
        self.ai.customize_secret_refs()
    }

    /// 利用者の言葉から AI にカスタマイズ案を作ってもらい、検査して承認画面の中身を返す（まだ何も変えない）。
    /// 進み具合は `sink.on_status`。`cancel_task(task_id)` で止められる。
    pub async fn customize_propose(
        &self,
        task_id: String,
        instruction: String,
        page_url: String,
        page_title: String,
        secrets: std::collections::HashMap<String, String>,
        sink: Box<dyn StreamEventSink>,
    ) -> Result<ai::CustomizePreview, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.customize_propose");
        let guard = self.tasks.register(&task_id);
        let (engine, http) = (Arc::clone(&self.ai), self.http.clone());
        run_on_runtime(async move {
            let token = guard.token();
            let events = ai::SinkEvents { task_id: task_id.clone(), sink };
            let r = engine
                .customize_propose(http.reqwest(), &instruction, &page_url, &page_title, &secrets, &events, &token)
                .await;
            drop(guard);
            r.map(Into::into).map_err(CoreError::from)
        })
        .await
    }

    /// 別の AI の返事（提案の JSON）を貼ったとき。検査して承認画面の中身を返す。
    pub fn customize_preview_text(&self, raw: String) -> Result<ai::CustomizePreview, CoreError> {
        Ok(self.ai.customize_preview_text(&raw)?.into())
    }

    /// AI への指示文（ほかの AI のチャットへ貼るとき用）。
    pub fn customize_prompt(&self, instruction: String, page_url: String, page_title: String) -> ai::CustomizePromptText {
        let (system, user) = self.ai.customize_prompt(&instruction, &page_url, &page_title);
        ai::CustomizePromptText { system, user }
    }

    /// 承認した案を反映する（今の設定でもう一度調べてから）。反映した物の説明を返す。
    pub fn customize_apply(&self, proposal_id: String) -> Result<String, CoreError> {
        Ok(self.ai.customize_apply(&proposal_id)?)
    }

    /// 承認しなかった案を捨てる。
    pub fn customize_discard(&self, proposal_id: String) -> bool {
        self.ai.customize_discard(&proposal_id)
    }

    /// 直前のカスタマイズを取り消す。戻した物の説明（履歴が無ければ null）。
    pub fn customize_undo(&self) -> Result<Option<String>, CoreError> {
        Ok(self.ai.customize_undo()?)
    }

    /// 元に戻せる変更（新しい順）。
    pub fn customize_history(&self) -> Vec<ai::CustomizeHistoryItem> {
        self.ai
            .customize_history()
            .into_iter()
            .map(|h| ai::CustomizeHistoryItem {
                id: h.id,
                summary_ja: h.summary_ja,
                applied_at: h.applied_at,
                risk: h.risk.as_str().to_owned(),
            })
            .collect()
    }

    /// サイト別の見た目・スクリプトの一覧。
    pub fn site_rules(&self) -> Vec<ai::SiteRuleInfo> {
        ai::site_rule_infos(&self.ai.site_rules())
    }

    pub fn site_rule_set_enabled(&self, id: String, enabled: bool) -> Result<bool, CoreError> {
        Ok(self.ai.site_rule_set_enabled(&id, enabled)?)
    }

    /// 消す（履歴に残るので customize_undo で戻せる）。
    pub fn site_rule_remove(&self, id: String) -> Result<bool, CoreError> {
        Ok(self.ai.site_rule_remove(&id)?)
    }

    /// `url` のページへ差し込む JS。ページの読み込みごとに呼ぶ（速い）。
    pub fn site_injection(&self, url: String) -> ai::SiteInjectionJs {
        let _t = crate::trace::section(c"biwa.core.site_injection");
        let i = self.ai.site_injection(&url);
        ai::SiteInjectionJs { start_js: i.start_js, end_js: i.end_js }
    }

    /// 外部ツールの一覧（「使ってよいツール」を選ぶ画面用）。
    pub async fn list_mcp_tools(
        &self,
        server_id: String,
        secrets: std::collections::HashMap<String, String>,
    ) -> Result<Vec<AiMcpTool>, CoreError> {
        let _t = crate::trace::async_section(c"biwa.core.list_mcp_tools");
        let (engine, http) = (Arc::clone(&self.ai), self.http.clone());
        run_on_runtime(async move {
            let token = tokio_util::sync::CancellationToken::new();
            let tools = engine.list_mcp_tools(http.reqwest(), &server_id, &secrets, &token).await?;
            Ok(tools.into_iter().map(Into::into).collect())
        })
        .await
    }
}

/// 終わりを受け口にも知らせる（取り消しは知らせない）。
fn finish<T: Clone + AiFinalText>(events: &ai::SinkEvents, r: Result<T, CoreError>) -> Result<T, CoreError> {
    match &r {
        Ok(v) => {
            let _ = events.sink.on_complete(events.task_id.clone(), v.final_text());
        }
        Err(CoreError::UserFacing { code, user_message, suggested_action }) => {
            let _ = events.sink.on_error(events.task_id.clone(), *code, user_message.clone(), suggested_action.clone());
        }
        Err(CoreError::Cancelled) => {}
    }
    r
}

trait AiFinalText {
    fn final_text(&self) -> String;
}

impl AiFinalText for String {
    fn final_text(&self) -> String {
        self.clone()
    }
}

impl AiFinalText for biwa_ai::RunOutcome {
    fn final_text(&self) -> String {
        self.text.clone()
    }
}

async fn index_doc(
    rag: Arc<biwa_rag::RagStore>,
    http: biwa_net::HttpClient,
    doc: biwa_rag::DocumentInput,
    embedding: Option<EmbeddingSettings>,
) -> Result<RagIndexReport, CoreError> {
    let (doc_id, title) = (doc.doc_id.clone(), doc.title.clone());
    let cfg = embedding.map(biwa_rag::EmbeddingConfig::from);
    let r = biwa_rag::index_document(rag, &http, doc, cfg.as_ref()).await?;
    tracing::info!(doc_id, chunks = r.chunks, embedded = r.embedded, unchanged = r.unchanged, "rag indexed");
    Ok(RagIndexReport {
        doc_id,
        title,
        chunks: r.chunks,
        unchanged: r.unchanged,
        embedded: r.embedded,
        embedding_notice: r.embedding_error.map(content::notice),
    })
}

#[cfg(test)]
mod tests;
