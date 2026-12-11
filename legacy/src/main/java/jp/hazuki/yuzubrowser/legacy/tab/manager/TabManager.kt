/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.tab.manager

import android.view.View
import jp.hazuki.yuzubrowser.webview.CustomWebView

interface TabManager {
    fun add(web: CustomWebView, view: View): MainTabData

    fun addTab(index: Int, tabData: MainTabData)

    fun setCurrentTab(no: Int)

    fun remove(no: Int)

    fun move(from: Int, to: Int): Int

    fun indexOf(id: Long): Int

    fun size(): Int

    val isEmpty: Boolean

    val isFirst: Boolean

    val isLast: Boolean

    fun isFirst(no: Int): Boolean

    fun isLast(no: Int): Boolean

    val lastTabNo: Int

    val currentTabNo: Int

    fun swap(a: Int, b: Int)

    val currentTabData: MainTabData?

    /** 今のタブ。ただし WebView がまだ無ければ作らずに null（作ると保存したページを読み込み始める）。 */
    val currentTabDataIfLoaded: MainTabData?

    /** その番号のタブ。WebView がまだ無ければ作らずに null。 */
    fun getIfLoaded(no: Int): MainTabData?

    operator fun get(no: Int): MainTabData?

    operator fun get(web: CustomWebView): MainTabData?

    /** 生きている WebView の中からだけ探す（見つからなくても作り直さない）。 */
    fun findLoaded(web: CustomWebView): MainTabData?

    /**
     * WebView を保存せずに捨てる（レンダラが落ちて使えなくなったとき）。
     * 次にそのタブを使うときに、最後に保存した状態（無ければ URL）から作り直す。
     */
    fun discardWebView(tab: MainTabData)

    /** 生きている WebView を keep 個まで減らす（いまのタブは残す。減らす分は状態を保存してから捨てる）。 */
    fun trimLiveTabs(keep: Int)

    fun getIndexData(no: Int): TabIndexData?

    fun getIndexData(id: Long): TabIndexData?

    fun searchParentTabNo(id: Long): Int

    fun destroy()

    fun saveData()

    fun loadData()

    fun clear()

    fun clearExceptPinnedTab()

    fun onPreferenceReset()

    fun onLayoutCreated()

    val loadedData: List<MainTabData>

    val indexDataList: List<TabIndexData>

    fun takeThumbnailIfNeeded(data: MainTabData?)

    fun removeThumbnailCache(url: String?)

    /** 保存したサムネイルを裏で読み、読めたら UI スレッドで onLoaded を呼ぶ（タブ一覧に出すとき用） */
    fun loadThumbnail(data: TabIndexData, onLoaded: (android.graphics.Bitmap) -> Unit)

    fun forceTakeThumbnail(data: MainTabData)
}
