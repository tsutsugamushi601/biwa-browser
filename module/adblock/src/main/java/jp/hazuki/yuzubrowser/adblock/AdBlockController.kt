/*
 * Copyright (C) 2017-2021 Hazuki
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

package jp.hazuki.yuzubrowser.adblock

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import jp.hazuki.yuzubrowser.adblock.filter.abp.deleteLegacyFilterCaches
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDao
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpEntity
import jp.hazuki.yuzubrowser.adblock.repository.original.AdBlockManager
import jp.hazuki.yuzubrowser.adblock.service.AbpUpdateService
import jp.hazuki.yuzubrowser.core.utility.extensions.getNoCacheResponse
import jp.hazuki.yuzubrowser.core.utility.utils.IOUtils
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.biwa.core.BiwaCore
import org.biwa.core.FastAdblock
import org.biwa.core.ffi.CosmeticInjection
import org.biwa.core.LegacyUrlMatcher
import org.biwa.core.ffi.NetworkCheckDecision
import org.biwa.core.ffi.NetworkCheckInput
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 広告ブロック（照合は Rust コアの adblock-rust、購読一覧と利用者の一覧はこれまでの画面のまま）。
 *
 * - [update] で、有効な購読一覧と利用者のブロック・許可一覧を Rust へ渡す。入力が前回と同じなら
 *   保存済みのエンジンを読むだけ（2回目以降の起動は速い）。
 * - 「広告ブロックしないページ」（white_page 一覧）はサイト別のシールドとしてここで判定する（照合は Rust の LegacyUrlMatcher）。
 */
class AdBlockController(context: Context, private val abpDao: AbpDao) {
    private val context = context.applicationContext
    private val dummyImage: ByteArray = IOUtils.readByte(this.context.resources.assets.open("blank.png"))
    private val core = BiwaCore.get(this.context)

    @Volatile
    private var allowPages: LegacyUrlMatcher? = null

    @Volatile
    private var waitForLoading: CountDownLatch? = null

    /** update を頼んだ回数（一番新しい分だけ流す）。 */
    private val generation = AtomicInteger()

    /** 見た目の非表示（要素隠し）を使うか。 */
    @Volatile
    var isCosmeticEnabled = AppPrefs.isAbpUseElementHide.get()
        private set

    init {
        scope.launch { this@AdBlockController.context.deleteLegacyFilterCaches() }
        update()
    }

    fun update() {
        val latch = CountDownLatch(1)
        waitForLoading = latch
        isCosmeticEnabled = AppPrefs.isAbpUseElementHide.get()
        val gen = generation.incrementAndGet()
        // 1本ずつ順に流す（古い方が新しい方を上書きしないように）。後から頼まれた分があれば古い分は飛ばす
        scope.launch {
            try {
                if (gen != generation.get()) return@launch
                val pages = AdBlockManager.getProvider(context, AdBlockManager.TYPE_ALLOW_PAGE_TABLE).enableItems.map { it.match }
                allowPages = LegacyUrlMatcher(pages)

                val entities = abpDao.getAll()
                val keys = entities.filter { it.enabled }.map { it.adblockKey }
                val deny = AdBlockManager.getProvider(context, AdBlockManager.TYPE_DENY_TABLE).enableItems.map { it.match }
                val allow = AdBlockManager.getProvider(context, AdBlockManager.TYPE_ALLOW_TABLE).enableItems.map { it.match }
                val userRules = core.adblockLegacyRules(deny, allow)

                val report = core.adblockApplyConfig(keys, userRules)
                Log.i(TAG, "adblock ready: lists=${report.listCount} cache=${report.fromCache} " +
                    "unchanged=${report.unchanged} ${report.elapsedMs}ms")

                // 本文がまだ無い一覧（入れ直し直後・以前の版からの移行）は取りに行く（1回だけ）
                requestMissing(entities, report.missingKeys)
            } catch (e: Exception) {
                Log.e(TAG, "adblock update failed", e)
            } finally {
                latch.countDown()
                if (waitForLoading === latch) waitForLoading = null
            }
        }
    }

    private fun requestMissing(entities: List<AbpEntity>, missing: List<String>) {
        if (missing.isEmpty()) return
        synchronized(requested) {
            entities.filter { it.enabled && it.adblockKey in missing && requested.add(it.adblockKey) }
        }.forEach { AbpUpdateService.update(context, it) }
    }

