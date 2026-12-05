/*
 * Copyright 2021 Hazuki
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

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.security.SecureRandom

/**
 * ページの DOMContentLoaded をアプリへ知らせる。
 *
 * 以前は @JavascriptInterface（ページから Java のメソッドを直接呼べる口）を使っていたが、仕様に合わせて
 * WebViewCompat.addWebMessageListener（文字のメッセージだけを受ける口）と
 * WebViewCompat.addDocumentStartJavaScript（文書の始めに自動で入るスクリプト）に置き換えた。
 * - 受けるのはメインフレームから届いた、この WebView 用の合言葉だけ。
 * - 口の名前と合言葉は WebView ごとの乱数にして、ページから見分けたりなりすましたりしにくくする。
 * - どのサイトでも起きる出来事なのでオリジンは絞らない（"*"）。この口でできるのは「読み込み完了」の通知だけ。
 */
internal class WebViewCallback(
    private val listener: OnWebViewListener
) {
    private val objectName = "_b" + randomToken()
    private val secretKey = randomToken()

    /** 文書の始めに自動で入れる機能がない古い WebView のときだけ true。ページの読み込み開始ごとに手で入れる。 */
    var needsManualInject = false
        private set

    fun install(webView: WebView) {
        // メッセージの口がない古い WebView（2020 年より前の版）では通知を諦める
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return

        WebViewCompat.addWebMessageListener(webView, objectName, ALL_ORIGINS) { _, message, _, isMainFrame, _ ->
            if (isMainFrame && message.data == secretKey) {
                listener.onDomContentLoaded()
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, createInjectScript(), ALL_ORIGINS)
        } else {
            needsManualInject = true
        }
    }

    fun createInjectScript(): String {
        // 手で入れる古い WebView では、入れた時点で読み込みが終わっていることがあるので readyState も見る
        return "(function(){if(window!==window.top)return;var o=window.$objectName;if(!o)return;" +
            "var f=function(){o.postMessage('$secretKey')};" +
            "if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',f);else f();})()"
    }

    companion object {
        private val ALL_ORIGINS = setOf("*")

        private val random = SecureRandom()

        private fun randomToken(): String = random.nextLong().toULong().toString(36)
    }

    interface OnWebViewListener {
        fun onDomContentLoaded()
    }
}
