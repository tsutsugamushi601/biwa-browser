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

import android.util.Log
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 決まったサイト（オリジン）にだけ、文書の始めに入れるスクリプト。
 * どのページにも入れる [PageScriptBridge] と違い、対象のサイトの外では何もしない（ふつうのサイトを遅くしない）。
 *
 * 対象のオリジンは [setOrigins] で後から変えられる。変えたら WebView ごとに [refresh] で入れ直す
 * （次に開く文書から効く）。WebView を作ったときは [NormalWebView] が [refresh] を呼ぶ。
 * 文書の始めに入れる機能がない古い WebView では何もしない。
 */
class ScopedDocumentStartScript(
    /** 区別用の名前（同じ名前は1つしか登録されない）。 */
    val id: String,
    private val sourceProvider: () -> String,
) {
    @Volatile
    private var origins: Set<String> = emptySet()

    @Volatile
    private var version = 0

    private val source by lazy(sourceProvider)

    /** 対象のオリジン（"https://example.com" の形）。空にすると、どこにも入らない。 */
    @Synchronized
    fun setOrigins(newOrigins: Set<String>) {
        if (newOrigins == origins) return
        origins = newOrigins.toSet()
        version++
    }

    private class Installed(val version: Int, val handler: ScriptHandler?)

    companion object {
        private const val TAG = "ScopedDocStartScript"

        private val scripts = CopyOnWriteArrayList<ScopedDocumentStartScript>()

        /** UI スレッドからだけ触る。 */
        private val installed = WeakHashMap<WebView, HashMap<String, Installed>>()

        @JvmStatic
        fun register(script: ScopedDocumentStartScript) {
            if (scripts.none { it.id == script.id }) scripts += script
        }

        /** UI スレッドで呼ぶ。対象のオリジンが変わったスクリプトだけ入れ直す。 */
        @JvmStatic
        fun refresh(webView: WebView) {
            if (scripts.isEmpty()) return
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            val map = installed.getOrPut(webView) { HashMap() }
            for (script in scripts) {
                // 先に版を読む（オリジンが後から増えても、版が古いままなので次の refresh で入れ直す）
                val version = script.version
                val current = map[script.id]
                if (current != null && current.version == version) continue
                current?.handler?.remove()
                val origins = script.origins
                val handler = if (origins.isEmpty()) {
                    null
                } else {
                    try {
                        WebViewCompat.addDocumentStartJavaScript(webView, script.source, origins)
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "bad origin rule for ${script.id}", e)
                        null
                    }
                }
                map[script.id] = Installed(version, handler)
            }
        }
    }
}
