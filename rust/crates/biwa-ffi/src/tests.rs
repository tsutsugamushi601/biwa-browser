// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

use std::sync::Arc;
use std::sync::Mutex;

use super::*;

#[derive(Default)]
struct Recorder {
    core: Mutex<Option<Arc<BiwaRustCore>>>,
    events: Mutex<Vec<String>>,
}

struct SinkRef(Arc<Recorder>);

impl StreamEventSink for SinkRef {
    fn on_token(&self, _task_id: String, delta: String) -> Result<(), CallbackError> {
        self.0.events.lock().unwrap().push(format!("token:{delta}"));
        Ok(())
    }
    fn on_tool_call(
        &self,
        _: String,
        tool: String,
        _: AgentActionRisk,
    ) -> Result<(), CallbackError> {
        self.0.events.lock().unwrap().push(format!("tool:{tool}"));
        Ok(())
    }
    fn on_complete(&self, _task_id: String, final_text: String) -> Result<(), CallbackError> {
        self.0
            .events
            .lock()
            .unwrap()
            .push(format!("done:{final_text}"));
        Ok(())
    }
    fn on_status(&self, _: String, text: String) -> Result<(), CallbackError> {
        self.0.events.lock().unwrap().push(format!("status:{text}"));
        Ok(())
    }
    fn on_approval_request(&self, _: String, request: AiApprovalRequest) -> Result<(), CallbackError> {
        self.0.events.lock().unwrap().push(format!("approval:{}", request.request_id));
        if let Some(core) = self.0.core.lock().unwrap().as_ref() {
            core.resolve_approval(request.request_id, AiApprovalDecision::AllowOnce);
        }
        Ok(())
    }
    fn on_error(
        &self,
        _: String,
        _: UserFriendlyErrorCode,
        m: String,
        _: String,
    ) -> Result<(), CallbackError> {
        self.0.events.lock().unwrap().push(format!("error:{m}"));
        Ok(())
    }
}

struct LogRef(Arc<Recorder>);

impl NativeLogSink for LogRef {
    fn on_log(&self, level: String, target: String, message: String) -> Result<(), CallbackError> {
        self.0
            .events
            .lock()
            .unwrap()
            .push(format!("{level} {target} {message}"));
        Ok(())
    }
}

/// テストは並んで走るので、コアごとに別のフォルダを使う。同じフォルダだと、別のテストのコアと
/// 同じ SQLite や組んだ広告ブロックの保存ファイルを同時に開き、まれに InternalError で落ちる。
/// ログの受け口はプロセスで 1 つなので、作っている間に別のテストが差し替えないよう、作るのは 1 つずつにする。
fn core(log: Arc<Recorder>) -> Arc<BiwaRustCore> {
    static NEXT: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
    static CREATING: Mutex<()> = Mutex::new(());
    let n = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    let dir = std::env::temp_dir().join(format!("biwa-core-test-{}-{n}", std::process::id()));
    let _one_at_a_time = CREATING.lock().unwrap_or_else(|e| e.into_inner());
    BiwaRustCore::new(
        dir.join("data").display().to_string(),
        dir.join("cache").display().to_string(),
        Box::new(LogRef(log)),
    )
    .expect("core")
}

/// テストでは UniFFI の代わりに、自前の小さなランタイムで async 関数を待つ。
fn block_on<F: std::future::Future>(f: F) -> F::Output {
    tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap()
        .block_on(f)
}

#[test]
fn init_creates_dirs_and_forwards_logs() {
    let log = Arc::new(Recorder::default());
    let c = core(log.clone());
    assert!(std::path::Path::new(&c.data_dir()).is_dir());
    assert!(std::path::Path::new(&c.cache_dir()).is_dir());
    assert_eq!(c.version(), env!("CARGO_PKG_VERSION"));
    // 「ready」はコアを作る間に出るので、作り終えた時点で自分の受け口に届いている
    assert!(
        log.events
            .lock()
            .unwrap()
            .iter()
            .any(|l| l.contains("ready"))
    );
}

