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


package org.biwa.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.biwa.core.ffi.AgentActionRisk
import org.biwa.core.ffi.AiApprovalRequest
import org.biwa.core.ffi.CoreException
import org.biwa.core.ffi.LegacyUrlMatcher
import org.biwa.core.ffi.NetscapeBookmark
import org.biwa.core.ffi.NetworkCheckInput
import org.biwa.core.ffi.StreamEventSink
import org.biwa.core.ffi.UserFriendlyErrorCode
import org.biwa.core.ffi.UserScriptMeta
import org.biwa.core.ffi.bookmarkParseNetscape
import org.biwa.core.ffi.bookmarkWriteNetscape
import org.biwa.core.ffi.miningShouldBlock
import org.biwa.core.ffi.urlHostForDisplay
import org.biwa.core.ffi.urlPatternCompile
import java.util.Collections

/**
 * Rust コアと秘密の保管庫が端末で動くかを確かめる自己診断。
 * 設定の「Debug mode」と、計器テスト（androidTest）から使う。結果は logcat（タグ BiwaSelfCheck）にも出す。
 */
object CoreSelfCheck {
    private const val TAG = "BiwaSelfCheck"
    private const val OK_URL = "https://example.com/"
    /** 証明書に問題がある確認用サイト。回線によっては接続ごと切られるので、いくつか順に試す。 */
    private val BAD_CERT_URLS = listOf(
        "https://expired.badssl.com/",
        "https://self-signed.badssl.com/",
        "https://untrusted-root.badssl.com/",
        "https://wrong.host.badssl.com/",
    )
    private const val PROBE_REF = "selfcheck.probe"
    private const val KEY_REF = "selfcheck.key"

    data class Item(val name: String, val ok: Boolean, val detail: String)

