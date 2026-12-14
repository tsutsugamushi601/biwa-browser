// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! BiwaRustCore の JNI の手書きの部分（決まった形の部分は core_gen.rs が作る）。
//!
//! - 作る・捨てる: `create` は `Arc<BiwaRustCore>` を番号（jlong）にして返す。Kotlin の BiwaRustCore が
//!   片付けられたら `free` が1回だけ呼ばれる（NativeCleaner）。
//! - 待ち合わせ（suspend fun）: Kotlin は裏のスレッド（Dispatchers.IO）で JNI を呼び、Rust はその場で
//!   共有の tokio ランタイムに作業を渡して終わりを待つ（`run_call`）。取り消しは呼び出しの番号（i64）で
//!   `cancel_call` を呼ぶ。Rust から Kotlin の続き（Continuation）を呼び戻す形より、スレッドを1本
//!   止めるだけ単純で、取り消しの行き違いも起きにくい。
//! - 少しずつ届く結果（AI の文章）: `JavaSink` が Kotlin の StreamEventSink を GlobalRef で持ち、
//!   文字は 16ms ごとにまとめて渡す（1文字ずつ JNI を往復させない）。呼ぶたびに with_local_frame で
//!   ローカル参照を片付ける。

use std::collections::HashMap;
use std::future::Future;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use flatbuffers::FlatBufferBuilder;
use jni::objects::{Global, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jint, jlong};
use jni::{Env, JavaVM, jni_sig, jni_str};
use tokio_util::sync::CancellationToken;

use super::core_gen::{dec_grid_rows, dec_pairs, enc_AiApprovalRequest, enc_grid_rows};
use super::fail::{Fail, Res};
use super::fb;
use super::handle::release;
use super::text::string;
use crate::error::{CallbackError, CoreError, UserFriendlyErrorCode};
use crate::logging::NativeLogSink;
use crate::{AgentActionRisk, AiApprovalRequest, BiwaRustCore, StreamEventSink};

// ---- FlatBuffers の小物 ----

pub(super) fn missing(what: &str) -> Fail {
    Fail::State(format!("missing field: {what}"))
}

/// 受け取ったバイト列を表として読む（壊れていれば失敗にする）。
pub(super) fn root<'a, T>(data: &'a [u8]) -> Res<T::Inner>
where
    T: 'a + flatbuffers::Follow<'a> + flatbuffers::Verifiable,
{
    flatbuffers::root::<T>(data).map_err(|e| Fail::State(format!("bad flatbuffer: {e}")))
}

pub(super) fn dec_floats(data: &[u8]) -> Res<Vec<f32>> {
    let t = root::<fb::FloatList>(data)?;
    Ok(t.items().map(|v| v.iter().collect()).unwrap_or_default())
}

// 表（Vec<Vec<String>>）を受け渡す関数が出たときに生成コードが使う
#[allow(dead_code)]
pub(super) fn dec_grid(data: &[u8]) -> Res<Vec<Vec<String>>> {
    if data.is_empty() {
        return Ok(Vec::new());
    }
    let t = root::<fb::StringGrid>(data)?;
    Ok(t.rows().map(dec_grid_rows).unwrap_or_default())
}

// 表（Vec<Vec<String>>）を受け渡す関数が出たときに生成コードが使う
#[allow(dead_code)]
pub(super) fn enc_grid(v: &[Vec<String>]) -> Vec<u8> {
    let mut b = FlatBufferBuilder::new();
    let rows = enc_grid_rows(&mut b, v);
    let root = fb::StringGrid::create(&mut b, &fb::StringGridArgs { rows: Some(rows) });
    b.finish(root, None);
    b.finished_data().to_vec()
}

pub(super) fn dec_map(data: &[u8]) -> Res<HashMap<String, String>> {
    if data.is_empty() {
        return Ok(HashMap::new());
    }
    let t = root::<fb::TextMap>(data)?;
    Ok(t.items().map(dec_pairs).unwrap_or_default())
}

