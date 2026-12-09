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

package jp.hazuki.yuzubrowser.webview

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * WebView の読み込みを2回に分けて進める（設計資料「WebView・Kotlin・Rust 高速化」5.1）。
 *
 * 1回目 [beforeFirstFrame]: アプリが立ち上がった直後に、画面のスレッドを使わない分だけを裏で進める。
 * 2回目 [afterFirstFrame]: 最初の画面が出た後で、残りの画面のスレッドの仕事を流す。
 *
 * どちらも、画面のスレッドを止めた場所（[WebViewStartUpResult.getUiThreadBlockingStartUpLocations]）を
 * logcat の `BiwaStartup` に書く。端末試験の「起動の速さ」がこれを読んで、止めた所が増えていないかを見る。
 */
object WebViewWarmup {
    const val TAG = "BiwaStartup"

    private val executor: Executor by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "biwa-webview-startup").apply { isDaemon = true } }
    }

    @Volatile
    private var secondDone = false

    /** アプリの起動時。画面のスレッドの仕事はまだ流さない。 */
    @JvmStatic
    fun beforeFirstFrame(context: Context, executor: Executor = this.executor, onReady: () -> Unit = {}) {
        start(context.applicationContext, executor, uiTasks = false, phase = 1, onReady)
    }

    /**
     * 最初の画面が出た後。WebView の読み込みが全部済んだら [onReady] を呼ぶ（どのスレッドかは決まっていない）。
     * 2回目からは読み込み済みなので、すぐ [onReady] を呼ぶ。
     */
    @JvmStatic
    fun afterFirstFrame(context: Context, onReady: () -> Unit = {}) {
        if (secondDone) return onReady()
        secondDone = true
        start(context.applicationContext, executor, uiTasks = true, phase = 2, onReady)
    }

    @OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
    private fun start(context: Context, executor: Executor, uiTasks: Boolean, phase: Int, onReady: () -> Unit) {
        val started = SystemClock.elapsedRealtime()
        try {
            val config = WebViewStartUpConfig.Builder(executor)
                .setShouldRunUiThreadStartUpTasks(uiTasks)
                .build()
            WebViewCompat.startUpWebView(context, config, object : WebViewCompat.WebViewStartUpCallback {
                override fun onSuccess(result: WebViewStartUpResult) {
                    report(phase, SystemClock.elapsedRealtime() - started, result)
                    onReady()
                }
            })
        } catch (e: RuntimeException) {
            // 古い WebView・読み込み済みなど。ふつうの起動のまま続ける
            Log.w(TAG, "phase=$phase not started", e)
            onReady()
        }
    }

    private fun report(phase: Int, wallMs: Long, result: WebViewStartUpResult) {
        val blocking = runCatching { result.uiThreadBlockingStartUpLocations }.getOrNull().orEmpty()
        // 1行目は機械が読む形（run_device_test.py の measure_startup）
        Log.i(TAG, "phase=$phase wall=${wallMs}ms ui=${result.totalTimeInUiThreadMillis}ms " +
            "maxTask=${result.maxTimePerTaskInUiThreadMillis}ms blocking=${blocking.size}")
        blocking.forEachIndexed { i, loc ->
            val top = loc.stackInformation.stackTrace
                .firstOrNull { !it.className.startsWith("android.") && !it.className.startsWith("androidx.webkit") &&
                    !it.className.startsWith("java.") && !it.className.startsWith("com.android.") }
            Log.w(TAG, "phase=$phase blocking[$i] at ${top ?: loc.stackInformation.stackTrace.firstOrNull()}")
        }
    }
}
