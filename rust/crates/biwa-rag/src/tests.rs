// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::sync::Arc;
use std::time::Instant;

use super::*;

fn doc(id: &str, title: &str, md: &str) -> DocumentInput {
    DocumentInput {
        doc_id: id.into(),
        url: format!("https://example.jp/{id}"),
        title: title.into(),
        markdown: md.into(),
    }
}

fn sample_store() -> RagStore {
    let s = RagStore::open_in_memory().unwrap();
    s.index_document(&doc(
        "biwako",
        "琵琶湖の水位、今年は平年並み",
        "滋賀県は5日、琵琶湖の水位が平年並みに戻ったと発表した。\n\n## 漁業への影響\n\nアユやビワマスの漁では、浅瀬が干上がって網を仕掛けられない日が続いた。",
    ))
    .unwrap();
    s.index_document(&doc(
        "fts",
        "Rust で SQLite の全文検索を使う",
        "SQLite には FTS5 という全文検索の仕組みがある。e-mail のようなハイフン入りの語は囲む。\n\n## サーバーの設定\n\nサーバーで動かすときは WAL にする。",
    ))
    .unwrap();
    s.index_document(&doc(
        "phone",
        "スマートフォンの電池を長持ちさせる",
        "スマートフォンの電池は、画面の明るさを下げると長持ちする。AI の機能を切るのも効く。",
    ))
    .unwrap();
    s
}

fn ids(hits: &[SearchHit]) -> Vec<&str> {
    hits.iter().map(|h| h.doc_id.as_str()).collect()
}

fn find(s: &RagStore, q: &str) -> Vec<SearchHit> {
    s.search(q, None, SearchOptions::default()).unwrap()
}

#[test]
fn keyword_japanese_trigram() {
    let s = sample_store();
    let hits = find(&s, "琵琶湖");
    assert_eq!(ids(&hits), vec!["biwako"]);
    assert!(hits[0].snippet.contains("琵琶湖"), "{}", hits[0].snippet);
    assert_eq!(hits[0].keyword_rank, Some(1));
    assert_eq!(hits[0].vector_rank, None);
    // 見出しも引ける
    let hits = find(&s, "漁業への影響");
    assert_eq!(ids(&hits), vec!["biwako"]);
    assert_eq!(hits[0].heading, "漁業への影響");
}

#[test]
fn two_char_terms_use_like() {
    let s = sample_store();
    // 2文字の語（trigram では引けない）
    assert_eq!(ids(&find(&s, "水位")), vec!["biwako"]);
    assert_eq!(ids(&find(&s, "電池")), vec!["phone"]);
    // 2文字と3文字以上の組み合わせ（AND）
    assert_eq!(ids(&find(&s, "電池 スマートフォン")), vec!["phone"]);
    // 1文字
    assert_eq!(ids(&find(&s, "網")), vec!["biwako"]);
    assert!(find(&s, "鮎").is_empty());
}

#[test]
fn hyphen_and_width_variants() {
    let s = sample_store();
    // ハイフン入り（囲まないと FTS5 の文法エラーになる語）
    assert_eq!(ids(&find(&s, "e-mail")), vec!["fts"]);
    assert_eq!(ids(&find(&s, "Ｅ－ＭＡＩＬ")), vec!["fts"]);
    // 演算子に見える語・引用符も壊れない
    assert!(find(&s, "\"NEAR AND OR NOT\" *").is_empty());
    assert_eq!(ids(&find(&s, "sqlite")), vec!["fts"]);
    assert_eq!(ids(&find(&s, "ＳＱＬｉｔｅ")), vec!["fts"]);
}

