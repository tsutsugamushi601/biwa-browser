// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

//! ブラウザの細かな判定（Kotlin の `org.biwa.core.BrowseNative`。状態を持たないのでコアを作らずに呼べる）。
//!
//! - 「広告ブロックしないページ」の照合・利用者の一覧の読み込み・マイニング対策（biwa-adblock）
//! - 利用者の URL パターン・ユーザースクリプトの見出しと対象ページ・URL の表示（biwa-url）
//! - ブックマークの HTML の読み書き・内蔵ヘルプの訳当て（biwa-content）
//!
//! Kotlin の使い勝手の良い形（`LegacyUrlMatcher` など）は core-rust の `Browse.kt` が作る。

use biwa_adblock::legacy::LegacyMatcher;
use biwa_content::bookmark::{self, BookmarkError, BookmarkNode};
use biwa_url::userscript::{RunAt, UserScriptHeader};
use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jint, jlong};
use jni::{Env, NativeMethod};

use super::fail::{Fail, Res, ThrowCore};
use super::fb;
use super::handle::{borrow, into_handle, release};
use super::text::{
    bytes, new_bytes, new_opt_string, opt_string, read_string_list, string, string_list, utf8,
};
use crate::error::{CoreError, UserFriendlyErrorCode};

macro_rules! browse_method {
    ($($tt:tt)*) => {
        ::jni::native_method! { error_policy = ThrowCore, $($tt)* }
    };
}

pub(super) const METHODS: &[NativeMethod] = &[
    browse_method! { static fn matcher_new(lines: jbyte[]) -> jlong },
    browse_method! { static fn matcher_find(owner: JObject, handle: jlong, url: JString) -> JString },
    browse_method! { static fn matcher_rule_count(owner: JObject, handle: jlong) -> jint },
    browse_method! { static fn matcher_free(handle: jlong) },
    browse_method! { static fn decode_lines(text: jbyte[], skip_comments: jboolean) -> jbyte[] },
    browse_method! { static fn mining_should_block(url: JString, page_url: JString) -> jboolean },
    browse_method! { static fn is_wall_text(text: JString) -> jboolean },
    browse_method! { static fn pattern_compile(source: JString) -> jlong },
    browse_method! { static fn pattern_is_match(owner: JObject, handle: jlong, url: JString) -> jboolean },
    browse_method! { static fn pattern_free(handle: jlong) },
    browse_method! { static fn url_has_scheme(url: JString) -> jboolean },
    browse_method! { static fn script_parse(data: jbyte[]) -> jlong },
    browse_method! { static fn script_header(owner: JObject, handle: jlong) -> jbyte[] },
    browse_method! { static fn script_matches(owner: JObject, handle: jlong, url: JString) -> jboolean },
    browse_method! { static fn script_free(handle: jlong) },
    browse_method! {
        static fn help_localize(html: jbyte[], translation: jbyte[], fallback: jbyte[], open_id: JString) -> jbyte[]
    },
    browse_method! { static fn url_for_display(url: JString) -> JString },
    browse_method! { static fn url_host_for_display(url: JString) -> JString },
    browse_method! { static fn url_to_ascii(url: JString) -> JString },
    browse_method! { static fn url_strip_tracking(url: JString) -> JString },
    browse_method! { static fn bookmark_parse(html: jbyte[]) -> jbyte[] },
    browse_method! { static fn bookmark_write(items: jbyte[]) -> jbyte[] },
];

// ---- 広告ブロックの古い一覧 ----

/// Yuzu の書式の一覧（「広告ブロックしないページ」など）。1行1件（StringList）。読めない行は飛ばす。
fn matcher_new<'local>(env: &mut Env<'local>, _c: JClass<'local>, lines: JByteArray<'local>) -> Res<jlong> {
    let _t = crate::trace::section(c"biwa.browse.matcher_new");
    let lines = read_string_list(&bytes(env, &lines)?)?;
    Ok(into_handle(LegacyMatcher::new(lines.iter().map(String::as_str))))
}

/// 合った行（無ければ null）。
fn matcher_find<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    _owner: JObject<'local>,
    handle: jlong,
    url: JString<'local>,
) -> Res<JString<'local>> {
    // SAFETY: Kotlin の LegacyUrlMatcher が持つ番号で、持ち主は引数で生きている。
    let m = unsafe { borrow::<LegacyMatcher>(handle)? };
    let url = string(env, &url)?;
    new_opt_string(env, m.find(&url))
}

/// 読めた行の数。
fn matcher_rule_count<'local>(
    _env: &mut Env<'local>,
    _c: JClass<'local>,
    _owner: JObject<'local>,
    handle: jlong,
) -> Res<jint> {
    // SAFETY: 同上。
    let m = unsafe { borrow::<LegacyMatcher>(handle)? };
    Ok(jint::try_from(m.len()).unwrap_or(jint::MAX))
}

