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

import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.webkit.WebView
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.Page
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe

/**
 * ページの表示の速さを記録する（設計資料「WebView・Kotlin・Rust 高速化」5.1・6）。
 *
 * - FCP（最初に何かが描かれるまで）と LCP（一番大きな部分が描かれるまで）を、WebView が数えた
 *   ミリ秒のまま BiwaProbe に入れる（`page.fcp` / `page.lcp`。実機テストの報告に出る）。
 * - Perfetto には「読み込み開始 → FCP」「読み込み開始 → LCP」の区間（`page.toFcp` / `page.toLcp`）を出す。
 *   起動の速さを測るモジュール（:benchmark）がこの区間の長さを読む。
 * WebViewClient.onPageStarted は応答が来てから遅れて届くので、こちらの方が正しい。
 * - 「読み込み開始 → load」（`page.toLoad`・`page.load`）も出す。FCP の知らせは WebView の版によっては
 *   androidx 側に届かない（WebView 160 は古い名前の入口へ送り、androidx 1.18 はそれを捨てる）ため、確実に届く方も測る。
 */
internal class PageMetrics private constructor() : NavigationListener {
    private var fcpCookie = 0
    private var lcpCookie = 0
    private var loadCookie = 0
    private var startedAt = 0L

    override fun onNavigationStarted(navigation: Navigation) {
        if (navigation.isSameDocument) return
        endSections()
        startedAt = SystemClock.elapsedRealtimeNanos()
        if (tracing()) {
            fcpCookie = nextCookie++
            lcpCookie = nextCookie++
            loadCookie = nextCookie++
            Trace.beginAsyncSection(FCP_SECTION, fcpCookie)
            Trace.beginAsyncSection(LCP_SECTION, lcpCookie)
            Trace.beginAsyncSection(LOAD_SECTION, loadCookie)
        }
    }

    override fun onPageLoadEvent(page: Page) {
        if (startedAt != 0L) {
            val nanos = SystemClock.elapsedRealtimeNanos() - startedAt
            BiwaProbe.record("page.load", nanos)
            BiwaProbe.event("load", "${nanos / 1_000_000}")
        }
        startedAt = 0L
        if (loadCookie != 0 && Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(LOAD_SECTION, loadCookie)
        loadCookie = 0
    }

    override fun onFirstContentfulPaintMillis(page: Page, millis: Long) {
        BiwaProbe.record("page.fcp", millis * 1_000_000)
        BiwaProbe.event("fcp", "$millis")
        if (fcpCookie != 0 && Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(FCP_SECTION, fcpCookie)
        fcpCookie = 0
    }

    override fun onLargestContentfulPaintMillis(page: Page, millis: Long) {
        BiwaProbe.record("page.lcp", millis * 1_000_000)
        BiwaProbe.event("lcp", "$millis")
        if (lcpCookie != 0 && Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(LCP_SECTION, lcpCookie)
        lcpCookie = 0
    }

    override fun onPageDeleted(page: Page) {
        endSections()
    }

    /** 測れないまま次のページへ移ったときは区間を閉じる（開きっぱなしにしない）。 */
    private fun endSections() {
        if (Build.VERSION.SDK_INT >= 29) {
            if (fcpCookie != 0) Trace.endAsyncSection(FCP_SECTION, fcpCookie)
            if (lcpCookie != 0) Trace.endAsyncSection(LCP_SECTION, lcpCookie)
            if (loadCookie != 0) Trace.endAsyncSection(LOAD_SECTION, loadCookie)
        }
        fcpCookie = 0
        lcpCookie = 0
        loadCookie = 0
    }

    companion object {
        const val FCP_SECTION = "page.toFcp"
        const val LCP_SECTION = "page.toLcp"
        const val LOAD_SECTION = "page.toLoad"

        /** UI スレッドだけで使う。 */
        private var nextCookie = 1

        private fun tracing() = Build.VERSION.SDK_INT >= 29 && Trace.isEnabled()

        /** WebView に付ける（使えない WebView では何もしない）。UI スレッドから呼ぶ。 */
        fun install(webView: WebView) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.NAVIGATION_LISTENER)) return
            WebViewCompat.addNavigationListener(webView, PageMetrics())
        }
    }
}
