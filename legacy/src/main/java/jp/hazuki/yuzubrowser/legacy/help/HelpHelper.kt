/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.help

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import jp.hazuki.yuzubrowser.core.utility.extensions.getNoCacheResponse
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.utils.getMimeType
import org.biwa.core.ffi.helpLocalizeHtml
import java.io.IOException

fun Uri.isHelpUrl(): Boolean {
    return scheme == "biwa" && host == "help"
}

/** ヘルプのページ名（`faq.html` の `faq`）。訳の置き場所を探すのに使うので、英小文字と `_` だけ許す。 */
private val HELP_PAGE_NAME = Regex("""^/([a-z_]+)\.html$""")

fun Uri.getHelpResponse(context: Context): WebResourceResponse? {
    val path = path ?: return null

    HELP_PAGE_NAME.matchEntire(path)?.let { match ->
        return getLocalizedHelpPage(context, match.groupValues[1], getQueryParameter("open"))
    }

    val mimeType = getMimeType(path)
    try {
        val input = context.assets.open("help$path")
        return getNoCacheResponse(mimeType, input)
    } catch (e: IOException) {
        ErrorReport.printAndWriteLog(e)
    }
    return null
}

/**
 * ヘルプのページに訳を当ててから渡す（前は画面の中の JavaScript が当てていた）。
 * 端末の言語の訳は res/raw の `help_<ページ名>.json`、足りない所は assets の英語の訳で埋める。
 * 当てるのは Rust（biwa-content の help）。`openId` は開いて見せる項目（`?open=` の値）。
 */
private fun getLocalizedHelpPage(context: Context, page: String, openId: String?): WebResourceResponse? {
    val html = try {
        context.assets.open("help/$page.html").bufferedReader().use { it.readText() }
    } catch (e: IOException) {
        ErrorReport.printAndWriteLog(e)
        return null
    }
    val id = context.resources.getIdentifier("help_$page", "raw", context.packageName)
    val translation = if (id == 0) "{}" else {
        context.resources.openRawResource(id).bufferedReader().use { it.readText() }
    }
    val fallback = try {
        context.assets.open("help/locale/en/$page.json").bufferedReader().use { it.readText() }
    } catch (e: IOException) {
        "{}"
    }
    val localized = try {
        helpLocalizeHtml(html, translation, fallback, openId)
    } catch (e: Exception) {
        ErrorReport.printAndWriteLog(e)
        html
    }
    return getNoCacheResponse("text/html", localized)
}

const val BROWSER_HELP_URL = "biwa://help/index.html"
