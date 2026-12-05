// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 言葉の検索・意味の検索と、RRF による統合。

use std::collections::HashMap;

use rusqlite::{Connection, ToSql, params_from_iter};

use crate::query::{TermGroup, fts_expression, fts_trigram_fallback, like_pattern, parse_query};
use crate::store::{RagStore, f32_blob, has_vec_table, synonyms_for, vector_model};
use crate::RagError;

/// RRF の既定の k（小さいほど上位の重みが大きい）。
pub const DEFAULT_RRF_K: f32 = 10.0;
/// 返す件数の上限。
pub const MAX_TOP_K: u32 = 100;

#[derive(Debug, Clone, Copy)]
pub struct SearchOptions {
    pub top_k: u32,
    pub rrf_k: f32,
}

impl Default for SearchOptions {
    fn default() -> Self {
        Self {
            top_k: 10,
            rrf_k: DEFAULT_RRF_K,
        }
    }
}

/// 1件の結果（文書ごとに一番合うチャンク）。
#[derive(Debug, Clone, PartialEq)]
pub struct SearchHit {
    pub doc_id: String,
    pub url: String,
    pub title: String,
    pub heading: String,
    /// 一致した辺りの抜き出し（1行）。
    pub snippet: String,
    /// チャンク全体（AI に渡す文脈用）。
    pub chunk_text: String,
    pub score: f64,
    /// 言葉の検索での順位（1始まり。引っかからなければ None）。
    pub keyword_rank: Option<u32>,
    /// 意味の検索での順位。
    pub vector_rank: Option<u32>,
}

impl RagStore {
    /// 検索する。`query_vec` は検索文の埋め込み（無ければ言葉だけで探す）。
    pub fn search(
        &self,
        query: &str,
        query_vec: Option<&[f32]>,
        opts: SearchOptions,
    ) -> Result<Vec<SearchHit>, RagError> {
        let top_k = opts.top_k.clamp(1, MAX_TOP_K);
        let rrf_k = if opts.rrf_k.is_finite() && opts.rrf_k >= 0.0 {
            f64::from(opts.rrf_k)
        } else {
            f64::from(DEFAULT_RRF_K)
        };
        let depth = (top_k * 5).clamp(20, 300);
        let conn = self.lock();
        let groups = parse_query(query, |t| synonyms_for(&conn, t));

        // 言葉の検索（順位つきリスト1つ）
        let keyword_list = keyword_search(&conn, &groups, depth)?;
        // 意味の検索
        let vector_list = match query_vec {
            Some(v) => vector_search(&conn, v, depth)?,
            None => Vec::new(),
        };

        // RRF
        let mut fused: HashMap<i64, f64> = HashMap::new();
        for list in [&keyword_list, &vector_list] {
            for (rank, id) in list.iter().enumerate() {
                *fused.entry(*id).or_default() += 1.0 / (rrf_k + rank as f64 + 1.0);
            }
        }
        if fused.is_empty() {
            return Ok(Vec::new());
        }
        let rank_in = |list: &[i64], id: i64| list.iter().position(|x| *x == id).map(|p| p as u32 + 1);

        let mut ranked: Vec<(i64, f64)> = fused.into_iter().collect();
        ranked.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));

        // 文書ごとに一番良いチャンクだけ残す
        let details = chunk_details(&conn, &ranked.iter().map(|(id, _)| *id).collect::<Vec<_>>())?;
        let mut seen_docs = std::collections::HashSet::new();
        let mut hits = Vec::new();
        for (id, score) in ranked {
            let Some(d) = details.get(&id) else { continue };
            if !seen_docs.insert(d.doc_id.clone()) {
                continue;
            }
            hits.push(SearchHit {
                doc_id: d.doc_id.clone(),
                url: d.url.clone(),
                title: d.title.clone(),
                heading: d.heading.clone(),
                snippet: snippet(&d.text, &groups),
                chunk_text: d.text.clone(),
                score,
                keyword_rank: rank_in(&keyword_list, id),
                vector_rank: rank_in(&vector_list, id),
            });
            if hits.len() >= top_k as usize {
                break;
            }
        }
        Ok(hits)
    }

    /// 埋め込みの次元（保存済みなら）。
    pub fn vector_dims(&self) -> Result<Option<u32>, RagError> {
        let conn = self.lock();
        Ok(vector_model(&conn)?.and_then(|m| m.rsplit('@').next()?.parse().ok()))
    }
}

