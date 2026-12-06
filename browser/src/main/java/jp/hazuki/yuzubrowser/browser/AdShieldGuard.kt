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

import android.content.Context
import android.net.Uri
import android.util.Log
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.ScopedDocumentStartScript
import java.util.concurrent.ConcurrentHashMap

/**
 * Ad-Shield（まとめブログに多い、広告ブロックを見つけて広告を出し直す仕組み）入りのサイトで、ページを壊さずに広告を減らす。
 *
 * Ad-Shield の通信（html-load.com など）を止めるとページ全体がエラー画面へ飛ばされ、広告枠を隠すと「広告表示の許可を」の壁が出る。
 * 通信を途中で切る・遅らせる方法も試したが、Ad-Shield は読み込みの最初の 1.5 秒ほどで広告まで取り終え、
 * 切ると別の経路で出し直すか、ページを読み直してしまった。
 * そこで、tinyShield（MPL-2.0。assets の adblock/tinyshield/ にそのまま置いてある）を文書の始めに入れて、
 * Ad-Shield が広告を差し込む処理だけを止める。
 *
 * tinyShield はページの JavaScript の基本の部品（Map など）を横取りするので、どのページにも入れると遅くなる。
 * そこで、ページが Ad-Shield の読み込み元へ通信したのを見て、そのサイトを覚え（端末に保存）、そのサイトにだけ入れる。
 * 覚えたばかりのときは、まだ読み込み中なら1回だけ読み直す（すぐに広告の少ないページになる）。
 * 広告ブロックを切っているとき・ホワイトリストのページでは入れない。
 */
object AdShieldGuard {
    private const val TAG = "AdShieldGuard"
    private const val PREFS = "adshield_guard"
    private const val KEY_HOSTS = "hosts"
    private const val MAX_HOSTS = 2000
    private const val SCRIPT_ASSET = "adblock/tinyshield/tinyshield.js"
    private val HOST_NAME = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")

    /** Ad-Shield の読み込み元。ここへの通信を出したページのサイトを Ad-Shield 入りとして覚える。 */
    private val SIGNAL_DOMAINS = arrayOf("html-load.com", "content-loader.com", "error-report.com")

    private lateinit var appContext: Context

    private val script = ScopedDocumentStartScript("adshield") {
        appContext.assets.open(SCRIPT_ASSET).bufferedReader().use { it.readText() }
    }

    /** Ad-Shield 入りと分かったサイト（ホスト名、小文字）。 */
    private val hosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** ホワイトリストのページとして開かれた、覚えたサイト（この間だけ入れない）。 */
    private val suppressed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 覚えたときに読み直したサイト（読み直しは1サイトにつき1回だけ）。 */
    private val reloaded: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var initialized = false

    /** 広告ブロックが有効か（WebClient が入れる）。 */
    @Volatile
    var enabled = false
        set(value) {
            if (field == value) return
            field = value
            updateOrigins()
        }

    /**
     * 覚えたサイトを端末に保存するか（WebClient が入れる。履歴を残す設定のときだけ）。
     * 一覧は見たサイトの記録にもなるので、プライベートモードなどでは覚えてもアプリを閉じるまでにする。
     */
    @Volatile
    var persist = false

    /** WebView を作る前に1回呼ぶ（UI スレッド）。 */
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        prefs().getStringSet(KEY_HOSTS, null)?.let { hosts += it }
        ScopedDocumentStartScript.register(script)
        initialized = true
        updateOrigins()
    }

    /**
     * メインフレームを読み込む前（shouldInterceptRequest のスレッド）。
     * 覚えたサイトなら、この WebView に入れるスクリプトを最新にする。
     * @param blocking 広告ブロックをかけるページか（ホワイトリストのページなら false）
     */
    fun onMainFrame(web: CustomWebView, url: Uri, blocking: Boolean) {
        if (!initialized || !enabled) return
        val host = url.host?.lowercase() ?: return
        if (host !in hosts) return
        val changed = if (blocking) suppressed.remove(host) else suppressed.add(host)
        if (changed) updateOrigins()
        val view = web.webView
        view.post { ScopedDocumentStartScript.refresh(view) }
    }

    /**
     * ページの中の通信（shouldInterceptRequest のスレッド。広告ブロックをかけるページのときだけ呼ぶ）。
     * Ad-Shield の読み込み元への通信なら、出したページのサイトを覚える。
     */
    fun onSubresource(web: CustomWebView, url: Uri, pageUrl: String) {
        if (!initialized || !enabled) return
        val requestHost = url.host ?: return
        if (!isSignal(requestHost)) return
        val pageHost = Uri.parse(pageUrl).host?.lowercase() ?: return
        // 決まりの形（"https://ホスト名"）に入れられるホスト名だけ（IP アドレスの [::1] などは入れない）
        if (!HOST_NAME.matches(pageHost) || isSignal(pageHost)) return
        if (pageHost in hosts || hosts.size >= MAX_HOSTS) return
        if (!hosts.add(pageHost)) return
        Log.d(TAG, "learned an Ad-Shield site")
        if (persist) prefs().edit().putStringSet(KEY_HOSTS, HashSet(hosts)).apply()
        updateOrigins()
        val view = web.webView
        view.post {
            ScopedDocumentStartScript.refresh(view)
            val current = web.getUrl()?.let { Uri.parse(it).host }
            if (web.getProgress() < 100 && pageHost.equals(current, ignoreCase = true) && reloaded.add(pageHost)) {
                web.reload()
            }
        }
    }

    private fun isSignal(host: String): Boolean = SIGNAL_DOMAINS.any { domain ->
        host.equals(domain, ignoreCase = true) ||
            (host.length > domain.length && host.endsWith(domain, ignoreCase = true) && host[host.length - domain.length - 1] == '.')
    }

    private fun updateOrigins() {
        val origins = if (enabled && initialized) {
            val set = HashSet<String>()
            for (host in hosts) {
                if (host in suppressed) continue
                set += "https://$host"
                set += "http://$host"
            }
            set
        } else {
            emptySet()
        }
        script.setOrigins(origins)
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
