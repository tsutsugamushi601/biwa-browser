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
import android.net.Uri
import android.webkit.WebView
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

/**
 * アプリの中の PDF ビューア（PDF.js）の入口。
 * 開けない時（設定がオフ・WebView が古い・PDF でない）は false を返すので、呼んだ側は今まで通りに動く。
 */
object PdfViewer {

    /** 入れてある PDF.js（v6）が動く WebView（Chrome）の版。PDF.js を上げたら合わせる。 */
    private const val MIN_WEBVIEW_MAJOR = 125

    /** 画面に出ているビューアの数（UI スレッドだけで触る）。 */
    private var visibleViewers = 0

    /**
     * ビューアが画面に出ているか。ブラウザは裏に回ると WebView.pauseTimers() を呼ぶが、
     * これはアプリの中の全部の WebView を止めるので、出ている間は呼ばないでもらう。
     */
    @JvmStatic
    val isOnScreen: Boolean
        get() = visibleViewers > 0

    internal fun onViewerStarted() {
        visibleViewers++
    }

    internal fun onViewerStopped() {
        if (visibleViewers > 0) visibleViewers--
    }

    private fun isEnabled(): Boolean = AppPrefs.pdf_viewer.get() && isWebViewSupported()

    internal fun isWebViewSupported(): Boolean {
        val version = runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull() ?: return false
        val major = version.substringBefore('.').toIntOrNull() ?: return false
        return major >= MIN_WEBVIEW_MAJOR
    }

    /** ページの PDF リンク（ダウンロードとして渡された物）を開く。開いたら true。 */
    @JvmStatic
    fun openRemote(
        context: Context,
        url: String,
        referrer: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        contentLength: Long,
    ): Boolean {
        if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) return false
        if (!PdfSupport.isPdf(mimeType, url, contentDisposition) || !isEnabled()) return false
        val source = PdfSource.Remote(
            url = url,
            referrer = referrer,
            userAgent = userAgent,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            contentLength = contentLength,
            name = PdfSupport.displayName(url, contentDisposition),
        )
        context.startActivity(PdfViewerActivity.intent(context, source))
        return true
    }

    /** ダウンロード済みのファイルを開く。PDF でなければ何もしない。開いたら true。 */
    @JvmStatic
    fun openDownloaded(context: Context, uri: Uri, name: String, mimeType: String): Boolean {
        // ページのリンクの時（openRemote）と同じ決め方にそろえる
        if (!PdfSupport.isPdfFile(mimeType, name) || !isEnabled()) return false
        val source = PdfSource.Local(uri = uri, name = name, mimeType = "application/pdf", downloaded = true)
        context.startActivity(PdfViewerActivity.intent(context, source))
        return true
    }
}