    /** 読み込み中なら少し待つ（起動直後に広告が漏れないように。待ちすぎてページを止めないよう上限つき）。 */
    private fun awaitReady() {
        waitForLoading?.await(LOAD_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    /**
     * 広告ブロックしないページ（サイト別のシールドを外したページ）か。
     * @param wait 読み込み中なら待つ（UI スレッドからは false で呼ぶ）
     */
    fun isWhitePage(pageUrl: Uri, wait: Boolean = true): Boolean {
        if (wait) awaitReady()
        val pages = allowPages ?: return false
        return pages.find(pageUrl.toString()) != null
    }

    /**
     * 通信を止めるか決める。
     *
     * ふだんは JNI の近道（[FastAdblock]）で「止めるか」だけを調べる。置き換えの中身や一致したフィルタが
     * 要るとき（置き換えのある通信・メインフレームを止めるとき）と、近道が使えないときだけ UniFFI で調べ直す。
     * 近道の答えから作った結果では、`requestType` は画像なら "image"・それ以外は空、`rewrittenUrl` は null。
     * @param pageUrl その通信を出したページ（分からなければ空）
     * @param withMining マイニング対策も同じ呼び出しで調べる（結果は [NetworkCheckDecision.miningBlocked]）
     */
    fun check(request: WebResourceRequest, pageUrl: String, withMining: Boolean = false): NetworkCheckDecision {
        awaitReady()
        val headers = request.requestHeaders
        val url = request.url.toString()
        val type = when (request.url.scheme?.lowercase()) {
            "ws", "wss" -> "websocket"
            else -> if (headers.header("X-Requested-With") == "XMLHttpRequest") "xmlhttprequest" else null
        }
        val secFetchDest = headers.header("Sec-Fetch-Dest")
        val accept = headers.header("Accept")
        val isMainFrame = request.isForMainFrame

        val bits = FastAdblock.check(url, pageUrl, type, secFetchDest, accept, isMainFrame, withMining)
        if (bits != FastAdblock.UNAVAILABLE) {
            val blocked = bits and FastAdblock.BLOCKED != 0
            if (!blocked || (bits and FastAdblock.HAS_REDIRECT == 0 && !isMainFrame)) {
                return NetworkCheckDecision(
                    blocked = blocked,
                    miningBlocked = bits and FastAdblock.MINING_BLOCKED != 0,
                    redirectMime = null,
                    redirectBody = null,
                    rewrittenUrl = null,
                    matchedFilter = null,
                    requestType = if (bits and FastAdblock.IS_IMAGE != 0) "image" else "",
                )
            }
        }
        return core.checkNetworkRequest(NetworkCheckInput(
            url = url,
            sourceUrl = pageUrl,
            requestType = type,
            secFetchDest = secFetchDest,
            accept = accept,
            isMainFrame = isMainFrame,
            checkMining = withMining,
        ))
    }

    /** 止めた通信に返す中身（置き換えがあればそれ、なければ空）。 */
    fun createDummy(decision: NetworkCheckDecision): WebResourceResponse {
        val mime = decision.redirectMime
        val body = decision.redirectBody
        if (mime != null && body != null) {
            return WebResourceResponse(mime, null, ByteArrayInputStream(body))
        }
        return if (decision.requestType == "image") {
            WebResourceResponse("image/png", null, ByteArrayInputStream(dummyImage))
        } else {
            WebResourceResponse("text/plain", "UTF-8", EmptyInputStream())
        }
    }

    fun createMainFrameDummy(context: Context, uri: Uri, pattern: String): WebResourceResponse {
        val builder = StringBuilder("<meta charset=utf-8>" +
            "<meta content=\"width=device-width,initial-scale=1,minimum-scale=1\"name=viewport>" +
            "<style>body{padding:5px 15px;background:#fafafa}body,p{text-align:center}p{margin:20px 0 0}" +
            "pre{margin:5px 0;padding:5px;background:#ddd;white-space:pre-wrap;word-break:break-all}</style><title>")
            .append(context.getText(R.string.pref_ad_block))
            .append("</title><p>")
            .append(context.getText(R.string.ad_block_blocked_page))
            .apply {
                // ページごと止める規則（$all・$document）は、マルウェア・詐欺サイトの一覧で使われる
                if (Regex("""\$(.*,)?(all|document|doc)(,|$)""").containsMatchIn(pattern)) {
                    append("<p style=\"color:#b3261e;font-weight:bold\">")
                    append(context.getText(R.string.ad_block_blocked_dangerous))
                }
            }
            .append("<pre>")
            .append(uri.toString().escapeHtml())
            .append("</pre><p>")
            .append(context.getText(R.string.ad_block_blocked_filter))
            .append("<pre>")
            .append(pattern.escapeHtml())
            .append("</pre>")

        return getNoCacheResponse("text/html", builder)
    }

    /** ページを開いたときに隠す要素とスクリプトレット。使わない設定なら null。 */
    fun cosmetic(frameUrl: String): CosmeticInjection? {
        if (!isCosmeticEnabled) return null
        return core.getCosmeticResources(frameUrl)
    }

    /**
     * ページに現れた class / id から、隠すセレクタを引く。何度も呼ばれるので、ふだんは JNI の近道
     * （[FastAdblock.hiddenSelectors]、名前を1本の文字にまとめて渡す）を使う。どのスレッドからでも呼べる。
     */
    fun dynamicSelectors(classes: List<String>, ids: List<String>, exceptions: List<String>): List<String> {
        if (!isCosmeticEnabled) return emptyList()
        val found = FastAdblock.hiddenSelectors(
            classes.joinToString("\n"), ids.joinToString("\n"), exceptions.joinToString("\n"))
        if (found != null) return if (found.isEmpty()) emptyList() else found.split('\n')
        return core.resolveDynamicSelectors(classes, ids, exceptions)
    }

    private fun Map<String, String>.header(name: String): String? =
        entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun String.escapeHtml(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    companion object {
        private const val TAG = "AdBlock"
        private const val LOAD_WAIT_SECONDS = 5L

        @OptIn(ExperimentalCoroutinesApi::class)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        /** このプロセスで取りに行った一覧（何度も頼まないように）。 */
        private val requested = HashSet<String>()
    }
}

/** Rust コアで一覧を区別する名前。 */
val AbpEntity.adblockKey: String
    get() = "abp_$entityId"
