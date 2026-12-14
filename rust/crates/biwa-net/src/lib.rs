// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 共通 HTTP クライアント。
//!
//! TLS は rustls（暗号は aws-lc-rs）で、証明書は OS の検証器（rustls-platform-verifier）で確かめる。
//! Android では先に JNI から `rustls_platform_verifier::android::init_with_env` を呼んでおくこと
//! （biwa-ffi の `initPlatformVerifier` が行う）。

use std::time::{Duration, Instant};

pub mod guard;

/// アプリ全体で使う User-Agent（Rust 側から出す通信だけに付く。WebView の UA とは別）。
pub const USER_AGENT: &str = concat!("BiwaCore/", env!("CARGO_PKG_VERSION"));

#[derive(Debug, thiserror::Error)]
pub enum NetError {
    #[error("HTTP クライアントを作れませんでした: {0}")]
    Build(String),
    #[error("アドレスが正しくありません: {0}")]
    InvalidUrl(String),
    #[error("つながりませんでした: {0}")]
    Connect(String),
    #[error("安全な接続を確認できませんでした: {0}")]
    Tls(String),
    #[error("時間内に応答がありませんでした")]
    Timeout,
    #[error("サーバーがエラーを返しました（{0}）")]
    Status(u16),
    #[error("データが大きすぎます")]
    TooLarge,
    #[error("通信に失敗しました: {0}")]
    Other(String),
}

/// 接続確認の結果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProbeResult {
    pub status: u16,
    pub http_version: String,
    pub body_bytes: u64,
    pub elapsed_ms: u64,
}

/// 共通 HTTP クライアント。中身は `reqwest::Client`（内部で Arc 共有されるので clone は安い）。
#[derive(Clone)]
pub struct HttpClient {
    inner: reqwest::Client,
}

impl HttpClient {
    pub fn new() -> Result<Self, NetError> {
        // tls_backend_rustls(): aws-lc-rs の暗号 + OS の証明書検証 + ALPN(h2, http/1.1) を reqwest が組む。
        let inner = reqwest::Client::builder()
            .tls_backend_rustls()
            .user_agent(USER_AGENT)
            .connect_timeout(Duration::from_secs(15))
            // 全体の制限にすると長い AI の返事（流し読み）が途中で切れるので、「60 秒なにも届かない」で止める
            .read_timeout(Duration::from_secs(60))
            // https から http への転送は追わない（鍵や本文が平文で流れないように）
            // 名前を引いたら、メタデータなどの特別な番地を外す（guard.rs）
            .dns_resolver(guard::GuardedResolver)
            .redirect(reqwest::redirect::Policy::custom(|attempt| {
                let downgrade = attempt.previous().last().is_some_and(|u| u.scheme() == "https")
                    && attempt.url().scheme() != "https";
                // 外のサーバーから LAN・端末の中や特別な番地へ転送させない（SSRF）
                let ssrf = attempt.previous().last().and_then(|from| {
                    guard::redirect_problem(from, attempt.url())
                        .or_else(|| guard::redirect_resolves_inside(from, attempt.url()))
                });
                if downgrade {
                    attempt.error("https から http への転送は止めました")
                } else if let Some(why) = ssrf {
                    attempt.error(why)
                } else if attempt.previous().len() >= 10 {
                    attempt.error("転送が多すぎます")
                } else {
                    attempt.follow()
                }
            }))
            .build()
            .map_err(|e| NetError::Build(e.to_string()))?;
        Ok(Self { inner })
    }

    pub fn reqwest(&self) -> &reqwest::Client {
        &self.inner
    }

    /// `url` に GET を送り、状態・HTTP 版・本文の長さ・かかった時間を返す（本文は捨てる）。
    pub async fn probe(&self, url: &str) -> Result<ProbeResult, NetError> {
        let parsed = parse_http_url(url)?;
        let started = Instant::now();
        let resp = self.inner.get(parsed).send().await.map_err(classify)?;
        let status = resp.status().as_u16();
        let http_version = format!("{:?}", resp.version());
        let body = resp.bytes().await.map_err(classify)?;
        Ok(ProbeResult {
            status,
            http_version,
            body_bytes: body.len() as u64,
            elapsed_ms: started.elapsed().as_millis() as u64,
        })
    }
}

/// 条件付き GET の結果。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum FetchOutcome {
    /// 前回から変わっていない（304）。
    NotModified,
    Fetched {
        body: Vec<u8>,
        etag: Option<String>,
        last_modified: Option<String>,
    },
}

impl HttpClient {
    /// `url` を条件付き GET で取る（`etag`・`last_modified` は前回の応答のもの）。
    /// http/https だけ。本文が `max_bytes` を超えたら途中で止めてエラーにする。2xx 以外もエラー。
    pub async fn fetch_conditional(
        &self,
        url: &str,
        etag: Option<&str>,
        last_modified: Option<&str>,
        max_bytes: usize,
    ) -> Result<FetchOutcome, NetError> {
        use reqwest::header::{ETAG, IF_MODIFIED_SINCE, IF_NONE_MATCH, LAST_MODIFIED};

        let parsed = parse_http_url(url)?;
        let mut req = self.inner.get(parsed);
        if let Some(v) = etag {
            req = req.header(IF_NONE_MATCH, v);
        }
        if let Some(v) = last_modified {
            req = req.header(IF_MODIFIED_SINCE, v);
        }
        let mut resp = req.send().await.map_err(classify)?;
        let status = resp.status();
        if status == reqwest::StatusCode::NOT_MODIFIED {
            return Ok(FetchOutcome::NotModified);
        }
        if !status.is_success() {
            return Err(NetError::Status(status.as_u16()));
        }
        if resp.content_length().is_some_and(|n| n > max_bytes as u64) {
            return Err(NetError::TooLarge);
        }
        let header = |name| {
            resp.headers()
                .get(name)
                .and_then(|v: &reqwest::header::HeaderValue| v.to_str().ok())
                .map(str::to_owned)
        };
        let etag = header(ETAG);
        let last_modified = header(LAST_MODIFIED);
        let mut body = Vec::new();
        while let Some(chunk) = resp.chunk().await.map_err(classify)? {
            if body.len() + chunk.len() > max_bytes {
                return Err(NetError::TooLarge);
            }
            body.extend_from_slice(&chunk);
        }
        Ok(FetchOutcome::Fetched {
            body,
            etag,
            last_modified,
        })
    }
}

