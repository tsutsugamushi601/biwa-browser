/*
 * Copyright (c) 2017 Hazuki
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package jp.hazuki.yuzubrowser.legacy.tab.manager

class TabCache<T : TabData>(
    private var mSize: Int,
    private val mListener: OnCacheOverFlowListener<T>
) : LinkedHashMap<Long, T>(mSize, 0.75f, true) {

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, T>): Boolean {
        val result = size > mSize
        if (result) {
            mListener.onCacheOverflow(eldest.value)
        }
        return result
    }

    override fun put(key: Long, value: T): T? {
        @Suppress("SENSELESS_COMPARISON")
        if (value != null)
            return super.put(key, value)
        return null
    }

    fun setSize(size: Int) {
        mSize = size
    }

    fun interface OnCacheOverFlowListener<T> {
        fun onCacheOverflow(tabData: T)
    }
}