fn matcher_free<'local>(_env: &mut Env<'local>, _c: JClass<'local>, handle: jlong) -> Res<()> {
    // SAFETY: Kotlin の NativeHandle が片付けのときに1回だけ呼ぶ。
    unsafe { release::<LegacyMatcher>(handle) };
    Ok(())
}

/// 読み込んだ文字（UTF-8）を1行1件にする（hosts の `127.0.0.1` / `0.0.0.0` は `h` に）。StringList で返す。
fn decode_lines<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    text: JByteArray<'local>,
    skip_comments: jboolean,
) -> Res<JByteArray<'local>> {
    let _t = crate::trace::section(c"biwa.browse.decode_lines");
    let text = utf8(env, &text)?;
    let lines = biwa_adblock::legacy::decode_lines(&text, skip_comments);
    new_bytes(env, &string_list(&lines))
}

/// マイニング対策で止める通信か（`page_url` は出したページ。分からなければ空）。
fn mining_should_block<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    url: JString<'local>,
    page_url: JString<'local>,
) -> Res<jboolean> {
    Ok(biwa_adblock::mining::should_block(&string(env, &url)?, &string(env, &page_url)?))
}

/// 「広告ブロックを切ってください」の壁（ページにかぶさる幕）の文言らしいか。
fn is_wall_text<'local>(env: &mut Env<'local>, _c: JClass<'local>, text: JString<'local>) -> Res<jboolean> {
    Ok(biwa_adblock::wall::is_anti_adblock_wall(&string(env, &text)?))
}

// ---- URL パターン ----

/// 利用者の URL パターン（ワイルドカードか `[正規表現]`）を読む。空なら 0。読めなければ InvalidPattern。
fn pattern_compile<'local>(env: &mut Env<'local>, _c: JClass<'local>, source: JString<'local>) -> Res<jlong> {
    let _t = crate::trace::section(c"biwa.browse.pattern_compile");
    let source = string(env, &source)?;
    match biwa_url::pattern::UrlPattern::new(&source) {
        Ok(Some(p)) => Ok(into_handle(p)),
        Ok(None) => Ok(0),
        Err(e) => Err(Fail::Core(CoreError::user(
            UserFriendlyErrorCode::InvalidPattern,
            biwa_i18n::tr!("ffi_bad_pattern", "パターンを読めません: %1$s", e.0),
            "パターンを直す",
        ))),
    }
}

fn pattern_is_match<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    _owner: JObject<'local>,
    handle: jlong,
    url: JString<'local>,
) -> Res<jboolean> {
    // SAFETY: Kotlin の UrlPattern が持つ番号で、持ち主は引数で生きている。
    let p = unsafe { borrow::<biwa_url::pattern::UrlPattern>(handle)? };
    Ok(p.is_match(&string(env, &url)?))
}

fn pattern_free<'local>(_env: &mut Env<'local>, _c: JClass<'local>, handle: jlong) -> Res<()> {
    // SAFETY: Kotlin の NativeHandle が片付けのときに1回だけ呼ぶ。
    unsafe { release::<biwa_url::pattern::UrlPattern>(handle) };
    Ok(())
}

/// 先頭がスキーム（`英数字:`）らしいか。
fn url_has_scheme<'local>(env: &mut Env<'local>, _c: JClass<'local>, url: JString<'local>) -> Res<jboolean> {
    Ok(biwa_url::maybe_contains_url_scheme(&string(env, &url)?))
}

// ---- ユーザースクリプト ----

/// ユーザースクリプト（UTF-8）の見出しを読む。
fn script_parse<'local>(env: &mut Env<'local>, _c: JClass<'local>, data: JByteArray<'local>) -> Res<jlong> {
    let _t = crate::trace::section(c"biwa.browse.script_parse");
    let data = utf8(env, &data)?;
    Ok(into_handle(UserScriptHeader::parse(&data)))
}

/// 見出しの中身（FlatBuffers の UserScriptHeader）。
fn script_header<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    _owner: JObject<'local>,
    handle: jlong,
) -> Res<JByteArray<'local>> {
    // SAFETY: Kotlin の UserScriptMeta が持つ番号で、持ち主は引数で生きている。
    let h = unsafe { borrow::<UserScriptHeader>(handle)? };
    new_bytes(env, &encode_header(h))
}

