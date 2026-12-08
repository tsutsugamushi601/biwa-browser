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
import android.webkit.WebView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.security.SecureRandom

/**
 * どのページにも文書の始めに入れるスクリプトと、そのスクリプトからのメッセージの受け口の組。
 * （広告ブロックの見た目の非表示などで使う。@JavascriptInterface は使わない）
 *
 * スクリプトの中の `__BRIDGE__` は、ページの中で受け口を指す名前（WebView ごとではなくプロセスで1つの乱数）に置き換わる。
 * 受け口は文字列のメッセージを [onMessage] に、ArrayBuffer（大きな受け渡し用）を [onBinary] に渡す。返事は reply で文字列を返す。
 *
 * スクリプトの書き方の決まり（設計資料「WebView・Kotlin・Rust 高速化」の WebMessageListener の欠陥への備え）:
 * 受け口は最初に `var o = window.__BRIDGE__;` で手元に取り、すぐ `delete window.__BRIDGE__` する。
 * 以後は `o.postMessage(...)` と `o.onmessage = ...` だけを使い、文字列に足す・await する・JSON にする などはしない。
 */
interface PageScriptBridge {
    /** 区別用の名前（同じ名前は1つしか入らない）。 */
    val id: String

    /** 文書の始めに入れるスクリプト。 */
    val script: String

    /**
     * ページからのメッセージ（UI スレッドで呼ばれる）。
     * @param view メッセージを送ったフレームのある WebView
     * @param sourceOrigin 送ったフレームのオリジン（ページの自己申告ではない）
     */
    fun onMessage(view: WebView, data: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit)

    /** ページから ArrayBuffer で届いたメッセージ（UI スレッドで呼ばれる。重い処理はほかのスレッドへ）。 */
    fun onBinary(view: WebView, data: ByteArray, sourceOrigin: Uri, isMainFrame: Boolean) = Unit

    /** false なら WebView に入れない（[WebViewInfo.bridgeSafe] でない端末で、アプリの中身を渡す口を出さないため）。 */
    val enabled: Boolean get() = true

    companion object {
        private val bridges = LinkedHashMap<String, Pair<String, PageScriptBridge>>()
        private val random = SecureRandom()

        /** WebView を作る前に登録しておく（登録より前に作った WebView には入らない）。 */
        @JvmStatic
        @Synchronized
        fun register(bridge: PageScriptBridge) {
            if (bridges.containsKey(bridge.id)) return
            val name = "_p" + random.nextLong().toULong().toString(36)
            bridges[bridge.id] = name to bridge
        }

        @Synchronized
        private fun snapshot(): List<Pair<String, PageScriptBridge>> = bridges.values.toList()

        private val ALL_ORIGINS = setOf("*")

        /** WebView に入れる。文書の始めに入れられない古い WebView なら false（ページごとに [manualScripts] を流す）。 */
        internal fun install(webView: WebView): Boolean {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return true
            register(PageHtmlBridge)
            val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            for ((name, bridge) in snapshot()) {
                if (!bridge.enabled) continue
                WebViewCompat.addWebMessageListener(webView, name, ALL_ORIGINS) { view, message, origin, isMainFrame, replyProxy ->
                    if (message.type == WebMessageCompat.TYPE_ARRAY_BUFFER) {
                        bridge.onBinary(view, message.arrayBuffer, origin, isMainFrame)
                        return@addWebMessageListener
                    }
                    val data = message.data ?: return@addWebMessageListener
                    bridge.onMessage(view, data, origin, isMainFrame) { replyProxy.postMessage(it) }
                }
                if (documentStart) {
                    WebViewCompat.addDocumentStartJavaScript(webView, bridge.script.replace("__BRIDGE__", name), ALL_ORIGINS)
                }
            }
            return documentStart
        }

        internal fun manualScripts(): List<String> =
            snapshot().filter { it.second.enabled }.map { (name, bridge) -> bridge.script.replace("__BRIDGE__", name) }
    }
}
