// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

package jp.hazuki.yuzubrowser.browser

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * HTTPS を先に試す（Chrome の HTTPS-Upgrades と同じ考え方）。
 *
 * - ページ全体の移動で `http://` を開くとき、先に `https://` に直して開く。
 * - https で開けなかったら（つながらない・証明書が合わない・https から http へ戻された）、そのサイトは
 *   [REMEMBER_MS]（7日）の間 http で開く（端末に覚える。シークレットのときはアプリを動かしている間だけ）。
 *   厳格モード（HTTPS のみ）なら黙って戻さず、人に確かめる。
 * - https に上げた移動に [RESPONSE_TIMEOUT_MS] 待っても応えが無ければ、待たずに http で開き直す
 *   （https の口で黙って捨てるサーバーだと、エラーが来るまで数十秒かかるため。Chrome も3秒で切り替える）。
 *   応えが遅いだけのこともあるので、この切り替えは端末に覚えず、アプリを動かしている間だけにする。
 * - 端末の中・自宅の LAN・IP 直書き・独自ポートは試さない（https が無いのが普通なので）。
 *
 * UI スレッドと WebView の通信スレッドの両方から呼ばれるので、中身はスレッドをまたいで安全な入れ物にする。
 */
object HttpsFirst {
    /** このアプリを動かしている間、http で開くと決めたホスト。 */
    private val httpHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 端末に覚えた「http で開く」ホスト → 覚えておく期限（ミリ秒）。 */
    private val rememberedHosts = ConcurrentHashMap<String, Long>()
    @Volatile
    private var prefs: SharedPreferences? = null

