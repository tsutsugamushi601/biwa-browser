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

package jp.hazuki.yuzubrowser.browser

import android.util.Log
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.webkit.WebView
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.ai.AiRunner
import jp.hazuki.yuzubrowser.legacy.browser.BrowserController
import jp.hazuki.yuzubrowser.legacy.browser.BrowserManager
import jp.hazuki.yuzubrowser.legacy.webkit.TabType
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.utils.makeUrlFromQuery
import jp.hazuki.yuzubrowser.webview.SelectionMenuExtender
import org.biwa.core.BiwaCore
import org.json.JSONArray
import org.json.JSONException

/**
 * ページの文字を選んだときの浮くメニューに足す項目。
 *
 * - 「Biwa で検索」: 選んだ語を、設定の検索エンジンで新しいタブに開く
 *   （WebView の「ウェブ検索」は別のアプリに渡してしまう）
 * - 「ページ内検索」: 選んだ語でページ内検索を始める
 * - AI の操作: 接続先を設定してあり、選んだ文字を使う操作だけ（AI を使わない人には出さない）
 *
 * 選んだ文字は、押されたときにページから読む（メニューを出すたびには読まない）。
 */
internal class SelectionMenuItems(private val controller: BrowserController) : SelectionMenuExtender {

    /** 今出しているメニューの AI の項目（項目の id → 操作の id）。 */
    private val aiItems = mutableMapOf<Int, String>()

    override fun onPrepare(webView: WebView, menu: Menu): Boolean {
        if (menu.findItem(R.id.selection_menu_search) != null) return false
        menu.add(GROUP, R.id.selection_menu_search, ORDER, R.string.selection_menu_search)
        menu.add(GROUP, R.id.selection_menu_find, ORDER + 1, R.string.find_on_page)
        aiItems.clear()
        readyAiActions().forEachIndexed { i, (id, label) ->
            val itemId = AI_ITEM_IDS[i]
            menu.add(GROUP, itemId, ORDER + 2 + i, label)
            aiItems[itemId] = id
        }
        return true
    }

    override fun onItemClicked(webView: WebView, mode: ActionMode, item: MenuItem): Boolean {
        val itemId = item.itemId
        val aiAction = aiItems[itemId]
        if (itemId != R.id.selection_menu_search && itemId != R.id.selection_menu_find && aiAction == null) return false
        webView.evaluateJavascript(SELECTION_JS) { raw ->
            val text = decodeJsString(raw)?.trim().orEmpty()
            mode.finish()
            if (text.isEmpty()) return@evaluateJavascript
            when {
                itemId == R.id.selection_menu_search -> search(text)
                itemId == R.id.selection_menu_find -> controller.showFindOnPage(text.take(FIND_MAX_CHARS))
                aiAction != null -> AiRunner.of(controller).run(aiAction, controller.currentTabNo, selection = text)
            }
        }
        return true
    }

    private fun search(text: String) {
        val tab = controller.currentTabData ?: return
        val url = text.take(SEARCH_MAX_CHARS).makeUrlFromQuery(AppPrefs.search_url.get(), "%s")
        controller.loadUrl(tab, url, BrowserManager.LOAD_URL_TAB_NEW_RIGHT, TabType.WINDOW)
    }

    /** 接続先を設定してあり、選んだ文字を使う AI の操作（id と名前）。多すぎるとメニューが長くなるので先頭から。 */
    private fun readyAiActions(): List<Pair<String, String>> = try {
        BiwaCore.get(controller.activity).aiSummary().actions
            .filter { it.enabled && it.ready && it.usesSelection }
            .take(AI_ITEM_IDS.size)
            .map { it.id to it.label }
    } catch (e: Exception) {
        // AI の設定が読めなくても、検索とページ内検索は出す
        Log.w(TAG, "aiSummary", e)
        emptyList()
    }

    private companion object {
        const val TAG = "SelectionMenuItems"
        const val GROUP = 0x0b1a
        /** WebView の項目（コピー・共有など）の後ろに並べる。 */
        const val ORDER = Menu.CATEGORY_SECONDARY + 50
        const val SEARCH_MAX_CHARS = 500
        const val FIND_MAX_CHARS = 200
        val AI_ITEM_IDS = intArrayOf(R.id.selection_menu_ai_1, R.id.selection_menu_ai_2, R.id.selection_menu_ai_3)

        const val SELECTION_JS =
            "(function(){var s=window.getSelection&&window.getSelection();return s?s.toString():'';})()"

        /** evaluateJavascript の答え（JSON の文字列）を戻す。 */
        fun decodeJsString(raw: String?): String? {
            if (raw == null || raw == "null") return null
            return try {
                JSONArray("[$raw]").optString(0, null)
            } catch (e: JSONException) {
                null
            }
        }
    }
}
