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

package jp.hazuki.yuzubrowser.download.core.engine

/**
 * 1つのファイルを分けた区間。[end] は区間の最後のバイトの位置（その位置も含む）。
 * 大きさが分からないまま1本で落とすときは [end] が -1。
 */
data class Part(
    val index: Int,
    val start: Long,
    val end: Long,
    val downloaded: Long,
) {
    val isOpenEnded: Boolean get() = end < 0

    val length: Long get() = if (isOpenEnded) -1 else end - start + 1

    /** 次に書く位置 */
    val position: Long get() = start + downloaded

    val isDone: Boolean get() = !isOpenEnded && downloaded >= length
}

/**
 * 途中まで落とした記録。[validator] はサーバーのファイルが変わっていないかを確かめる印
 * （ETag か Last-Modified）。無ければ確かめずに続きを頼む（以前の版の途中ファイルなど）。
 */
data class SavedProgress(
    val parts: List<Part>,
    val validator: String?,
) {
    val downloaded: Long get() = parts.sumOf { it.downloaded }
}

/** 途中の記録の置き場所（ダウンロードの記録 DB、またはその場限りのメモリ） */
interface PartStore {
    fun load(): SavedProgress?

    fun save(progress: SavedProgress)

    fun clear()
}

class MemoryPartStore(private var progress: SavedProgress? = null) : PartStore {
    @Synchronized
    override fun load(): SavedProgress? = progress

    @Synchronized
    override fun save(progress: SavedProgress) {
        this.progress = progress
    }

    @Synchronized
    override fun clear() {
        progress = null
    }
}

/**
 * [total] バイトのファイルを、最大 [maxParts] 本・1本 [minPartSize] バイト以上になるように分ける。
 * 端数は最後の区間に足す。
 */
fun planParts(total: Long, maxParts: Int, minPartSize: Long): List<Part> {
    require(total > 0) { "total must be positive: $total" }
    val count = (total / minPartSize).coerceIn(1L, maxParts.toLong().coerceAtLeast(1L)).toInt()
    val size = total / count
    return List(count) { i ->
        val start = size * i
        val end = if (i == count - 1) total - 1 else start + size - 1
        Part(i, start, end, 0)
    }
}

/**
 * ファイルの実際の長さ [fileLength] より先まで「落とした」ことになっている区間を、長さに合わせて縮める。
 * アプリが止まって書き込みの一部が失われたときや、途中のファイルが短くなったときに、穴のあるファイルを作らないため。
 */
fun clampToLength(parts: List<Part>, fileLength: Long): List<Part> = parts.map { part ->
    val max = (fileLength - part.start).coerceAtLeast(0)
    if (part.downloaded > max) part.copy(downloaded = max) else part
}

/** Content-Range: bytes 開始-終了/全体 。全体が「*」なら [total] は -1。 */
data class ContentRange(val start: Long, val end: Long, val total: Long)

private val CONTENT_RANGE = Regex("""^\s*bytes\s+(\d+)-(\d+)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE)

fun parseContentRange(value: String?): ContentRange? {
    val match = CONTENT_RANGE.find(value ?: return null) ?: return null
    val (start, end, total) = match.destructured
    val s = start.toLongOrNull() ?: return null
    val e = end.toLongOrNull() ?: return null
    if (e < s) return null
    val t = if (total == "*") -1 else total.toLongOrNull() ?: return null
    if (t >= 0 && e >= t) return null
    return ContentRange(s, e, t)
}

/**
 * If-Range に使える印を選ぶ。弱い ETag（W/ で始まる）は If-Range に使えないので Last-Modified にする。
 */
fun chooseValidator(etag: String?, lastModified: String?): String? = when {
    !etag.isNullOrBlank() && !etag.trimStart().startsWith("W/") -> etag.trim()
    !lastModified.isNullOrBlank() -> lastModified.trim()
    else -> null
}
