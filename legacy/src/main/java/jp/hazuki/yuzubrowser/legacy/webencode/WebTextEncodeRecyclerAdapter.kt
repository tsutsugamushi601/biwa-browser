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

package jp.hazuki.yuzubrowser.legacy.webencode

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.widget.recycler.ArrayRecyclerAdapter
import jp.hazuki.yuzubrowser.ui.widget.recycler.OnRecyclerListener
import jp.hazuki.yuzubrowser.ui.widget.recycler.SimpleViewHolder

class WebTextEncodeRecyclerAdapter(context: Context, list: ArrayList<WebTextEncode>, listener: OnRecyclerListener?) :
    ArrayRecyclerAdapter<WebTextEncode, SimpleViewHolder<WebTextEncode>>(context, list, listener) {

    private val mData: ArrayList<WebTextEncode> = list

    override fun onBindViewHolder(holder: SimpleViewHolder<WebTextEncode>, item: WebTextEncode, position: Int) {
        holder.textView.text = item.encoding
    }

    override fun onCreateViewHolder(inflater: LayoutInflater, parent: ViewGroup?, viewType: Int): SimpleViewHolder<WebTextEncode> {
        return SimpleViewHolder(inflater.inflate(R.layout.simple_recycler_list_item_1, parent, false),
            android.R.id.text1, this)
    }

    override fun get(index: Int): WebTextEncode {
        return mData[index]
    }
}