    /** 閲覧データを消す画面（legacy）がファイルを消したら、手元の覚えも捨てる。強い参照で持つ（弱い参照だと消える）。 */
    private val clearedListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == null || (key == KEY_HOSTS && !p.contains(KEY_HOSTS))) {
            rememberedHosts.clear()
            httpHosts.clear()
        }
    }

    const val RESPONSE_TIMEOUT_MS = 5_000L
    const val REMEMBER_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_REMEMBERED = 300
    private const val PREFS = "https_first"
    private const val KEY_HOSTS = "http_hosts"

    /** 端末に覚えたホストを読む（期限の切れた物は捨てる）。最初に1回呼ぶ。 */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        p.registerOnSharedPreferenceChangeListener(clearedListener)
        val now = System.currentTimeMillis()
        p.getStringSet(KEY_HOSTS, null)?.forEach { line ->
            val host = line.substringBefore('|')
            val until = line.substringAfter('|', "").toLongOrNull() ?: return@forEach
            if (host.isNotEmpty() && until > now) rememberedHosts[host] = until
        }
    }

    private fun isHttpHost(host: String): Boolean {
        if (host in httpHosts) return true
        val until = rememberedHosts[host] ?: return false
        if (until > System.currentTimeMillis()) return true
        rememberedHosts.remove(host)
        return false
    }

    /** WebView ごとの、いま https に上げて試している移動（https の URL → 元の http の URL）。 */
    private val pending = ConcurrentHashMap<Long, Attempt>()

    data class Attempt(val httpsUrl: String, val httpUrl: String, val host: String) {
        /** サーバーが応えて移動が決まった（待ち時間での切り替えはもうしない）。 */
        @Volatile
        var responded = false
    }

    /** [webId] でいま試している移動（待ち時間を見るため）。 */
    fun attempt(webId: Long): Attempt? = pending[webId]

    /**
     * 移動が決まった（サーバーが応えた）。https に上げて試していた物なら、待ち時間での切り替えをやめる。
     * 別のページに決まった（戻る・別のリンク）なら、試していた移動は捨てる。
     */
    fun onCommitted(webId: Long, url: String) {
        val a = pending[webId] ?: return
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')
        if (host != null && sameSite(a.host, host) && "https".equals(uri.scheme, ignoreCase = true)) {
            a.responded = true
        } else {
            // 別のサイト、または同じサイトの http のページ（戻るなど）に決まった: 試していた移動は終わり
            pending.remove(webId)
        }
    }

    /**
     * https に上げずに別の移動を始めた。別のサイトへ行くなら、試していた移動は捨てる。
     * 同じサイトなら、https のサーバーが転送で応えた（または人がそのサイトの中で移った）ので、
     * 待ち時間での切り替えはしない（失敗したときの http への戻しは残す）。
     */
    fun onOtherNavigation(webId: Long, url: String) {
        val a = pending[webId] ?: return
        val host = Uri.parse(url).host?.lowercase(Locale.ROOT)?.trimEnd('.')
        if (host == null || !sameSite(a.host, host)) pending.remove(webId) else a.responded = true
    }

    /**
     * [a] を試し始めてから待ち時間が過ぎた。まだ応えが無ければ試すのをやめて true（呼ぶ側が http で開き直す）。
     */
    fun onTimeout(webId: Long, a: Attempt): Boolean {
        if (a.responded || pending[webId] !== a) return false
        pending.remove(webId)
        return true
    }

    /**
     * https に上げて開くなら、その URL（上げないなら null）。[webId] の WebView で試していることを覚える。
     * 試している最中に同じホストの http へ戻されたら（サイトが https から http へ転送している）、上げずに http で開く。
     */
    fun upgrade(webId: Long, url: String, enabled: Boolean): String? {
        if (!enabled) return null
        val uri = Uri.parse(url)
        if (!"http".equals(uri.scheme, ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        if (host.isEmpty() || isLocalHost(host) || isHttpHost(host)) return null
        if (uri.port != -1 && uri.port != 80) return null
        // 試している最中に同じホストの http へ戻された物は、先に redirectedBackToHttp で受ける
        if (pending[webId]?.host == host) return null
        val https = uri.buildUpon().scheme("https").build().toString()
        pending[webId] = Attempt(https, url, host)
        return https
    }

    /**
     * https に上げて試している最中に、同じホスト（www. の付け外しも同じとみなす）の http へ転送された
     * （サイトが https に対応していない）。その試みの記録を返す。呼ぶ側が http で開くか、人に確かめる。
     */
    fun redirectedBackToHttp(webId: Long, url: String): Attempt? {
        val a = pending[webId] ?: return null
        val uri = Uri.parse(url)
        if (!"http".equals(uri.scheme, ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        if (!sameSite(a.host, host)) return null
        pending.remove(webId)
        return a
    }

    /**
     * ページ全体の読み込みが失敗した、または証明書が合わなかった。https に上げて試していた移動なら、その記録を返す
     * （呼ぶ側が http で開き直すか、人に確かめる）。
     */
    fun onMainFrameFailed(webId: Long, failedUrl: String): Attempt? {
        val a = pending[webId] ?: return null
        // 上げた URL そのものか、そこから同じサイトの別の https の URL（www. 付きなど）へ転送された先での失敗
        val failed = Uri.parse(failedUrl)
        val failedHost = failed.host?.lowercase(Locale.ROOT)?.trimEnd('.')
        val related = sameUrl(a.httpsUrl, failedUrl) ||
            ("https".equals(failed.scheme, ignoreCase = true) && failedHost != null && sameSite(a.host, failedHost))
        if (!related) return null
        pending.remove(webId)
        return a
    }

    /** 読み終わった（https で開けた）。 */
    fun onPageFinished(webId: Long, url: String) {
        val a = pending[webId] ?: return
        val host = Uri.parse(url).host?.lowercase(Locale.ROOT)?.trimEnd('.')
        if (sameUrl(a.httpsUrl, url) || (host != null && sameSite(a.host, host))) pending.remove(webId)
    }

    /**
     * このホストは http で開く。[remember] なら [REMEMBER_MS] の間、端末にも覚える
     * （シークレットのときや、待ち時間で切り替えただけのときは覚えない）。
     */
    fun allowHttp(host: String, remember: Boolean = false) {
        val h = host.lowercase(Locale.ROOT)
        httpHosts += h
        if (!remember) return
        val p = prefs ?: return
        val now = System.currentTimeMillis()
        rememberedHosts[h] = now + REMEMBER_MS
        rememberedHosts.entries.removeIf { it.value <= now }
        if (rememberedHosts.size > MAX_REMEMBERED) {
            rememberedHosts.entries.sortedBy { it.value }.take(rememberedHosts.size - MAX_REMEMBERED)
                .forEach { rememberedHosts.remove(it.key) }
        }
        p.edit().putStringSet(KEY_HOSTS, rememberedHosts.map { "${it.key}|${it.value}" }.toSet()).apply()
    }



    fun forget(webId: Long) {
        pending.remove(webId)
    }

    /** このアプリを動かしている間だけの「http で開く」を忘れる（シークレットをやめたとき）。 */
    fun clearSession() {
        httpHosts.clear()
    }

    /** 端末に覚えたホストも含めて全部忘れる（閉じるときに履歴を消す設定のとき）。 */
    fun clearRemembered() {
        rememberedHosts.clear()
        httpHosts.clear()
        prefs?.edit()?.remove(KEY_HOSTS)?.apply()
    }

    private fun sameUrl(a: String, b: String) = a.trimEnd('/') == b.trimEnd('/')

    private fun sameSite(a: String, b: String) = a.removePrefix("www.") == b.removePrefix("www.")

    /** https が無いのが普通の場所（端末の中・自宅の LAN・IP 直書き・1語だけの名前）。 */
    fun isLocalHost(host: String): Boolean {
        val h = host.trim('[', ']')
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan") ||
            h.endsWith(".home.arpa") || h.endsWith(".internal") || h.endsWith(".test")) return true
        if (!h.contains('.') || h.contains(':')) return true // 1語の名前（社内・家の機器）や IPv6（::ffff:192.168.1.1 も）
        // IPv4 の直書き（証明書が無いのが普通）
        return h.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull() in 0..255 } }
    }
}
