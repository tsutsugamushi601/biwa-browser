// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 端末内のハイブリッド検索（「後で読む」などで保存したページを探す）。
//!
//! - 保存: rusqlite（SQLite を同梱）。WAL。`documents` → `chunks`（Markdown を小片に分けた物）。
//! - 言葉で探す: `chunks_fts`（FTS5 の trigram。日本語は3文字ずつの索引）。2文字以下の語は LIKE。
//! - 意味で探す: `chunks_vec`（sqlite-vec の vec0。埋め込みがあるときだけ作る）。
//! - 2つの順位を RRF（Reciprocal Rank Fusion、`1 / (k + 順位)` の和）でまとめる。既定 k = 10。
//!
//! 保存は利用者が「後で読む」などで明示したページだけ（勝手に貯めない。Phase 5 の決まり）。

mod chunk;
pub mod embed;
mod pipeline;
pub mod query;
mod search;
mod store;
pub mod synonyms;

pub use chunk::{Chunk, split_markdown};
pub use embed::{EmbedKind, EmbeddingConfig, embed_texts};
pub use pipeline::{IndexReport, SearchOutcome, embed_missing, index_document, search};
pub use search::{SearchHit, SearchOptions};
pub use store::{DocumentInfo, DocumentInput, IndexedDocument, RagStats, RagStore};

use biwa_net::NetError;

#[derive(Debug, thiserror::Error)]
pub enum RagError {
    #[error("database: {0}")]
    Sqlite(#[from] rusqlite::Error),
    #[error(transparent)]
    Net(#[from] NetError),
    #[error("埋め込みの設定が正しくありません: {0}")]
    EmbeddingConfig(String),
    #[error("埋め込みの応答が読めません: {0}")]
    EmbeddingResponse(String),
    /// 保存済みの埋め込みと今の設定でモデル・次元が違う（混ぜると順位が壊れる）。
    #[error("埋め込みのモデルが変わりました（保存済み {stored}、今の設定 {current}）")]
    EmbeddingModelChanged { stored: String, current: String },
    #[error("入力が正しくありません: {0}")]
    InvalidInput(String),
    #[error("io: {0}")]
    Io(#[from] std::io::Error),
    #[error("background task failed: {0}")]
    Join(String),
}
#[cfg(test)] mod tests;
