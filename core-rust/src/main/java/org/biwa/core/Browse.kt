/*
 * Copyright (C) 2026 Biwa Browser contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.biwa.core

import com.google.flatbuffers.FlatBufferBuilder
import org.biwa.core.fb.Bookmark
import org.biwa.core.fb.BookmarkList
import org.biwa.core.fb.RunAt
import org.biwa.core.fb.StringList
import org.biwa.core.fb.UserScriptHeader
import java.nio.ByteBuffer

// ブラウザの細かな判定（状態を持たないので BiwaCore を作らずに呼べる）。
// 中身は Rust の biwa-ffi/src/bridge/browse.rs（手書きの JNI。UniFFI・JNA を通さない）。
// 長い文字は UTF-8 の byte[]、一覧は FlatBuffers（org.biwa.core.fb）で1回で受け渡す。

/** Rust の入口。名前と引数の型は Rust の `browse::METHODS` と同じにする（JNI_OnLoad でまとめて登録される）。 */
internal object BrowseNative {
    init {
        System.loadLibrary("biwa_core")
    }

    @JvmStatic external fun matcherNew(lines: ByteArray): Long
    @JvmStatic external fun matcherFind(owner: Any, handle: Long, url: String): String?
    @JvmStatic external fun matcherRuleCount(owner: Any, handle: Long): Int
    @JvmStatic external fun matcherFree(handle: Long)
    @JvmStatic external fun decodeLines(text: ByteArray, skipComments: Boolean): ByteArray
    @JvmStatic external fun miningShouldBlock(url: String, pageUrl: String): Boolean
    @JvmStatic external fun isWallText(text: String): Boolean
    @JvmStatic external fun patternCompile(source: String): Long
    @JvmStatic external fun patternIsMatch(owner: Any, handle: Long, url: String): Boolean
    @JvmStatic external fun patternFree(handle: Long)
    @JvmStatic external fun urlHasScheme(url: String): Boolean
    @JvmStatic external fun scriptParse(data: ByteArray): Long
    @JvmStatic external fun scriptHeader(owner: Any, handle: Long): ByteArray
    @JvmStatic external fun scriptMatches(owner: Any, handle: Long, url: String): Boolean
    @JvmStatic external fun scriptFree(handle: Long)
    @JvmStatic external fun helpLocalize(html: ByteArray, translation: ByteArray, fallback: ByteArray, openId: String?): ByteArray
    @JvmStatic external fun urlForDisplay(url: String): String
    @JvmStatic external fun urlHostForDisplay(url: String): String?
    @JvmStatic external fun urlToAscii(url: String): String
    @JvmStatic external fun urlStripTracking(url: String): String?
    @JvmStatic external fun bookmarkParse(html: ByteArray): ByteArray
    @JvmStatic external fun bookmarkWrite(items: ByteArray): ByteArray
}

// ---- FlatBuffers の小道具 ----

private fun encodeStringList(items: List<String>): ByteArray {
    val b = FlatBufferBuilder(64 + items.sumOf { it.length + 8 })
    val offsets = IntArray(items.size) { b.createString(items[it]) }
    b.finish(StringList.createStringList(b, StringList.createItemsVector(b, offsets)))
    return b.sizedByteArray()
}

private fun decodeStringList(data: ByteArray): List<String> {
    val list = StringList.getRootAsStringList(ByteBuffer.wrap(data))
    return List(list.itemsLength()) { list.items(it) ?: "" }
}

// ---- 広告ブロックの古い一覧 ----

/** Yuzu の書式の一覧（「広告ブロックしないページ」など）を、そのままの意味で URL に当てる。1行1件。読めない行は飛ばす。 */
class LegacyUrlMatcher(lines: List<String>) {
    private val handle = BrowseNative.matcherNew(encodeStringList(lines))

    init {
        NativeCleaner.register(this, handle, BrowseNative::matcherFree)
    }

