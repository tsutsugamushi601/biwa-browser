// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! 通信先の守り（SSRF 対策）。
//!
//! AI・外部ツールは「自宅の LAN のサーバー」も使えるのが仕様なので、LAN や端末の中を一律には止めない。止めるのは:
//! - どの場合も: クラウドのメタデータ番地（169.254.169.254 など）・リンクローカル・0.0.0.0 などの特別な番地
//! - 転送: 外（インターネット）のサーバーから、LAN・端末の中への転送（外のページや AI の応答に中を探らせない）
//!
//! 名前で書いた接続先は [`GuardedResolver`] が「つなぐ直前の IP」で確かめるので、
//! 名前を特別な番地に向ける手口（DNS のすり替え）でも止まる。

use std::net::{IpAddr, Ipv6Addr, SocketAddr, ToSocketAddrs};

/// 接続先の種類。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HostClass {
    /// インターネット（名前は中身が分からないのでここ）。
    Public,
    /// 端末の中・自宅の LAN。
    Local,
    /// どの場合もつながない（メタデータ番地・リンクローカルなど）。
    Forbidden,
}

/// AWS などの IPv6 のメタデータ番地 fd00:ec2::254。
const AWS_METADATA_V6: Ipv6Addr = Ipv6Addr::new(0xfd00, 0x0ec2, 0, 0, 0, 0, 0, 0x0254);

pub fn classify_ip(ip: IpAddr) -> HostClass {
    match ip {
        IpAddr::V4(v4) => {
            let o = v4.octets();
            if v4.is_unspecified() || v4.is_broadcast() || o[0] == 0 || v4.is_multicast() {
                HostClass::Forbidden
            } else if v4.is_link_local() {
                // 169.254.0.0/16。クラウドのメタデータ番地 169.254.169.254 を含む
                HostClass::Forbidden
            } else if o == [100, 100, 100, 200] {
                // Alibaba Cloud のメタデータ番地
                HostClass::Forbidden
            } else if v4.is_loopback() || v4.is_private() || (o[0] == 100 && (o[1] & 0xc0) == 64) {
                // 127/8・10/8・172.16/12・192.168/16・100.64/10（携帯会社などの共有の番地）
                HostClass::Local
            } else {
                HostClass::Public
            }
        }
        IpAddr::V6(v6) => {
            if let Some(v4) = v6.to_ipv4_mapped() {
                return classify_ip(IpAddr::V4(v4));
            }
            let first = v6.segments()[0];
            if v6.is_unspecified() || v6.is_multicast() || (first & 0xffc0) == 0xfe80 || v6 == AWS_METADATA_V6 {
                HostClass::Forbidden
            } else if v6.is_loopback() || (first & 0xfe00) == 0xfc00 {
                HostClass::Local
            } else {
                HostClass::Public
            }
        }
    }
}

/// URL のホスト部分（名前か IP）を分ける。名前は Local と分かる物以外は Public。
pub fn classify_host(host: &str) -> HostClass {
    let h = host
        .trim_start_matches('[')
        .trim_end_matches(']')
        .trim_end_matches('.')
        .to_ascii_lowercase();
    if let Ok(ip) = h.parse::<IpAddr>() {
        return classify_ip(ip);
    }
    if h == "metadata.google.internal" || h == "metadata" || h == "instance-data" {
        return HostClass::Forbidden;
    }
    if h == "localhost"
        || h.ends_with(".localhost")
        || h.ends_with(".local")
        || h.ends_with(".lan")
        || h.ends_with(".home.arpa")
        || h.ends_with(".internal")
    {
        return HostClass::Local;
    }
    HostClass::Public
}

pub fn classify_url(url: &reqwest::Url) -> HostClass {
    // host_str は IP を普通の形に直したもの（IPv6 は [..] 付き）
    url.host_str().map_or(HostClass::Forbidden, classify_host)
}

/// `from` から `to` への転送を追ってよいか。だめなら理由（利用者向けの日本語）。
pub fn redirect_problem(from: &reqwest::Url, to: &reqwest::Url) -> Option<&'static str> {
    match classify_url(to) {
        HostClass::Forbidden => Some("この転送先にはつなげません"),
        HostClass::Local if classify_url(from) == HostClass::Public => {
            Some("外のサーバーから、端末の中・自宅のネットワークへの転送は止めました")
        }
        _ => None,
    }
}

/// 外のサーバーから「公開の名前」への転送でも、その名前が端末の中・LAN の番地を指していたら止める
/// （`127-0-0-1.nip.io` のように、名前は公開でも中身は家の中、という抜け道）。
/// 転送はまれなので、ここでは OS の名前解決をその場で待つ。引けなければ止めない（つなぐ時に失敗する）。
pub fn redirect_resolves_inside(from: &reqwest::Url, to: &reqwest::Url) -> Option<&'static str> {
    if classify_url(from) != HostClass::Public || classify_url(to) != HostClass::Public {
        return None;
    }
    let host = to.host_str()?;
    if host.parse::<IpAddr>().is_ok() || host.starts_with('[') {
        return None; // 番地の直書きは classify_url で見た
    }
    let port = to.port_or_known_default().unwrap_or(443);
    let addrs = (host, port).to_socket_addrs().ok()?;
    addrs
        .into_iter()
        .any(|a| classify_ip(a.ip()) != HostClass::Public)
        .then_some("外のサーバーから、端末の中・自宅のネットワークを指す名前への転送は止めました")
}

/// 名前を引いたあと、特別な番地（[`HostClass::Forbidden`]）を外して返す DNS の引き方。
/// 中身は OS の名前解決（getaddrinfo）で、reqwest の既定と同じ。
#[derive(Debug, Default, Clone, Copy)]
pub struct GuardedResolver;

impl reqwest::dns::Resolve for GuardedResolver {
    fn resolve(&self, name: reqwest::dns::Name) -> reqwest::dns::Resolving {
        let host = name.as_str().to_owned();
        Box::pin(async move {
            if classify_host(&host) == HostClass::Forbidden {
                return Err(forbidden(&host));
            }
            let lookup = host.clone();
            let addrs: Vec<SocketAddr> =
                tokio::task::spawn_blocking(move || (lookup.as_str(), 0).to_socket_addrs().map(Iterator::collect))
                    .await
                    .map_err(|e| Box::new(std::io::Error::other(e)) as Box<dyn std::error::Error + Send + Sync>)??;
            let allowed: Vec<SocketAddr> =
                addrs.into_iter().filter(|a| classify_ip(a.ip()) != HostClass::Forbidden).collect();
            if allowed.is_empty() {
                return Err(forbidden(&host));
            }
            Ok(Box::new(allowed.into_iter()) as reqwest::dns::Addrs)
        })
    }
}

fn forbidden(host: &str) -> Box<dyn std::error::Error + Send + Sync> {
    Box::new(std::io::Error::new(
        std::io::ErrorKind::PermissionDenied,
        format!("{host} は特別な番地（メタデータなど）を指しているのでつなぎません"),
    ))
}