/// 言葉の検索。まず全部の語を含むもの（AND）。無ければ、どれかを含むもの＋3文字の切れ端での緩い検索。
/// 緩い検索の結果は1つのリストにまとめる（RRF で言葉の側だけ二重に数えないため）。
fn keyword_search(conn: &Connection, groups: &[TermGroup], depth: u32) -> Result<Vec<i64>, RagError> {
    if groups.is_empty() {
        return Ok(Vec::new());
    }
    let like_groups: Vec<&TermGroup> = groups.iter().filter(|g| !g.fts_ok()).collect();

    // AND
    let strict = match fts_expression(groups, true) {
        Some(expr) => fts_query(conn, &expr, &like_groups, depth)?,
        None => like_query(conn, &like_groups, true, depth)?,
    };
    if !strict.is_empty() {
        return Ok(strict);
    }

    // 緩い検索（OR と切れ端）。FTS の順を先に、LIKE だけで見つかった物を後ろに足す
    let mut merged: Vec<i64> = Vec::new();
    let loose_expr = [fts_expression(groups, false), fts_trigram_fallback(groups)]
        .into_iter()
        .flatten()
        .collect::<Vec<_>>()
        .join(" OR ");
    if !loose_expr.is_empty() {
        merged = fts_query(conn, &loose_expr, &[], depth)?;
    }
    if !like_groups.is_empty() {
        let seen: std::collections::HashSet<i64> = merged.iter().copied().collect();
        let extra = like_query(conn, &like_groups, false, depth)?;
        merged.extend(extra.into_iter().filter(|id| !seen.contains(id)));
        merged.truncate(depth as usize);
    }
    Ok(merged)
}

/// MATCH（bm25 の順）。短い語は LIKE の条件として足す（どれも含むもの）。
fn fts_query(
    conn: &Connection,
    expr: &str,
    like_groups: &[&TermGroup],
    depth: u32,
) -> Result<Vec<i64>, RagError> {
    let mut sql = String::from(
        "SELECT c.id FROM chunks_fts f JOIN chunks c ON c.id = f.rowid WHERE chunks_fts MATCH ?",
    );
    let mut args: Vec<Box<dyn ToSql>> = vec![Box::new(expr.to_owned())];
    for g in like_groups {
        sql.push_str(" AND (");
        sql.push_str(&like_any(g, "c.search_text", &mut args));
        sql.push(')');
    }
    sql.push_str(" ORDER BY bm25(chunks_fts), c.id LIMIT ?");
    args.push(Box::new(depth));
    collect_ids(conn, &sql, &args)
}

/// LIKE だけ（2文字以下の語ばかりのとき）。出てくる回数の多い順。
fn like_query(
    conn: &Connection,
    like_groups: &[&TermGroup],
    all: bool,
    depth: u32,
) -> Result<Vec<i64>, RagError> {
    if like_groups.is_empty() {
        return Ok(Vec::new());
    }
    let mut args: Vec<Box<dyn ToSql>> = Vec::new();
    let conds: Vec<String> = like_groups
        .iter()
        .map(|g| format!("({})", like_any(g, "search_text", &mut args)))
        .collect();
    // 出てくる回数（英数字の語は単語の境目で数える）
    let mut counts = Vec::new();
    for g in like_groups {
        for a in &g.alternatives {
            counts.push("biwa_term_count(search_text, ?)");
            args.push(Box::new(a.clone()));
        }
    }
    let sql = format!(
        "SELECT id FROM chunks WHERE {} ORDER BY ({}) DESC, id LIMIT ?",
        conds.join(if all { " AND " } else { " OR " }),
        counts.join(" + ")
    );
    // 条件の ? が先、回数の ? が後に並ぶよう、args は conds → counts の順に積んである
    args.push(Box::new(depth));
    collect_ids(conn, &sql, &args)
}