    /** 合った行（無ければ null）。 */
    fun find(url: String): String? = BrowseNative.matcherFind(this, handle, url)

    /** 読めた行の数。 */
    fun ruleCount(): UInt = BrowseNative.matcherRuleCount(this, handle).toUInt()
}

/** 読み込んだ文字を1行1件にする（hosts の `127.0.0.1` / `0.0.0.0` は `h` に）。 */
fun adblockDecodeLines(text: String, skipComments: Boolean): List<String> =
    decodeStringList(BrowseNative.decodeLines(text.encodeToByteArray(), skipComments))

/** マイニング対策で止める通信か（[pageUrl] は出したページ。分からなければ空）。 */
fun miningShouldBlock(url: String, pageUrl: String): Boolean = BrowseNative.miningShouldBlock(url, pageUrl)

/** 「広告ブロックを切ってください」の壁（ページにかぶさる幕）の文言らしいか。 */
fun adblockIsWallText(text: String): Boolean = BrowseNative.isWallText(text)

// ---- URL パターン ----

/** 利用者の URL パターン（ワイルドカードか `[正規表現]`）。[urlPatternCompile] で作る。 */
class UrlPattern internal constructor(private val handle: Long, private val source: String) {
    init {
        NativeCleaner.register(this, handle, BrowseNative::patternFree)
    }

    fun isMatch(url: String): Boolean = BrowseNative.patternIsMatch(this, handle, url)

    fun source(): String = source
}

/** URL パターンを読む。空なら null。読めなければ [CoreException.UserFacing]（INVALID_PATTERN）。 */
fun urlPatternCompile(source: String): UrlPattern? {
    val handle = BrowseNative.patternCompile(source)
    return if (handle == 0L) null else UrlPattern(handle, source)
}

/** 先頭がスキーム（`英数字:`）らしいか。 */
fun urlHasScheme(url: String): Boolean = BrowseNative.urlHasScheme(url)

// ---- ユーザースクリプト ----

enum class UserScriptRunAt { START, END, IDLE }

/** ユーザースクリプトの見出しを読んだ結果と、対象ページの判定。 */
class UserScriptMeta private constructor(private val handle: Long) {
    private val name: String?
    private val version: String?
    private val author: String?
    private val description: String?
    private val unwrap: Boolean
    private val runAt: UserScriptRunAt
    private val include: List<String>
    private val exclude: List<String>
    private val warnings: List<String>

    init {
        NativeCleaner.register(this, handle, BrowseNative::scriptFree)
        val h = UserScriptHeader.getRootAsUserScriptHeader(ByteBuffer.wrap(BrowseNative.scriptHeader(this, handle)))
        name = h.name()
        version = h.version()
        author = h.author()
        description = h.description()
        unwrap = h.unwrap()
        runAt = when (h.runAt()) {
            RunAt.Start -> UserScriptRunAt.START
            RunAt.Idle -> UserScriptRunAt.IDLE
            else -> UserScriptRunAt.END
        }
        include = List(h.includeLength()) { h.include(it) ?: "" }
        exclude = List(h.excludeLength()) { h.exclude(it) ?: "" }
        warnings = List(h.warningsLength()) { h.warnings(it) ?: "" }
    }

    fun name(): String? = name
    fun version(): String? = version
    fun author(): String? = author
    fun description(): String? = description
    fun unwrap(): Boolean = unwrap
    fun runAt(): UserScriptRunAt = runAt

    /** 読めた `@include` / `@match`（作った正規表現）。 */
    fun include(): List<String> = include
    fun exclude(): List<String> = exclude

    /** 読めなかった行（確認用）。 */
    fun warnings(): List<String> = warnings

    /** このページで動かすか。 */
    fun matches(url: String): Boolean = BrowseNative.scriptMatches(this, handle, url)

    companion object {
        fun parse(data: String): UserScriptMeta = UserScriptMeta(BrowseNative.scriptParse(data.encodeToByteArray()))
    }
}

