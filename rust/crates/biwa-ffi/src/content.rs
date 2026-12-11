// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 本文抽出・浄化・端末内検索の窓口（Kotlin へ見せる型と変換）。中身は biwa-content / biwa-rag。

use biwa_content::ContentError;
use biwa_i18n::tr;
use biwa_net::NetError;
use biwa_rag::RagError;

use crate::error::{CoreError, UserFriendlyErrorCode};

/// AI・端末内検索に渡す本文（文字数で区切って少しずつ受け取れる）。
#[derive(Debug, Clone)]
pub struct ExtractedArticle {
    pub title: String,
    pub byline: Option<String>,
    pub site_name: Option<String>,
    pub excerpt: Option<String>,
    pub lang: Option<String>,
    /// `offset` から最大 `max_chars` 文字の Markdown。
    pub markdown: String,
    /// 本文全体の文字数。
    pub total_chars: u64,
    pub truncated: bool,
    /// 続きを読むときの `offset`。
    pub next_offset: Option<u64>,
}

/// リーダーモードで表示する本文。
#[derive(Debug, Clone)]
pub struct ReaderView {
    pub title: String,
    pub byline: Option<String>,
    pub site_name: Option<String>,
    /// 本文の HTML（script などは含まない。相対 URL は絶対 URL に直してある）。
    pub html: String,
}

/// 意味の検索に使う、外部の埋め込み API の設定（OpenAI 互換）。保存は Kotlin 側、鍵は SecretVault。
#[derive(Debug, Clone)]
pub struct EmbeddingSettings {
    pub endpoint: String,
    pub model: String,
    pub dimensions: u32,
    pub api_key: Option<String>,
    pub query_prefix: String,
    pub document_prefix: String,
}

impl From<EmbeddingSettings> for biwa_rag::EmbeddingConfig {
    fn from(s: EmbeddingSettings) -> Self {
        Self {
            endpoint: s.endpoint,
            model: s.model,
            dimensions: s.dimensions,
            api_key: s.api_key,
            query_prefix: s.query_prefix,
            document_prefix: s.document_prefix,
        }
    }
}

#[derive(Debug, Clone)]
pub struct RagIndexReport {
    pub doc_id: String,
    /// 保存した題名（HTML から取り出したとき）。
    pub title: String,
    pub chunks: u32,
    pub unchanged: bool,
    pub embedded: u32,
    /// 意味の検索の準備ができなかった理由（言葉の検索はできる）。画面に出してよい日本語。
    pub embedding_notice: Option<String>,
}

#[derive(Debug, Clone)]
pub struct SearchHit {
    pub doc_id: String,
    pub url: String,
    pub title: String,
    pub heading: String,
    pub snippet: String,
    pub chunk_text: String,
    pub score: f64,
    pub keyword_rank: Option<u32>,
    pub vector_rank: Option<u32>,
}

impl From<biwa_rag::SearchHit> for SearchHit {
    fn from(h: biwa_rag::SearchHit) -> Self {
        Self {
            doc_id: h.doc_id,
            url: h.url,
            title: h.title,
            heading: h.heading,
            snippet: h.snippet,
            chunk_text: h.chunk_text,
            score: h.score,
            keyword_rank: h.keyword_rank,
            vector_rank: h.vector_rank,
        }
    }
}

#[derive(Debug, Clone)]
pub struct RagSearchResult {
    pub hits: Vec<SearchHit>,
    pub used_vector: bool,
    /// 意味の検索を使えなかった理由（画面に出してよい日本語）。
    pub notice: Option<String>,
}

/// 保存したページ（一覧用）。
#[derive(Debug, Clone)]
pub struct RagDocument {
    pub doc_id: String,
    pub url: String,
    pub title: String,
    pub chars: u64,
    pub chunks: u32,
    /// 最後に保存した日時（UNIX ミリ秒）。
    pub updated_at_ms: i64,
}

impl From<biwa_rag::DocumentInfo> for RagDocument {
    fn from(d: biwa_rag::DocumentInfo) -> Self {
        Self { doc_id: d.doc_id, url: d.url, title: d.title, chars: d.chars, chunks: d.chunks, updated_at_ms: d.updated_at }
    }
}

