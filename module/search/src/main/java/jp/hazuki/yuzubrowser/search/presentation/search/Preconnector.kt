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

package jp.hazuki.yuzubrowser.search.presentation.search

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.UiThread
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.search.model.SearchSuggestModel
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.webview.Speculation

/**
 * 検索画面で「次に開きそうな相手」へ、通信の準備（名前解決と暗号化の握手）だけ先に済ませておく
 * （設計資料「WebView・Kotlin・Rust 高速化」3.3 の Stage 2。ページの中身は取りに行かない）。
 *
 * - 画面を開いたとき: 選んでいる検索サイト
 * - 候補が出たとき: 候補の先頭にある履歴・ブックマークのページ
 *
 * 候補の先頭が [SETTLE_MS] の間変わらなければ、さらに先へ進む（Stage 3・4）。
 * - そのページの HTML を先に取る（[Speculation.prefetch]）
 * - 打った文字がそのページのアドレスの書き出しと合っていれば、今のタブの裏で描いておく（[Speculation.prerender]）
 *
 * 同じ相手には1画面で1回だけ。プライベートモードでは何もしない。対応していない WebView でも何もしない。
 */
internal class Preconnector(private val context: Context, private val query: () -> String) {
    private val done = HashSet<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private val profile: Profile? by lazy(LazyThreadSafetyMode.NONE) { defaultProfile() }

    /** 検索サイトの URL のひな形（`%s` 入り）から相手を取り出して準備する。 */
    @UiThread
    fun searchProvider(template: String?) {
        if (template.isNullOrEmpty()) return
        preconnect(template.replace("%s", ""))
    }

    /** 候補の一覧の先頭のページ（あれば）を準備する。 */
    @UiThread
    fun suggestions(list: List<SearchSuggestModel>?) {
        val first = list?.firstOrNull { it is SearchSuggestModel.HistoryModel } as? SearchSuggestModel.HistoryModel
        pending?.let { handler.removeCallbacks(it) }
        pending = null
        val url = first?.url ?: return
        preconnect(url)
        val typed = query()
        pending = Runnable {
            pending = null
            Speculation.prefetch(context, url)
            if (looksTyped(typed, url)) Speculation.prerender(context, url)
        }.also { handler.postDelayed(it, SETTLE_MS) }
    }

    /** 画面を閉じるとき。待っている先読みをやめる（用意済みの物は BrowserActivity が片付ける）。 */
    @UiThread
    fun close() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }

    /** 打った文字（3文字以上）が、https:// と www. を除いたアドレスの書き出しと合うか。 */
    private fun looksTyped(typed: String, url: String): Boolean {
        val t = typed.trim().lowercase()
        if (t.length < 3) return false
        val bare = url.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        return bare.startsWith(t.removePrefix("https://").removePrefix("http://").removePrefix("www."))
    }

    @UiThread
    private fun preconnect(url: String) {
        if (AppPrefs.private_mode.get()) return
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return
        val origin = if (uri.port > 0) "$scheme://$host:${uri.port}/" else "$scheme://$host/"
        if (!done.add(origin)) return
        val p = profile ?: return
        try {
            p.preconnect(origin)
        } catch (e: RuntimeException) {
            Log.w(TAG, "preconnect failed", e)
        }
    }

    private fun defaultProfile(): Profile? = try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.PRECONNECT)
        ) {
            ProfileStore.getInstance().getProfile(Profile.DEFAULT_PROFILE_NAME)
        } else {
            null
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "profile unavailable", e)
        null
    }

    private companion object {
        const val TAG = "Preconnector"
        const val SETTLE_MS = 400L
    }
}
