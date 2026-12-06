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
import android.util.Base64
import android.util.Log
import android.webkit.WebResourceResponse
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.widget.longToast
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.ScopedDocumentStartScript
import org.json.JSONObject
import java.io.ByteArrayInputStream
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
 *
 * 保険: tinyShield が古くなって Ad-Shield に見つかると、ページごと「広告表示の許可を」のページ
 * （report.error-report.com/modal。ページにかぶさる幕ではない）へ移される。そのときは元のページへ戻し、
 * そのサイトでは tinyShield をやめる（広告は出るが読める）。同梱の tinyShield の版を変えたら、もう一度試す。
 */
object AdShieldGuard {
    private const val TAG = "AdShieldGuard"
    private const val PREFS = "adshield_guard"
    private const val KEY_HOSTS = "hosts"
    private const val KEY_FAILED = "failed"
    private const val KEY_FAILED_VERSION = "failed_version"

    /** 同梱の tinyShield の版（NOTICE.txt と同じ）。変えたら「効かなかったサイト」をやり直す。 */
    private const val SCRIPT_VERSION = "4.1.0"

    /** Ad-Shield の「広告表示の許可を」のページ。 */
    private const val REPORT_HOST = "report.error-report.com"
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

    /** tinyShield が効かず、Ad-Shield の壁のページへ移されたサイト（このサイトには入れない）。 */
    private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** hosts・failed のうち端末に保存してよい分（保存しない間に覚えたサイトは、あとで保存するときにも入れない）。 */
    private val savedHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val savedFailed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 壁の iframe が出て読み直したサイト・壁のページから戻したサイト（繰り返さないよう、それぞれ1サイトにつき1回だけ）。 */
    private val wallFrameReloaded: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val wallRecovered: MutableSet<String> = ConcurrentHashMap.newKeySet()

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
        val prefs = prefs()
        prefs.getStringSet(KEY_HOSTS, null)?.let {
            hosts += it
            savedHosts += it
        }
        if (prefs.getString(KEY_FAILED_VERSION, null) == SCRIPT_VERSION) {
            prefs.getStringSet(KEY_FAILED, null)?.let {
                failed += it
                savedFailed += it
            }
        }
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
     * メインフレームを読み込む前（shouldInterceptRequest のスレッド）。
     * Ad-Shield が tinyShield を入れたサイトから壁のページへ移そうとしているなら、そのサイトでは tinyShield をやめて、
     * 元のページへ戻す応答を返す（履歴に壁のページを残さない）。それ以外は null。
     */
    fun recoverFromWall(web: CustomWebView, url: Uri): WebResourceResponse? {
        if (!initialized || !enabled) return null
        if (!isReportModal(url)) return null
        val original = url.getQueryParameter("url")?.let(::decodeBase64) ?: return null
        val originalUri = Uri.parse(original)
        if (originalUri.scheme != "https" && originalUri.scheme != "http") return null
        val host = originalUri.host?.lowercase() ?: return null
        // tinyShield を入れていたサイトのときだけ（入れていないのに出た壁は、ほかの原因なのでそのまま見せる）
        // もうやめたサイト（壁の iframe で先にやめた時など）でも、1サイトにつき1回だけ戻す（戻しても出るならそのまま見せる）
        val turnedOff = markFailed(host)
        if (host !in failed || !wallRecovered.add(host)) return null
        // 戻った直後は Ad-Shield が壁を iframe で重ねてくることがある（読み直すと消える）ので、もう1回だけ読み直せるようにする
        wallFrameReloaded.remove(host)
        val view = web.webView
        view.post {
            ScopedDocumentStartScript.refresh(view)
            if (turnedOff) appContext.longToast(R.string.adshield_fallback_toast)
        }
        val html = "<!DOCTYPE html><meta charset=\"utf-8\"><script>location.replace(" +
            JSONObject.quote(originalUri.toString()).replace("<", "\\u003c") + ")</script>"
        return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(html.toByteArray()))
    }

    /** tinyShield を入れていたサイトを「効かなかった」にする。入れていなかった・もう記録済みなら false。 */
    private fun markFailed(host: String): Boolean {
        if (host !in hosts || host in suppressed || !failed.add(host)) return false
        Log.d(TAG, "tinyShield did not work on a site; turned it off there")
        if (persist && savedFailed.add(host)) {
            prefs().edit().putStringSet(KEY_FAILED, HashSet(savedFailed)).putString(KEY_FAILED_VERSION, SCRIPT_VERSION).apply()
        }
        updateOrigins()
        return true
    }

    private fun isReportModal(url: Uri): Boolean =
        REPORT_HOST.equals(url.host, ignoreCase = true) && url.path?.startsWith("/modal") == true

    private fun decodeBase64(text: String): String? = try {
        String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8)
    } catch (e: IllegalArgumentException) {
        try {
            String(Base64.decode(text, Base64.URL_SAFE), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * ページの中の通信（shouldInterceptRequest のスレッド。広告ブロックをかけるページのときだけ呼ぶ）。
     * Ad-Shield の読み込み元への通信なら、出したページのサイトを覚える。
     * 壁のページ（report.error-report.com/modal）を iframe で重ねてきたら、tinyShield をやめて1回だけ読み直す。
     */
    fun onSubresource(web: CustomWebView, url: Uri, pageUrl: String) {
        if (!initialized || !enabled) return
        val requestHost = url.host ?: return
        if (!isSignal(requestHost)) return
        val pageHost = Uri.parse(pageUrl).host?.lowercase() ?: return
        // 決まりの形（"https://ホスト名"）に入れられるホスト名だけ（IP アドレスの [::1] などは入れない）
        if (!HOST_NAME.matches(pageHost) || isSignal(pageHost)) return
        if (isReportModal(url)) {
            onWallFrame(web, pageHost)
            return
        }
        if (pageHost in hosts || hosts.size >= MAX_HOSTS) return
        if (!hosts.add(pageHost)) return
        Log.d(TAG, "learned an Ad-Shield site")
        if (persist && savedHosts.add(pageHost)) prefs().edit().putStringSet(KEY_HOSTS, HashSet(savedHosts)).apply()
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

    /**
     * Ad-Shield が壁のページを iframe でページに重ねた（tinyShield が見つかった直後や、壁のページから戻った直後に出る）。
     * tinyShield を入れていたらやめて読み直す。もうやめたサイトでも、読み直すと出なくなるので1回だけ読み直す。
     */
    private fun onWallFrame(web: CustomWebView, pageHost: String) {
        val turnedOff = markFailed(pageHost)
        if (pageHost !in failed || !wallFrameReloaded.add(pageHost)) return
        val view = web.webView
        view.post {
            ScopedDocumentStartScript.refresh(view)
            if (turnedOff) appContext.longToast(R.string.adshield_fallback_toast)
            val current = web.getUrl()?.let { Uri.parse(it).host }
            if (pageHost.equals(current, ignoreCase = true)) web.reload()
        }
    }

    private fun isSignal(host: String): Boolean = SIGNAL_DOMAINS.any { domain ->
        host.equals(domain, ignoreCase = true) ||
            (host.length > domain.length && host.endsWith(domain, ignoreCase = true) && host[host.length - domain.length - 1] == '.')
    }

    /** 複数のスレッドから呼ばれる。順に流して、古い一覧が新しい一覧を上書きしないようにする。 */
    @Synchronized
    private fun updateOrigins() {
        val origins = if (enabled && initialized) {
            val set = HashSet<String>()
            for (host in hosts) {
                if (host in suppressed || host in failed) continue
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
