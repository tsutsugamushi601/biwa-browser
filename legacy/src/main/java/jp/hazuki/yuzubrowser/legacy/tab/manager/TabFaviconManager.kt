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

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

class TabFaviconManager(private val context: Context, private val manager: FaviconManager) {
    private var iconMode = false

    fun onPreferenceReset(tabViews: List<View>, indexDataList: List<TabIndexData>) {
        if (iconMode != AppPrefs.toolbar_show_favicon.get()) {
            iconMode = AppPrefs.toolbar_show_favicon.get()
            val length = minOf(tabViews.size, indexDataList.size)
            if (length == 0 || tabViews[0].height == 0) {
                iconMode = !iconMode
                return
            }
            for (i in 0 until length) {
                setFavicon(tabViews[i], indexDataList[i], iconMode)
            }
        }
    }

    fun setFavicon(view: View, indexData: TabIndexData) {
        setFavicon(view, indexData, iconMode)
    }

    private fun setFavicon(view: View, indexData: TabIndexData, show: Boolean) {
        val titleTextView = view.findViewById<TextView>(R.id.textView)
        val originalUrl = indexData.originalUrl
        if (show && originalUrl != null && !originalUrl.startsWith("biwa:")) {
            val bitmap = manager[originalUrl]
            val icon: Drawable? = if (bitmap != null) {
                BitmapDrawable(context.resources, bitmap)
            } else {
                context.getDrawable(R.drawable.ic_page_white_24px)
            }
            val size = titleTextView.height - titleTextView.paddingTop - titleTextView.paddingBottom
            icon!!.setBounds(0, 0, size, size)
            titleTextView.setCompoundDrawables(icon, null, null, null)
        } else {
            titleTextView.setCompoundDrawables(null, null, null, null)
        }
    }
}
