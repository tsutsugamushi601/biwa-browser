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

package jp.hazuki.yuzubrowser.webview

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.annotation.MainThread
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import java.security.SecureRandom
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * 表示中のページの HTML を ArrayBuffer（バイト列）で受け取る口（設計資料「WebView・Kotlin・Rust 高速化」の
 * WebMessageListener＋TYPE_ARRAY_BUFFER）。
 *
 * evaluateJavascript で受け取ると、数 MB の HTML が JSON の文字列に書き直されて届き、UI スレッドで元に戻すことになる。
 * この口ではページが UTF-8 のバイト列のまま送り、文字に戻すのは裏のスレッドで行う。
 *
 * 流れ: ページの始めにスクリプトが "hello" を送る → アプリはそのページへの返事の口を覚える →
 * 欲しいときに "html:合言葉" を送る → ページは「合言葉＋改行＋HTML」のバイト列を返す。
 * 受け口は window から消すので、ページのほかのスクリプトからは使えない。合言葉は古い答えを取り違えないためのもの。
 */
object PageHtmlBridge : PageScriptBridge {
    private const val TIMEOUT_MS = 3_000L

    override val id = "page-html"

    override val enabled: Boolean
        get() = WebViewInfo.bridgeSafe && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)

    override val script: String = """
(function(){
  var o = window.__BRIDGE__;
  try { delete window.__BRIDGE__; } catch (e) {}
  if (!o || window !== window.top) return;
  var enc = new TextEncoder();
  o.onmessage = function(e){
    var d = e.data;
    if (typeof d !== 'string' || d.indexOf('html:') !== 0) return;
    var html = '';
    try { var el = document.documentElement; html = el ? el.outerHTML : ''; } catch (x) {}
    var head = enc.encode(d.substring(5) + '\n');
    var body = enc.encode(html);
    var out = new Uint8Array(head.length + body.length);
    out.set(head, 0);
    out.set(body, head.length);
    o.postMessage(out.buffer);
  };
  o.postMessage('hello');
})();
""".trimIndent()

    private class Pending(
        val nonce: String,
        val maxChars: Int,
        val callback: (String?) -> Unit,
        val timeout: Runnable,
    )

    private val main = Handler(Looper.getMainLooper())
    private val decoder = Executors.newSingleThreadExecutor { Thread(it, "biwa-page-html").apply { isDaemon = true } }
    private val random = SecureRandom()

    /** WebView ごとの、今のページへの返事の口（ページが変わると次の "hello" で置き換わる）。UI スレッドだけで触る。 */
    private val replies = WeakHashMap<WebView, (String) -> Unit>()
    private val pending = WeakHashMap<WebView, Pending>()

    /**
     * 今のページの HTML を頼む。この口が使えないときは false を返し、[callback] は呼ばない。
     * true のときは必ず1回、UI スレッドで [callback] を呼ぶ。null は「答えがなかった（ほかの方法で取り直して）」、
     * 空の文字は「取れたが大きすぎる・空だった」。
     */
    @MainThread
    fun request(webView: WebView, maxChars: Int, callback: (String?) -> Unit): Boolean {
        if (!enabled) return false
        val reply = replies[webView] ?: return false
        finish(webView, null)
        val nonce = random.nextLong().toULong().toString(36)
        val timeout = Runnable { finish(webView, null) }
        pending[webView] = Pending(nonce, maxChars, callback, timeout)
        main.postDelayed(timeout, TIMEOUT_MS)
        try {
            reply("html:$nonce")
        } catch (e: RuntimeException) {
            finish(webView, null)
        }
        return true
    }

    override fun onMessage(view: WebView, data: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit) {
        if (!isMainFrame || data != "hello") return
        // 新しいページになった。前のページへの頼みは答えが来ないので、ほかの方法に回す
        finish(view, null)
        replies[view] = reply
    }

    override fun onBinary(view: WebView, data: ByteArray, sourceOrigin: Uri, isMainFrame: Boolean) {
        if (!isMainFrame) return
        val p = pending[view] ?: return
        val nl = data.indexOf('\n'.code.toByte())
        if (nl <= 0 || String(data, 0, nl, Charsets.US_ASCII) != p.nonce) return
        pending.remove(view)
        main.removeCallbacks(p.timeout)
        val started = System.nanoTime()
        decoder.execute {
            // UTF-8 は1文字1〜4バイト。文字数の上限の4倍を超えるバイト列は文字に戻すまでもなく大きすぎる
            val html = if (data.size - nl - 1 > p.maxChars.toLong() * 4) {
                ""
            } else {
                String(data, nl + 1, data.size - nl - 1, Charsets.UTF_8).let { if (it.length > p.maxChars) "" else it }
            }
            BiwaProbe.record("bridge.pageHtml", System.nanoTime() - started)
            main.post { p.callback(html) }
        }
    }

    /** WebView を捨てるとき。返事の口が WebView を掴んだまま残らないように外す。 */
    @MainThread
    fun forget(webView: WebView) {
        finish(webView, null)
        replies.remove(webView)
    }

    @MainThread
    private fun finish(view: WebView, html: String?) {
        val p = pending.remove(view) ?: return
        main.removeCallbacks(p.timeout)
        p.callback(html)
    }
}
