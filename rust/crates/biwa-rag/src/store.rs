// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! SQLite の表と、保存・削除・埋め込みの書き込み。

use std::path::Path;
use std::sync::{Mutex, MutexGuard, Once};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::functions::FunctionFlags;
use rusqlite::{Connection, OptionalExtension, Transaction, params};

use crate::RagError;
use crate::chunk::split_markdown;
use crate::query::{normalize, term_count};

/// 表の形の版（変えたら移行を書く）。
const SCHEMA_VERSION: i64 = 1;
/// 1つの文書の上限（Markdown の文字数）。長い本は先頭だけ索引にする。
pub const MAX_DOCUMENT_CHARS: usize = 400_000;

/// 最初から入れておく同義語（利用者が後から変えられる）。正規化済みで書く。
/// sqlite-vec をこのプロセスのすべての接続に登録する（1回だけ）。
fn register_sqlite_vec() -> Result<(), RagError> {
    static ONCE: Once = Once::new();
    static RC: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(0);
    ONCE.call_once(|| {
        // SAFETY: sqlite3_vec_init は SQLite の拡張の入口（sqlite3_extension_init と同じ形）。
        // sqlite3_auto_extension はその形の関数を受け取る。登録はプロセスで1回だけ。
        let rc = unsafe {
            rusqlite::ffi::sqlite3_auto_extension(Some(std::mem::transmute::<
                *const (),
                unsafe extern "C" fn(
                    *mut rusqlite::ffi::sqlite3,
                    *mut *mut std::os::raw::c_char,
                    *const rusqlite::ffi::sqlite3_api_routines,
                ) -> std::os::raw::c_int,
            >(sqlite_vec::sqlite3_vec_init as *const ())))
        };
        RC.store(rc, std::sync::atomic::Ordering::SeqCst);
    });
    match RC.load(std::sync::atomic::Ordering::SeqCst) {
        rusqlite::ffi::SQLITE_OK => Ok(()),
        rc => Err(RagError::Sqlite(rusqlite::Error::SqliteFailure(
            rusqlite::ffi::Error::new(rc),
            Some("sqlite-vec を登録できませんでした".into()),
        ))),
    }
}

/// 保存する文書。
#[derive(Debug, Clone)]
pub struct DocumentInput {
    pub doc_id: String,
    pub url: String,
    pub title: String,
    pub markdown: String,
}

/// 保存の結果。
#[derive(Debug, Clone)]
pub struct IndexedDocument {
    pub doc_id: String,
    pub chunks: u32,
    /// 前回と同じ中身だったので作り直さなかった。
    pub unchanged: bool,
}

/// 一覧に出す文書の情報。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DocumentInfo {
    pub doc_id: String,
    pub url: String,
    pub title: String,
    /// 本文の文字数。
    pub chars: u64,
    pub chunks: u32,
    /// 最後に保存した時刻（UNIX ミリ秒）。
    pub updated_at: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RagStats {
    pub documents: u64,
    pub chunks: u64,
    pub embedded_chunks: u64,
    /// 保存済みの埋め込みのモデル（`名前@次元`）。
    pub vector_model: Option<String>,
}

pub struct RagStore {
    conn: Mutex<Connection>,
}

impl RagStore {
    /// `dir/rag.db` を開く（無ければ作る）。
    pub fn open(dir: &Path) -> Result<Self, RagError> {
        std::fs::create_dir_all(dir)?;
        register_sqlite_vec()?;
        let conn = Connection::open(dir.join("rag.db"))?;
        Self::init(conn)
    }

    pub fn open_in_memory() -> Result<Self, RagError> {
        register_sqlite_vec()?;
        Self::init(Connection::open_in_memory()?)
    }