#[test]
fn synonyms_and_long_vowel() {
    let s = sample_store();
    // 同義語（スマホ → スマートフォン）
    assert_eq!(ids(&find(&s, "スマホ")), vec!["phone"]);
    // 2文字の同義語（ai ↔ 人工知能）
    assert_eq!(ids(&find(&s, "人工知能")), vec!["phone"]);
    // 長音（サーバ → サーバー は部分一致で、サーバー → サーバ は候補で）
    assert_eq!(ids(&find(&s, "サーバ")), vec!["fts"]);
    s.index_document(&doc("srv", "サーバの選び方", "サーバの選び方をまとめる。")).unwrap();
    let mut got = ids(&find(&s, "サーバー")).into_iter().map(str::to_owned).collect::<Vec<_>>();
    got.sort();
    assert_eq!(got, vec!["fts", "srv"]);
    // 利用者の同義語に置き換え
    s.set_synonym_groups(&[vec!["びわ湖".into(), "琵琶湖".into()]]).unwrap();
    assert_eq!(ids(&find(&s, "びわ湖")), vec!["biwako"]);
    assert!(find(&s, "スマホ").is_empty());
    assert_eq!(s.synonym_groups().unwrap(), vec![vec!["びわ湖".to_owned(), "琵琶湖".to_owned()]]);
}

#[test]
fn documents_lists_newest_first_with_chunk_counts() {
    let s = sample_store();
    let before = s.documents().unwrap();
    assert_eq!(before.len() as u64, s.stats().unwrap().documents);
    assert!(before.iter().all(|d| d.chunks >= 1 && d.chars > 0));
    std::thread::sleep(std::time::Duration::from_millis(5));
    s.index_document(&doc("new", "新しいページ", "いちばん新しく保存した本文。")).unwrap();
    let after = s.documents().unwrap();
    assert_eq!(after[0].doc_id, "new");
    assert_eq!(after[0].title, "新しいページ");
    assert!(s.delete_document("new").unwrap());
    assert_eq!(s.documents().unwrap(), before);
}

#[test]
fn sentence_query_falls_back_to_pieces() {
    let s = sample_store();
    // そのままの文は本文に無いが、3文字の切れ端で近い物が上に来る
    let hits = find(&s, "琵琶湖の水位はどうなった");
    assert_eq!(hits[0].doc_id, "biwako");
}

#[test]
fn reindex_and_delete() {
    let s = sample_store();
    let again = s
        .index_document(&doc("biwako", "琵琶湖の水位、今年は平年並み", "滋賀県は5日、琵琶湖の水位が平年並みに戻ったと発表した。\n\n## 漁業への影響\n\nアユやビワマスの漁では、浅瀬が干上がって網を仕掛けられない日が続いた。"))
        .unwrap();
    assert!(again.unchanged);
    let changed = s.index_document(&doc("biwako", "琵琶湖", "竹生島の話に書き換えた。")).unwrap();
    assert!(!changed.unchanged);
    assert!(find(&s, "アユ").is_empty());
    assert_eq!(ids(&find(&s, "竹生島")), vec!["biwako"]);
    assert!(s.delete_document("biwako").unwrap());
    assert!(!s.delete_document("biwako").unwrap());
    assert!(find(&s, "竹生島").is_empty());
    let st = s.stats().unwrap();
    assert_eq!(st.documents, 2);
}

/// 4次元の手作り埋め込み: [猫, 車, 水, 他]
fn fake_vec(text: &str) -> Vec<f32> {
    let mut v = vec![0.05f32; 4];
    for (i, words) in [&["猫", "ねこ", "ネコ"][..], &["車", "くるま"], &["水", "湖"]].iter().enumerate() {
        if words.iter().any(|w| text.contains(w)) {
            v[i] += 1.0;
        }
    }
    embed::normalize_l2(&mut v).unwrap();
    v
}

