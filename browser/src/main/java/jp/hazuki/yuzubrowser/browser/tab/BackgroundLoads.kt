/*
 * Copyright (C) 2026 Biwa Browser contributors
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

import android.os.Handler
import jp.hazuki.yuzubrowser.legacy.tab.manager.MainTabData

/**
 * 裏で開くタブの読み込みを、同時に [MAX_LOADING] 枚までにする。
 * WebView はページを描く処理を全タブで分け合うので、リンクをまとめて裏で開くと、
 * 見ているタブまで引っかかる。超えた分は待たせて、前の読み込みが終わったとき、
 * またはそのタブを開いたときに始める。
 *
 * 待っているタブは [MainTabData.pendingUrl] に URL を持つ。そのタブは WebView を外さない
 * （CacheTabManager の守るタブ）。読み込みが終わらないページで詰まらないよう、
 * 1枚あたり [SLOT_TIMEOUT_MS] で枠を空ける。画面の処理（UI スレッド）からだけ呼ぶ。
 */
internal class BackgroundLoads(
    private val handler: Handler,
    private val start: (MainTabData, String) -> Unit,
    private val isOpen: (MainTabData) -> Boolean,
    /** この id のタブの WebView がまだ生きているか（メモリの上限で外されたら、その枠は空ける） */
    private val isLive: (Long) -> Boolean,
) {
    private val loading = HashMap<Long, Runnable>()
    private val waiting = ArrayDeque<MainTabData>()

    /** 裏で開いたタブに URL を読み込ませる（枠が空いていなければ待たせる）。 */
    fun open(tab: MainTabData, url: String) {
        dropDead()
        if (loading.size < MAX_LOADING) {
            begin(tab, url)
            return
        }
        tab.pendingUrl = url
        tab.url = url
        tab.onReceivedTitle(url) // タブの見出しにも出す
        waiting.addLast(tab)
    }

    /** タブを開いた（表に出した）。待っていたならすぐ読み込む（枠は使わない）。 */
    fun onSelected(tab: MainTabData?) {
        val url = tab?.pendingUrl ?: return
        waiting.remove(tab)
        tab.pendingUrl = null
        start(tab, url)
    }

    /** 読み込みが終わった。 */
    fun onFinished(tab: MainTabData) = release(tab.id)

    /** タブを閉じた。 */
    fun onRemoved(tab: MainTabData) {
        waiting.remove(tab)
        tab.pendingUrl = null
        release(tab.id)
    }

    /** 画面を閉じた。時計を全部止めて、待ちを捨てる。 */
    fun clear() {
        loading.values.forEach(handler::removeCallbacks)
        loading.clear()
        waiting.forEach { it.pendingUrl = null }
        waiting.clear()
    }

    private fun begin(tab: MainTabData, url: String) {
        tab.pendingUrl = null
        val id = tab.id
        val timeout = Runnable { release(id) }
        loading[id] = timeout
        handler.postDelayed(timeout, SLOT_TIMEOUT_MS)
        start(tab, url)
    }

    /** 読み込み中のまま WebView を外されたタブの枠を空ける（終わりの知らせが来ないため）。 */
    private fun dropDead() {
        val dead = loading.keys.filter { !isLive(it) }
        for (id in dead) loading.remove(id)?.let(handler::removeCallbacks)
    }

    private fun release(id: Long) {
        val timeout = loading.remove(id) ?: return
        handler.removeCallbacks(timeout)
        dropDead()
        while (loading.size < MAX_LOADING) {
            val next = waiting.removeFirstOrNull() ?: return
            val url = next.pendingUrl ?: continue // 待っている間に外された（開けば URL から読む）
            if (!isOpen(next) || !isLive(next.id)) {
                next.pendingUrl = null
                continue
            }
            begin(next, url)
        }
    }

    companion object {
        const val MAX_LOADING = 2
        const val SLOT_TIMEOUT_MS = 8_000L
    }
}
