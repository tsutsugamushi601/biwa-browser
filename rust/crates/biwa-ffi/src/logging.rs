// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! Rust の tracing ログを Kotlin の NativeLogSink（logcat など）へ転送する。

use std::fmt::Write as _;
use std::sync::{Arc, OnceLock, RwLock};

use tracing::field::{Field, Visit};
use tracing::{Event, Level, Subscriber};
use tracing_subscriber::filter::Targets;
use tracing_subscriber::layer::{Context, Layer, SubscriberExt};

use crate::error::CallbackError;

/// Kotlin 側で実装するログの受け口。
#[uniffi::export(callback_interface)]
pub trait NativeLogSink: Send + Sync {
    fn on_log(&self, level: String, target: String, message: String) -> Result<(), CallbackError>;
}

static SINK: RwLock<Option<Arc<dyn NativeLogSink>>> = RwLock::new(None);
static INSTALLED: OnceLock<()> = OnceLock::new();

/// 受け口を差し替える（2回目以降の初期化では新しい受け口に替わる）。
pub fn install(sink: Box<dyn NativeLogSink>) {
    if let Ok(mut slot) = SINK.write() {
        *slot = Some(Arc::from(sink));
    }
    INSTALLED.get_or_init(|| {
        let filter = Targets::new()
            .with_default(Level::WARN)
            .with_target("biwa_core", Level::DEBUG)
            .with_target("biwa_net", Level::DEBUG);
        let subscriber = tracing_subscriber::registry().with(SinkLayer.with_filter(filter));
        // 既にほかの購読者が登録されていたら（テストなど）そちらを優先する。
        let _ = tracing::subscriber::set_global_default(subscriber);
    });
}

struct SinkLayer;

impl<S: Subscriber> Layer<S> for SinkLayer {
    fn on_event(&self, event: &Event<'_>, _ctx: Context<'_, S>) {
        let sink = match SINK.read() {
            Ok(slot) => match slot.as_ref() {
                Some(s) => Arc::clone(s),
                None => return,
            },
            Err(_) => return,
        };
        let mut visitor = MessageVisitor::default();
        event.record(&mut visitor);
        let meta = event.metadata();
        // 受け口の失敗はどうにもできないので捨てる（ここでログを出すと無限に回る）。
        let _ = sink.on_log(
            meta.level().to_string(),
            meta.target().to_string(),
            visitor.text,
        );
    }
}

#[derive(Default)]
struct MessageVisitor {
    text: String,
}

impl Visit for MessageVisitor {
    fn record_debug(&mut self, field: &Field, value: &dyn std::fmt::Debug) {
        if field.name() == "message" {
            let _ = write!(self.text, "{value:?}");
        } else {
            if !self.text.is_empty() {
                self.text.push(' ');
            }
            let _ = write!(self.text, "{}={value:?}", field.name());
        }
    }

    fn record_str(&mut self, field: &Field, value: &str) {
        if field.name() == "message" {
            self.text.push_str(value);
        } else {
            self.record_debug(field, &value);
        }
    }
}
