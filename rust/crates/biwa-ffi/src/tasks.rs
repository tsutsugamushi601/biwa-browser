// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 作業の取り消し管理。
//!
//! 取り消しは2通り:
//! - `cancel_task(task_id)`: 登録済みの CancellationToken を止める。
//! - Kotlin のコルーチンの取り消し: UniFFI が Rust の Future を捨てるので、
//!   [`TaskGuard`] と [`AbortOnDrop`] の drop で中の作業も止める。

use std::collections::HashMap;
use std::future::Future;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use tokio::task::JoinHandle;
use tokio_util::sync::CancellationToken;

use crate::error::CoreError;
use crate::runtime;

#[derive(Default)]
pub struct TaskRegistry {
    next_gen: AtomicU64,
    active: Mutex<HashMap<String, (u64, CancellationToken)>>,
}

impl TaskRegistry {
    /// `task_id` を登録する。同じ ID が動いていたら、古いほうを取り消して置き換える。
    /// 呼び出し直後の cancel_task が空振りしないよう、作業をランタイムへ渡す前に呼ぶ。
    pub fn register(self: &Arc<Self>, task_id: &str) -> TaskGuard {
        let token = CancellationToken::new();
        let generation = self.next_gen.fetch_add(1, Ordering::Relaxed);
        let mut map = self.active.lock().unwrap_or_else(|p| p.into_inner());
        if let Some((_, old)) = map.insert(task_id.to_owned(), (generation, token.clone())) {
            old.cancel();
        }
        TaskGuard {
            registry: Arc::clone(self),
            task_id: task_id.to_owned(),
            generation,
            token,
        }
    }

    /// 取り消す。動いていた作業があれば true。
    pub fn cancel(&self, task_id: &str) -> bool {
        let map = self.active.lock().unwrap_or_else(|p| p.into_inner());
        match map.get(task_id) {
            Some((_, token)) => {
                token.cancel();
                true
            }
            None => false,
        }
    }

    pub fn active_count(&self) -> usize {
        self.active.lock().unwrap_or_else(|p| p.into_inner()).len()
    }
}

/// 作業1つ分の登録。drop で取り消し・登録解除する。
pub struct TaskGuard {
    registry: Arc<TaskRegistry>,
    task_id: String,
    generation: u64,
    token: CancellationToken,
}

impl TaskGuard {
    pub fn token(&self) -> CancellationToken {
        self.token.clone()
    }
}

impl Drop for TaskGuard {
    fn drop(&mut self) {
        self.token.cancel();
        let mut map = self
            .registry
            .active
            .lock()
            .unwrap_or_else(|p| p.into_inner());
        if map
            .get(&self.task_id)
            .is_some_and(|(g, _)| *g == self.generation)
        {
            map.remove(&self.task_id);
        }
    }
}

/// 共有ランタイムで動かし、呼び出し元の Future が捨てられたら中の作業も止める。
pub async fn run_on_runtime<F, T>(fut: F) -> Result<T, CoreError>
where
    F: Future<Output = Result<T, CoreError>> + Send + 'static,
    T: Send + 'static,
{
    let mut handle = AbortOnDrop(runtime().spawn(fut));
    match handle.await_inner().await {
        Ok(r) => r,
        Err(e) if e.is_cancelled() => Err(CoreError::Cancelled),
        Err(e) => Err(CoreError::internal(format!("task failed: {e}"))),
    }
}

struct AbortOnDrop<T>(JoinHandle<T>);

impl<T> AbortOnDrop<T> {
    async fn await_inner(&mut self) -> Result<T, tokio::task::JoinError> {
        (&mut self.0).await
    }
}

impl<T> Drop for AbortOnDrop<T> {
    fn drop(&mut self) {
        self.0.abort();
    }
}