    suspend fun run(context: Context): List<Item> {
        val results = mutableListOf<Item>()
        suspend fun check(name: String, block: suspend () -> String) {
            val item = try {
                Item(name, true, block())
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                Item(name, false, "${e.javaClass.simpleName}: ${e.message}")
            }
            Log.i(TAG, "${if (item.ok) "OK" else "NG"} ${item.name}: ${item.detail}")
            results += item
        }

        check("init") {
            val core = BiwaCore.get(context)
            "version ${core.version()}"
        }
        check("https") {
            val r = withTimeout(30_000) { BiwaCore.get(context).checkConnection(OK_URL) }
            check(r.status.toInt() == 200) { "status ${r.status}" }
            "${r.status} ${r.httpVersion} ${r.bodyBytes}B ${r.elapsedMs}ms"
        }
        check("bad-certificate-rejected") {
            val tried = mutableListOf<String>()
            for (url in BAD_CERT_URLS) {
                try {
                    withTimeout(30_000) { BiwaCore.get(context).checkConnection(url) }
                    error("connected to $url despite its bad certificate")
                } catch (e: CoreException.UserFacing) {
                    if (e.code == UserFriendlyErrorCode.INSECURE_CONNECTION) {
                        return@check "$url → ${e.code}: ${e.userMessage} → ${e.suggestedAction}"
                    }
                    tried += "$url: ${e.code}"
                }
            }
            error("no bad-certificate site was reachable: $tried")
        }
        check("stream-callback") {
            val sink = RecordingSink()
            withTimeout(10_000) {
                BiwaCore.get(context).runEchoStream("selfcheck-stream", "びわこのみずうみ", 5u, sink)
            }
            check(sink.tokens.joinToString("") == "びわこのみずうみ") { "tokens ${sink.tokens}" }
            check(sink.completed == "びわこのみずうみ") { "complete ${sink.completed}" }
            "${sink.tokens.size} tokens + complete"
        }
        check("cancel-task") {
            val core = BiwaCore.get(context)
            val sink = RecordingSink()
            coroutineScope {
                val job = async {
                    runCatching { core.runEchoStream("selfcheck-cancel", "x".repeat(500), 20u, sink) }
                }
                delay(150)
                check(core.cancelTask("selfcheck-cancel")) { "task not found" }
                val r = withTimeout(5_000) { job.await() }
                check(r.exceptionOrNull() is CoreException.Cancelled) { "result $r" }
            }
            check(sink.completed == null) { "completed after cancel" }
            "stopped after ${sink.tokens.size} tokens"
        }
        check("vault-roundtrip") {
            val vault = SecretVault.get(context)
            val secret = "sk-test-" + System.nanoTime()
            vault.put(PROBE_REF, secret)
            check(vault.get(PROBE_REF) == secret) { "decrypted value differs" }
            check(PROBE_REF in vault.refs()) { "ref not listed" }
            vault.remove(PROBE_REF)
            check(vault.get(PROBE_REF) == null) { "not removed" }
            val k1 = vault.getOrCreateKey(KEY_REF)
            val k2 = vault.getOrCreateKey(KEY_REF)
            check(k1.size == 32 && k1.contentEquals(k2)) { "db key not stable" }
            vault.remove(KEY_REF)
            "encrypt/decrypt/remove + 32-byte key"
        }
        check("browse-helpers") {
            // 状態を持たない判定（BiwaRustCore を作らずに呼ぶ窓口）が端末の .so で動くか
            val pages = LegacyUrlMatcher(listOf("h ads.example.com", "/banner/"))
            check(pages.find("https://ads.example.com/x") == "h ads.example.com") { "legacy host" }
            check(pages.find("https://example.com/") == null) { "legacy miss" }
            check(miningShouldBlock("https://coinhive.com/lib.js", "https://news.example/")) { "mining" }
            val pattern = checkNotNull(urlPatternCompile("*.example.com/*")) { "pattern" }
            check(pattern.isMatch("https://www.example.com/a")) { "pattern match" }
            val script = UserScriptMeta.parse("// ==UserScript==\n// @include *://example.com/*\n// ==/UserScript==\n")
            check(script.matches("https://example.com/top")) { "userscript" }
            check(urlHostForDisplay("https://xn--wgv71a119e.jp/") == "日本語.jp") { "idn" }
            check(urlHostForDisplay("https://xn--80ak6aa92e.com/") == "xn--80ak6aa92e.com") { "idn spoof" }
            val html = bookmarkWriteNetscape(listOf(NetscapeBookmark(null, "A&B", "https://a.test/", 1, null)))
            check(bookmarkParseNetscape(html).single().title == "A&B") { "bookmark round trip" }
            "legacy/mining/pattern/userscript/idn/bookmark"
        }
        check("adblock-fast-path") {
            // JNI の近道（FastAdblock）が UniFFI の判定と同じ答えを出すか
            val core = BiwaCore.get(context)
            val cases = listOf(
                "https://coinhive.com/lib.js" to "https://news.example/",
                "https://news.example/a.js" to "https://news.example/",
                "https://cdn.example.net/ad.png" to "",
            )
            for ((url, page) in cases) {
                val bits = FastAdblock.check(url, page, null, "script", "*/*", false, true)
                check(bits != FastAdblock.UNAVAILABLE) { "unavailable" }
                val full = core.checkNetworkRequest(NetworkCheckInput(url, page, null, "script", "*/*", false, true))
                check((bits and FastAdblock.BLOCKED != 0) == full.blocked) { "blocked differs: $url" }
                check((bits and FastAdblock.MINING_BLOCKED != 0) == full.miningBlocked) { "mining differs: $url" }
            }
            check(FastAdblock.check(cases[0].first, cases[0].second, null, null, null, false, true) and
                FastAdblock.MINING_BLOCKED != 0) { "mining bit" }
            // 隠すセレクタの近道（名前を改行でまとめて渡す）も同じ答えか
            val classes = listOf("ad", "adsbygoogle", "banner-ad", "content")
            val ids = listOf("ad", "top-ad", "main")
            val fastSel = checkNotNull(FastAdblock.hiddenSelectors(classes.joinToString("\n"), ids.joinToString("\n"), "")) {
                "selectors unavailable"
            }
            val fullSel = core.resolveDynamicSelectors(classes, ids, emptyList())
            check(fastSel.split('\n').filter { it.isNotEmpty() }.toSet() == fullSel.toSet()) { "selectors differ" }
            "jni == uniffi (selectors ${fullSel.size})"
        }
        return results
    }

    private class RecordingSink : StreamEventSink {
        val tokens: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile
        var completed: String? = null

        override fun onToken(taskId: String, delta: String) {
            tokens += delta
        }

        override fun onToolCall(taskId: String, toolName: String, risk: AgentActionRisk) {}

        override fun onComplete(taskId: String, finalText: String) {
            completed = finalText
        }

        override fun onError(taskId: String, code: UserFriendlyErrorCode, message: String, suggestedAction: String) {}

        override fun onStatus(taskId: String, text: String) {}

        override fun onApprovalRequest(taskId: String, request: AiApprovalRequest) {}
    }
}
