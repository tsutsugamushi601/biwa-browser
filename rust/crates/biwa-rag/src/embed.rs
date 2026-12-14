// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 文章を数の並び（埋め込み）にする外部 API への接続。
//!
//! OpenAI 互換の `POST {endpoint}/embeddings` を使う（OpenAI・Gemini の互換窓口・
//! Ollama・LM Studio・llama.cpp server など、自宅 LAN のサーバーも含めて同じ形）。
//! 返ってきた数の並びは `dimensions` で切り詰めて長さ1にそろえる（Matryoshka 型の
//! モデル、例えば EmbeddingGemma の 256/512 次元に対応）。

use biwa_net::HttpClient;
use serde_json::json;

use crate::RagError;

/// 一度に送る文章の数。
const BATCH: usize = 32;
/// 応答の大きさの上限。
const MAX_RESPONSE_BYTES: usize = 64 * 1024 * 1024;
/// 次元の上限（sqlite-vec の vec0 は 8192 まで。現実のモデルは 3072 程度まで）。
pub const MAX_DIMENSIONS: u32 = 4096;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EmbeddingConfig {
    /// 例: `https://api.openai.com/v1`、`http://192.168.1.20:11434/v1`。
    /// `/embeddings` まで書いてあってもよい。
    pub endpoint: String,
    pub model: String,
    /// 使う次元（モデルの出力より小さければ切り詰める）。
    pub dimensions: u32,
    /// API キー（保存しない。呼ぶたびに Kotlin の SecretVault から渡す）。
    pub api_key: Option<String>,
    /// 検索語の前に付ける文（例: EmbeddingGemma の `task: search result | query: `）。
    pub query_prefix: String,
    /// 文書の前に付ける文（例: `title: none | text: `）。
    pub document_prefix: String,
}

impl EmbeddingConfig {
    /// 保存した埋め込みと今の設定が同じモデルか調べるための名前。
    /// 文書の前置きが違えば別のベクトルになるので、前置きも名前に入れる（`モデル#前置きの印@次元`）。
    pub fn model_key(&self) -> String {
        if self.document_prefix.is_empty() {
            format!("{}@{}", self.model.trim(), self.dimensions)
        } else {
            let mark = crate::store::fnv1a(&[&self.document_prefix]) as u32;
            format!("{}#{mark:08x}@{}", self.model.trim(), self.dimensions)
        }
    }

    fn url(&self) -> String {
        let base = self.endpoint.trim().trim_end_matches('/');
        if base.ends_with("/embeddings") {
            base.to_owned()
        } else {
            format!("{base}/embeddings")
        }
    }

