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

package jp.hazuki.yuzubrowser.download.pdf

import android.content.Context
import android.content.res.AssetManager
import android.os.ParcelFileDescriptor
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import jp.hazuki.yuzubrowser.download.core.utils.setCookie
import jp.hazuki.yuzubrowser.download.core.utils.setReferrer
import jp.hazuki.yuzubrowser.download.core.utils.setUserAgent
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * PDF ビューアの WebView が読む物を、すべてここで返す。
 *
 * - https://appassets.androidplatform.net/pdfjs/… → アプリに入れた PDF.js
 * - https://appassets.androidplatform.net/pdf/document → 開く PDF
 * - それ以外 → 403。ビューアの画面からは、ネットにも端末のファイルにも直接は触らせない
 *
 * WebView の裏のスレッドから呼ばれる。
 */
internal class PdfRequestHandler(
    context: Context,
    private val okHttpClient: OkHttpClient,
    private val source: PdfSource,
) {
    private val appContext = context.applicationContext
    private val assets: AssetManager = appContext.assets

    /** 動いているネットの通信。画面を閉じたら止める。 */
    private val calls = mutableSetOf<Call>()
    private var closed = false

    /** 画面を閉じる時に呼ぶ。読み込み途中の通信を止め、それからはネットへ取りに行かない。 */
    fun close() {
        val running = synchronized(calls) {
            closed = true
            calls.toList().also { calls.clear() }
        }
        running.forEach { it.cancel() }
    }

    fun handle(request: WebResourceRequest): WebResourceResponse {
        val url = request.url
        if (url.scheme != "https" || url.host != HOST) return error(403, "Forbidden")
        val path = url.path ?: return error(404, "Not Found")
        return when {
            path.startsWith(ASSET_PREFIX) -> serveAsset(path.removePrefix(ASSET_PREFIX))
            path == DOCUMENT_PATH && request.method.equals("GET", ignoreCase = true) -> serveDocument()
            else -> error(404, "Not Found")
        }
    }

    private fun serveAsset(path: String): WebResourceResponse {
        if (!PdfSupport.isSafeAssetPath(path)) return error(404, "Not Found")
        return try {
            val stream = assets.open("pdfjs/$path", AssetManager.ACCESS_STREAMING)
            val mime = PdfSupport.mimeForAsset(path)
            val encoding = if (mime.startsWith("text/") || mime == "application/json") "utf-8" else null
            WebResourceResponse(mime, encoding, 200, "OK", mapOf("Cache-Control" to "no-cache"), stream)
        } catch (e: IOException) {
            error(404, "Not Found")
        }
    }

    /**
     * 開く PDF を、いつも「最初から全部」の形で返す。
     * WebView は Range の付いた頼みに、返した流れを自分で読み飛ばして答える。
     * こちらで切り出すと二重に読み飛ばされて壊れるので、切り出さない（Accept-Ranges も付けない）。
     */
    private fun serveDocument(): WebResourceResponse {
        return try {
            when (source) {
                is PdfSource.Local -> serveLocal(source)
                is PdfSource.Remote -> serveRemote(source)
            }
        } catch (e: IOException) {
            error(502, "Bad Gateway")
        } catch (e: SecurityException) {
            error(403, "Forbidden")
        } catch (e: RuntimeException) {
            // ここで投げると WebView は「通信の失敗」にしてしまう。理由の分かる答えにする
            error(500, "Internal Server Error")
        }
    }

    private fun serveLocal(source: PdfSource.Local): WebResourceResponse {
        val pfd = appContext.contentResolver.openFileDescriptor(source.uri, "r")
            ?: return error(404, "Not Found")
        val headers = mutableMapOf(NO_STORE)
        // 途中だけを読む頼みは受けない（Accept-Ranges を付けない）。WebView は頼みの始まりまでは
        // 読み飛ばすが終わりでは止めないので、頼みのたびにファイルの残りを全部読むことになる。
        // 端末の中のファイルなら、最初から一度に読む方が速くて確か。長さは読み込みの進み具合に使う
        val length = pfd.statSize
        if (length > 0) headers["Content-Length"] = length.toString()
        return WebResourceResponse(PDF_MIME, null, 200, "OK", headers, ParcelFileDescriptor.AutoCloseInputStream(pfd))
    }

    private fun serveRemote(source: PdfSource.Remote): WebResourceResponse {
        val cookieManager = CookieManager.getInstance()
        val cookie = if (cookieManager.acceptCookie()) cookieManager.getCookie(source.url) else null
        val request = Request.Builder()
            .url(source.url)
            .get()
            .setUserAgent(source.userAgent)
            .setReferrer(source.referrer)
            .setCookie(cookie)
            .build()

        val call = okHttpClient.newCall(request)
        synchronized(calls) {
            if (closed) return error(410, "Gone")
            calls += call
        }
        val response = call.execute()
        val body = response.body
        if (!response.isSuccessful || body == null) {
            val code = response.code
            response.close()
            return error(if (code in 400..599) code else 502, "Error")
        }

        // ネットの PDF も Accept-Ranges を付けず、最初から順に読ませる（上の serveDocument の理由）
        val headers = mutableMapOf(NO_STORE)
        response.header("Content-Length")?.let { headers["Content-Length"] = it }
        return WebResourceResponse(PDF_MIME, null, 200, "OK", headers, body.byteStream())
    }

    private fun error(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", code, reason, mapOf(NO_STORE), ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val HOST = "appassets.androidplatform.net"
        private const val ASSET_PREFIX = "/pdfjs/"
        const val DOCUMENT_PATH = "/pdf/document"
        private const val PDF_MIME = "application/pdf"
        private val NO_STORE = "Cache-Control" to "no-store"
    }
}
