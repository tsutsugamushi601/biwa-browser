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

/**
 * 端末の WebView の版。
 *
 * 149.0.7827.155 より前の WebView には、ページの受け口（WebMessageListener）の入れ物がページ側の
 * Object.prototype を受け継いでしまい、ページになりすまされることがある欠陥がある（設計資料「WebView・Kotlin・Rust 高速化」）。
 * その端末では、アプリの中身（ページの HTML など）を渡す口を出さない（[bridgeSafe]）。
 */
object WebViewInfo {
    private const val TAG = "WebViewInfo"
    private val SAFE = listOf(149, 0, 7827, 155)

    /** 例 "160.0.7998.12"。分からなければ null。 */
    val versionName: String? by lazy {
        runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull()
    }

    /** 受け口の欠陥が直った版か。版が読めないときは安全側（false）。 */
    val bridgeSafe: Boolean by lazy {
        val ok = isAtLeast(versionName, SAFE)
        if (!ok) Log.w(TAG, "WebView $versionName is older than ${SAFE.joinToString(".")}; app-data bridges are off")
        ok
    }

    internal fun isAtLeast(version: String?, min: List<Int>): Boolean {
        if (version == null) return false
        val parts = version.split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        for (i in min.indices) {
            val v = parts.getOrElse(i) { 0 }
            if (v != min[i]) return v > min[i]
        }
        return true
    }
}
