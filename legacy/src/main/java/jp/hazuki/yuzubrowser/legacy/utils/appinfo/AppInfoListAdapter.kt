/*
 * Copyright (C) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.utils.appinfo

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import jp.hazuki.yuzubrowser.legacy.R

class AppInfoListAdapter(val context: Context, items: ArrayList<AppInfo>) : BaseAdapter() {
    val inflater: LayoutInflater = LayoutInflater.from(context)
    var items: ArrayList<AppInfo> = items
        private set

    override fun getView(i: Int, view: View?, viewGroup: ViewGroup): View {
        val itemView = view ?: inflater.inflate(R.layout.dialog_avtive_app_item, viewGroup, false)

        val appInfo = getItem(i)
        val appName = itemView.findViewById<TextView>(R.id.appNameText)
        val packageName = itemView.findViewById<TextView>(R.id.packageNameText)
        val icon = itemView.findViewById<ImageView>(R.id.iconImage)
        appName.text = appInfo.appName
        packageName.text = appInfo.packageName
        if (appInfo.icon != null) {
            icon.setImageDrawable(appInfo.icon)
        } else {
            icon.visibility = View.GONE
        }
        return itemView
    }

    override fun getCount(): Int {
        return items.size
    }

    override fun getItem(i: Int): AppInfo {
        return items[i]
    }

    override fun getItemId(i: Int): Long {
        return i.toLong()
    }

    fun indexOf(item: AppInfo): Int {
        return items.indexOf(item)
    }

    fun add(item: AppInfo) {
        items.add(item)
        notifyDataSetChanged()
    }

    fun remove(item: AppInfo) {
        items.remove(item)
        notifyDataSetChanged()
    }

    fun remove(pos: Int) {
        items.removeAt(pos)
        notifyDataSetChanged()
    }

    operator fun set(id: Int, item: AppInfo) {
        items[id] = item
        notifyDataSetChanged()
    }

    fun replace(items: ArrayList<AppInfo>?) {
        if (items != null) {
            this.items = items
            notifyDataSetChanged()
        }
    }

    fun size(): Int {
        return items.size
    }
}
