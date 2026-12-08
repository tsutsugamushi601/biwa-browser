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

import android.net.Uri
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.adblock.AdBlockController
import jp.hazuki.yuzubrowser.webview.PageScriptBridge
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 広告ブロックを WebView につなぐ（プロセスで1つ）。
 * - Service Worker が出す通信の遮断（ページの shouldInterceptRequest には来ない分）
 * - 見た目の非表示: 文書の始めに入るスクリプト（[PAGE_SCRIPT]）とメッセージでやり取りして、
 *   隠す CSS・スクリプトレット・あとから現れた要素の隠しを入れる
 *
 * いま有効な [AdBlockController] は [controller]（WebClient が入れ替える。広告ブロックを切ると null）。
 */
object AdBlockWebBridge : PageScriptBridge {
    private const val TAG = "AdBlockWebBridge"
    private const val MAX_NAMES = 1000
    private const val MAX_NAME_LENGTH = 256

    /** ページのスクリプトが送る「現れた class・id」の書き出し（JSON.stringify の並びのまま）。 */
    private const val IDS_PREFIX = "{\"t\":\"ids\""

    /** "ids" のメッセージの長さの上限（名前は 1000 個・256 文字までしか使わないので、それより十分長い分は捨てる）。 */
    private const val MAX_IDS_MESSAGE = 1 shl 20
    private const val MAX_PENDING = 64

    @Volatile
    var controller: AdBlockController? = null

    /**
     * 見た目の非表示にかかった時間。rust は Rust を呼ぶ所だけ、all は JSON の読み書きと返事まで。
     * cosmetic は UI スレッド、dynsel は [worker]（dynsel-ui は UI スレッドで受け渡しに使った分）。
     */
    internal val cosmeticRustStats = RequestCheckStats("cosmetic-rust")
    internal val cosmeticAllStats = RequestCheckStats("cosmetic-all")
    internal val dynamicUiStats = RequestCheckStats("dynsel-ui")
    internal val dynamicRustStats = RequestCheckStats("dynsel-rust")
    internal val dynamicAllStats = RequestCheckStats("dynsel-all")

    /**
     * ページに現れた class・id から隠すセレクタを引く処理を流すスレッド。何度も来るので UI スレッドから外す
     * （スクロールを止めない）。1本だけにして、来た順に流す。ページが送りすぎても溜めすぎないよう、
     * 待ちは [MAX_PENDING] 件までにして、あふれたら古い方を捨てる（隠しが少し漏れるだけで済む）。
     */
    private val worker = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(MAX_PENDING),
        { r -> Thread(r, "biwa-cosmetic").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )

    private var serviceWorkerInstalled = false

