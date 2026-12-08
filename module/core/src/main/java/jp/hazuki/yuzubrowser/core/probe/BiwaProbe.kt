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

package jp.hazuki.yuzubrowser.core.probe

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 実機テストと速度の調査に使う「記録係」。
 *
 * - [span]: 処理にかかった時間を名前ごとに数える（回数・合計・最大・中央値・95%）。Perfetto にも区切りが出る。
 * - [event]: 「どのジェスチャーと判定したか」「どの操作が動いたか」などの出来事を順に残す。テストはこれを待って確かめる。
 * - UI スレッドの見張り: 1回の処理で UI スレッドを長く止めた物を、何の処理かと一緒に残す。
 * - 画面の描画: 1コマごとの描画時間を、今の場面（[scenario]）ごとに数える。
 *
 * ふだん（[enabled] が false）は何もしない。入れるのは次のどれか:
 * - 実機テストが [start] を呼ぶ
 * - デバッグ版で `adb shell setprop log.tag.BiwaProbe DEBUG` のあとアプリを起動し直す（ふだん使いの計測）
 * URL などの中身は残さない（名前と時間だけ。ページは「ホスト名」まで）。
 */
object BiwaProbe {
    private const val TAG = "BiwaProbe"
    private const val MAX_EVENTS = 4000
    private const val MAX_LONG_TASKS = 400
    private const val SAMPLES = 512
    private val LAMBDA_SUFFIX = Regex("\\$\\$" + "Lambda.*")

    /** UI スレッドをこれ以上止めた処理を「長い処理」として残す（ミリ秒） */
    @JvmField
    var longTaskMs = 48L

    @Volatile
    @JvmField
    var enabled = false

    /** 今の場面の名前（テストが付ける）。描画と長い処理はこの名前ごとに分けて数える。 */
    @Volatile
    @JvmField
    var scenario = "-"

    /**
     * テスト用: 操作を本当に動かす前に呼ばれる。true を返すとその操作は動かさない（記録だけする）。
     * ジェスチャーの判定だけを確かめたいときに使う。
     */
    @Volatile
    @JvmField
    var actionInterceptor: ((name: String) -> Boolean)? = null

    private val stats = ConcurrentHashMap<String, Stat>()
    private val frames = ConcurrentHashMap<String, FrameStat>()
    private val events = ArrayDeque<Event>()
    private val longTasks = ArrayDeque<LongTask>()
    private val listeners = CopyOnWriteArrayList<(Event) -> Unit>()
    private var startedAt = SystemClock.elapsedRealtime()
    private var mainWatching = false
    private var frameThread: HandlerThread? = null
    private val frameListeners = HashMap<Window, Window.OnFrameMetricsAvailableListener>()

    class Event(val at: Long, val kind: String, val detail: String)

    private class LongTask(val at: Long, val ms: Long, val what: String, val scenario: String)

    private class Stat {
        var count = 0L
        @Volatile
        var totalNs = 0L
        var maxNs = 0L
        var mainCount = 0L
        var mainNs = 0L
        val samples = LongArray(SAMPLES)
        var filled = 0
        var next = 0

        @Synchronized
        fun add(ns: Long, onMain: Boolean) {
            count++
            totalNs += ns
            if (ns > maxNs) maxNs = ns
            if (onMain) {
                mainCount++
                mainNs += ns
            }
            samples[next] = ns
            next = (next + 1) % SAMPLES
            if (filled < SAMPLES) filled++
        }

        @Synchronized
        fun toJson(name: String): JSONObject {
            val sorted = samples.copyOf(filled).also { it.sort() }
            fun pct(p: Double) = if (filled == 0) 0.0 else sorted[((filled - 1) * p).toInt()] / 1e6
            return JSONObject()
                .put("name", name)
                .put("count", count)
                .put("totalMs", totalNs / 1e6)
                .put("avgMs", if (count == 0L) 0.0 else totalNs / 1e6 / count)
                .put("p50Ms", pct(0.5))
                .put("p95Ms", pct(0.95))
                .put("maxMs", maxNs / 1e6)
                .put("mainCount", mainCount)
                .put("mainMs", mainNs / 1e6)
        }
    }

    private class FrameStat {
        var frames = 0L
        var janky = 0L
        var frozen = 0L
        val samples = LongArray(2048)
        var filled = 0
        var next = 0

