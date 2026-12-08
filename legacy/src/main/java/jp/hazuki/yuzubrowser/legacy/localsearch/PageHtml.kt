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

package jp.hazuki.yuzubrowser.legacy.localsearch

import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.PageHtmlBridge
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONException
import org.json.JSONTokener
import kotlin.coroutines.resume

/** これより大きい HTML は扱わない（UTF-8 で Rust 側の上限 16 MB を超えにくく、メモリも食い過ぎない大きさ）。 */
private const val MAX_HTML_CHARS = 8 * 1024 * 1024

private const val OUTER_HTML_JS =
    "(function(){var d=document.documentElement;return d?d.outerHTML:'';})()"

/**
 * いま表示しているページの HTML（スクリプトで組み立てた後の DOM。ログイン後のページもそのまま）を取り出す。
 * メインスレッドから呼ぶ。取れなければ null。答えもメインスレッドで返す。
 *
 * 使えれば ArrayBuffer の口（[PageHtmlBridge]。JSON の書き直しなし・文字に戻すのは裏のスレッド）で受け取る。
 * 口がない・答えがないときは、これまでどおり evaluateJavascript（JSON の文字列）で受け取る。
 */
fun CustomWebView.readOuterHtml(callback: (String?) -> Unit) {
    if (PageHtmlBridge.request(webView, MAX_HTML_CHARS) { html ->
            if (html != null) callback(html.takeIf { it.isNotBlank() }) else readOuterHtmlByScript(callback)
        }) return
    readOuterHtmlByScript(callback)
}

private fun CustomWebView.readOuterHtmlByScript(callback: (String?) -> Unit) {
    try {
        evaluateJavascript(OUTER_HTML_JS) { result -> callback(decodeJsString(result)) }
    } catch (e: RuntimeException) {
        // WebView が壊れている・破棄済み
        callback(null)
    }
}

suspend fun CustomWebView.awaitOuterHtml(): String? = suspendCancellableCoroutine { cont ->
    readOuterHtml { if (cont.isActive) cont.resume(it) }
}

/** evaluateJavascript の結果（JSON の文字列）を元の文字列に戻す。 */
internal fun decodeJsString(result: String?): String? {
    if (result.isNullOrEmpty() || result == "null" || result.length > MAX_HTML_CHARS * 2) return null
    return try {
        (JSONTokener(result).nextValue() as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_HTML_CHARS }
    } catch (e: JSONException) {
        null
    }
}

/**
 * 画面をまたいで大きな HTML を渡す置き場（Intent に入れると TransactionTooLargeException になるため）。
 * 1つだけ持つ。受け取った側が [take] で取り出すと消える。
 */
object PageHtmlHolder {
    private var token: String? = null
    private var html: String? = null

    @Synchronized
    fun put(value: String): String {
        val t = System.nanoTime().toString()
        token = t
        html = value
        return t
    }

    @Synchronized
    fun take(t: String?): String? {
        if (t == null || t != token) return null
        val v = html
        token = null
        html = null
        return v
    }
}