    fn init(mut conn: Connection) -> Result<Self, RagError> {
        conn.create_scalar_function(
            "biwa_term_count",
            2,
            FunctionFlags::SQLITE_UTF8 | FunctionFlags::SQLITE_DETERMINISTIC,
            |ctx| {
                let text = ctx.get_raw(0).as_str().unwrap_or("");
                let term = ctx.get_raw(1).as_str().unwrap_or("");
                Ok(term_count(text, term))
            },
        )?;
        let _: String = conn.query_row("PRAGMA journal_mode=WAL", [], |r| r.get(0))?;
        conn.execute_batch(
            "PRAGMA synchronous=NORMAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;",
        )?;
        let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version > SCHEMA_VERSION {
            return Err(RagError::InvalidInput(format!(
                "新しい版のアプリで作った索引です（{version}）"
            )));
        }
        if version < 1 {
            let tx = conn.transaction()?;
            tx.execute_batch(
                "CREATE TABLE documents(
                    doc_id TEXT PRIMARY KEY,
                    url TEXT NOT NULL,
                    title TEXT NOT NULL,
                    chars INTEGER NOT NULL,
                    content_hash TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                );
                CREATE TABLE chunks(
                    id INTEGER PRIMARY KEY,
                    doc_id TEXT NOT NULL REFERENCES documents(doc_id) ON DELETE CASCADE,
                    ord INTEGER NOT NULL,
                    heading TEXT NOT NULL,
                    text TEXT NOT NULL,
                    search_text TEXT NOT NULL
                );
                CREATE INDEX chunks_doc ON chunks(doc_id, ord);
                CREATE VIRTUAL TABLE chunks_fts USING fts5(
                    search_text, content='chunks', content_rowid='id', tokenize='trigram'
                );
                CREATE TRIGGER chunks_ai AFTER INSERT ON chunks BEGIN
                    INSERT INTO chunks_fts(rowid, search_text) VALUES (new.id, new.search_text);
                END;
                CREATE TRIGGER chunks_ad AFTER DELETE ON chunks BEGIN
                    INSERT INTO chunks_fts(chunks_fts, rowid, search_text)
                        VALUES ('delete', old.id, old.search_text);
                END;
                CREATE TABLE synonyms(
                    group_id INTEGER NOT NULL,
                    term TEXT NOT NULL,
                    PRIMARY KEY(group_id, term)
                );
                CREATE INDEX synonyms_term ON synonyms(term);
                CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL);",
            )?;
            write_synonyms(&tx, &crate::synonyms::default_groups())?;
            tx.pragma_update(None, "user_version", SCHEMA_VERSION)?;
            tx.commit()?;
        }
        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    pub(crate) fn lock(&self) -> MutexGuard<'_, Connection> {
        // 書き込み中にパニックしても、SQLite 側はトランザクションで守られているので続けてよい
        self.conn.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// 文書を保存する（同じ doc_id は置き換え。中身が同じなら何もしない）。
    pub fn index_document(&self, doc: &DocumentInput) -> Result<IndexedDocument, RagError> {
        if doc.doc_id.trim().is_empty() {
            return Err(RagError::InvalidInput("doc_id が空です".into()));
        }
        let markdown: String = doc.markdown.chars().take(MAX_DOCUMENT_CHARS).collect();
        let hash = format!("{:016x}", fnv1a(&[&doc.url, &doc.title, &markdown]));
        let mut conn = self.lock();
        let tx = conn.transaction()?;
        let existing: Option<(String, i64)> = tx
            .query_row(
                "SELECT content_hash, (SELECT count(*) FROM chunks WHERE doc_id = ?1)
                 FROM documents WHERE doc_id = ?1",
                [&doc.doc_id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        if let Some((old_hash, n)) = &existing
            && *old_hash == hash
        {
            return Ok(IndexedDocument {
                doc_id: doc.doc_id.clone(),
                chunks: *n as u32,
                unchanged: true,
            });
        }
        let now = now_ms();
        let created_at = if existing.is_some() {
            delete_chunks(&tx, &doc.doc_id)?;
            tx.query_row(
                "SELECT created_at FROM documents WHERE doc_id = ?1",
                [&doc.doc_id],
                |r| r.get::<_, i64>(0),
            )?
        } else {
            now
        };
        tx.execute(
            "INSERT INTO documents(doc_id, url, title, chars, content_hash, created_at, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT(doc_id) DO UPDATE SET url = excluded.url, title = excluded.title,
               chars = excluded.chars, content_hash = excluded.content_hash,
               updated_at = excluded.updated_at",
            params![
                doc.doc_id,
                doc.url,
                doc.title,
                markdown.chars().count() as i64,
                hash,
                created_at,
                now
            ],
        )?;
        let chunks = split_markdown(&markdown);
        {
            let mut ins = tx.prepare(
                "INSERT INTO chunks(doc_id, ord, heading, text, search_text) VALUES (?1, ?2, ?3, ?4, ?5)",
            )?;
            for c in &chunks {
                // 題名は最初のチャンクにだけ、見出しは各チャンクに含めて引けるようにする
                let mut search = String::new();
                if c.ord == 0 {
                    search.push_str(&doc.title);
                    search.push('\n');
                }
                if !c.heading.is_empty() {
                    search.push_str(&c.heading);
                    search.push('\n');
                }
                search.push_str(&c.text);
                ins.execute(params![doc.doc_id, c.ord, c.heading, c.text, normalize(&search)])?;
            }
        }
        tx.commit()?;
        Ok(IndexedDocument {
            doc_id: doc.doc_id.clone(),
            chunks: chunks.len() as u32,
            unchanged: false,
        })
    }

    /// 文書を消す。あれば true。
    pub fn delete_document(&self, doc_id: &str) -> Result<bool, RagError> {
        let mut conn = self.lock();
        let tx = conn.transaction()?;
        delete_chunks(&tx, doc_id)?;
        let n = tx.execute("DELETE FROM documents WHERE doc_id = ?1", [doc_id])?;
        tx.commit()?;
        Ok(n > 0)
    }

    /// 保存済みの文書の id（「後で読む」の一覧と突き合わせて、消えた物を片付けるため）。
    pub fn document_ids(&self) -> Result<Vec<String>, RagError> {
        let conn = self.lock();
        let mut st = conn.prepare("SELECT doc_id FROM documents ORDER BY created_at")?;
        let ids = st.query_map([], |r| r.get(0))?.collect::<Result<_, _>>()?;
        Ok(ids)
    }

    /// 保存済みの文書の一覧（新しく保存・更新した順）。
    pub fn documents(&self) -> Result<Vec<DocumentInfo>, RagError> {
        let conn = self.lock();
        let mut st = conn.prepare(
            "SELECT d.doc_id, d.url, d.title, d.chars, d.updated_at,
                    (SELECT count(*) FROM chunks c WHERE c.doc_id = d.doc_id)
             FROM documents d ORDER BY d.updated_at DESC, d.doc_id",
        )?;
        let docs = st
            .query_map([], |r| {
                Ok(DocumentInfo {
                    doc_id: r.get(0)?,
                    url: r.get(1)?,
                    title: r.get(2)?,
                    chars: r.get::<_, i64>(3)?.max(0) as u64,
                    updated_at: r.get(4)?,
                    chunks: r.get::<_, i64>(5)?.max(0) as u32,
                })
            })?
            .collect::<Result<_, _>>()?;
        Ok(docs)
    }

    pub fn stats(&self) -> Result<RagStats, RagError> {
        let conn = self.lock();
        let documents: i64 = conn.query_row("SELECT count(*) FROM documents", [], |r| r.get(0))?;
        let chunks: i64 = conn.query_row("SELECT count(*) FROM chunks", [], |r| r.get(0))?;
        let embedded = if has_vec_table(&conn)? {
            conn.query_row("SELECT count(*) FROM chunks_vec", [], |r| r.get::<_, i64>(0))?
        } else {
            0
        };
        Ok(RagStats {
            documents: documents as u64,
            chunks: chunks as u64,
            embedded_chunks: embedded as u64,
            vector_model: vector_model(&conn)?,
        })
    }

    /// 保存済みの埋め込みのモデル（`名前@次元`）。
    pub fn vector_model(&self) -> Result<Option<String>, RagError> {
        vector_model(&self.lock())
    }

    /// まだ埋め込みの無いチャンク（id と埋め込みに渡す文）。`doc_id` で絞れる。
    pub fn chunks_without_embedding(
        &self,
        doc_id: Option<&str>,
        limit: u32,
    ) -> Result<Vec<(i64, String)>, RagError> {
        let conn = self.lock();
        let missing = if has_vec_table(&conn)? {
            "AND c.id NOT IN (SELECT rowid FROM chunks_vec)"
        } else {
            ""
        };
        let sql = format!(
            "SELECT c.id, d.title, c.heading, c.text FROM chunks c JOIN documents d USING(doc_id)
             WHERE (?1 IS NULL OR c.doc_id = ?1) {missing} ORDER BY c.id LIMIT ?2"
        );
        let mut st = conn.prepare(&sql)?;
        let rows = st
            .query_map(params![doc_id, limit], |r| {
                let (title, heading, text): (String, String, String) = (r.get(1)?, r.get(2)?, r.get(3)?);
                Ok((r.get(0)?, embed_text(&title, &heading, &text)))
            })?
            .collect::<Result<_, _>>()?;
        Ok(rows)
    }

    /// 埋め込みを書く。初めてなら `chunks_vec` を `dims` 次元で作る。モデルが違えばエラー。
    /// 書いている間に消えたチャンクの分は捨てる。
    pub fn put_embeddings(
        &self,
        model_key: &str,
        dims: u32,
        items: &[(i64, Vec<f32>)],
    ) -> Result<u32, RagError> {
        if dims == 0 || dims > crate::embed::MAX_DIMENSIONS {
            return Err(RagError::InvalidInput(format!("埋め込みの次元 {dims} は使えません")));
        }
        if let Some((_, v)) = items.iter().find(|(_, v)| v.len() != dims as usize) {
            return Err(RagError::InvalidInput(format!(
                "埋め込みの次元が {} です（{dims} のはず）",
                v.len()
            )));
        }
        let mut conn = self.lock();
        let tx = conn.transaction()?;
        match vector_model(&tx)? {
            Some(stored) if stored != model_key => {
                return Err(RagError::EmbeddingModelChanged {
                    stored,
                    current: model_key.to_owned(),
                });
            }
            Some(_) => {}
            None => {
                tx.execute_batch(&format!(
                    "DROP TABLE IF EXISTS chunks_vec;
                     CREATE VIRTUAL TABLE chunks_vec USING vec0(embedding float[{dims}] distance_metric=cosine);"
                ))?;
                tx.execute(
                    "INSERT OR REPLACE INTO meta(key, value) VALUES ('vec_model', ?1)",
                    [model_key],
                )?;
            }
        }
        let mut written = 0u32;
        {
            let mut exists = tx.prepare("SELECT 1 FROM chunks WHERE id = ?1")?;
            let mut del = tx.prepare("DELETE FROM chunks_vec WHERE rowid = ?1")?;
            let mut ins = tx.prepare("INSERT INTO chunks_vec(rowid, embedding) VALUES (?1, ?2)")?;
            for (id, v) in items {
                if !exists.exists([id])? {
                    continue;
                }
                del.execute([id])?;
                ins.execute(params![id, f32_blob(v)])?;
                written += 1;
            }
        }
        tx.commit()?;
        Ok(written)
    }

    /// 埋め込みを全部捨てる（モデルを替えるとき）。
    pub fn reset_vectors(&self) -> Result<(), RagError> {
        let mut conn = self.lock();
        let tx = conn.transaction()?;
        tx.execute_batch(
            "DROP TABLE IF EXISTS chunks_vec; DELETE FROM meta WHERE key = 'vec_model';",
        )?;
        tx.commit()?;
        Ok(())
    }

    /// 同義語を置き換える（1つの組 = 同じ意味の語の集まり）。
    pub fn set_synonym_groups(&self, groups: &[Vec<String>]) -> Result<(), RagError> {
        let mut conn = self.lock();
        let tx = conn.transaction()?;
        tx.execute("DELETE FROM synonyms", [])?;
        write_synonyms(&tx, groups)?;
        tx.commit()?;
        Ok(())
    }

    pub fn synonym_groups(&self) -> Result<Vec<Vec<String>>, RagError> {
        let conn = self.lock();
        let mut st = conn.prepare("SELECT group_id, term FROM synonyms ORDER BY group_id, rowid")?;
        let mut out: Vec<(i64, Vec<String>)> = Vec::new();
        for row in st.query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))? {
            let (g, t) = row?;
            match out.last_mut() {
                Some((last, terms)) if *last == g => terms.push(t),
                _ => out.push((g, vec![t])),
            }
        }
        Ok(out.into_iter().map(|(_, t)| t).collect())
    }
}