/// 同義語を保存した結果。
#[derive(Debug, Clone)]
pub struct SynonymsReport {
    /// 保存した組の数。
    pub groups: u32,
    /// 使えなかった行（「3行目: 語が2つ以上ありません」の形。画面に出してよい日本語）。
    pub skipped: Vec<String>,
}

#[derive(Debug, Clone)]
pub struct RagStats {
    pub documents: u64,
    pub chunks: u64,
    pub embedded_chunks: u64,
    pub vector_model: Option<String>,
}

impl From<biwa_rag::RagStats> for RagStats {
    fn from(s: biwa_rag::RagStats) -> Self {
        Self {
            documents: s.documents,
            chunks: s.chunks,
            embedded_chunks: s.embedded_chunks,
            vector_model: s.vector_model,
        }
    }
}

impl From<ContentError> for CoreError {
    fn from(e: ContentError) -> Self {
        match e {
            ContentError::NotReadable => CoreError::user(
                UserFriendlyErrorCode::ContentNotReadable,
                tr!(
                    "ffi_content_not_found",
                    "このページから本文を見つけられませんでした"
                ),
                "元のページで読む",
            ),
            ContentError::TooLarge(_) => CoreError::user(
                UserFriendlyErrorCode::ContentNotReadable,
                tr!(
                    "ffi_content_too_large",
                    "ページが大きすぎるため本文を取り出せませんでした"
                ),
                "元のページで読む",
            ),
            ContentError::Rewrite(detail) => CoreError::internal(format!("sanitize: {detail}")),
        }
    }
}

impl From<RagError> for CoreError {
    fn from(e: RagError) -> Self {
        use UserFriendlyErrorCode as C;
        match e {
            RagError::Net(NetError::Status(401 | 403)) => CoreError::user(
                C::MissingApiKey,
                tr!(
                    "ffi_embed_auth",
                    "埋め込みの接続先で、API キーが無いか正しくありません"
                ),
                "設定を開く",
            ),
            RagError::Net(NetError::Status(429)) => CoreError::user(
                C::RateLimitedOrQuota,
                tr!(
                    "ffi_embed_rate",
                    "埋め込みの接続先の利用上限に達しました。しばらく待ってから試してください"
                ),
                "再試行",
            ),
            RagError::Net(NetError::Status(404)) => CoreError::user(
                C::InvalidConfigJson,
                tr!(
                    "ffi_embed_404",
                    "埋め込みの接続先が見つかりません（アドレスかモデル名が違うかもしれません）"
                ),
                "設定を開く",
            ),
            RagError::Net(n) => n.into(),
            RagError::EmbeddingConfig(msg) => CoreError::user(C::InvalidConfigJson, msg, "設定を開く"),
            RagError::EmbeddingResponse(detail) => {
                tracing::warn!("embedding response: {detail}");
                CoreError::user(
                    C::ModelTimeoutOrError,
                    tr!(
                        "ffi_embed_bad_response",
                        "埋め込みの接続先から読めない応答が返りました（モデルの設定を確かめてください）"
                    ),
                    "設定を開く",
                )
            }
            RagError::EmbeddingModelChanged { .. } => CoreError::user(
                C::InvalidConfigJson,
                tr!(
                    "ffi_embed_model_changed",
                    "意味で探すためのモデルが前と違います。保存済みの準備を作り直してください"
                ),
                "作り直す",
            ),
            RagError::InvalidInput(detail) => CoreError::internal(format!("rag input: {detail}")),
            RagError::Sqlite(e) => CoreError::internal(format!("rag sqlite: {e}")),
            RagError::Io(e) => CoreError::internal(format!("rag io: {e}")),
            RagError::Join(e) => CoreError::internal(format!("rag join: {e}")),
        }
    }
}

/// 埋め込みが使えなかった理由を、画面に出す1文にする。
pub(crate) fn notice(e: RagError) -> String {
    match CoreError::from(e) {
        CoreError::UserFacing { user_message, .. } => user_message,
        CoreError::Cancelled => tr!("ffi_cancelled", "取り消しました"),
    }
}
