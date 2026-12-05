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

import android.content.Context
import android.util.Log
import android.widget.Toast
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.webview.CustomWebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.CoreException

/**
 * 「後で読む」と端末内メモ検索（Rust の端末内検索）をつなぐ。
 *
 * 保存は利用者が「後で読む」を押したページだけ（勝手に貯めない）。文書の id は `ril:<保存した時刻>`。
 */
object LocalSearchIndex {
    private const val TAG = "LocalSearch"
    private const val RIL_PREFIX = "ril:"

    /** 画面を閉じても保存を最後まで続けるための入れ物（アプリが生きている間）。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun readItLaterDocId(time: Long) = "$RIL_PREFIX$time"

    /** `ril:<時刻>` なら時刻を返す。 */
    fun readItLaterTime(docId: String): Long? =
        if (docId.startsWith(RIL_PREFIX)) docId.substring(RIL_PREFIX.length).toLongOrNull() else null

    /** 「後で読む」に保存したページを、表示中の DOM から本文を取り出して検索に入れる。メインスレッドから呼ぶ。 */
    fun indexReadItLater(context: Context, time: Long, url: String, title: String, webView: CustomWebView) {
        val app = context.applicationContext
        webView.readOuterHtml { html ->
            if (html == null) {
                Log.w(TAG, "page html not available; not indexed")
                return@readOuterHtml
            }
            scope.launch {
                try {
                    val r = BiwaCore.get(app).ragIndexHtml(
                        readItLaterDocId(time), url, html, title, LocalSearchPrefs.settings(app),
                    )
                    r.embeddingNotice?.let {
                        Toast.makeText(app, app.getString(R.string.local_search_embedding_skipped, it), Toast.LENGTH_LONG).show()
                    }
                } catch (e: CoreException.UserFacing) {
                    // 本文の無いページなど。「後で読む」への保存はできているので、検索に入らないだけ
                    Log.i(TAG, "not indexed: ${e.userMessage}")
                } catch (e: CoreException) {
                    Log.w(TAG, "index failed", e)
                }
            }
        }
    }

    /** 「後で読む」から消した物を検索からも消す。 */
    fun deleteReadItLater(context: Context, times: List<Long>) {
        if (times.isEmpty()) return
        val app = context.applicationContext
        scope.launch {
            val core = BiwaCore.get(app)
            for (t in times) {
                try {
                    core.ragDeleteDocument(readItLaterDocId(t))
                } catch (e: CoreException) {
                    Log.w(TAG, "delete failed", e)
                }
            }
        }
    }

    /** 「後で読む」の一覧に無くなった文書を検索から片付ける（別の経路で消えた分）。 */
    fun removeOrphans(context: Context, keepTimes: Set<Long>) {
        val app = context.applicationContext
        scope.launch {
            try {
                val core = BiwaCore.get(app)
                for (id in core.ragDocumentIds()) {
                    val t = readItLaterTime(id) ?: continue
                    if (t !in keepTimes) core.ragDeleteDocument(id)
                }
            } catch (e: CoreException) {
                Log.w(TAG, "cleanup failed", e)
            }
        }
    }
}