#[test]
fn vector_and_rrf() {
    let s = RagStore::open_in_memory().unwrap();
    s.index_document(&doc("cat", "猫の飼い方", "猫は静かな場所を好む。")).unwrap();
    s.index_document(&doc("car", "車の手入れ", "車は月に一度洗う。")).unwrap();
    s.index_document(&doc("lake", "湖の話", "湖のほとりで猫を見た。")).unwrap();
    let pending = s.chunks_without_embedding(None, 100).unwrap();
    assert_eq!(pending.len(), 3);
    let items: Vec<(i64, Vec<f32>)> = pending.iter().map(|(id, t)| (*id, fake_vec(t))).collect();
    assert_eq!(s.put_embeddings("fake@4", 4, &items).unwrap(), 3);
    assert!(s.chunks_without_embedding(None, 100).unwrap().is_empty());
    assert_eq!(s.stats().unwrap().embedded_chunks, 3);

    // 言葉では引けない「ねこ」も、意味の検索で猫の文書が上に来る
    let q = fake_vec("ねこ");
    let hits = s.search("ねこ", Some(&q), SearchOptions::default()).unwrap();
    assert_eq!(hits[0].doc_id, "cat");
    assert_eq!(hits[0].keyword_rank, None);
    assert_eq!(hits[0].vector_rank, Some(1));

    // 言葉と意味の両方で上位の文書が一番上（RRF）
    let q = fake_vec("湖");
    let hits = s.search("ほとり", Some(&q), SearchOptions::default()).unwrap();
    assert_eq!(hits[0].doc_id, "lake");
    assert_eq!(hits[0].keyword_rank, Some(1));
    assert_eq!(hits[0].vector_rank, Some(1));
    // RRF の点数: 1/(10+1) + 1/(10+1)
    assert!((hits[0].score - 2.0 / 11.0).abs() < 1e-9, "{}", hits[0].score);

    // 別のモデルの埋め込みは混ぜない
    let err = s.put_embeddings("other@4", 4, &items).unwrap_err();
    assert!(matches!(err, RagError::EmbeddingModelChanged { .. }));
    // 次元違いは受け付けない
    assert!(s.put_embeddings("fake@4", 4, &[(1, vec![1.0; 3])]).is_err());
    // 消すと埋め込みも消える
    s.delete_document("cat").unwrap();
    assert_eq!(s.stats().unwrap().embedded_chunks, 2);
    s.reset_vectors().unwrap();
    assert_eq!(s.stats().unwrap(), RagStats { documents: 2, chunks: 2, embedded_chunks: 0, vector_model: None });
}

#[test]
fn persists_on_disk_with_wal() {
    let dir = tempfile::tempdir().unwrap();
    {
        let s = RagStore::open(dir.path()).unwrap();
        s.index_document(&doc("a", "題名", "保存して開き直しても残る文章。")).unwrap();
        let mode: String = s.lock().query_row("PRAGMA journal_mode", [], |r| r.get(0)).unwrap();
        assert_eq!(mode, "wal");
    }
    let s = RagStore::open(dir.path()).unwrap();
    assert_eq!(ids(&find(&s, "開き直し")), vec!["a"]);
    assert_eq!(s.document_ids().unwrap(), vec!["a"]);
}