impl HttpClient {
    /// JSON を POST して JSON の応答を受け取る（AI・埋め込みの API 用）。`bearer` は
    /// `Authorization: Bearer` に付ける鍵（ログには出さない）。2xx 以外は `Status`。
    pub async fn post_json(
        &self,
        url: &str,
        bearer: Option<&str>,
        body: &serde_json::Value,
        max_bytes: usize,
    ) -> Result<serde_json::Value, NetError> {
        let parsed = parse_http_url(url)?;
        // URL に書いた利用者名・パスワードはログや画面に出やすいので受け付けない（鍵は bearer で渡す）
        if !parsed.username().is_empty() || parsed.password().is_some() {
            return Err(NetError::InvalidUrl("URL に利用者名やパスワードは入れられません".into()));
        }
        let mut req = self.inner.post(parsed).json(body);
        if let Some(key) = bearer.filter(|k| !k.is_empty()) {
            req = req.bearer_auth(key);
        }
        let mut resp = req.send().await.map_err(classify)?;
        let status = resp.status();
        if !status.is_success() {
            return Err(NetError::Status(status.as_u16()));
        }
        if resp.content_length().is_some_and(|n| n > max_bytes as u64) {
            return Err(NetError::TooLarge);
        }
        let mut buf = Vec::new();
        while let Some(chunk) = resp.chunk().await.map_err(classify)? {
            if buf.len() + chunk.len() > max_bytes {
                return Err(NetError::TooLarge);
            }
            buf.extend_from_slice(&chunk);
        }
        serde_json::from_slice(&buf).map_err(|e| NetError::Other(format!("応答が JSON ではありません: {e}")))
    }
}

fn parse_http_url(url: &str) -> Result<reqwest::Url, NetError> {
    let parsed = reqwest::Url::parse(url).map_err(|e| NetError::InvalidUrl(e.to_string()))?;
    if !matches!(parsed.scheme(), "http" | "https") {
        return Err(NetError::InvalidUrl(format!(
            "{} は使えません",
            parsed.scheme()
        )));
    }
    if guard::classify_url(&parsed) == guard::HostClass::Forbidden {
        return Err(NetError::InvalidUrl("この番地（メタデータなど）にはつなげません".into()));
    }
    Ok(parsed)
}

/// reqwest のエラーを、利用者向けに分けやすい種類へ振り分ける。
fn classify(err: reqwest::Error) -> NetError {
    if err.is_timeout() {
        return NetError::Timeout;
    }
    let chain = error_chain(&err);
    if is_tls_error(&err) {
        return NetError::Tls(chain);
    }
    if err.is_connect() {
        return NetError::Connect(chain);
    }
    NetError::Other(chain)
}

fn is_tls_error(err: &(dyn std::error::Error + 'static)) -> bool {
    // reqwest → hyper-util → io::Error → io::Error → rustls::Error のように包まれる。
    // io::Error の source() は中身を飛ばすので、get_ref() でも潜る。
    let mut cur: Option<&(dyn std::error::Error + 'static)> = Some(err);
    while let Some(e) = cur {
        if e.is::<rustls::Error>() {
            return true;
        }
        cur = match e.downcast_ref::<std::io::Error>() {
            Some(io) => io
                .get_ref()
                .map(|inner| inner as &(dyn std::error::Error + 'static)),
            None => e.source(),
        };
    }
    false
}

fn error_chain(err: &(dyn std::error::Error + 'static)) -> String {
    let mut parts = vec![err.to_string()];
    let mut cur = err.source();
    while let Some(e) = cur {
        let s = e.to_string();
        if parts.last() != Some(&s) {
            parts.push(s);
        }
        cur = e.source();
    }
    parts.join(": ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_client() {
        HttpClient::new().expect("client");
    }

    #[tokio::test]
    async fn rejects_non_http_scheme() {
        let c = HttpClient::new().unwrap();
        assert!(matches!(
            c.probe("file:///etc/passwd").await,
            Err(NetError::InvalidUrl(_))
        ));
        assert!(matches!(
            c.probe("not a url").await,
            Err(NetError::InvalidUrl(_))
        ));
    }

    /// 実際に外へつなぐ確認。`cargo test -- --ignored` のときだけ動く。
    #[tokio::test]
    #[ignore]
    async fn probes_https() {
        let c = HttpClient::new().unwrap();
        let r = c.probe("https://www.rust-lang.org/").await.expect("probe");
        assert_eq!(r.status, 200);
        assert!(r.body_bytes > 0);
    }

    #[tokio::test]
    #[ignore]
    async fn rejects_bad_certificate() {
        let c = HttpClient::new().unwrap();
        let r = c.probe("https://expired.badssl.com/").await;
        assert!(matches!(r, Err(NetError::Tls(_))), "{r:?}");
    }
}