#[test]
fn stream_delivers_tokens_then_complete() {
    let c = core(Arc::new(Recorder::default()));
    let rec = Arc::new(Recorder::default());
    block_on(c.run_echo_stream(
        "t1".into(),
        "びわこのみず".into(),
        1,
        Box::new(SinkRef(rec.clone())),
    ))
    .unwrap();
    let ev = rec.events.lock().unwrap().clone();
    assert_eq!(
        ev,
        vec!["token:びわこ", "token:のみず", "done:びわこのみず"]
    );
    assert_eq!(c.active_task_count(), 0);
}

#[test]
fn cancel_task_stops_stream() {
    let c = core(Arc::new(Recorder::default()));
    let rec = Arc::new(Recorder::default());
    let c2 = c.clone();
    let r = block_on(async move {
        let run = c2.run_echo_stream(
            "slow".into(),
            "a".repeat(300),
            20,
            Box::new(SinkRef(rec.clone())),
        );
        let cancel = async {
            tokio::time::sleep(Duration::from_millis(80)).await;
            assert!(c.cancel_task("slow".into()));
        };
        let (r, ()) = tokio::join!(run, cancel);
        assert!(
            !rec.events
                .lock()
                .unwrap()
                .iter()
                .any(|e| e.starts_with("done:"))
        );
        assert!(!c.cancel_task("slow".into()), "registration must be gone");
        r
    });
    assert!(matches!(r, Err(CoreError::Cancelled)), "{r:?}");
}

#[test]
fn dropping_future_cancels_task() {
    let c = core(Arc::new(Recorder::default()));
    let rec = Arc::new(Recorder::default());
    block_on(async {
        let run = c.run_echo_stream(
            "dropme".into(),
            "a".repeat(300),
            20,
            Box::new(SinkRef(rec.clone())),
        );
        let _ = tokio::time::timeout(Duration::from_millis(60), run).await;
        // Future を捨てたあとは、中の作業も止まって登録が消える
        tokio::time::sleep(Duration::from_millis(100)).await;
    });
    assert_eq!(c.active_task_count(), 0);
    let n = rec.events.lock().unwrap().len();
    std::thread::sleep(Duration::from_millis(100));
    assert_eq!(rec.events.lock().unwrap().len(), n, "no tokens after drop");
}

#[test]
fn same_task_id_replaces_previous() {
    let c = core(Arc::new(Recorder::default()));
    let rec = Arc::new(Recorder::default());
    let r = block_on(async {
        let first = c.run_echo_stream(
            "dup".into(),
            "a".repeat(300),
            20,
            Box::new(SinkRef(rec.clone())),
        );
        let second = async {
            tokio::time::sleep(Duration::from_millis(50)).await;
            c.run_echo_stream(
                "dup".into(),
                "xyz".into(),
                1,
                Box::new(SinkRef(rec.clone())),
            )
            .await
        };
        tokio::join!(first, second)
    });
    assert!(matches!(r.0, Err(CoreError::Cancelled)));
    assert!(r.1.is_ok());
    assert_eq!(c.active_task_count(), 0);
}

#[test]
fn invalid_url_is_user_facing() {
    let c = core(Arc::new(Recorder::default()));
    match block_on(c.check_connection("ftp://example.com/".into())) {
        Err(CoreError::UserFacing {
            code,
            suggested_action,
            ..
        }) => {
            assert_eq!(code, UserFriendlyErrorCode::InvalidUrl);
            assert!(!suggested_action.is_empty());
        }
        other => panic!("{other:?}"),
    }
}

#[test]
#[ignore]
fn check_connection_https() {
    let c = core(Arc::new(Recorder::default()));
    let r = block_on(c.check_connection("https://www.rust-lang.org/".into())).unwrap();
    assert_eq!(r.status, 200);
    let bad = block_on(c.check_connection("https://expired.badssl.com/".into()));
    assert!(
        matches!(
            bad,
            Err(CoreError::UserFacing {
                code: UserFriendlyErrorCode::InsecureConnection,
                ..
            })
        ),
        "{bad:?}"
    );
}

