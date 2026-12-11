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

/**
 * 生かしておく WebView の入れ物。使った順に並び、数が上限を超えたら外す。
 * 外す順は [keepLevel] の低い物から、同じなら古く使った物から。[NEVER] の物（今のタブ）は外さない
 * （外せる物が無ければ、上限を一時的に超えたままにする）。
 */
class TabCache<T : TabData>(
    private var mSize: Int,
    private val mListener: OnCacheOverFlowListener<T>,
    private val keepLevel: (T) -> Int = { 0 },
) : LinkedHashMap<Long, T>(mSize, 0.75f, true) {

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, T>): Boolean {
        if (size <= mSize) return false
        // 入れたばかりの物（一番新しい）は外さない
        var newest: T? = null
        for (v in values) newest = v
        var victim: T? = null
        var victimLevel = NEVER
        for (v in values) {
            if (v === newest) break
            val level = keepLevel(v)
            if (level < victimLevel) {
                victim = v
                victimLevel = level
                if (level == 0) break
            }
        }
        if (victim == null) return false
        if (victim === eldest.value) {
            mListener.onCacheOverflow(victim)
            return true
        }
        // 一番古い物以外を外すときは自分で消す（決まりにより false を返す）
        remove(victim.id)
        mListener.onCacheOverflow(victim)
        return false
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

    companion object {
        /** これ以上は外さない（今のタブ） */
        const val NEVER = 3
    }

    fun interface OnCacheOverFlowListener<T> {
        fun onCacheOverflow(tabData: T)
    }
}
