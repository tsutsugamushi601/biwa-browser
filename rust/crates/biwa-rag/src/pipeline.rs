// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 保存・検索の流れ（SQLite の作業は別スレッド、埋め込みの通信は非同期）。

use std::sync::Arc;

use biwa_net::HttpClient;

use crate::embed::{EmbedKind, EmbeddingConfig, embed_texts};
use crate::search::{SearchHit, SearchOptions};
use crate::store::{DocumentInput, RagStore};
use crate::RagError;

/// 1回に埋め込むチャンクの数（多すぎると通信が長くなる）。
const EMBED_BATCH: u32 = 64;

#[derive(Debug)]
pub struct IndexReport {
    pub chunks: u32,
    pub unchanged: bool,
    /// 今回埋め込みを付けたチャンクの数。
    pub embedded: u32,
    /// 埋め込みに失敗した理由（言葉の検索用の保存はできている）。
    pub embedding_error: Option<RagError>,
}

#[derive(Debug)]
pub struct SearchOutcome {
    pub hits: Vec<SearchHit>,
    /// 意味の検索も使えた。
    pub used_vector: bool,
    /// 意味の検索を使えなかった理由（言葉の検索の結果は返している）。
    pub vector_error: Option<RagError>,
}

async fn blocking<T: Send + 'static>(
    f: impl FnOnce() -> Result<T, RagError> + Send + 'static,
) -> Result<T, RagError> {
    tokio::task::spawn_blocking(f)
        .await
        .map_err(|e| RagError::Join(e.to_string()))?
}

/// 文書を保存し、`embed` があれば埋め込みも付ける（失敗しても保存は残す）。
pub async fn index_document(
    store: Arc<RagStore>,
    http: &HttpClient,
    doc: DocumentInput,
    embed: Option<&EmbeddingConfig>,
) -> Result<IndexReport, RagError> {
    let doc_id = doc.doc_id.clone();
    let s = Arc::clone(&store);
    let indexed = blocking(move || s.index_document(&doc)).await?;
    let mut report = IndexReport {
        chunks: indexed.chunks,
        unchanged: indexed.unchanged,
        embedded: 0,
        embedding_error: None,
    };
    if let Some(cfg) = embed {
        match embed_pending(&store, http, cfg, Some(doc_id), u32::MAX).await {
            Ok(n) => report.embedded = n,
            Err(e) => {
                tracing::warn!("embedding failed: {e}");
                report.embedding_error = Some(e);
            }
        }
    }
    Ok(report)
}

/// 埋め込みの無いチャンクに埋め込みを付ける（設定を後から入れたとき用）。最大 `limit` 件。
pub async fn embed_missing(
    store: Arc<RagStore>,
    http: &HttpClient,
    cfg: &EmbeddingConfig,
    limit: u32,
) -> Result<u32, RagError> {
    embed_pending(&store, http, cfg, None, limit).await
}

async fn embed_pending(
    store: &Arc<RagStore>,
    http: &HttpClient,
    cfg: &EmbeddingConfig,
    doc_id: Option<String>,
    limit: u32,
) -> Result<u32, RagError> {
    cfg.validate()?;
    let key = cfg.model_key();
    // 通信の前にモデルの食い違いを確かめる（無駄な通信と料金を避ける）
    let s = Arc::clone(store);
    if let Some(stored) = blocking(move || s.vector_model()).await?
        && stored != key
    {
        return Err(RagError::EmbeddingModelChanged {
            stored,
            current: key,
        });
    }
    let mut done = 0u32;
    while done < limit {
        let s = Arc::clone(store);
        let d = doc_id.clone();
        let want = EMBED_BATCH.min(limit - done);
        let pending = blocking(move || s.chunks_without_embedding(d.as_deref(), want)).await?;
        if pending.is_empty() {
            break;
        }
        let texts: Vec<String> = pending.iter().map(|(_, t)| t.clone()).collect();
        let vectors = embed_texts(http, cfg, EmbedKind::Document, &texts).await?;
        let items: Vec<(i64, Vec<f32>)> = pending.iter().map(|(id, _)| *id).zip(vectors).collect();
        let s = Arc::clone(store);
        let (k, dims) = (key.clone(), cfg.dimensions);
        let written = blocking(move || s.put_embeddings(&k, dims, &items)).await?;
        done += written;
        if written == 0 {
            // 書けなかった（その間に消えた）なら同じ物を取り直し続けないように止める
            break;
        }
    }
    Ok(done)
}

/// 検索する。`query_vec` を渡せばそれを、`embed` を渡せば検索文を埋め込んで意味の検索にも使う。
/// 埋め込みが使えないときは言葉だけで探し、理由を `vector_error` に入れる。
pub async fn search(
    store: Arc<RagStore>,
    http: &HttpClient,
    query: String,
    query_vec: Option<Vec<f32>>,
    embed: Option<&EmbeddingConfig>,
    opts: SearchOptions,
) -> Result<SearchOutcome, RagError> {
    let mut vector_error = None;
    let mut vec = query_vec;
    if vec.is_none()
        && let Some(cfg) = embed
        && !query.trim().is_empty()
    {
        let s = Arc::clone(&store);
        let stored = blocking(move || s.vector_model()).await?;
        match stored {
            // 保存済みの埋め込みが無ければ、検索文だけ埋め込んでも意味が無い
            None => {}
            Some(stored) if stored != cfg.model_key() => {
                vector_error = Some(RagError::EmbeddingModelChanged {
                    stored,
                    current: cfg.model_key(),
                });
            }
            Some(_) => match embed_texts(http, cfg, EmbedKind::Query, std::slice::from_ref(&query)).await {
                Ok(mut v) => vec = v.pop(),
                Err(e) => vector_error = Some(e),
            },
        }
    }
    if let Some(v) = &vec {
        let s = Arc::clone(&store);
        let dims = blocking(move || s.vector_dims()).await?;
        if dims != Some(v.len() as u32) {
            // 次元が違う・保存済みの埋め込みが無い → 言葉だけで探す
            if dims.is_some() {
                vector_error = Some(RagError::InvalidInput(format!(
                    "検索文の埋め込みの次元（{}）が保存済み（{}）と違います",
                    v.len(),
                    dims.unwrap_or(0)
                )));
            }
            vec = None;
        }
    }
    let used_vector = vec.is_some();
    let s = Arc::clone(&store);
    let hits = blocking(move || s.search(&query, vec.as_deref(), opts)).await?;
    Ok(SearchOutcome {
        hits,
        used_vector,
        vector_error,
    })
}