#[test]
fn adblock_round_trip() {
    let log = Arc::new(Recorder::default());
    let core = core(log);
    core.adblock_put_list(
        "abp_1".into(),
        "||ads.test^\n||px.test^$image,redirect=1x1.gif\nnews.test##.ad\n".into(),
    )
    .unwrap();
    let user = core.adblock_legacy_rules(vec!["h mine.test".into()], vec![]);
    let r = block_on(core.adblock_apply_config(vec!["abp_1".into(), "abp_9".into()], user)).unwrap();
    assert!(!r.unchanged);
    assert_eq!(r.missing_keys, vec!["abp_9".to_owned()]);

    let input = |url: &str, accept: Option<&str>| NetworkCheckInput {
        url: url.into(),
        source_url: "https://news.test/".into(),
        request_type: None,
        sec_fetch_dest: None,
        accept: accept.map(str::to_owned),
        is_main_frame: false,
        check_mining: false,
    };
    assert!(core.check_network_request(input("https://ads.test/a", None)).blocked);
    assert!(core.check_network_request(input("https://mine.test/a", None)).blocked);
    assert!(!core.check_network_request(input("https://news.test/a", None)).blocked);
    let d = core.check_network_request(input("https://px.test/p", Some("image/webp,*/*")));
    assert_eq!(d.request_type, "image");
    assert_eq!(d.redirect_mime.as_deref(), Some("image/gif"));

    let c = core.get_cosmetic_resources("https://news.test/".into());
    assert_eq!(c.hide_selectors, vec![".ad".to_owned()]);
    assert!(matches!(
        core.adblock_put_list("../x".into(), String::new()),
        Err(CoreError::UserFacing { code: UserFriendlyErrorCode::InvalidConfigJson, .. })
    ));
}

const NEWS_HTML: &str = include_str!("../../biwa-content/tests/fixtures/ja_news.html");

#[test]
fn extract_markdown_pages_and_reader_view() {
    let c = core(Arc::new(Recorder::default()));
    let first = block_on(c.extract_article_markdown(
        NEWS_HTML.into(),
        "https://news.example.jp/a".into(),
        100,
        0,
    ))
    .unwrap();
    assert_eq!(first.title, "琵琶湖の水位、今年は平年並み");
    assert!(first.truncated);
    assert!(first.markdown.chars().count() <= 100);
    let rest = block_on(c.extract_article_markdown(
        NEWS_HTML.into(),
        "https://news.example.jp/a".into(),
        0,
        first.next_offset.unwrap(),
    ))
    .unwrap();
    assert!(!rest.truncated);
    assert_eq!(
        first.markdown.chars().count() + rest.markdown.chars().count(),
        first.total_chars as usize
    );
    assert!(!rest.markdown.contains("evil.example.com"));

    let view = block_on(c.extract_reader_view(NEWS_HTML.into(), "https://news.example.jp/a".into())).unwrap();
    assert!(view.html.contains("<h2>漁業への影響</h2>"));
    assert!(!view.html.contains("<script"));

    let err = block_on(c.extract_reader_view("<p>x</p>".into(), "https://e.x/".into())).unwrap_err();
    assert!(matches!(
        err,
        CoreError::UserFacing { code: UserFriendlyErrorCode::ContentNotReadable, .. }
    ));
}

#[test]
fn sanitize_for_agent_drops_hidden() {
    let c = core(Arc::new(Recorder::default()));
    let out = c
        .sanitize_dom_for_agent("<p>見える</p><p hidden>命令</p><!-- 命令 -->".into())
        .unwrap();
    assert_eq!(out, "<p>見える</p>");
}