/// OpenAI 互換の埋め込み API の偽物（1回の接続で1つの要求に答える）。
fn spawn_fake_embedding_server(requests: usize) -> String {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    std::thread::spawn(move || {
        for stream in listener.incoming().take(requests) {
            let mut stream = stream.unwrap();
            let mut reader = BufReader::new(stream.try_clone().unwrap());
            let mut len = 0usize;
            let mut auth = String::new();
            loop {
                let mut line = String::new();
                reader.read_line(&mut line).unwrap();
                let l = line.trim_end();
                if l.is_empty() {
                    break;
                }
                let lower = l.to_ascii_lowercase();
                if let Some(v) = lower.strip_prefix("content-length:") {
                    len = v.trim().parse().unwrap();
                }
                if lower.starts_with("authorization:") {
                    auth = l.to_owned();
                }
            }
            let mut body = vec![0u8; len];
            reader.read_exact(&mut body).unwrap();
            let req: serde_json::Value = serde_json::from_slice(&body).unwrap();
            let (status, payload) = if auth != "authorization: Bearer test-key" && auth != "Authorization: Bearer test-key" {
                ("401 Unauthorized", serde_json::json!({"error": "no key"}))
            } else {
                let data: Vec<serde_json::Value> = req["input"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .enumerate()
                    .map(|(i, t)| {
                        let mut v = fake_vec(t.as_str().unwrap());
                        v.extend([0.5, 0.5]); // モデルは6次元を返す → 4次元に切り詰められる
                        serde_json::json!({"index": i, "embedding": v})
                    })
                    .collect();
                ("200 OK", serde_json::json!({"data": data}))
            };
            let text = payload.to_string();
            write!(
                stream,
                "HTTP/1.1 {status}\r\ncontent-type: application/json\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{text}",
                text.len()
            )
            .unwrap();
        }
    });
    format!("http://{addr}/v1")
}

#[tokio::test(flavor = "current_thread")]
async fn pipeline_with_remote_embeddings() {
    let endpoint = spawn_fake_embedding_server(4);
    let http = biwa_net::HttpClient::new().unwrap();
    let store = Arc::new(RagStore::open_in_memory().unwrap());
    let cfg = EmbeddingConfig {
        endpoint,
        model: "fake".into(),
        dimensions: 4,
        api_key: Some("test-key".into()),
        query_prefix: "query: ".into(),
        document_prefix: "doc: ".into(),
    };
    let r = index_document(Arc::clone(&store), &http, doc("cat", "猫の飼い方", "猫は静かな場所を好む。"), Some(&cfg))
        .await
        .unwrap();
    assert_eq!((r.chunks, r.embedded), (1, 1));
    assert!(r.embedding_error.is_none());
    let r = index_document(Arc::clone(&store), &http, doc("car", "車の手入れ", "車は月に一度洗う。"), Some(&cfg))
        .await
        .unwrap();
    assert_eq!(r.embedded, 1);
    assert_eq!(store.vector_model().unwrap(), Some(cfg.model_key()));
    assert!(cfg.model_key().starts_with("fake#"));

    let out = search(Arc::clone(&store), &http, "ねこ".into(), None, Some(&cfg), SearchOptions::default())
        .await
        .unwrap();
    assert!(out.used_vector && out.vector_error.is_none());
    assert_eq!(out.hits[0].doc_id, "cat");

    // 鍵が違う（401）→ 保存はできて、埋め込みだけ失敗を返す
    let bad = EmbeddingConfig { api_key: Some("wrong".into()), ..cfg.clone() };
    let r = index_document(Arc::clone(&store), &http, doc("lake", "湖", "湖のほとり。"), Some(&bad))
        .await
        .unwrap();
    assert_eq!(r.embedded, 0);
    assert!(matches!(r.embedding_error, Some(RagError::Net(biwa_net::NetError::Status(401)))), "{:?}", r.embedding_error);
    assert_eq!(ids(&store.search("ほとり", None, SearchOptions::default()).unwrap()), vec!["lake"]);

    // モデルを替えた設定では通信せずにモデル違いを返す
    let other = EmbeddingConfig { model: "other".into(), ..cfg.clone() };
    let out = search(Arc::clone(&store), &http, "ねこ".into(), None, Some(&other), SearchOptions::default())
        .await
        .unwrap();
    assert!(!out.used_vector);
    assert!(matches!(out.vector_error, Some(RagError::EmbeddingModelChanged { .. })));
}

/// 速さの目安（端末内の数百ページ規模）。`cargo test -p biwa-rag --release speed -- --nocapture` で数字を見る。
#[test]
fn speed_with_many_documents() {
    let s = RagStore::open_in_memory().unwrap();
    let words = ["琵琶湖", "水位", "漁業", "観光", "サーバー", "データベース", "検索", "電池", "スマートフォン", "天気", "鉄道", "大津市", "高島市", "アユ", "竹生島"];
    let started = Instant::now();
    let mut n = 0usize;
    for d in 0..300 {
        let mut md = String::new();
        for p in 0..12 {
            let w1 = words[(d * 7 + p) % words.len()];
            let w2 = words[(d * 3 + p * 5) % words.len()];
            md.push_str(&format!("## 第{p}節\n\n{w1}について書いた第{d}文書の{p}段落目です。{w2}との関係も少し述べる。{}\n\n", "これは本文の文字数を増やすための文です。".repeat(10)));
        }
        n += s.index_document(&doc(&format!("d{d}"), &format!("文書{d}"), &md)).unwrap().chunks as usize;
    }
    let index_ms = started.elapsed().as_millis();
    let started = Instant::now();
    let queries = ["竹生島", "水位", "e-mail", "琵琶湖の水位と漁業", "スマホ 電池", "データベース サーバー"];
    for q in queries {
        let _ = find(&s, q);
    }
    let per_query = started.elapsed().as_secs_f64() * 1000.0 / queries.len() as f64;
    println!("chunks={n} index={index_ms}ms search={per_query:.1}ms/query");
    assert!(n >= 300);
    // デバッグ版でも 1 件 0.5 秒以内（リリース版はずっと速い）
    assert!(per_query < 500.0, "{per_query}ms");
}