fn write_synonyms(tx: &Transaction<'_>, groups: &[Vec<String>]) -> Result<(), RagError> {
    let mut ins = tx.prepare("INSERT OR IGNORE INTO synonyms(group_id, term) VALUES (?1, ?2)")?;
    let mut gid = 0i64;
    for g in groups {
        let terms: Vec<String> = g
            .iter()
            .map(|t| normalize(t.trim()))
            .filter(|t| !t.is_empty() && !t.contains(char::is_whitespace))
            .collect();
        if terms.len() < 2 {
            continue;
        }
        gid += 1;
        for t in terms {
            ins.execute(params![gid, t])?;
        }
    }
    Ok(())
}

pub(crate) fn synonyms_for(conn: &Connection, term: &str) -> Vec<String> {
    let run = || -> rusqlite::Result<Vec<String>> {
        let mut st = conn.prepare_cached(
            "SELECT DISTINCT term FROM synonyms WHERE term != ?1 AND group_id IN
               (SELECT group_id FROM synonyms WHERE term = ?1)",
        )?;
        st.query_map([term], |r| r.get(0))?.collect()
    };
    run().unwrap_or_else(|e| {
        tracing::warn!("synonyms lookup failed: {e}");
        Vec::new()
    })
}

fn delete_chunks(tx: &Transaction<'_>, doc_id: &str) -> Result<(), RagError> {
    if has_vec_table(tx)? {
        tx.execute(
            "DELETE FROM chunks_vec WHERE rowid IN (SELECT id FROM chunks WHERE doc_id = ?1)",
            [doc_id],
        )?;
    }
    tx.execute("DELETE FROM chunks WHERE doc_id = ?1", [doc_id])?;
    Ok(())
}