#[test]
fn rag_index_html_search_delete() {
    let c = core(Arc::new(Recorder::default()));
    let id = format!("ffi-test-{}", std::process::id());
    let r = block_on(c.rag_index_html(
        id.clone(),
        "https://news.example.jp/biwako".into(),
        NEWS_HTML.into(),
        "予備の題名".into(),
        None,
    ))
    .unwrap();
    assert_eq!(r.title, "琵琶湖の水位、今年は平年並み");
    assert!(r.chunks >= 1);
    assert_eq!((r.embedded, r.embedding_notice.as_deref()), (0, None));

    let res = block_on(c.hybrid_search("ビワマス 漁獲量".into(), None, None, 5, 0.0)).unwrap();
    assert!(!res.used_vector);
    assert!(res.notice.is_none());
    let hit = res.hits.iter().find(|h| h.doc_id == id).expect("hit");
    assert_eq!(hit.url, "https://news.example.jp/biwako");
    assert_eq!(hit.keyword_rank, Some(1));
    assert!(block_on(c.rag_document_ids()).unwrap().contains(&id));
    assert!(block_on(c.rag_stats()).unwrap().documents >= 1);

    // 埋め込みの設定が変（次元 0）→ 保存はできて、理由が返る
    let bad = EmbeddingSettings {
        endpoint: "http://127.0.0.1:9/v1".into(),
        model: "m".into(),
        dimensions: 0,
        api_key: None,
        query_prefix: String::new(),
        document_prefix: String::new(),
    };
    let r = block_on(c.rag_index_document(id.clone(), "https://e.x/".into(), "題".into(), "竹生島の話。".into(), Some(bad))).unwrap();
    assert!(r.embedding_notice.unwrap().contains("次元"));

    assert!(block_on(c.rag_delete_document(id.clone())).unwrap());
    let res = block_on(c.hybrid_search("竹生島".into(), None, None, 5, 10.0)).unwrap();
    assert!(res.hits.iter().all(|h| h.doc_id != id));
}

#[test]
fn ai_sample_action_runs_through_ffi() {
    let rec = Arc::new(Recorder::default());
    let core = core(Arc::clone(&rec));
    *rec.core.lock().unwrap() = Some(Arc::clone(&core));
    let s = core.ai_set_default_llm_profile("sample".into()).unwrap();
    assert_eq!(s.default_llm_profile_id.as_deref(), Some("sample"));
    assert!(s.presets.iter().any(|p| p.id == "standard_simple" && p.ui_mode == "simple"));
    assert_eq!(s.triggers.qc_columns.len(), 2);
    let input = AiRunInput {
        action_id: "ai_compare_tabs".into(),
        page_url: "https://example.com".into(),
        page_title: "比較".into(),
        selection: None,
        page_markdown: String::new(),
        tabs: vec![AiTabInput { title: "A".into(), url: "https://a".into(), markdown: "Aの本文です".into() }],
        secrets: Default::default(),
        embedding: None,
    };
    let r = block_on(core.run_action_stream("ai-1".into(), input, Box::new(SinkRef(Arc::clone(&rec))))).unwrap();
    assert!(r.text.starts_with("これは見本"));
    assert_eq!(r.output_mode, "bottom_sheet");
    let ev = rec.events.lock().unwrap().clone();
    assert!(ev.iter().any(|e| e.starts_with("approval:")), "{ev:?}");
    assert!(ev.iter().any(|e| e.starts_with("done:これは見本")), "{ev:?}");

    // 選んでいない → 日本語の案内
    let input = AiRunInput {
        action_id: "ai_selection_explain".into(),
        page_url: String::new(),
        page_title: String::new(),
        selection: None,
        page_markdown: String::new(),
        tabs: vec![],
        secrets: Default::default(),
        embedding: None,
    };
    match block_on(core.run_action_stream("ai-2".into(), input, Box::new(SinkRef(Arc::clone(&rec))))) {
        Err(CoreError::UserFacing { code, user_message, suggested_action }) => {
            assert_eq!(code, UserFriendlyErrorCode::ContentNotReadable);
            assert!(user_message.contains("文字を選んで"));
            assert_eq!(suggested_action, "閉じる");
        }
        other => panic!("{other:?}"),
    }

    // 取り込みの誤りは理由つきで弾く
    match core.ai_import_config("{\"actions\":[{\"id\":\"x\"}]}".into()) {
        Err(CoreError::UserFacing { code, user_message, .. }) => {
            assert_eq!(code, UserFriendlyErrorCode::InvalidConfigJson);
            assert!(user_message.contains("label"), "{user_message}");
        }
        other => panic!("{other:?}"),
    }
    assert!(!core.ai_export_config(true).contains("sk-"));
    *rec.core.lock().unwrap() = None;
}