        @Synchronized
        fun add(totalNs: Long, deadlineNs: Long) {
            frames++
            if (totalNs > deadlineNs) janky++
            if (totalNs > 700_000_000L) frozen++
            samples[next] = totalNs
            next = (next + 1) % samples.size
            if (filled < samples.size) filled++
        }

        @Synchronized
        fun toJson(name: String): JSONObject {
            val sorted = samples.copyOf(filled).also { it.sort() }
            fun pct(p: Double) = if (filled == 0) 0.0 else sorted[((filled - 1) * p).toInt()] / 1e6
            return JSONObject()
                .put("scenario", name)
                .put("frames", frames)
                .put("janky", janky)
                .put("jankyPct", if (frames == 0L) 0.0 else janky * 100.0 / frames)
                .put("frozen", frozen)
                .put("p50Ms", pct(0.5))
                .put("p90Ms", pct(0.9))
                .put("p99Ms", pct(0.99))
                .put("maxMs", if (filled == 0) 0.0 else sorted[filled - 1] / 1e6)
        }
    }

    /** 記録を始める（前の記録は消す）。UI スレッドの見張りも付ける。 */
    @JvmStatic
    fun start() {
        reset()
        enabled = true
        watchMainThread()
        event("probe", "start")
    }

    /** 記録を止め、UI スレッドの見張りも外す（見張りを付けたままだと、毎回の処理で文字が作られる）。 */
    @JvmStatic
    @Synchronized
    fun stop() {
        enabled = false
        if (mainWatching) {
            Looper.getMainLooper().setMessageLogging(null)
            mainWatching = false
        }
    }

    /** アプリの起動時に呼ぶ。`log.tag.BiwaProbe` が DEBUG なら、ふだん使いの計測を始める。 */
    @JvmStatic
    fun startIfRequested(debuggable: Boolean) {
        if (debuggable && Log.isLoggable(TAG, Log.DEBUG)) {
            start()
            Log.i(TAG, "probe on")
        }
    }

    @JvmStatic
    fun reset() {
        stats.clear()
        frames.clear()
        synchronized(events) { events.clear() }
        synchronized(longTasks) { longTasks.clear() }
        startedAt = SystemClock.elapsedRealtime()
    }

    /** 処理の時間を測る。止めているときは block を呼ぶだけ。 */
    inline fun <T> span(name: String, block: () -> T): T {
        if (!enabled) {
            // 記録はしないが、Perfetto で記録しているとき（リリース版の速さの測定など）は区間だけ出す
            if (Build.VERSION.SDK_INT < 29 || !Trace.isEnabled()) return block()
            Trace.beginSection(name.take(120))
            try {
                return block()
            } finally {
                Trace.endSection()
            }
        }
        val start = System.nanoTime()
        Trace.beginSection(name.take(120))
        try {
            return block()
        } finally {
            Trace.endSection()
            record(name, System.nanoTime() - start)
        }
    }

    @JvmStatic
    fun record(name: String, nanos: Long) {
        if (!enabled) return
        stats.getOrPut(name) { Stat() }.add(nanos, Looper.myLooper() === Looper.getMainLooper())
    }

    @JvmStatic
    fun event(kind: String, detail: String = "") {
        if (!enabled) return
        val e = Event(SystemClock.elapsedRealtime(), kind, detail)
        synchronized(events) {
            if (events.size >= MAX_EVENTS) events.removeFirst()
            events.addLast(e)
        }
        for (l in listeners) {
            try {
                l(e)
            } catch (t: Throwable) {
                Log.w(TAG, "listener", t)
            }
        }
    }

    /** これまでの出来事（古い順）。since より後の物だけ。 */
    @JvmStatic
    fun events(since: Long = 0): List<Event> = synchronized(events) { events.filter { it.at >= since } }

    /** since より後に UI スレッドを長く止めた処理（ミリ秒と、何の処理か） */
    @JvmStatic
    fun longTasks(since: Long = 0): List<Pair<Long, String>> =
        synchronized(longTasks) { longTasks.filter { it.at >= since }.map { it.ms to it.what } }

    @JvmStatic
    fun addListener(l: (Event) -> Unit) = listeners.add(l)

    @JvmStatic
    fun removeListener(l: (Event) -> Unit) = listeners.remove(l)

    /** 操作を動かす前に呼ぶ。テストが止めたら true（動かさない）。 */
    @JvmStatic
    fun interceptAction(name: String): Boolean {
        if (!enabled) return false
        val interceptor = actionInterceptor ?: return false
        val consumed = interceptor(name)
        if (consumed) event("action_intercepted", name)
        return consumed
    }

