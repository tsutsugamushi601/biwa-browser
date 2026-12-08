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

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.util.Log
import android.webkit.WebView
import androidx.annotation.MainThread
import androidx.webkit.PrefetchException
import androidx.webkit.PrefetchResult
import androidx.webkit.PrerenderException
import androidx.webkit.PrerenderOperationCallback
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import java.util.concurrent.Executor

/**
 * 次に開きそうなページを先に用意する（設計資料「WebView・Kotlin・Rust 高速化」3.3 の Stage 1・3・4 と 5.3）。
 *
 * - [configure]: 最初の画面の後に1回。先読みの上限・HTTP の置き場の大きさ・QUIC を使う相手を決める
 * - [prefetch]: 候補のページの HTML だけ先に取る（同時に1件。新しい候補が来たら前のを取り消す）
 * - [prerender]: いちばん有力な1件を今のタブの裏で描いておく（30秒で捨てる・別のページを開いたら捨てる）
 *
 * プライベートモード・従量課金の回線・メモリの少ない端末・https 以外・対応していない WebView では何もしない。
 * 画面（今のタブの WebView）は [attach] で BrowserActivity が渡す。
 */
object Speculation {
    private const val TAG = "BiwaSpeculation"
    private const val PRERENDER_TIMEOUT_MS = 30_000L

    /** HTTP/3 に対応していると分かっている検索サイト。対応していない相手を指定すると遅くなるので広げない。 */
    private val QUIC_HOSTS = listOf("www.google.com", "www.google.co.jp", "www.youtube.com", "m.youtube.com")

    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }

    private var configured = false
    private var webViewProvider: (() -> WebView?)? = null
    private var prefetching: Pair<String, CancellationSignal>? = null
    private var prerendering: Pair<String, CancellationSignal>? = null
    private val timeout = Runnable { cancelPrerender("timeout") }

    /** 既定のプロファイルの設定。何度呼んでも1回だけ。 */
    @MainThread
    fun configure(context: Context) {
        if (configured) return
        configured = true
        val profile = defaultProfile() ?: return
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PREFETCH_CACHE_V1)) {
                profile.prefetchCache.apply {
                    maxPrefetches = 4
                    prefetchTtlSeconds = 60
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SET_MAX_PRERENDERS_V1)) {
                profile.maxPrerenders = 1
            }
        }.onFailure { Log.w(TAG, "speculative limits", it) }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.HTTP_CACHE_MANAGER)) {
                profile.httpCache.quotaBytes = cacheQuota(context)
            }
        }.onFailure { Log.w(TAG, "http cache quota", it) }
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ADD_QUIC_HINTS_V1)) {
                val host = Uri.parse(AppPrefs.search_url.get()).host
                val origins = QUIC_HOSTS.filter { it == host }.map { "https://$it" }.toSet()
                if (origins.isNotEmpty()) profile.preferQuicFor(origins)
            }
        }.onFailure { Log.w(TAG, "quic hints", it) }
    }

    /** 端末の空きの 1%（30〜100MB の間）。 */
    private fun cacheQuota(context: Context): Long {
        val free = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        return (free / 100).coerceIn(30L shl 20, 100L shl 20)
    }

    /** 今のタブの WebView を返す関数を渡す。 */
    @MainThread
    fun attach(provider: () -> WebView?) {
        webViewProvider = provider
    }

    /** [attach] で渡した物を外す（用意中の物を捨てる）。後から別の画面が渡した物は外さない。 */
    @MainThread
    fun detach(provider: () -> WebView?) {
        if (webViewProvider !== provider) return
        webViewProvider = null
        cancelPrerender("detach")
    }

    /** 候補のページの HTML だけ先に取る。 */
    @MainThread
    fun prefetch(context: Context, url: String) {
        if (prefetching?.first == url) return
        prefetching?.second?.cancel()
        prefetching = null
        if (!allowed(context, url) || !WebViewFeature.isFeatureSupported(WebViewFeature.PREFETCH_CACHE_V1)) return
        val profile = defaultProfile() ?: return
        val signal = CancellationSignal()
        prefetching = url to signal
        try {
            profile.prefetchCache.prefetchUrlAsync(url, signal, mainExecutor, object : WebViewOutcomeReceiver<PrefetchResult, PrefetchException> {
                override fun onResult(result: PrefetchResult) {
                    BiwaProbe.event("speculation.prefetched")
                }

                override fun onError(error: PrefetchException) {
                    Log.d(TAG, "prefetch failed: ${error.message}")
                    // 失敗した物は覚えておかない（同じページをもう一度頼めるように）
                    if (prefetching?.second === signal) prefetching = null
                }
            })
        } catch (e: RuntimeException) {
            prefetching = null
            Log.w(TAG, "prefetch", e)
        }
    }

    /** いちばん有力な1件を今のタブの裏で描いておく。 */
    @MainThread
    fun prerender(context: Context, url: String) {
        if (prerendering?.first == url) return
        cancelPrerender("replaced")
        if (!allowed(context, url) || !WebViewFeature.isFeatureSupported(WebViewFeature.PRERENDER_WITH_URL)) return
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am == null || am.isLowRamDevice) return
        val webView = webViewProvider?.invoke() ?: return
        val signal = CancellationSignal()
        prerendering = url to signal
        main.postDelayed(timeout, PRERENDER_TIMEOUT_MS)
        try {
            WebViewCompat.prerenderUrlAsync(webView, url, signal, mainExecutor, object : PrerenderOperationCallback {
                override fun onPrerenderActivated() {
                    BiwaProbe.event("speculation.prerender.activated")
                    if (prerendering?.second === signal) clearPrerender()
                }

                override fun onError(error: PrerenderException) {
                    Log.d(TAG, "prerender failed: ${error.message}")
                    if (prerendering?.second === signal) clearPrerender()
                }
            })
        } catch (e: RuntimeException) {
            clearPrerender()
            Log.w(TAG, "prerender", e)
        }
    }

    /**
     * 実際に開くページが決まったとき。用意した物と違えば捨てる。
     * 同じなら、WebView が切り替えに使うので何もしない（使われなければ時間切れで捨てる）。
     */
    @MainThread
    fun settle(url: String?) {
        if (prefetching?.first != url) {
            prefetching?.second?.cancel()
        }
        prefetching = null
        if (prerendering?.first != url) cancelPrerender("other page")
    }

    @MainThread
    private fun cancelPrerender(reason: String) {
        val p = prerendering ?: return
        Log.d(TAG, "prerender dropped: $reason")
        p.second.cancel()
        clearPrerender()
    }

    private fun clearPrerender() {
        prerendering = null
        main.removeCallbacks(timeout)
    }

    private fun allowed(context: Context, url: String): Boolean {
        if (AppPrefs.private_mode.get()) return false
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return !cm.isActiveNetworkMetered
    }

    private fun defaultProfile(): Profile? = try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getProfile(Profile.DEFAULT_PROFILE_NAME)
        } else {
            null
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "profile unavailable", e)
        null
    }
}