fn like_any(g: &TermGroup, column: &str, args: &mut Vec<Box<dyn ToSql>>) -> String {
    g.alternatives
        .iter()
        .map(|a| {
            // LIKE で速く絞ってから、英数字の語は単語の境目を確かめる
            args.push(Box::new(like_pattern(a)));
            args.push(Box::new(a.clone()));
            format!("({column} LIKE ? ESCAPE '\\' AND biwa_term_count({column}, ?) > 0)")
        })
        .collect::<Vec<_>>()
        .join(" OR ")
}

fn collect_ids(conn: &Connection, sql: &str, args: &[Box<dyn ToSql>]) -> Result<Vec<i64>, RagError> {
    let mut st = conn.prepare(sql)?;
    let ids = st
        .query_map(params_from_iter(args.iter()), |r| r.get(0))?
        .collect::<Result<_, _>>()?;
    Ok(ids)
}

fn vector_search(conn: &Connection, v: &[f32], depth: u32) -> Result<Vec<i64>, RagError> {
    if !has_vec_table(conn)? {
        return Ok(Vec::new());
    }
    let dims = vector_model(conn)?
        .and_then(|m| m.rsplit('@').next()?.parse::<usize>().ok())
        .unwrap_or(0);
    if dims != v.len() {
        return Err(RagError::InvalidInput(format!(
            "検索文の埋め込みの次元（{}）が保存済み（{dims}）と違います",
            v.len()
        )));
    }
    let mut st = conn.prepare_cached(
        "SELECT rowid FROM chunks_vec WHERE embedding MATCH ?1 AND k = ?2 ORDER BY distance",
    )?;
    let ids = st
        .query_map(rusqlite::params![f32_blob(v), depth], |r| r.get(0))?
        .collect::<Result<_, _>>()?;
    Ok(ids)
}

struct ChunkDetail {
    doc_id: String,
    url: String,
    title: String,
    heading: String,
    text: String,
}

fn chunk_details(conn: &Connection, ids: &[i64]) -> Result<HashMap<i64, ChunkDetail>, RagError> {
    let mut out = HashMap::with_capacity(ids.len());
    let mut st = conn.prepare_cached(
        "SELECT c.doc_id, d.url, d.title, c.heading, c.text FROM chunks c
         JOIN documents d USING(doc_id) WHERE c.id = ?1",
    )?;
    for id in ids {
        let row = st.query_row([id], |r| {
            Ok(ChunkDetail {
                doc_id: r.get(0)?,
                url: r.get(1)?,
                title: r.get(2)?,
                heading: r.get(3)?,
                text: r.get(4)?,
            })
        });
        match row {
            Ok(d) => {
                out.insert(*id, d);
            }
            Err(rusqlite::Error::QueryReturnedNoRows) => {}
            Err(e) => return Err(e.into()),
        }
    }
    Ok(out)
}

/// 一致した語の辺り（前 30 文字・後ろ 90 文字）を1行で。見つからなければ先頭から。
fn snippet(text: &str, groups: &[TermGroup]) -> String {
    const BEFORE: usize = 30;
    const TOTAL: usize = 120;
    let chars: Vec<char> = text.chars().map(|c| if c.is_whitespace() { ' ' } else { c }).collect();
    let pos = groups
        .iter()
        .flat_map(|g| g.alternatives.iter())
        .filter_map(|a| find_ci(&chars, a))
        .min()
        .unwrap_or(0);
    let start = pos.saturating_sub(BEFORE);
    let end = (start + TOTAL).min(chars.len());
    let mut s: String = chars[start..end].iter().collect();
    // 空白の連続を1つに
    while s.contains("  ") {
        s = s.replace("  ", " ");
    }
    let s = s.trim();
    format!(
        "{}{}{}",
        if start > 0 { "…" } else { "" },
        s,
        if end < chars.len() { "…" } else { "" }
    )
}

/// 大文字小文字を区別せずに探す（文字の位置を返す）。
fn find_ci(hay: &[char], needle: &str) -> Option<usize> {
    let needle: Vec<char> = needle.chars().collect();
    if needle.is_empty() || needle.len() > hay.len() {
        return None;
    }
    (0..=hay.len() - needle.len()).find(|&i| {
        needle
            .iter()
            .zip(&hay[i..])
            .all(|(n, h)| h.to_lowercase().eq(std::iter::once(*n)) || h == n)
    })
}
