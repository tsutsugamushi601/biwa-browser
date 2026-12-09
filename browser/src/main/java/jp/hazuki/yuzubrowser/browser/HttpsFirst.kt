// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

package jp.hazuki.yuzubrowser.browser

import android.net.Uri
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * HTTPS を先に試す（Chrome の HTTPS-Upgrades と同じ考え方）。
 *
 * - ページ全体の移動で `http://` を開くとき、先に `https://` に直して開く。
 * - https で開けなかったら（つながらない・証明書が合わない・https から http へ戻された）、そのサイトはこのアプリを
 *   動かしている間 http で開く。厳格モード（HTTPS のみ）なら黙って戻さず、人に確かめる。
 * - 端末の中・自宅の LAN・IP 直書き・独自ポートは試さない（https が無いのが普通なので）。
 *
 * UI スレッドと WebView の通信スレッドの両方から呼ばれるので、中身はスレッドをまたいで安全な入れ物にする。
 */
object HttpsFirst {
    /** このアプリを動かしている間、http で開くと決めたホスト。 */
    private val httpHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** WebView ごとの、いま https に上げて試している移動（https の URL → 元の http の URL）。 */
    private val pending = ConcurrentHashMap<Long, Attempt>()

    data class Attempt(val httpsUrl: String, val httpUrl: String, val host: String)

    /**
     * https に上げて開くなら、その URL（上げないなら null）。[webId] の WebView で試していることを覚える。
     * 試している最中に同じホストの http へ戻されたら（サイトが https から http へ転送している）、上げずに http で開く。
     */
    fun upgrade(webId: Long, url: String, enabled: Boolean): String? {
        if (!enabled) return null
        val uri = Uri.parse(url)
        if (!"http".equals(uri.scheme, ignoreCase = true)) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        if (host.isEmpty() || isLocalHost(host) || host in httpHosts) return null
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

    /** 人が「http で開く」を選んだ。 */
    fun allowHttp(host: String) {
        httpHosts += host.lowercase(Locale.ROOT)
    }

    fun forget(webId: Long) {
        pending.remove(webId)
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
