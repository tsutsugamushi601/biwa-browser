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

package jp.hazuki.yuzubrowser.webview

import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.KeyEvent
import android.webkit.*

open class CustomWebViewClient : WebViewClient() {
    open fun doUpdateVisitedHistory(web: CustomWebView, url: String, isReload: Boolean) {}

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        if (view is CustomWebView)
            doUpdateVisitedHistory(view as CustomWebView, url, isReload)
    }

    open fun onFormResubmission(web: CustomWebView, dontResend: Message, resend: Message) {
        dontResend.sendToTarget()
    }

    override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) {
        if (view is CustomWebView)
            onFormResubmission(view as CustomWebView, dontResend, resend)
        else
            dontResend.sendToTarget()
    }

    open fun onLoadResource(web: CustomWebView, url: String) {}

    override fun onLoadResource(view: WebView, url: String) {
        if (view is CustomWebView)
            onLoadResource(view as CustomWebView, url)
    }

    open fun onPageFinished(web: CustomWebView, url: String) {}

    override fun onPageFinished(view: WebView, url: String) {
        WebNavigation.forgetChain(view)
        if (view is CustomWebView)
            onPageFinished(view as CustomWebView, url)
    }

    open fun onPageStarted(web: CustomWebView, url: String, favicon: Bitmap?) {}

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (view is CustomWebView)
            onPageStarted(view as CustomWebView, url, favicon)
    }

    open fun onDomContentLoaded(web: CustomWebView) {}

    open fun onPageChanged(web: CustomWebView, url: String, originalUrl: String, progress: Int, isLoading: Boolean) {}

    open fun onReceivedHttpAuthRequest(web: CustomWebView, handler: HttpAuthHandler, host: String, realm: String) {
        handler.cancel()
    }

    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
        if (view is CustomWebView)
            onReceivedHttpAuthRequest(view as CustomWebView, handler, host, realm)
        else
            handler.cancel()
    }

    open fun onReceivedLoginRequest(view: CustomWebView, realm: String, account: String?, args: String?) {}

    override fun onReceivedLoginRequest(view: WebView, realm: String, account: String?, args: String?) {
        if (view is CustomWebView)
            onReceivedLoginRequest(view as CustomWebView, realm, account, args)
    }

    open fun onReceivedSslError(web: CustomWebView, handler: SslErrorHandler, error: SslError) {
        handler.cancel()
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        if (view is CustomWebView)
            onReceivedSslError(view as CustomWebView, handler, error)
        else
            handler.cancel()
    }

    open fun onReceivedError(view: CustomWebView, errorCode: Int, description: CharSequence, url: Uri) {}

    override fun onReceivedError(view: WebView?, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame && view is CustomWebView)
            onReceivedError(view as CustomWebView, error.errorCode, error.description, request.url)
    }

    @Suppress("OverridingDeprecatedMember")
    override fun onReceivedError(view: WebView?, errorCode: Int, description: String, failingUrl: String) {
        if (view is CustomWebView)
            onReceivedError(view as CustomWebView, errorCode, description, Uri.parse(failingUrl))
    }

    open fun onScaleChanged(view: CustomWebView, oldScale: Float, newScale: Float) {}

    override fun onScaleChanged(view: WebView, oldScale: Float, newScale: Float) {
        if (view is CustomWebView)
            onScaleChanged(view as CustomWebView, oldScale, newScale)
    }

    open fun onUnhandledKeyEvent(view: CustomWebView, event: KeyEvent) {}

    override fun onUnhandledKeyEvent(view: WebView, event: KeyEvent) {
        if (view is CustomWebView)
            onUnhandledKeyEvent(view as CustomWebView, event)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        return if (view is CustomWebView)
            shouldInterceptRequest(view as CustomWebView, request)
        else
            null
    }

    open fun shouldInterceptRequest(web: CustomWebView, request: WebResourceRequest): WebResourceResponse? = null

    open fun shouldOverrideKeyEvent(web: CustomWebView, event: KeyEvent): Boolean = false

    /**
     * ページを描く別プロセス（レンダラ）が落ちた・メモリ不足で止められた。
     * true を返したら、その WebView はもう使えない（捨てて作り直す）。false だとアプリごと終わる。
     */
    open fun onRenderProcessGone(web: CustomWebView, didCrash: Boolean): Boolean = false

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        return if (view is CustomWebView)
            onRenderProcessGone(view as CustomWebView, detail.didCrash())
        else
            false
    }

    override fun shouldOverrideKeyEvent(view: WebView, event: KeyEvent): Boolean {
        return if (view is CustomWebView)
            shouldOverrideKeyEvent(view as CustomWebView, event)
        else
            false
    }

    open fun shouldOverrideUrlLoading(web: CustomWebView, url: String, uri: Uri): Boolean = false

    @Suppress("OverridingDeprecatedMember")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
        return if (view is CustomWebView)
            shouldOverrideUrlLoading(view as CustomWebView, url, Uri.parse(url))
        else
            false
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (view !is CustomWebView) return false
        val byUser = WebNavigation.decide(view, request)
        if (request.isForMainFrame && shouldOpenExternally(view, request.url)) return true
        if (request.isForMainFrame) {
            rewriteMainFrameUrl(view, request.url.toString())?.let {
                // 同じ URL が返ってきたら、この移動を止める（開き直さない）。
                // ここで直接 loadUrl すると、新しい窓（target=_blank rel=noopener）を作っている途中の WebView では
                // Chromium の中で止まってアプリごと落ちる。この呼び出しを抜けてから開き直す
                if (it != request.url.toString()) view.post { view.loadUrl(it) }
                return true
            }
        }
        WebNavigation.byUser = byUser
        try {
            return shouldOverrideUrlLoading(view, request.url.toString(), request.url)
        } finally {
            WebNavigation.byUser = null
        }
    }


    /**
     * ページ全体の移動の URL を書き換えるなら、その URL を返す（この WebView で開き直す）。iframe の中では呼ばれない。
     * 書き換えた URL でまた呼ばれるので、同じ URL を返し続けないこと。元と同じ URL を返すと、その移動を止める。
     */
    open fun rewriteMainFrameUrl(web: CustomWebView, url: String): String? = null

    /**
     * ページ全体の移動（リダイレクトを含む）のうち、この WebView では開かずに外のブラウザへ渡す物なら、
     * 渡したうえで true を返す。iframe の中の移動では呼ばれない。
     */
    open fun shouldOpenExternally(web: CustomWebView, uri: Uri): Boolean = false

    open fun onPageCommitVisible(web: CustomWebView, url: String) {}

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        if (view is CustomWebView && url != null) {
            onPageCommitVisible(view as CustomWebView, url)
        }
    }
}

