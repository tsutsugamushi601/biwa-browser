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

package jp.hazuki.yuzubrowser.browser

import android.os.Debug
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import android.util.Log
import java.util.concurrent.atomic.AtomicLong

/**
 * 通信ごとの判定（広告ブロック・マイニング対策）にかかった時間を数える。
 * ページを読み終えるたびに logcat（タグ BiwaPerf）へ1行出して数え直す。URL は出さない。
 * 判定は WebView の通信用のいくつものスレッドから呼ばれるので、数は Atomic で持つ。
 * cpu はそのスレッドが実際に計算に使った時間。avg との差は、順番待ちや他の処理に CPU を取られて待った時間。
 *
 * ふだんは何もしない。測るときは `adb shell setprop log.tag.BiwaPerf DEBUG` のあとアプリを起動し直す。
 */
internal class RequestCheckStats(private val name: String) {
    private val count = AtomicLong()
    private val totalNanos = AtomicLong()
    private val maxNanos = AtomicLong()
    private val cpuNanos = AtomicLong()
    private val items = AtomicLong()

    inline fun <T> measure(block: () -> T): T {
        if (!enabled) return block()
        val start = System.nanoTime()
        val cpuStart = Debug.threadCpuTimeNanos()
        try {
            return block()
        } finally {
            record(System.nanoTime() - start, Debug.threadCpuTimeNanos() - cpuStart)
        }
    }

    /** 受け渡した件数（名前・セレクタの数など）を足す。 */
    fun addItems(n: Int) {
        if (enabled) items.addAndGet(n.toLong())
    }

    fun record(nanos: Long, cpu: Long) {
        BiwaProbe.record("net.$name", nanos)
        count.incrementAndGet()
        cpuNanos.addAndGet(cpu)
        totalNanos.addAndGet(nanos)
        maxNanos.accumulateAndGet(nanos, ::maxOf)
    }

    /** 今までの分を1行の文字にして数え直す。1件も無ければ null。 */
    private fun takeSummary(): String? {
        val n = count.getAndSet(0)
        val total = totalNanos.getAndSet(0)
        val max = maxNanos.getAndSet(0)
        val cpu = cpuNanos.getAndSet(0)
        val it = items.getAndSet(0)
        if (n == 0L) return null
        return "$name n=$n avg=${total / n / 1000}us cpu=${cpu / n / 1000}us max=${max / 1000}us total=${total / 1_000_000}ms" +
            if (it > 0) " items=$it" else ""
    }

    companion object {
        private const val TAG = "BiwaPerf"

        /** 起動したときに1回だけ見る（通信ごとに調べない）。 */
        private val logEnabled: Boolean = Log.isLoggable(TAG, Log.DEBUG)

        /** logcat に出すか、記録係（実機テスト・計測）が動いているとき数える */
        val enabled: Boolean
            get() = logEnabled || BiwaProbe.enabled

        fun log(vararg stats: RequestCheckStats) {
            if (!logEnabled) return
            val parts = stats.mapNotNull { it.takeSummary() }
            if (parts.isNotEmpty()) Log.d(TAG, parts.joinToString(" | "))
        }
    }
}