    /** WebView を作る前に1回呼ぶ。 */
    fun install() {
        PageScriptBridge.register(this)
        if (serviceWorkerInstalled) return
        serviceWorkerInstalled = true
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(ServiceWorkerClient)
        }
    }

    private object ServiceWorkerClient : ServiceWorkerClientCompat() {
        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
            val ab = controller ?: return null
            if (request.isForMainFrame && ab.isWhitePage(request.url)) return null
            // Service Worker の通信はどのタブのものか分からない。出したページは Referer で推し量る
            val referer = request.requestHeaders.entries
                .firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value ?: ""
            if (referer.isNotEmpty() && ab.isWhitePage(Uri.parse(referer))) return null
            val decision = ab.check(request, referer)
            return if (decision.blocked) ab.createDummy(decision) else null
        }
    }

    override val id = "adblock"

    override val script: String
        get() = PAGE_SCRIPT

    override fun onMessage(view: WebView, data: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit) {
        val ab = controller ?: return
        if (!ab.isCosmeticEnabled) return
        if (data.startsWith(IDS_PREFIX)) {
            if (data.length > MAX_IDS_MESSAGE) return
            // JSON を読むところから別のスレッドで。返事（replyProxy）は UI スレッドから送る決まりなので post で戻す
            dynamicUiStats.measure {
                worker.execute { dynamicAllStats.measure { onIds(ab, view, data, reply) } }
            }
            return
        }
        cosmeticAllStats.measure {
            val msg = try {
                JSONObject(data)
            } catch (e: JSONException) {
                return
            }
            if (msg.optString("t") == "init") onInit(ab, view, msg.optString("u"), sourceOrigin, isMainFrame, reply)
        }
    }

    /** [worker] のスレッドで動く。 */
    private fun onIds(ab: AdBlockController, view: WebView, data: String, reply: (String) -> Unit) {
        val msg = try {
            JSONObject(data)
        } catch (e: JSONException) {
            return
        }
        val classes = msg.optJSONArray("c").toNames()
        val ids = msg.optJSONArray("i").toNames()
        val exceptions = msg.optJSONArray("ex").toNames()
        if (classes.isEmpty() && ids.isEmpty()) return
        dynamicRustStats.addItems(classes.size + ids.size)
        val selectors = try {
            dynamicRustStats.measure { ab.dynamicSelectors(classes, ids, exceptions) }
        } catch (e: Exception) {
            Log.w(TAG, "dynamic selectors failed", e)
            return
        }
        dynamicAllStats.addItems(selectors.size)
        if (selectors.isEmpty()) return
        val out = JSONObject().put("t", "sel").put("css", JSONArray(selectors)).toString()
        view.post {
            // タブを閉じた後に届いても落ちないように
            try {
                reply(out)
            } catch (e: Exception) {
                Log.w(TAG, "reply failed", e)
            }
        }
    }

    private fun onInit(ab: AdBlockController, view: WebView, frameUrl: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit) {
        val frame = Uri.parse(frameUrl)
        // ページの自己申告の URL が、実際に送ってきたフレームのオリジン（scheme・host・port）と合うときだけ
        val scheme = sourceOrigin.scheme ?: return
        val host = sourceOrigin.host ?: return
        if (!scheme.equals(frame.scheme, ignoreCase = true) ||
            !host.equals(frame.host, ignoreCase = true) ||
            effectivePort(frame) != effectivePort(sourceOrigin)) return
        val pageUrl = view.url ?: frameUrl
        if (ab.isWhitePage(Uri.parse(pageUrl), wait = false)) return
        val c = try {
            cosmeticRustStats.measure { ab.cosmetic(frameUrl) } ?: return
        } catch (e: Exception) {
            Log.w(TAG, "cosmetic failed", e)
            return
        }
        cosmeticRustStats.addItems(c.hideSelectors.size)
        val out = JSONObject()
            .put("t", "init")
            .put("css", JSONArray(c.hideSelectors))
            .put("ex", JSONArray(c.genericExceptions))
            .put("gen", !c.generichide)
        if (c.injectedScript.isNotEmpty()) {
            val js = "(function(){try{\n${c.injectedScript}\n}catch(e){}})();"
            // 一番上のページは evaluateJavascript で（ページの CSP に止められない）。iframe はページ側で入れる
            if (isMainFrame) view.evaluateJavascript(js, null) else out.put("js", js)
        }
        reply(out.toString())
    }

    private fun effectivePort(uri: Uri): Int = when {
        uri.port != -1 -> uri.port
        "https".equals(uri.scheme, ignoreCase = true) -> 443
        "http".equals(uri.scheme, ignoreCase = true) -> 80
        else -> -1
    }

    private fun JSONArray?.toNames(): List<String> {
        if (this == null) return emptyList()
        val n = minOf(length(), MAX_NAMES)
        val list = ArrayList<String>(n)
        for (i in 0 until n) {
            val s = optString(i)
            // 改行の入った名前は使わない（近道は改行で区切って Rust へ渡すので、1つの名前が割れてしまう）
            if (s.isNotEmpty() && s.length <= MAX_NAME_LENGTH && '\n' !in s) list += s
        }
        return list
    }

    /**
     * どのフレームにも文書の始めに入るスクリプト。`__BRIDGE__` はアプリとの受け口。
     * 1. 自分の URL を送り、隠す CSS（adoptedStyleSheets に入れる）とスクリプトレットを受け取る
     * 2. 一般ルールが使えるページでは、現れた class / id を MutationObserver で集めて送り、隠す CSS を足す
     */
    private val PAGE_SCRIPT = """
(function () {
  'use strict';
  var o = window.__BRIDGE__;
  // ページのスクリプトから受け口を見つけにくくする（消せない WebView では残る。受け側はページを信用しない作り）
  try { delete window.__BRIDGE__; } catch (e) {}
  if (!o || !/^https?:${'$'}/.test(location.protocol)) return;
  var cssText = '', sheet = null, styleEl = null, exceptions = [], seen = Object.create(null);
  var queueC = [], queueI = [], timer = 0, budget = 5000;
  function addRules(sels) {
    if (!sels || !sels.length) return;
    for (var i = 0; i < sels.length; i++) cssText += sels[i] + '{display:none!important}\n';
    try {
      if (!sheet) {
        sheet = new CSSStyleSheet();
        document.adoptedStyleSheets = document.adoptedStyleSheets.concat([sheet]);
      }
      sheet.replaceSync(cssText);
    } catch (e) {
      whenRoot(function () {
        if (!styleEl) { styleEl = document.createElement('style'); (document.head || document.documentElement).appendChild(styleEl); }
        styleEl.textContent = cssText;
      });
    }
  }
  function whenRoot(f) {
    if (document.documentElement) f(); else document.addEventListener('DOMContentLoaded', f, { once: true });
  }
  function runScript(js) {
    whenRoot(function () {
      var s = document.createElement('script');
      s.textContent = js;
      (document.head || document.documentElement).appendChild(s);
      s.remove();
    });
  }
  function push(kind, v) {
    var k = kind + v;
    if (!v || seen[k] || budget <= 0) return;
    seen[k] = 1; budget--;
    (kind === 'c' ? queueC : queueI).push(v);
    if (!timer) timer = setTimeout(flush, 50);
  }
  function flush() {
    timer = 0;
    if (!queueC.length && !queueI.length) return;
    o.postMessage(JSON.stringify({ t: 'ids', c: queueC.splice(0, 1000), i: queueI.splice(0, 1000), ex: exceptions }));
    if (queueC.length || queueI.length) timer = setTimeout(flush, 50);
  }
  function collect(el) {
    if (el.id) push('i', el.id);
    var cl = el.classList;
    if (cl) for (var i = 0; i < cl.length; i++) push('c', cl[i]);
  }
  function scan(root) {
    if (root.nodeType !== 1) return;
    collect(root);
    var list = root.querySelectorAll('[id],[class]');
    for (var i = 0; i < list.length && budget > 0; i++) collect(list[i]);
  }
  // 変わった所は溜めておき、手の空いた時にまとめて調べる（ページが要素を足している最中・スクロール中に
  // querySelectorAll を走らせない）。溜めすぎたら古い分から捨てる（隠しが少し漏れるだけ）。
  var pendingNodes = [], pendingTargets = [], drainScheduled = false;
  function drain() {
    drainScheduled = false;
    var nodes = pendingNodes, targets = pendingTargets;
    pendingNodes = []; pendingTargets = [];
    for (var i = 0; i < targets.length && budget > 0; i++) collect(targets[i]);
    for (var j = 0; j < nodes.length && budget > 0; j++) if (nodes[j].isConnected) scan(nodes[j]);
  }
  function scheduleDrain() {
    if (drainScheduled) return;
    drainScheduled = true;
    if (window.requestIdleCallback) requestIdleCallback(drain, { timeout: 300 });
    else setTimeout(drain, 100);
  }
  function observe() {
    whenRoot(function () {
      scan(document.documentElement);
      new MutationObserver(function (muts) {
        if (budget <= 0) return;
        for (var i = 0; i < muts.length; i++) {
          var m = muts[i];
          if (m.type === 'attributes') pendingTargets.push(m.target);
          else for (var j = 0; j < m.addedNodes.length; j++) {
            var n = m.addedNodes[j];
            if (n.nodeType === 1) pendingNodes.push(n);
          }
        }
        if (pendingNodes.length > 500) pendingNodes.splice(0, pendingNodes.length - 500);
        if (pendingTargets.length > 500) pendingTargets.splice(0, pendingTargets.length - 500);
        scheduleDrain();
      }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'id'] });
    });
  }
  o.addEventListener('message', function (ev) {
    var m;
    try { m = JSON.parse(ev.data); } catch (e) { return; }
    if (m.t === 'init') {
      addRules(m.css);
      if (m.js) runScript(m.js);
      exceptions = m.ex || [];
      if (m.gen) observe();
    } else if (m.t === 'sel') {
      addRules(m.css);
    }
  });
  o.postMessage(JSON.stringify({ t: 'init', u: location.href }));
})();
""".trimIndent()
}
