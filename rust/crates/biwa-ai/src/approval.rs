// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 送る前の確認（許可 / 今回だけ許可 / キャンセル）。
//!
//! Rust は確認の依頼を出して待ち、Kotlin がダイアログで聞いた答えを `resolve` で返す。
//! 「許可」は記録して、次から同じ操作（アクション・送り先が同じ）では聞かない。

use std::collections::{BTreeSet, HashMap};
use std::path::PathBuf;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};

use tokio::sync::oneshot;
use tokio_util::sync::CancellationToken;

use crate::config::Risk;
use crate::error::AiError;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ApprovalRequest {
    pub request_id: String,
    pub action_id: String,
    /// 見出し（アクションの名前）。
    pub title: String,
    /// 何をするか（短い日本語）。
    pub message: String,
    /// 送り先（ホスト名と種類）。
    pub target: String,
    /// 送る中身の下見。
    pub details: String,
    pub risk: Risk,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    /// 許可（次から聞かない）。
    Allow,
    AllowOnce,
    Cancel,
}

pub struct Approvals {
    next: AtomicU64,
    pending: Mutex<HashMap<String, oneshot::Sender<Decision>>>,
    grants: Mutex<BTreeSet<String>>,
    grants_path: PathBuf,
}

impl Approvals {
    pub fn open(grants_path: PathBuf) -> Self {
        let grants = std::fs::read_to_string(&grants_path)
            .ok()
            .and_then(|s| serde_json::from_str::<BTreeSet<String>>(&s).ok())
            .unwrap_or_default();
        Self {
            next: AtomicU64::new(1),
            pending: Mutex::new(HashMap::new()),
            grants: Mutex::new(grants),
            grants_path,
        }
    }

    pub fn granted(&self, key: &str) -> bool {
        self.grants.lock().unwrap_or_else(|p| p.into_inner()).contains(key)
    }

    fn grant(&self, key: &str) {
        let mut g = self.grants.lock().unwrap_or_else(|p| p.into_inner());
        if g.insert(key.to_owned()) {
            self.save(&g);
        }
    }

    pub fn clear_grants(&self) {
        let mut g = self.grants.lock().unwrap_or_else(|p| p.into_inner());
        g.clear();
        self.save(&g);
    }

    pub fn grant_count(&self) -> usize {
        self.grants.lock().unwrap_or_else(|p| p.into_inner()).len()
    }

    fn save(&self, g: &BTreeSet<String>) {
        let json = serde_json::to_string(g).unwrap_or_else(|_| "[]".into());
        if let Err(e) = crate::store::write_atomic(&self.grants_path, json.as_bytes()) {
            tracing::warn!("grants save failed: {e}");
        }
    }

    /// 確認を出して答えを待つ。`grant_key` が許可済みなら聞かずに通す。
    /// `show` で Kotlin へ依頼を渡す。キャンセル・取り消しは `AiError::Cancelled`。
    pub async fn ask(
        &self,
        grant_key: &str,
        req: ApprovalRequest,
        cancel: &CancellationToken,
        show: impl FnOnce(&ApprovalRequest) -> bool,
    ) -> Result<(), AiError> {
        if self.granted(grant_key) {
            return Ok(());
        }
        self.ask_inner(Some(grant_key), req, cancel, show).await
    }

    /// 毎回聞く確認（エージェントの危ない操作用）。「許可」も今回だけとして扱い、記録しない。
    pub async fn ask_once(
        &self,
        req: ApprovalRequest,
        cancel: &CancellationToken,
        show: impl FnOnce(&ApprovalRequest) -> bool,
    ) -> Result<(), AiError> {
        self.ask_inner(None, req, cancel, show).await
    }

    async fn ask_inner(
        &self,
        grant_key: Option<&str>,
        mut req: ApprovalRequest,
        cancel: &CancellationToken,
        show: impl FnOnce(&ApprovalRequest) -> bool,
    ) -> Result<(), AiError> {
        let id = format!("approval-{}", self.next.fetch_add(1, Ordering::Relaxed));
        req.request_id = id.clone();
        let (tx, rx) = oneshot::channel();
        self.pending.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), tx);
        // 途中で打ち切られても（Future が捨てられても）待ちの記録を残さない
        let _guard = PendingGuard { approvals: self, id: &id };
        // 画面へ渡せなければ答えは来ないので、その場で取り消し
        if !show(&req) {
            return Err(AiError::Cancelled);
        }
        let decision = tokio::select! {
            biased;
            _ = cancel.cancelled() => None,
            d = rx => d.ok(),
        };
        match decision {
            Some(Decision::Allow) => {
                if let Some(k) = grant_key {
                    self.grant(k);
                }
                Ok(())
            }
            Some(Decision::AllowOnce) => Ok(()),
            Some(Decision::Cancel) | None => Err(AiError::Cancelled),
        }
    }

    /// Kotlin から答えを返す。待っている依頼があれば true。
    pub fn resolve(&self, request_id: &str, d: Decision) -> bool {
        let tx = self.pending.lock().unwrap_or_else(|p| p.into_inner()).remove(request_id);
        tx.is_some_and(|tx| tx.send(d).is_ok())
    }
}

/// 確認待ちの記録を、終わり方によらず消す。
struct PendingGuard<'a> {
    approvals: &'a Approvals,
    id: &'a str,
}

impl Drop for PendingGuard<'_> {
    fn drop(&mut self) {
        self.approvals.pending.lock().unwrap_or_else(|p| p.into_inner()).remove(self.id);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn req() -> ApprovalRequest {
        ApprovalRequest {
            request_id: String::new(),
            action_id: "a".into(),
            title: "t".into(),
            message: "m".into(),
            target: "x".into(),
            details: String::new(),
            risk: Risk::ReadOnly,
        }
    }

    fn pending_len(a: &Approvals) -> usize {
        a.pending.lock().unwrap().len()
    }

    #[tokio::test]
    async fn unreachable_screen_cancels_at_once_and_leaves_nothing() {
        let a = Approvals::open(std::env::temp_dir().join("biwa-ai-approval-test-none.json"));
        let r = a.ask("k1", req(), &CancellationToken::new(), |_| false).await;
        assert!(matches!(r, Err(AiError::Cancelled)));
        assert_eq!(pending_len(&a), 0);
    }

    #[tokio::test]
    async fn dropped_wait_leaves_nothing() {
        let a = Approvals::open(std::env::temp_dir().join("biwa-ai-approval-test-drop.json"));
        let cancel = CancellationToken::new();
        {
            let fut = a.ask("k2", req(), &cancel, |_| true);
            // 一度だけ進めて（確認を出して待ちに入る）、そのまま捨てる
            let mut fut = Box::pin(fut);
            assert!(futures_util::poll!(&mut fut).is_pending());
            assert_eq!(pending_len(&a), 1);
        }
        assert_eq!(pending_len(&a), 0);
    }
}