fn encode_header(h: &UserScriptHeader) -> Vec<u8> {
    type Builder<'fbb> = flatbuffers::FlatBufferBuilder<'fbb>;
    fn opt<'fbb>(b: &mut Builder<'fbb>, s: &Option<String>) -> Option<flatbuffers::WIPOffset<&'fbb str>> {
        s.as_deref().map(|s| b.create_string(s))
    }
    fn list<'fbb>(
        b: &mut Builder<'fbb>,
        v: &[String],
    ) -> flatbuffers::WIPOffset<flatbuffers::Vector<'fbb, flatbuffers::ForwardsUOffset<&'fbb str>>> {
        let items: Vec<_> = v.iter().map(|s| b.create_string(s)).collect();
        b.create_vector(&items)
    }
    let mut b = Builder::with_capacity(256);
    let name = opt(&mut b, &h.name);
    let version = opt(&mut b, &h.version);
    let author = opt(&mut b, &h.author);
    let description = opt(&mut b, &h.description);
    let include = list(&mut b, &h.include);
    let exclude = list(&mut b, &h.exclude);
    let warnings = list(&mut b, &h.warnings);
    let root = fb::UserScriptHeader::create(
        &mut b,
        &fb::UserScriptHeaderArgs {
            name,
            version,
            author,
            description,
            unwrap: h.unwrap,
            run_at: match h.run_at {
                RunAt::Start => fb::RunAt::Start,
                RunAt::End => fb::RunAt::End,
                RunAt::Idle => fb::RunAt::Idle,
            },
            include: Some(include),
            exclude: Some(exclude),
            warnings: Some(warnings),
        },
    );
    b.finish(root, None);
    b.finished_data().to_vec()
}

/// このページで動かすか。
fn script_matches<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    _owner: JObject<'local>,
    handle: jlong,
    url: JString<'local>,
) -> Res<jboolean> {
    // SAFETY: 同上。
    let h = unsafe { borrow::<UserScriptHeader>(handle)? };
    Ok(h.matches(&string(env, &url)?))
}

fn script_free<'local>(_env: &mut Env<'local>, _c: JClass<'local>, handle: jlong) -> Res<()> {
    // SAFETY: Kotlin の NativeHandle が片付けのときに1回だけ呼ぶ。
    unsafe { release::<UserScriptHeader>(handle) };
    Ok(())
}

// ---- 内蔵ヘルプ ----

/// 内蔵ヘルプ（`biwa://help/`）の HTML に訳を当てる（どれも UTF-8。返すのも UTF-8）。
/// `translation` は端末の言語の訳、`fallback` は英語の訳（読めない JSON は空の訳）。
/// `open_id` は開いて見せる項目（URL の `open`。無ければ null）。
fn help_localize<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    html: JByteArray<'local>,
    translation: JByteArray<'local>,
    fallback: JByteArray<'local>,
    open_id: JString<'local>,
) -> Res<JByteArray<'local>> {
    let _t = crate::trace::section(c"biwa.browse.help_localize");
    let html = utf8(env, &html)?;
    let translation = utf8(env, &translation)?;
    let fallback = utf8(env, &fallback)?;
    let open_id = opt_string(env, &open_id)?;
    let out = biwa_content::help::localize_help_html(&html, &translation, &fallback, open_id.as_deref())
        .map_err(CoreError::from)?;
    new_bytes(env, out.as_bytes())
}

// ---- URL の表示 ----

/// 画面に出す URL（%XX を戻し、国際化ドメインを読める字に。なりすましに使われやすい名前は xn-- のまま）。
fn url_for_display<'local>(env: &mut Env<'local>, _c: JClass<'local>, url: JString<'local>) -> Res<JString<'local>> {
    let out = biwa_url::display::display_url(&string(env, &url)?);
    Ok(env.new_string(out)?)
}

/// 画面に出すホスト名（無ければ null）。
fn url_host_for_display<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    url: JString<'local>,
) -> Res<JString<'local>> {
    let out = biwa_url::display::display_host(&string(env, &url)?);
    new_opt_string(env, out.as_deref())
}

/// 保存用の URL（ホスト名を xn-- の形に）。
fn url_to_ascii<'local>(env: &mut Env<'local>, _c: JClass<'local>, url: JString<'local>) -> Res<JString<'local>> {
    let out = biwa_url::display::to_ascii_url(&string(env, &url)?);
    Ok(env.new_string(out)?)
}

/// 追跡用の引数（utm_ など）を外した URL。外す物が無ければ null。
fn url_strip_tracking<'local>(env: &mut Env<'local>, _c: JClass<'local>, url: JString<'local>) -> Res<JString<'local>> {
    let out = biwa_url::tracking::strip_tracking_params(&string(env, &url)?);
    new_opt_string(env, out.as_deref())
}

// ---- ブックマークの HTML ----