// ---- 作る・捨てる ----

pub(super) fn create<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    data_dir: JString<'local>,
    cache_dir: JString<'local>,
) -> Res<jlong> {
    let data_dir = string(env, &data_dir)?;
    let cache_dir = string(env, &cache_dir)?;
    let core = BiwaRustCore::new(data_dir, cache_dir, Box::new(LogcatSink))?;
    Ok(Arc::into_raw(core) as jlong)
}

pub(super) fn free<'local>(_env: &mut Env<'local>, _c: JClass<'local>, handle: jlong) -> Res<()> {
    // SAFETY: Kotlin の BiwaRustCore が片付けのときに1回だけ呼ぶ（create の Arc::into_raw と対）。
    unsafe { release::<BiwaRustCore>(handle) };
    Ok(())
}

// ---- 待ち合わせと取り消し ----

fn calls() -> &'static Mutex<HashMap<jlong, CancellationToken>> {
    static CALLS: OnceLock<Mutex<HashMap<jlong, CancellationToken>>> = OnceLock::new();
    CALLS.get_or_init(Default::default)
}

struct CallGuard(jlong);

impl Drop for CallGuard {
    fn drop(&mut self) {
        calls().lock().unwrap_or_else(|p| p.into_inner()).remove(&self.0);
    }
}

/// 呼び出し元（Kotlin の裏のスレッド）で `fut` の終わりを待つ。`cancel_call(call_id)` で取り消せる。
pub(super) fn run_call<T>(call_id: jlong, fut: impl Future<Output = Result<T, CoreError>>) -> Result<T, CoreError> {
    if tokio::runtime::Handle::try_current().is_ok() {
        // ランタイムのスレッドで待つと止まる（コールバックの中から呼んだ等）。
        return Err(CoreError::internal("core call from a runtime thread"));
    }
    let token = calls()
        .lock()
        .unwrap_or_else(|p| p.into_inner())
        .entry(call_id)
        .or_default()
        .clone();
    let _guard = CallGuard(call_id);
    if token.is_cancelled() {
        return Err(CoreError::Cancelled);
    }
    crate::runtime().block_on(async move {
        tokio::select! {
            biased;
            _ = token.cancelled() => Err(CoreError::Cancelled),
            r = fut => r,
        }
    })
}

/// 先に届いた取り消しの印を置いておける数。走らずに終わった呼び出しの印がたまり続けないように。
const MAX_CALL_MARKS: usize = 256;

/// 取り消し。呼び出しより先に届いても効くように、無ければ取り消し済みの印を置く。
pub(super) fn cancel_call<'local>(_env: &mut Env<'local>, _c: JClass<'local>, call_id: jlong) -> Res<()> {
    let mut calls = calls().lock().unwrap_or_else(|p| p.into_inner());
    if calls.len() >= MAX_CALL_MARKS && !calls.contains_key(&call_id) {
        // 取り消し済みの印は、走っている呼び出しが既に札を握っているので消しても困らない。
        calls.retain(|_, t| !t.is_cancelled());
    }
    calls.entry(call_id).or_default().cancel();
    Ok(())
}

// ---- 少しずつ届く結果 ----

static SINK_BRIDGE: OnceLock<Global<JClass<'static>>> = OnceLock::new();

/// JNI_OnLoad が `org.biwa.core.ffi.SinkBridge` を覚えておく。
pub(super) fn remember_sink_bridge(class: Global<JClass<'static>>) {
    let _ = SINK_BRIDGE.set(class);
}

const KIND_TOKEN: jint = 0;
const KIND_TOOL_CALL: jint = 1;
const KIND_COMPLETE: jint = 2;
const KIND_STATUS: jint = 3;
const KIND_APPROVAL: jint = 4;
const KIND_ERROR: jint = 5;

/// 文字をまとめる間隔（1フレームほど）。
const BATCH: Duration = Duration::from_millis(16);

pub(super) struct JavaSink {
    inner: Arc<SinkInner>,
}