    /** URL をホスト名だけにする（中身は残さない）。 */
    @JvmStatic
    fun hostOf(url: String?): String {
        if (url == null) return ""
        val s = url.substringAfter("://", "").substringBefore('/').substringBefore('?')
        return s.ifEmpty { url.substringBefore(':') }
    }

    // ---- UI スレッドの見張り ----

    @Synchronized
    private fun watchMainThread() {
        if (mainWatching) return
        mainWatching = true
        var begin = 0L
        var what = ""
        Looper.getMainLooper().setMessageLogging { line ->
            if (!enabled) return@setMessageLogging
            if (line.startsWith(">>>>> ")) {
                begin = SystemClock.uptimeMillis()
                what = line
            } else if (line.startsWith("<<<<< ") && begin != 0L) {
                val ms = SystemClock.uptimeMillis() - begin
                begin = 0L
                if (ms >= longTaskMs) {
                    val task = LongTask(SystemClock.elapsedRealtime(), ms, shorten(what), scenario)
                    synchronized(longTasks) {
                        if (longTasks.size >= MAX_LONG_TASKS) longTasks.removeFirst()
                        longTasks.addLast(task)
                    }
                    stats.getOrPut("main.long_task") { Stat() }.add(ms * 1_000_000, true)
                }
            }
        }
    }

    /** ">>>>> Dispatching to Handler (android.view.Choreographer$FrameHandler) {..} android.view.Choreographer$FrameDisplayEventReceiver@x: 0" を短く */
    private fun shorten(line: String): String {
        val handler = line.substringAfter("Handler (", "").substringBefore(")")
        val rest = line.substringAfter("} ", "")
        val callback = rest.substringBefore(": ").replace(Regex("@[0-9a-f]+"), "").replace(LAMBDA_SUFFIX, "\$\$Lambda")
        return if (callback.isNotEmpty() && callback != "null") "$handler / $callback" else handler
    }

    // ---- 画面の描画 ----

    /** その画面の描画を数え始める。何度呼んでもよい。 */
    @JvmStatic
    fun watchFrames(activity: Activity) {
        if (!enabled) return
        val window = activity.window
        synchronized(frameListeners) {
            if (frameListeners.containsKey(window)) return
            val thread = frameThread ?: HandlerThread("BiwaProbeFrames").also { it.start(); frameThread = it }
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                if (!enabled) return@OnFrameMetricsAvailableListener
                val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                val deadline = if (android.os.Build.VERSION.SDK_INT >= 31) {
                    metrics.getMetric(FrameMetrics.DEADLINE).takeIf { it > 0 } ?: 16_666_667L
                } else 16_666_667L
                frames.getOrPut(scenario) { FrameStat() }.add(total, deadline)
            }
            window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
            frameListeners[window] = listener
        }
    }

    @JvmStatic
    fun unwatchFrames(activity: Activity) {
        synchronized(frameListeners) {
            frameListeners.remove(activity.window)?.let {
                try {
                    activity.window.removeOnFrameMetricsAvailableListener(it)
                } catch (_: Throwable) {
                }
            }
        }
    }

    // ---- 書き出し ----

    @JvmStatic
    fun snapshot(): JSONObject {
        val root = JSONObject()
        root.put("uptimeMs", SystemClock.elapsedRealtime() - startedAt)
        root.put("spans", JSONArray().also { arr ->
            stats.entries.sortedByDescending { it.value.totalNs }.forEach { arr.put(it.value.toJson(it.key)) }
        })
        root.put("frames", JSONArray().also { arr ->
            frames.entries.sortedBy { it.key }.forEach { arr.put(it.value.toJson(it.key)) }
        })
        root.put("longTasks", JSONArray().also { arr ->
            synchronized(longTasks) {
                longTasks.forEach {
                    arr.put(JSONObject().put("atMs", it.at - startedAt).put("ms", it.ms).put("what", it.what).put("scenario", it.scenario))
                }
            }
        })
        root.put("events", JSONArray().also { arr ->
            synchronized(events) {
                events.forEach { arr.put(JSONObject().put("atMs", it.at - startedAt).put("kind", it.kind).put("detail", it.detail)) }
            }
        })
        return root
    }

    @JvmStatic
    fun dumpTo(file: File) {
        file.parentFile?.mkdirs()
        file.writeText(snapshot().toString(1))
    }
}