/**
 * いま shouldOverrideUrlLoading で判定している移動が、人のタップ（とその転送）から来たか。
 * ページのスクリプトが勝手に動かした移動なら false。アドレス欄・ブックマークなどアプリから開いたときは null（人の操作）。
 * UI スレッドだけで読み書きする。包む側の client（CustomWebViewClientWrapper）を通っても同じ値が見えるよう、ここに置く。
 */
object WebNavigation {
    @JvmStatic
    var byUser: Boolean? = null
        internal set

    /** WebView ごとの、いま進んでいる移動がタップから始まったか（転送が続く間だけ覚える）。 */
    private val chainByUser = java.util.WeakHashMap<WebView, Boolean>()

    /**
     * この移動を人が起こしたか。サーバーの転送（30x）ではタップの印が消えるので、転送の元になった移動の値を引き継ぐ
     * （スクリプトが踏ませた URL を `302 Location: biwa:settings` などに転送させる抜け道を塞ぐ）。
     * 元の移動をページが起こしていない（アプリが開いた・アドレス欄から開いた）転送は、人の操作の続きとして扱う。
     */
    internal fun decide(view: WebView, request: WebResourceRequest): Boolean {
        if (request.isRedirect) return chainByUser[view] ?: true
        val gesture = request.hasGesture()
        chainByUser[view] = gesture
        return gesture
    }

    /** 読み終わったら、前の移動の値は引き継がない。 */
    internal fun forgetChain(view: WebView) {
        chainByUser.remove(view)
    }
}