struct SinkInner {
    sink: Global<JObject<'static>>,
    /// Kotlin へ渡す順番を守る（まとめた文字の渡しが追い越さないように）。
    deliver: Mutex<()>,
    buf: Mutex<TokenBuf>,
}

#[derive(Default)]
struct TokenBuf {
    task_id: String,
    text: String,
    last: Option<Instant>,
    scheduled: bool,
}

impl JavaSink {
    pub(super) fn new(env: &mut Env<'_>, obj: &JObject<'_>) -> Res<Self> {
        if obj.is_null() {
            return Err(Fail::State("stream sink is null".into()));
        }
        let sink = env.new_global_ref(obj)?;
        Ok(Self {
            inner: Arc::new(SinkInner {
                sink,
                deliver: Mutex::new(()),
                buf: Mutex::new(TokenBuf::default()),
            }),
        })
    }
}

impl SinkInner {
    fn flush(&self) -> Result<(), CallbackError> {
        let _order = self.deliver.lock().unwrap_or_else(|p| p.into_inner());
        self.flush_locked()
    }

    /// たまった文字を渡してから、文字以外の知らせを渡す。間に裏の flush が割り込まないよう
    /// `deliver` を握ったまま両方を行う。
    fn send(
        &self,
        kind: jint,
        task_id: &str,
        a: Option<&str>,
        b: Option<&str>,
        n: jint,
        data: Option<&[u8]>,
    ) -> Result<(), CallbackError> {
        let _order = self.deliver.lock().unwrap_or_else(|p| p.into_inner());
        self.flush_locked()?;
        self.call(kind, task_id, a, b, n, data)
    }

    /// `deliver` を握った状態で呼ぶ。
    fn flush_locked(&self) -> Result<(), CallbackError> {
        let (task_id, text) = {
            let mut b = self.buf.lock().unwrap_or_else(|p| p.into_inner());
            b.scheduled = false;
            b.last = Some(Instant::now());
            (b.task_id.clone(), std::mem::take(&mut b.text))
        };
        if text.is_empty() {
            return Ok(());
        }
        self.call(KIND_TOKEN, &task_id, Some(&text), None, 0, None)
    }

    fn push(self: &Arc<Self>, task_id: String, delta: String) -> Result<(), CallbackError> {
        let other_task = {
            let b = self.buf.lock().unwrap_or_else(|p| p.into_inner());
            b.task_id != task_id && !b.text.is_empty()
        };
        if other_task {
            self.flush()?;
        }
        let (now, schedule) = {
            let mut b = self.buf.lock().unwrap_or_else(|p| p.into_inner());
            b.task_id = task_id;
            b.text.push_str(&delta);
            if b.last.is_none_or(|t| t.elapsed() >= BATCH) {
                (true, false)
            } else if !b.scheduled {
                b.scheduled = true;
                (false, true)
            } else {
                (false, false)
            }
        };
        if now {
            return self.flush();
        }
        if schedule {
            match tokio::runtime::Handle::try_current() {
                Ok(h) => {
                    let me = Arc::clone(self);
                    h.spawn(async move {
                        tokio::time::sleep(BATCH).await;
                        let _ = me.flush();
                    });
                }
                Err(_) => return self.flush(),
            }
        }
        Ok(())
    }