    pub fn validate(&self) -> Result<(), RagError> {
        if self.model.trim().is_empty() || self.endpoint.trim().is_empty() {
            return Err(RagError::EmbeddingConfig(biwa_i18n::tr!(
                "rag_embed_need_endpoint",
                "接続先とモデル名を入れてください"
            )));
        }
        if self.dimensions == 0 || self.dimensions > MAX_DIMENSIONS {
            return Err(RagError::EmbeddingConfig(biwa_i18n::tr!(
                "rag_embed_dimensions",
                "次元は 1〜%1$s にしてください",
                MAX_DIMENSIONS
            )));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum EmbedKind {
    Query,
    Document,
}

/// 文章をまとめて埋め込みにする（順番は入力と同じ）。
pub async fn embed_texts(
    http: &HttpClient,
    cfg: &EmbeddingConfig,
    kind: EmbedKind,
    texts: &[String],
) -> Result<Vec<Vec<f32>>, RagError> {
    cfg.validate()?;
    let prefix = match kind {
        EmbedKind::Query => &cfg.query_prefix,
        EmbedKind::Document => &cfg.document_prefix,
    };
    let url = cfg.url();
    let mut out = Vec::with_capacity(texts.len());
    for batch in texts.chunks(BATCH) {
        let input: Vec<String> = batch.iter().map(|t| format!("{prefix}{t}")).collect();
        let body = json!({ "model": cfg.model.trim(), "input": input });
        let resp = http
            .post_json(&url, cfg.api_key.as_deref(), &body, MAX_RESPONSE_BYTES)
            .await?;
        let vectors = parse_response(&resp, batch.len())?;
        for v in vectors {
            out.push(fit_dimensions(v, cfg.dimensions)?);
        }
    }
    Ok(out)
}

/// `{"data":[{"index":0,"embedding":[...]}, ...]}` を読む（index の順に並べ直す）。
fn parse_response(resp: &serde_json::Value, expected: usize) -> Result<Vec<Vec<f32>>, RagError> {
    let bad = || RagError::EmbeddingResponse("data[].embedding がありません".into());
    let data = resp.get("data").and_then(|d| d.as_array()).ok_or_else(bad)?;
    if data.len() != expected {
        return Err(RagError::EmbeddingResponse(format!(
            "{expected} 件送って {} 件返ってきました",
            data.len()
        )));
    }
    let mut items: Vec<(usize, Vec<f32>)> = Vec::with_capacity(data.len());
    let mut seen = vec![false; expected];
    for (pos, item) in data.iter().enumerate() {
        let index = match item.get("index") {
            None => pos,
            Some(i) => i
                .as_u64()
                .and_then(|i| usize::try_from(i).ok())
                .ok_or_else(|| RagError::EmbeddingResponse("index が数ではありません".into()))?,
        };
        // 番号は 0..件数 で重ならないこと（でないと別の文章のベクトルが付く）
        if index >= expected || std::mem::replace(&mut seen[index], true) {
            return Err(RagError::EmbeddingResponse(format!("index {index} が正しくありません")));
        }
        let emb = item.get("embedding").and_then(|e| e.as_array()).ok_or_else(bad)?;
        let v: Option<Vec<f32>> = emb.iter().map(|x| x.as_f64().map(|f| f as f32)).collect();
        items.push((index, v.ok_or_else(bad)?));
    }
    items.sort_by_key(|(i, _)| *i);
    Ok(items.into_iter().map(|(_, v)| v).collect())
}

/// 先頭 `dims` 個に切り詰めて長さ1にする。足りなければエラー。
pub fn fit_dimensions(mut v: Vec<f32>, dims: u32) -> Result<Vec<f32>, RagError> {
    let dims = dims as usize;
    if v.len() < dims {
        return Err(RagError::EmbeddingResponse(format!(
            "モデルの次元（{}）が設定（{dims}）より小さいです",
            v.len()
        )));
    }
    v.truncate(dims);
    normalize_l2(&mut v)?;
    Ok(v)
}

pub fn normalize_l2(v: &mut [f32]) -> Result<(), RagError> {
    let norm = v.iter().map(|x| x * x).sum::<f32>().sqrt();
    if !norm.is_finite() || norm == 0.0 {
        return Err(RagError::EmbeddingResponse("長さ0の埋め込みが返ってきました".into()));
    }
    for x in v.iter_mut() {
        *x /= norm;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn url_forms() {
        let mut c = EmbeddingConfig {
            endpoint: "http://10.0.2.2:11434/v1/".into(),
            model: "m".into(),
            dimensions: 4,
            api_key: None,
            query_prefix: String::new(),
            document_prefix: String::new(),
        };
        assert_eq!(c.url(), "http://10.0.2.2:11434/v1/embeddings");
        c.endpoint = "https://x.example/v1/embeddings".into();
        assert_eq!(c.url(), "https://x.example/v1/embeddings");
        assert_eq!(c.model_key(), "m@4");
        c.document_prefix = "title: none | text: ".into();
        let k = c.model_key();
        assert!(k.starts_with("m#") && k.ends_with("@4"), "{k}");
    }

    #[test]
    fn parse_and_reorder() {
        let resp = json!({"data": [
            {"index": 1, "embedding": [0.0, 2.0]},
            {"index": 0, "embedding": [3.0, 4.0]}
        ]});
        let v = parse_response(&resp, 2).unwrap();
        assert_eq!(v, vec![vec![3.0, 4.0], vec![0.0, 2.0]]);
        assert!(parse_response(&resp, 3).is_err());
        assert!(parse_response(&json!({"error": "x"}), 1).is_err());
        // 番号の重なり・範囲外は受け付けない
        let dup = json!({"data": [{"index": 0, "embedding": [1.0]}, {"index": 0, "embedding": [2.0]}]});
        assert!(parse_response(&dup, 2).is_err());
        let out = json!({"data": [{"index": 5, "embedding": [1.0]}]});
        assert!(parse_response(&out, 1).is_err());
    }

    #[test]
    fn matryoshka_truncate_and_normalize() {
        let v = fit_dimensions(vec![3.0, 4.0, 100.0], 2).unwrap();
        assert!((v[0] - 0.6).abs() < 1e-6 && (v[1] - 0.8).abs() < 1e-6);
        assert!(fit_dimensions(vec![1.0], 2).is_err());
        assert!(fit_dimensions(vec![0.0, 0.0], 2).is_err());
    }
}
