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
mod content;
mod error;
mod logging;
mod tasks;

use std::path::{Path, PathBuf};
use std::sync::{Arc, OnceLock};
use std::time::Duration;

use tokio::runtime::Runtime;

pub use adblock::{
    AdblockBuildReport, CosmeticInjection, FilterListInfo, NetworkCheckDecision, NetworkCheckInput,
};
pub use content::{
    EmbeddingSettings, ExtractedArticle, RagIndexReport, RagSearchResult, RagStats, ReaderView,
    SearchHit,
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
    rag: Arc<biwa_rag::RagStore>,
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
        let rag = Arc::new(open_rag(&data_dir)?);
        tracing::info!("BiwaRustCore {} ready", env!("CARGO_PKG_VERSION"));
        Ok(Arc::new(Self {
            data_dir,
            cache_dir,
            http,
            tasks: Arc::new(TaskRegistry::default()),
            adblock,
            rag,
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

    /// 同義語を置き換える（1つの組 = 同じ意味の語）。
    pub async fn rag_set_synonyms(&self, groups: Vec<Vec<String>>) -> Result<(), CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.set_synonym_groups(&groups)?))).await
    }

    pub async fn rag_synonyms(&self) -> Result<Vec<Vec<String>>, CoreError> {
        let rag = Arc::clone(&self.rag);
        run_on_runtime(blocking(move || Ok(rag.synonym_groups()?))).await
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