    /// Kotlin の `SinkBridge.dispatch(sink, kind, taskId, a, b, n, data)` を呼ぶ。
    fn call(
        &self,
        kind: jint,
        task_id: &str,
        a: Option<&str>,
        b: Option<&str>,
        n: jint,
        data: Option<&[u8]>,
    ) -> Result<(), CallbackError> {
        let Some(class) = SINK_BRIDGE.get() else {
            return Err(CallbackError::Failed { reason: "SinkBridge is not registered".into() });
        };
        let vm = JavaVM::singleton().map_err(|e| CallbackError::Failed { reason: e.to_string() })?;
        let res = vm.attach_current_thread(|env| -> jni::errors::Result<()> {
            env.with_local_frame(8, |env| -> jni::errors::Result<()> {
                let task_id = env.new_string(task_id)?;
                let a = match a {
                    Some(s) => env.new_string(s)?,
                    None => JString::default(),
                };
                let b = match b {
                    Some(s) => env.new_string(s)?,
                    None => JString::default(),
                };
                let data = match data {
                    Some(d) => env.byte_array_from_slice(d)?,
                    None => JByteArray::default(),
                };
                let r = env.call_static_method(
                    class,
                    jni_str!("dispatch"),
                    jni_sig!("(Ljava/lang/Object;ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;I[B)V"),
                    &[
                        JValue::Object(self.sink.as_obj()),
                        JValue::Int(kind),
                        JValue::Object(&task_id),
                        JValue::Object(&a),
                        JValue::Object(&b),
                        JValue::Int(n),
                        JValue::Object(&data),
                    ],
                );
                if r.is_err() && env.exception_check() {
                    // 受け口（画面側）の失敗は Rust の作業を止める理由にしない。記録して捨てる。
                    env.exception_describe();
                    env.exception_clear();
                    return Ok(());
                }
                r.map(|_| ())
            })
        });
        res.map_err(|e| {
            tracing::warn!("stream sink call failed: {e}");
            CallbackError::Failed { reason: e.to_string() }
        })
    }
}

fn risk_bytes(risk: &AgentActionRisk) -> Vec<u8> {
    let mut b = FlatBufferBuilder::new();
    let (kind, reason, origin) = match risk {
        AgentActionRisk::SafeAuto => (0, None, None),
        AgentActionRisk::RequiresHumanApproval { reason, target_origin } => (1, Some(reason), Some(target_origin)),
        AgentActionRisk::BlockedPolicyViolation { reason } => (2, Some(reason), None),
    };
    let reason = reason.map(|s| b.create_string(s));
    let target_origin = origin.map(|s| b.create_string(s));
    let root = fb::AgentActionRisk::create(&mut b, &fb::AgentActionRiskArgs { kind, reason, target_origin });
    b.finish(root, None);
    b.finished_data().to_vec()
}

fn approval_bytes(req: &AiApprovalRequest) -> Vec<u8> {
    let mut b = FlatBufferBuilder::new();
    let root = enc_AiApprovalRequest(&mut b, req);
    b.finish(root, None);
    b.finished_data().to_vec()
}

impl StreamEventSink for JavaSink {
    fn on_token(&self, task_id: String, delta: String) -> Result<(), CallbackError> {
        self.inner.push(task_id, delta)
    }

    fn on_tool_call(&self, task_id: String, tool_name: String, risk: AgentActionRisk) -> Result<(), CallbackError> {
        self.inner.send(KIND_TOOL_CALL, &task_id, Some(&tool_name), None, 0, Some(&risk_bytes(&risk)))
    }

    fn on_complete(&self, task_id: String, final_text: String) -> Result<(), CallbackError> {
        self.inner.send(KIND_COMPLETE, &task_id, Some(&final_text), None, 0, None)
    }

    fn on_status(&self, task_id: String, text: String) -> Result<(), CallbackError> {
        self.inner.send(KIND_STATUS, &task_id, Some(&text), None, 0, None)
    }

    fn on_approval_request(&self, task_id: String, request: AiApprovalRequest) -> Result<(), CallbackError> {
        self.inner.send(KIND_APPROVAL, &task_id, None, None, 0, Some(&approval_bytes(&request)))
    }

    fn on_error(
        &self,
        task_id: String,
        code: UserFriendlyErrorCode,
        message: String,
        suggested_action: String,
    ) -> Result<(), CallbackError> {
        let code = super::fail::code_index(code);
        self.inner.send(KIND_ERROR, &task_id, Some(&message), Some(&suggested_action), code, None)
    }
}

// ---- Rust のログ → logcat ----

struct LogcatSink;

