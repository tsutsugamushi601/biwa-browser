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
import android.view.View
import jp.hazuki.yuzubrowser.webview.CustomWebView
import java.io.Serializable

class TabIndexData() : Serializable {
    var url: String? = null
    var originalUrl: String? = null
        get() = field ?: url
    var title: String? = null
    var tabType = 0
    var id = 0L
    var parent = 0L
    var thumbnail: Bitmap? = null
    var isThumbnailUpdated = false
    /** 保存したサムネイルを読みに行ったか（TabStorage.loadThumbnail。無いときに何度も読まない） */
    @Transient
    var isThumbnailRequested = false
    var isShotThumbnail = false
        set(shotThumbnail) {
            field = shotThumbnail
            if (shotThumbnail) {
                isThumbnailUpdated = true
            }
        }
    var isNavLock = false
    var isPinning = false

    constructor(url: String?, title: String?, tabType: Int, id: Long, parent: Long) : this() {
        this.url = url
        this.title = title
        this.tabType = tabType
        this.id = id
        this.parent = parent
    }

    fun getMainTabData(webView: CustomWebView, view: View): MainTabData {
        webView.identityId = id
        return MainTabData(webView, view, this)
    }

    fun getTabData(webView: CustomWebView): TabData {
        webView.identityId = id
        return TabData(webView, this)
    }
}
