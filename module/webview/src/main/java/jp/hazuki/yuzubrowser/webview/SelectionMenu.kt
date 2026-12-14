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

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.util.Log
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.WebView

/**
 * ページの文字を選んだときに出る浮くメニューへ、ブラウザが自分の項目を足すための口。
 *
 * WebView は文字を選ぶと、自分の [ActionMode.Callback] で浮くメニューを出す。
 * [NormalWebView] はそれを [SelectionActionModeCallback] で包み、画面（Activity）が
 * [Provider] なら、その [SelectionMenuExtender] の項目を足す。WebView の項目はそのまま残る。
 */
interface SelectionMenuExtender {

    /**
     * 足す項目を [menu] に入れる。WebView はメニューを何度も作り直すので、
     * 足した項目がまだ残っていれば何もしない。何か足したら true。
     */
    fun onPrepare(webView: WebView, menu: Menu): Boolean

    /** 足した項目が押されたら処理して true。WebView の項目なら false。 */
    fun onItemClicked(webView: WebView, mode: ActionMode, item: MenuItem): Boolean

    /** 項目を足す画面が持つ。 */
    interface Provider {
        val selectionMenuExtender: SelectionMenuExtender?
    }
}

/** Context をたどって、項目を足す画面を探す（無ければ null）。 */
internal fun Context.findSelectionMenuExtender(): SelectionMenuExtender? {
    var c: Context? = this
    while (c != null) {
        if (c is SelectionMenuExtender.Provider) return c.selectionMenuExtender
        c = (c as? ContextWrapper)?.baseContext
    }
    return null
}

/**
 * WebView の浮くメニューの [ActionMode.Callback] を包み、[extender] の項目を足す。
 * 足す側で何が起きても、WebView のメニュー（コピーなど）は使えるままにする。
 */
internal class SelectionActionModeCallback(
    private val base: ActionMode.Callback,
    private val webView: WebView,
    private val extender: SelectionMenuExtender,
) : ActionMode.Callback2() {

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
        val created = base.onCreateActionMode(mode, menu)
        if (created) addItems(menu)
        return created
    }

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        val changed = base.onPrepareActionMode(mode, menu)
        return addItems(menu) || changed
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        val handled = try {
            extender.onItemClicked(webView, mode, item)
        } catch (e: RuntimeException) {
            Log.w(TAG, "selection menu click", e)
            false
        }
        return handled || base.onActionItemClicked(mode, item)
    }

    override fun onDestroyActionMode(mode: ActionMode) {
        base.onDestroyActionMode(mode)
    }

    override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
        // 浮くメニューの位置は選んだ文字の位置。WebView の答えをそのまま使う
        if (base is ActionMode.Callback2) {
            base.onGetContentRect(mode, view, outRect)
        } else {
            super.onGetContentRect(mode, view, outRect)
        }
    }

    private fun addItems(menu: Menu): Boolean = try {
        extender.onPrepare(webView, menu)
    } catch (e: RuntimeException) {
        Log.w(TAG, "selection menu", e)
        false
    }

    private companion object {
        const val TAG = "SelectionMenu"
    }
}