impl NativeLogSink for LogcatSink {
    fn on_log(&self, level: String, target: String, message: String) -> Result<(), CallbackError> {
        // logcat の優先度（Android の android_LogPriority）
        let prio = match level.as_str() {
            "ERROR" => 6,
            "WARN" => 5,
            "INFO" => 4,
            // DEBUG 以下は出さない（前の Kotlin の LogcatSink と同じ）
            _ => return Ok(()),
        };
        write_log(prio, &format!("[{target}] {message}"));
        Ok(())
    }
}

#[cfg(target_os = "android")]
fn write_log(prio: i32, text: &str) {
    use std::ffi::{CString, c_char, c_int};
    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }
    let text = CString::new(text.replace('\0', " ")).unwrap_or_default();
    // SAFETY: どちらも NUL で終わる文字列で、呼んでいる間は生きている。
    unsafe {
        __android_log_write(prio, c"BiwaCore".as_ptr(), text.as_ptr());
    }
}

#[cfg(not(target_os = "android"))]
fn write_log(_prio: i32, _text: &str) {}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::adblock::FilterListInfo;
    use crate::ai::AiTriggerLayout;
    use crate::bridge::core_gen::{dec_AiTriggerLayout, dec_FilterListInfo, enc_AiTriggerLayout, enc_FilterListInfo};

    #[test]
    fn optional_numbers_survive_the_round_trip() {
        for expires in [None, Some(0), Some(48)] {
            let v = FilterListInfo {
                key: "k".into(),
                url: None,
                title: Some(String::new()),
                homepage: Some("https://example.com".into()),
                expires_hours: expires,
                last_modified: None,
                fetched_at_ms: u64::MAX,
                bytes: 3,
                changed: true,
            };
            let mut b = FlatBufferBuilder::new();
            let o = enc_FilterListInfo(&mut b, &v);
            b.finish(o, None);
            let back = dec_FilterListInfo(root::<fb::FilterListInfo>(b.finished_data()).unwrap()).unwrap();
            assert_eq!(back.expires_hours, expires);
            assert_eq!(back.url, None);
            assert_eq!(back.title.as_deref(), Some(""));
            assert_eq!(back.fetched_at_ms, u64::MAX);
            assert!(back.changed);
        }
    }

    #[test]
    fn nested_lists_and_maps_survive_the_round_trip() {
        let v = AiTriggerLayout {
            qc_columns: vec![vec!["a".into(), "b".into()], vec![], vec!["c".into()]],
            button_tap: Some("summarize".into()),
            button_long_press: None,
            button_swipes: [("up".to_owned(), "translate".to_owned())].into_iter().collect(),
        };
        let mut b = FlatBufferBuilder::new();
        let o = enc_AiTriggerLayout(&mut b, &v);
        b.finish(o, None);
        let back = dec_AiTriggerLayout(root::<fb::AiTriggerLayout>(b.finished_data()).unwrap()).unwrap();
        assert_eq!(back.qc_columns, v.qc_columns);
        assert_eq!(back.button_tap, v.button_tap);
        assert_eq!(back.button_long_press, None);
        assert_eq!(back.button_swipes, v.button_swipes);
    }

    #[test]
    fn a_cancelled_call_stops_waiting() {
        // 呼ぶ前に届いた取り消しも効く
        calls().lock().unwrap().entry(-7).or_default().cancel();
        let r = run_call(-7, async {
            tokio::time::sleep(Duration::from_secs(30)).await;
            Ok(1)
        });
        assert!(matches!(r, Err(CoreError::Cancelled)));
        // 終わったら印は消える
        assert!(!calls().lock().unwrap().contains_key(&-7));
    }

    #[test]
    fn a_running_call_can_be_cancelled_from_another_thread() {
        let t = std::thread::spawn(|| {
            run_call(-8, async {
                tokio::time::sleep(Duration::from_secs(30)).await;
                Ok(1)
            })
        });
        std::thread::sleep(Duration::from_millis(100));
        calls().lock().unwrap().entry(-8).or_default().cancel();
        assert!(matches!(t.join().unwrap(), Err(CoreError::Cancelled)));
    }
}