// ---- 内蔵ヘルプ ----

/**
 * 内蔵ヘルプ（`biwa://help/`）の HTML に訳を当てる。[translationJson] は端末の言語の訳、
 * [fallbackJson] は英語の訳。読めない JSON は空の訳として扱う。[openId] は開いて見せる項目（URL の `open`）。
 */
fun helpLocalizeHtml(html: String, translationJson: String, fallbackJson: String, openId: String?): String =
    BrowseNative.helpLocalize(
        html.encodeToByteArray(),
        translationJson.encodeToByteArray(),
        fallbackJson.encodeToByteArray(),
        openId,
    ).decodeToString()

// ---- URL の表示 ----

/** 画面に出す URL（%XX を戻し、国際化ドメインを読める字に。なりすましに使われやすい名前は xn-- のまま）。 */
fun urlForDisplay(url: String): String = BrowseNative.urlForDisplay(url)

/** 画面に出すホスト名（無ければ null）。 */
fun urlHostForDisplay(url: String): String? = BrowseNative.urlHostForDisplay(url)

/** 保存用の URL（ホスト名を xn-- の形に）。 */
fun urlToAscii(url: String): String = BrowseNative.urlToAscii(url)

/** 追跡用に付け足された引数（utm_source・fbclid など）を外した URL。外す物が無い・http(s) でなければ null。 */
fun urlStripTracking(url: String): String? = BrowseNative.urlStripTracking(url)

// ---- ブックマークの HTML ----

/** ブックマーク1件（親の番号つきの平らな一覧で受け渡す。親が先）。 */
data class NetscapeBookmark(
    /** 親フォルダの番号（一番上なら null）。 */
    val parent: UInt?,
    val title: String,
    /** null ならフォルダ。 */
    val url: String?,
    /** 足した日時（Unix 秒）。 */
    val addDate: Long,
    /** アイコンの画像（PNG など）。 */
    val icon: ByteArray?,
) {
    override fun equals(other: Any?): Boolean =
        other is NetscapeBookmark && parent == other.parent && title == other.title && url == other.url &&
            addDate == other.addDate && icon.contentEquals(other.icon)

    override fun hashCode(): Int =
        listOf(parent, title, url, addDate).hashCode() * 31 + (icon?.contentHashCode() ?: 0)
}

/** ブックマークの HTML（Netscape 形式）を読む。読めなければ [CoreException.UserFacing]（CONTENT_NOT_READABLE）。 */
fun bookmarkParseNetscape(html: String): List<NetscapeBookmark> {
    val list = BookmarkList.getRootAsBookmarkList(ByteBuffer.wrap(BrowseNative.bookmarkParse(html.encodeToByteArray())))
    val item = Bookmark()
    return List(list.itemsLength()) { i ->
        val b = list.items(item, i)
        NetscapeBookmark(
            parent = b.parent().takeIf { it >= 0 }?.toUInt(),
            title = b.title() ?: "",
            url = b.url(),
            addDate = b.addDate(),
            icon = b.iconAsByteBuffer()?.let { buf -> ByteArray(buf.remaining()).also { buf.get(it) } },
        )
    }
}

/** ブックマークを HTML（Netscape 形式）に書く。 */
fun bookmarkWriteNetscape(items: List<NetscapeBookmark>): String {
    val b = FlatBufferBuilder(1024)
    val offsets = IntArray(items.size) { i ->
        val n = items[i]
        val title = b.createString(n.title)
        val url = n.url?.let { b.createString(it) } ?: 0
        val icon = n.icon?.let { Bookmark.createIconVector(b, it) } ?: 0
        Bookmark.createBookmark(b, n.parent?.toInt() ?: -1, title, url, n.addDate, icon)
    }
    b.finish(BookmarkList.createBookmarkList(b, BookmarkList.createItemsVector(b, offsets)))
    return BrowseNative.bookmarkWrite(b.sizedByteArray()).decodeToString()
}