pub(crate) fn has_vec_table(conn: &Connection) -> rusqlite::Result<bool> {
    conn.prepare_cached("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'chunks_vec'")?
        .exists([])
}

pub(crate) fn vector_model(conn: &Connection) -> Result<Option<String>, RagError> {
    if !has_vec_table(conn)? {
        return Ok(None);
    }
    Ok(conn
        .query_row("SELECT value FROM meta WHERE key = 'vec_model'", [], |r| r.get(0))
        .optional()?)
}

/// 埋め込みに渡す文（題名・見出しを添えて、チャンクだけでは分からない文脈を補う）。
pub(crate) fn embed_text(title: &str, heading: &str, text: &str) -> String {
    let mut s = String::with_capacity(title.len() + heading.len() + text.len() + 2);
    for part in [title, heading] {
        if !part.is_empty() {
            s.push_str(part);
            s.push('\n');
        }
    }
    s.push_str(text);
    s
}

pub(crate) fn f32_blob(v: &[f32]) -> Vec<u8> {
    v.iter().flat_map(|f| f.to_le_bytes()).collect()
}

pub(crate) fn fnv1a(parts: &[&str]) -> u64 {
    let mut h: u64 = 0xcbf2_9ce4_8422_2325;
    for p in parts {
        for b in p.bytes().chain(std::iter::once(0xff)) {
            h ^= u64::from(b);
            h = h.wrapping_mul(0x0100_0000_01b3);
        }
    }
    h
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64)
}
