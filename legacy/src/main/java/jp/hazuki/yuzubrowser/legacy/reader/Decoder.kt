/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.reader

import android.content.Context
import android.webkit.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.CoreException
import java.io.IOException
import java.util.Locale

/** 通信で取り直すときの HTML の上限。 */
private const val MAX_FETCH_BYTES = 8L * 1024 * 1024

sealed class ReaderResult {
    class Success(val data: ReaderData) : ReaderResult()
    class Failure(val message: String?) : ReaderResult()
}

/**
 * リーダーモードの本文を作る。`html` があれば（表示中のページの DOM）それを、無ければ `url` を取り直して、
 * Rust の本文抽出（lol_html で浄化 → dom_smoothie）に通す。
 */
suspend fun OkHttpClient.loadReaderData(
    context: Context,
    url: String,
    userAgent: String?,
    html: String?,
): ReaderResult {
    val source = html ?: withContext(Dispatchers.IO) { fetchHtml(context, url, userAgent) }
        ?: return ReaderResult.Failure(null)
    val view = try {
        BiwaCore.get(context).extractReaderView(source, url)
    } catch (e: CoreException.UserFacing) {
        return ReaderResult.Failure(e.userMessage)
    } catch (e: CoreException) {
        return ReaderResult.Failure(null)
    }
    val title = view.title.ifEmpty { url }
    val subtitle = listOfNotNull(view.byline, view.siteName).filter { it.isNotBlank() }.distinct().joinToString(" · ")
    return ReaderResult.Success(ReaderData(title, subtitle.ifEmpty { null }, view.html))
}

private fun OkHttpClient.fetchHtml(context: Context, url: String, userAgent: String?): String? {
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    val locale = Locale.getDefault()
    val request = try {
        Request.Builder()
            .url(url)
            .header("User-Agent", if (userAgent.isNullOrEmpty()) WebSettings.getDefaultUserAgent(context) else userAgent)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", locale.toLanguageTag())
            .build()
    } catch (e: IllegalArgumentException) {
        return null
    }
    return try {
        newCall(request).execute().use { resp ->
            val body = resp.body ?: return null
            if (!resp.isSuccessful || body.contentLength() > MAX_FETCH_BYTES) return null
            val type = body.contentType()
            if (type != null && type.subtype != "html" && type.subtype != "xhtml+xml") return null
            body.string()
        }
    } catch (e: IOException) {
        null
    }
}
