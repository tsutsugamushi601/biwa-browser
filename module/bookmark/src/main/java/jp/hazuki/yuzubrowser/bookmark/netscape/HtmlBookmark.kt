/*
 * Copyright (C) 2017-2021 Hazuki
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

package jp.hazuki.yuzubrowser.bookmark.netscape

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import jp.hazuki.yuzubrowser.bookmark.item.BookmarkFolder
import jp.hazuki.yuzubrowser.bookmark.item.BookmarkItem
import jp.hazuki.yuzubrowser.bookmark.item.BookmarkSite
import jp.hazuki.yuzubrowser.bookmark.repository.BookmarkManager
import jp.hazuki.yuzubrowser.bookmark.util.BookmarkIdGenerator
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.biwa.core.ffi.CoreException
import org.biwa.core.ffi.NetscapeBookmark
import org.biwa.core.ffi.bookmarkParseNetscape
import org.biwa.core.ffi.bookmarkWriteNetscape
import java.io.IOException

// ブックマークの HTML（Netscape 形式）の読み書き。HTML の読み取り・書き出しは Rust コア（biwa-content の bookmark）。

/**
 * ブックマークの HTML を読み、[folder] の下に足す。
 * @return 1 = 読めた、-1 = ブックマークの HTML ではない、0 = ファイルを読めなかった
 */
suspend fun BookmarkManager.importHtmlBookmark(
    context: Context,
    uri: Uri,
    faviconManager: FaviconManager,
    folder: BookmarkFolder,
): Int = withContext(Dispatchers.IO) {
    try {
        val html = context.contentResolver.openInputStream(uri)?.use { it.reader(Charsets.UTF_8).readText() }
            ?: return@withContext 0
        val entries = try {
            bookmarkParseNetscape(html)
        } catch (e: CoreException) {
            return@withContext -1
        }
        val folders = HashMap<Int, BookmarkFolder>()
        entries.forEachIndexed { index, entry ->
            val parent = entry.parent?.let { folders[it.toInt()] } ?: folder
            val url = entry.url
            if (url == null) {
                val child = BookmarkFolder(entry.title, parent, BookmarkIdGenerator.getNewId())
                parent.add(child)
                folders[index] = child
            } else {
                parent.add(BookmarkSite(entry.title, url, BookmarkIdGenerator.getNewId()))
                entry.icon?.let { icon ->
                    try {
                        BitmapFactory.decodeByteArray(icon, 0, icon.size)?.let { faviconManager[url] = it }
                    } catch (e: OutOfMemoryError) {
                        System.gc()
                    }
                }
            }
        }
        save()
        return@withContext 1
    } catch (e: IOException) {
        e.printStackTrace()
    }
    return@withContext 0
}

/** ブックマークを HTML に書き出す。 */
suspend fun BookmarkManager.exportHtmlBookmark(
    context: Context,
    uri: Uri,
): Boolean = withContext(Dispatchers.IO) {
    try {
        val entries = ArrayList<NetscapeBookmark>()
        flatten(root, null, entries)
        val html = bookmarkWriteNetscape(entries)
        context.contentResolver.openOutputStream(uri)?.use {
            it.write(html.toByteArray(Charsets.UTF_8))
            return@withContext true
        }
    } catch (e: IOException) {
        e.printStackTrace()
    }
    return@withContext false
}

/** フォルダの中身を「親の番号つきの平らな一覧」にする（親が先）。 */
private fun flatten(folder: BookmarkFolder, parent: UInt?, out: MutableList<NetscapeBookmark>) {
    for (item in folder.itemList) {
        val index = out.size.toUInt()
        out += item.toEntry(parent)
        if (item is BookmarkFolder) flatten(item, index, out)
    }
}

private fun BookmarkItem.toEntry(parent: UInt?) = NetscapeBookmark(
    parent = parent,
    title = title ?: "",
    url = (this as? BookmarkSite)?.url,
    // 番号は作った時刻（ミリ秒）から作られている
    addDate = id / 1000,
    icon = null,
)
