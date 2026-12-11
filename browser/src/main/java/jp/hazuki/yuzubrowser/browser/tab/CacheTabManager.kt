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

package jp.hazuki.yuzubrowser.browser.tab

import android.app.ActivityManager
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import jp.hazuki.yuzubrowser.browser.BrowserActivity
import jp.hazuki.yuzubrowser.core.utility.utils.ArrayUtils
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.tab.manager.MainTabData
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabCache
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabFaviconManager
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabIndexData
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabManager
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabStorage
import jp.hazuki.yuzubrowser.legacy.tab.manager.ThumbnailManager
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.WebViewFactory
import java.util.Collections

class CacheTabManager internal constructor(
    private val mWebBrowser: BrowserActivity,
    factory: WebViewFactory,
    private val faviconManager: FaviconManager
) : TabManager, TabCache.OnCacheOverFlowListener<MainTabData> {

    private var mCurrentNo = -1
    private var currentId: Long = 0
    private var cleared = false
    // 数が上限を超えたら、ふつうのタブ → 読み込みを待っている裏のタブ（外しても開けば URL から読む）
    // → 固定したタブ の順に、古く使った物から外す。今のタブは外さない
    private val mTabCache: TabCache<MainTabData> = TabCache(liveTabLimit(mWebBrowser), this) {
        when {
            it.id == currentId -> TabCache.NEVER
            it.isPinning -> 2
            it.pendingUrl != null -> 1
            else -> 0
        }
    }
    private val mTabStorage: TabStorage = TabStorage(mWebBrowser, factory)
    private val mTabView: MutableList<View> = ArrayList()
    private val thumbnailManager: ThumbnailManager = ThumbnailManager(mWebBrowser)
    private val tabFaviconManager: TabFaviconManager = TabFaviconManager(mWebBrowser, faviconManager)

    init {
        mTabStorage.setOnWebViewCreatedListener { tab ->
            synchronized(mTabCache) {
                mTabCache.put(tab.id, tab)
            }
        }
    }

    override fun add(web: CustomWebView, view: View): MainTabData {
        val tabData = MainTabData(web, view)
        mTabView.add(view)
        mTabStorage.addIndexData(tabData.tabIndexData)
        synchronized(mTabCache) {
            mTabCache.put(tabData.id, tabData)
        }
        return tabData
    }

    override fun addTab(index: Int, tabData: MainTabData) {
        mTabView.add(index, tabData.tabView)
        mTabStorage.addIndexData(index, tabData.tabIndexData)
        synchronized(mTabCache) {
            mTabCache.put(tabData.id, tabData)
        }
        if (mCurrentNo >= index) {
            mCurrentNo++
        }
    }

    override fun setCurrentTab(no: Int) {
        mCurrentNo = no
        if (no >= 0 && no < mTabStorage.size()) {
            val data = mTabStorage.getIndexData(no)
            val tabData: MainTabData?
            synchronized(mTabCache) {
                tabData = mTabCache[data.id]
            }
            if (tabData == null) {
                getTabData(data, no)
            }
            currentId = data.id
        }
    }

    override fun remove(no: Int) {
        if (no == mCurrentNo)
            throw IllegalArgumentException("Remove tab is current tab")
        val data = mTabStorage.removeAndDelete(no)
        mTabView.removeAt(no)
        synchronized(mTabCache) {
            mTabCache.remove(data.id)
        }
        if (mCurrentNo > no) {
            mCurrentNo -= 1
        }
    }

    override fun move(from: Int, to: Int): Int {
        mTabStorage.move(from, to)
        ArrayUtils.move(mTabView, from, to)

        if (from == mCurrentNo) {
            mCurrentNo = to
            return mCurrentNo
        } else {
            if (from <= mCurrentNo && to >= mCurrentNo) {
                return --mCurrentNo
            } else if (from >= mCurrentNo && to <= mCurrentNo) {
                return ++mCurrentNo
            }
        }
        return mCurrentNo
    }

    override fun indexOf(id: Long): Int {
        return mTabStorage.indexOf(id)
    }

    override fun size(): Int {
        return mTabStorage.size()
    }

    override val isEmpty: Boolean
        get() = mTabStorage.size() == 0

    override val isFirst: Boolean
        get() = mCurrentNo == 0

    override val isLast: Boolean
        get() = mCurrentNo == mTabStorage.size() - 1

    override fun isFirst(no: Int): Boolean {
        return no == 0
    }

    override fun isLast(no: Int): Boolean {
        return no == mTabStorage.size() - 1
    }

    override val lastTabNo: Int
        get() = mTabStorage.size() - 1

    override val currentTabNo: Int
        get() = mCurrentNo

    override fun swap(a: Int, b: Int) {
        mTabStorage.swap(a, b)
        Collections.swap(mTabView, a, b)
    }

    override val currentTabData: MainTabData?
        get() {
            if (mCurrentNo >= mTabStorage.size()) {
                mCurrentNo = mTabStorage.indexOf(currentId)
            }
            return get(mCurrentNo)
        }

    override val currentTabDataIfLoaded: MainTabData?
        get() = getIfLoaded(if (mCurrentNo >= mTabStorage.size()) mTabStorage.indexOf(currentId) else mCurrentNo)

    override fun getIfLoaded(no: Int): MainTabData? {
        if (no < 0 || no >= mTabStorage.size()) return null
        val id = mTabStorage.getIndexData(no).id
        return synchronized(mTabCache) { mTabCache[id] }
    }

    override fun get(no: Int): MainTabData? {
        var index = no
        if (index == mTabStorage.size()) index -= 1
        if (index < 0 || index >= mTabStorage.size()) return null
        val tabIndexData = mTabStorage.getIndexData(index)
        var tabData: MainTabData?
        synchronized(mTabCache) {
            tabData = mTabCache[tabIndexData.id]
        }
        if (tabData == null) {
            tabData = getTabData(tabIndexData, index)
        }
        return tabData
    }

    /**
     * この WebView を持つタブ。生きている WebView は作った時点で mTabCache に入るので、
     * 無ければ捨てた後の WebView（描画のプロセスが落ちた・メモリのために外した）からの知らせ。
     * そこでタブを作り直すと、新しい WebView も同じ落ちたプロセスにつながって落ち、
     * また作り直す…をくり返して WebView が数千個に増え、アプリが落ちた（エミュレーターで発見）。
     */
    override fun get(web: CustomWebView): MainTabData? = findLoaded(web)

    override fun getIndexData(no: Int): TabIndexData {
        return mTabStorage.getIndexData(no)
    }

    override fun getIndexData(id: Long): TabIndexData? {
        // 通信の判定のスレッドからも呼ばれる。番号で引くと、タブを閉じた瞬間に範囲の外を読んで落ちる
        return mTabStorage.findIndexData(id)
    }

    override fun searchParentTabNo(id: Long): Int {
        return mTabStorage.searchParentTabNo(id)
    }

    override fun destroy() {
        synchronized(mTabCache) {
            for (data in mTabCache.values) {
                data.mWebView.setEmbeddedTitleBarMethod(null)
                data.mWebView.destroy()
            }
        }
        thumbnailManager.destroy()
    }

    override fun saveData() {
        if (!cleared) {
            synchronized(mTabCache) {
                for (tabData in mTabCache.values) {
                    // The index (list JSON + thumbnails) is written once below, not once per tab.
                    mTabStorage.saveWebView(tabData, saveIndex = false)
                }
            }
            mTabStorage.saveIndexData()
            mTabStorage.saveCurrentTab(mCurrentNo)
        }
    }

    override fun loadData() {
        val list = mTabStorage.tabIndexDataList
        for (data in list) {
            val v = mWebBrowser.toolbarManager.addNewTabView()
            moveTabToBackground(v, mWebBrowser.resources, mWebBrowser.theme)
            mTabView.add(v)
            setText(v, data)
            setIcon(v, data)
        }
        mCurrentNo = mTabStorage.loadCurrentTab()
        if (mCurrentNo >= list.size) {
            mCurrentNo = list.size - 1
        }
    }

    private fun moveTabToBackground(v: View, res: Resources, theme: Resources.Theme) {
        val themedata = ThemeData.getInstance()
        if (themedata?.tabBackgroundNormal != null)
            v.background = themedata.tabBackgroundNormal
        else
            v.setBackgroundResource(R.drawable.tab_background_normal)

        val textView = v.findViewById<TextView>(R.id.textView)
        if (themedata != null && themedata.tabTextColorNormal != 0)
            textView.setTextColor(themedata.tabTextColorNormal)
        else
            textView.setTextColor(ResourcesCompat.getColor(res, R.color.tab_text_color_normal, theme))
    }

    override fun clear() {
        mTabStorage.clear()
        cleared = true
    }

    override fun clearExceptPinnedTab() {
        mTabStorage.clearExceptPinnedTab { _, id ->
            synchronized(mTabCache) {
                mTabCache.remove(id)
            }
        }
    }

    override fun onPreferenceReset() {
        synchronized(mTabCache) {
            mTabCache.setSize(liveTabLimit(mWebBrowser))
        }
        onLayoutCreated()
    }

    override fun onLayoutCreated() {
        tabFaviconManager.onPreferenceReset(mTabView, mTabStorage.tabIndexDataList)
    }

    override val loadedData: List<MainTabData>
        get() = synchronized(mTabCache) {
            ArrayList(mTabCache.values)
        }

    override val indexDataList: List<TabIndexData>
        get() = mTabStorage.tabIndexDataList

    override fun takeThumbnailIfNeeded(data: MainTabData?) {
        thumbnailManager.takeThumbnailIfNeeded(data)
    }

    override fun removeThumbnailCache(url: String?) {
        thumbnailManager.removeThumbnailCache(url)
    }

    override fun loadThumbnail(data: TabIndexData, onLoaded: (Bitmap) -> Unit) {
        mTabStorage.loadThumbnail(data, onLoaded)
    }

    override fun forceTakeThumbnail(data: MainTabData) {
        thumbnailManager.forceTakeThumbnail(data)
    }

    private fun setText(view: View, indexData: TabIndexData) {
        val text: String? = if (indexData.title != null) {
            indexData.title
        } else {
            indexData.url
        }
        view.findViewById<TextView>(R.id.textView).text = text
    }

    private fun setIcon(view: View, indexData: TabIndexData) {
        val originalUrl = indexData.originalUrl
        if (originalUrl == null || originalUrl.startsWith("biwa:")) {
            return
        }

        val icon = faviconManager[originalUrl]
        val drawable: Drawable? = if (icon != null) {
            BitmapDrawable(view.resources, icon)
        } else {
            view.context.getDrawable(R.drawable.ic_page_white_24px)
        }

        val titleTextView = view.findViewById<TextView>(R.id.textView)
        val size = titleTextView.height - titleTextView.paddingTop - titleTextView.paddingBottom
        drawable!!.setBounds(0, 0, size, size)
        titleTextView.setCompoundDrawables(drawable, null, null, null)
    }

    private fun getTabData(tabIndexData: TabIndexData, no: Int): MainTabData {
        // tabIndexData が null でないので必ず作られる
        val tabData = mTabStorage.loadWebView(mWebBrowser, tabIndexData, mTabView[no])!!
        synchronized(mTabCache) {
            mTabCache.put(tabIndexData.id, tabData)
        }
        if (ThemeData.isEnabled())
            tabData.onMoveTabToBackground(mWebBrowser.resources, mWebBrowser.theme)
        return tabData
    }

    override fun findLoaded(web: CustomWebView): MainTabData? {
        synchronized(mTabCache) {
            for (tabData in mTabCache.values) {
                if (tabData.mWebView === web) return tabData
            }
        }
        return null
    }

    override fun discardWebView(tab: MainTabData) {
        synchronized(mTabCache) {
            mTabCache.remove(tab.id)
        }
        tab.pendingUrl = null
        // 表示のプロセスが落ちても、行き来の記録はアプリ側に残っている。作り直したときに
        // 古い保存（前にタブを切り替えた時点など）ではなく、落ちた時点のページに戻れるよう書いておく
        try {
            mTabStorage.saveWebView(tab)
        } catch (e: RuntimeException) {
            Log.w(TAG, "save before discard failed", e)
        }
        tab.mWebView.setEmbeddedTitleBarMethod(null)
        tab.mWebView.destroy()
        val index = mTabStorage.indexOf(tab.id)
        if (index >= 0) {
            tabFaviconManager.setFavicon(mTabView[index], mTabStorage.getIndexData(index))
        }
    }

    override fun trimLiveTabs(keep: Int) {
        val evict = ArrayList<MainTabData>()
        synchronized(mTabCache) {
            var over = mTabCache.size - maxOf(1, keep)
            // 古く使ったものから（TabCache は使った順に並ぶ）。固定したタブは後回しにする
            for (pinnedPass in listOf(false, true)) {
                for (tab in mTabCache.values) {
                    if (over <= 0) break
                    // 読み込みを待っている裏のタブも外してよい（待ちをやめ、開いたときに URL から読む）
                    if (tab.id == currentId || tab.isPinning != pinnedPass) continue
                    evict.add(tab)
                    over--
                }
            }
            for (tab in evict) mTabCache.remove(tab.id)
        }
        for (tab in evict) onCacheOverflow(tab)
    }

    override fun onCacheOverflow(tabData: MainTabData) {
        // 読み込みを待っていたタブを外すときは待ちをやめる（URL は一覧に書いてあるので、開けばそこから読む）
        tabData.pendingUrl = null
        mTabStorage.saveWebView(tabData) // 一覧（index）の保存もこの中でする
        tabData.mWebView.setEmbeddedTitleBarMethod(null)
        tabData.mWebView.destroy()
        val index = mTabStorage.indexOf(tabData.id)
        if (index >= 0) {
            tabFaviconManager.setFavicon(mTabView[index], mTabStorage.getIndexData(index))
        }
    }

    companion object {
        private const val TAG = "CacheTabManager"
        private const val LOW_RAM_LIVE_TABS = 2

        /**
         * 同時に生かしておく WebView の数（今のタブ＝Active と、裏で生きたまま待つタブ＝Warm の合計）。
         * これを超えたタブは状態をファイルに書いて WebView を捨てる（Cold。開くときに作り直す）。
         * 設定（tab_cache_number）を上限に、端末のメモリの量でさらに絞る（WebView 1つで数十〜数百 MB 使うため）。
         */
        internal fun liveTabLimit(context: Context): Int {
            val size = maxOf(1, AppPrefs.tabs_cache_number.get())
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager? ?: return size
            if (am.isLowRamDevice) return minOf(size, LOW_RAM_LIVE_TABS)
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            return minOf(size, ramLiveTabs(info.totalMem))
        }

        /** 端末のメモリの量（バイト）から、生かしておける WebView の数。 */
        internal fun ramLiveTabs(totalMem: Long): Int {
            val gb = totalMem / (1L shl 30).toDouble()
            return when {
                gb < 3.5 -> 2
                gb < 5.5 -> 3
                gb < 7.5 -> 4
                gb < 11.5 -> 6
                else -> 8
            }
        }
    }
}
