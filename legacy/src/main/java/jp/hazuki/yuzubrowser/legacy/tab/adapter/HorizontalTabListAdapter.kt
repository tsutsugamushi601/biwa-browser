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

package jp.hazuki.yuzubrowser.legacy.tab.adapter

import android.content.Context
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabIndexData
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabManager
import jp.hazuki.yuzubrowser.ui.extensions.decodePunyCodeUrl

internal class HorizontalTabListAdapter(context: Context, list: TabManager, listener: OnRecyclerListener) :
    TabListRecyclerBaseAdapter(context, list, listener) {

    override fun onCreateViewHolder(inflater: LayoutInflater, parent: ViewGroup, viewType: Int): ViewHolder {
        return ViewHolder(inflater.inflate(R.layout.tab_list_item_horizontal, parent, false), this)
    }

    override fun onBindViewHolder(holder: ViewHolder, indexData: TabIndexData) {
        if (TextUtils.isEmpty(indexData.title))
            holder.titleTextView.text = indexData.url.decodePunyCodeUrl()
        if (holder.adapterPosition == tabManager.currentTabNo)
            holder.disable.visibility = View.GONE
        else
            holder.disable.visibility = View.VISIBLE
    }
}
