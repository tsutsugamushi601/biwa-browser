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

import android.graphics.Bitmap
import jp.hazuki.yuzubrowser.core.android.utils.calcImageVectorHash
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import jp.hazuki.yuzubrowser.legacy.webkit.TabType
import jp.hazuki.yuzubrowser.webview.CustomWebView

open class TabData(
    @JvmField val mWebView: CustomWebView,
    val tabIndexData: TabIndexData,
) {
    @JvmField
    var mProgress = -1
    private var scrollRange = 0
    private var scrollXOffset = 0
    private var canRetry = false
    private var thumbnailHash = 0L
    private var state = 0

    constructor(web: CustomWebView) : this(web, TabIndexData()) {
        tabIndexData.id = web.identityId
    }

    fun equals(web: CustomWebView?): Boolean = mWebView == web

    var tabType: Int
        get() = tabIndexData.tabType
        set(@TabType type) {
            tabIndexData.tabType = type
        }

    var parent: Long
        get() = tabIndexData.parent
        set(parent) {
            tabIndexData.parent = parent
        }

    val originalUrl: String?
        get() = tabIndexData.originalUrl

    var url: String?
        get() = tabIndexData.url
        set(url) {
            tabIndexData.url = url
        }

    var title: String?
        get() = tabIndexData.title
        set(title) {
            tabIndexData.title = title
        }

    val id: Long
        get() = tabIndexData.id

    var isInPageLoad: Boolean
        get() = state and STATE_LOADING != 0
        set(b) {
            state = if (b) state or STATE_LOADING else state and STATE_LOADING.inv()
        }

    var isNavLock: Boolean
        get() = tabIndexData.isNavLock
        set(b) {
            tabIndexData.isNavLock = b
        }

    open fun onPageStarted(url: String?, favicon: Bitmap?) {
        state = state or STATE_LOADING
        mProgress = 0
        tabIndexData.url = url
        tabIndexData.originalUrl = url
        tabIndexData.title = null
    }

    open fun onPageFinished(web: CustomWebView, url: String?) {
        state = state and STATE_LOADING.inv() // moved from onProgressChanged
        tabIndexData.url = web.getUrl()
        tabIndexData.originalUrl = web.getOriginalUrl()
        tabIndexData.title = web.getTitle()
    }

    open fun onReceivedTitle(title: String?) {
        tabIndexData.title = title
    }

    open fun onStateChanged(title: String?, url: String?, originalUrl: String?, progress: Int, isLoading: Boolean, faviconManager: FaviconManager) {
        mProgress = progress
        tabIndexData.title = title
        tabIndexData.url = url
        tabIndexData.originalUrl = originalUrl
        isInPageLoad = isLoading
    }

    fun onProgressChanged(newProgress: Int) {
        mProgress = newProgress
    }

    val progress: Int
        get() = mProgress

    fun onStartPage() {
        tabIndexData.isShotThumbnail = false
    }

    val isShotThumbnail: Boolean
        get() = tabIndexData.isShotThumbnail

    /** Reading this records the current scroll range, as the Java getter did. */
    val isNeedShotThumbnail: Boolean
        get() {
            val old = scrollRange
            scrollRange = mWebView.computeVerticalScrollRangeMethod()
            return old != scrollRange || !isShotThumbnail
        }

    fun shotThumbnail(thumbnail: Bitmap) {
        tabIndexData.thumbnail = thumbnail
        tabIndexData.isShotThumbnail = true
        thumbnailHash = thumbnail.calcImageVectorHash()
        canRetry = true
    }

    fun needRetry(): Boolean = canRetry && thumbnailHash == 0L

    fun setCanRetry(canRetry: Boolean) {
        this.canRetry = canRetry
    }

    fun onDown() {
        scrollXOffset = mWebView.computeHorizontalScrollOffsetMethod()
    }

    val isMoved: Boolean
        get() = scrollXOffset != mWebView.computeHorizontalScrollOffsetMethod()

    var isPinning: Boolean
        get() = tabIndexData.isPinning
        set(pinning) {
            tabIndexData.isPinning = pinning
        }

    private companion object {
        const val STATE_LOADING = 0x001
    }
}