/// ブックマークの HTML（Netscape 形式・UTF-8）を読み、FlatBuffers の BookmarkList で返す。
fn bookmark_parse<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    html: JByteArray<'local>,
) -> Res<JByteArray<'local>> {
    let _t = crate::trace::section(c"biwa.browse.bookmark_parse");
    let html = utf8(env, &html)?;
    let nodes = bookmark::parse_netscape(&html).map_err(|e| match e {
        BookmarkError::NotNetscape => CoreError::user(
            UserFriendlyErrorCode::ContentNotReadable,
            biwa_i18n::tr!(
                "ffi_not_bookmark_html",
                "ブックマークの HTML（Netscape 形式）ではありません"
            ),
            "ブラウザが書き出した HTML を選ぶ",
        ),
    })?;
    new_bytes(env, &encode_bookmarks(&nodes))
}

fn encode_bookmarks(nodes: &[BookmarkNode]) -> Vec<u8> {
    let mut b = flatbuffers::FlatBufferBuilder::with_capacity(64 + nodes.len() * 128);
    let items: Vec<_> = nodes
        .iter()
        .map(|n| {
            let title = b.create_string(&n.title);
            let url = n.url.as_deref().map(|u| b.create_string(u));
            let icon = n.icon.as_deref().map(|i| b.create_vector(i));
            fb::Bookmark::create(
                &mut b,
                &fb::BookmarkArgs {
                    parent: n.parent.map_or(-1, |p| i32::try_from(p).unwrap_or(i32::MAX)),
                    title: Some(title),
                    url,
                    add_date: n.add_date,
                    icon,
                },
            )
        })
        .collect();
    let items = b.create_vector(&items);
    let root = fb::BookmarkList::create(&mut b, &fb::BookmarkListArgs { items: Some(items) });
    b.finish(root, None);
    b.finished_data().to_vec()
}

/// ブックマーク（FlatBuffers の BookmarkList）を HTML（Netscape 形式・UTF-8）に書く。
fn bookmark_write<'local>(
    env: &mut Env<'local>,
    _c: JClass<'local>,
    items: JByteArray<'local>,
) -> Res<JByteArray<'local>> {
    let _t = crate::trace::section(c"biwa.browse.bookmark_write");
    let data = bytes(env, &items)?;
    let nodes = decode_bookmarks(&data)?;
    new_bytes(env, bookmark::write_netscape(&nodes).as_bytes())
}

fn decode_bookmarks(data: &[u8]) -> Res<Vec<BookmarkNode>> {
    let list = flatbuffers::root::<fb::BookmarkList>(data)
        .map_err(|e| Fail::State(format!("bad BookmarkList: {e}")))?;
    Ok(list
        .items()
        .map(|v| {
            v.iter()
                .map(|n| BookmarkNode {
                    parent: usize::try_from(n.parent()).ok(),
                    title: n.title().unwrap_or_default().to_owned(),
                    url: n.url().map(str::to_owned),
                    add_date: n.add_date(),
                    icon: n.icon().map(|i| i.bytes().to_vec()),
                })
                .collect()
        })
        .unwrap_or_default())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bookmarks_round_trip_through_flatbuffers() {
        let nodes = vec![
            BookmarkNode { parent: None, title: "F".into(), url: None, add_date: 1, icon: None },
            BookmarkNode {
                parent: Some(0),
                title: "A&B".into(),
                url: Some("https://a.test/".into()),
                add_date: 2,
                icon: Some(vec![1, 2, 3]),
            },
        ];
        let back = decode_bookmarks(&encode_bookmarks(&nodes)).unwrap();
        assert_eq!(back.len(), 2);
        assert_eq!(back[0].parent, None);
        assert_eq!(back[0].url, None);
        assert_eq!(back[1].parent, Some(0));
        assert_eq!(back[1].title, "A&B");
        assert_eq!(back[1].icon.as_deref(), Some(&[1u8, 2, 3][..]));
    }

    #[test]
    fn script_header_encodes_lists_and_run_at() {
        let h = UserScriptHeader::parse(
            "// ==UserScript==\n// @name N\n// @include *://example.com/*\n// @run-at document-start\n// ==/UserScript==\n",
        );
        let data = encode_header(&h);
        let r = flatbuffers::root::<fb::UserScriptHeader>(&data).unwrap();
        assert_eq!(r.name(), Some("N"));
        assert_eq!(r.version(), None);
        assert_eq!(r.run_at(), fb::RunAt::Start);
        assert_eq!(r.include().unwrap().len(), 1);
    }

    #[test]
    fn string_list_round_trips() {
        let data = string_list(&["a", "", "日本語"]);
        assert_eq!(read_string_list(&data).unwrap(), vec!["a", "", "日本語"]);
        assert!(read_string_list(&[]).unwrap().is_empty());
    }
}
