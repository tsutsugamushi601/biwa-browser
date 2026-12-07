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

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.webkit.WebView
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.widget.toast
import jp.hazuki.yuzubrowser.webview.PageScriptBridge
import org.biwa.core.ffi.adblockIsWallText
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 「広告ブロックを切ってください」の壁（ページにかぶさる幕）を、利用者に聞いてから消す（Ad-Shield 対策の2段目）。
 *
 * 1. ページ側（[PAGE_SCRIPT]。一番上のフレームだけ）: 読み込みの少し後に何回か、画面のいくつかの点に何が重なっているかを見て、
 *    画面に固定された大きな幕（またはスクロールを止めたうえでの幕・開いた dialog）があれば、その文字を送ってくる。
 * 2. アプリ側: 文字が広告ブロック対策の壁らしいか Rust（biwa-adblock の wall）で見分け、壁なら「消しますか？」と聞く。
 *    「このサイトでは次から自動で」を選んだサイトは、次から聞かずに消す（履歴を残す設定のときだけ端末に保存）。
 * 3. 消す: 幕を隠し、スクロールの止めとぼかしを外す。消した直後に出し直される幕も数秒だけ消す。
 *
 * Ad-Shield の壁は幕ではなく別のページへ移す形なので、こちらではなく [AdShieldGuard] が扱う。
 * 考え方は unwall（GPL-3.0）を参考にしたが、コードは使っていない。
 * 広告ブロックを切っているとき・ホワイトリストのページでは何もしない。
 */
object WallGuard : PageScriptBridge {
    private const val PREFS = "wall_guard"
    private const val KEY_AUTO = "auto_hosts"
    private const val MAX_AUTO = 500
    private const val REPLY_REMOVE = """{"t":"remove"}"""
    private const val REPLY_NO = """{"t":"no"}"""
    private const val REPLY_KEEP = """{"t":"keep"}"""

    private lateinit var appContext: Context

    @Volatile
    private var initialized = false

    /** 次から聞かずに消すサイト（ホスト名、小文字）。 */
    private val autoHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** autoHosts のうち端末に保存してよい分（保存しない間に覚えたサイトは、あとで保存するときにも入れない）。 */
    private val savedAutoHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 開いている確認（UI スレッドだけ）。 */
    private var dialog: AlertDialog? = null

    /** 「次から自動で」を端末に保存するか（WebClient が入れる。履歴を残す設定のときだけ）。 */
    @Volatile
    var persist = false

    /** WebView を作る前に1回呼ぶ（UI スレッド）。 */
    @Synchronized
    fun install(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        prefs().getStringSet(KEY_AUTO, null)?.let {
            autoHosts += it
            savedAutoHosts += it
        }
        PageScriptBridge.register(this)
        initialized = true
    }

    override val id = "wall"

    override val script: String
        get() = PAGE_SCRIPT

    override fun onMessage(view: WebView, data: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit) {
        if (!isMainFrame) return
        val ab = AdBlockWebBridge.controller ?: return
        val msg = try {
            JSONObject(data)
        } catch (e: JSONException) {
            return
        }
        if (msg.optString("t") != "wall") return
        val text = msg.optString("x")
        val host = sourceOrigin.host?.lowercase() ?: return
        val page = Uri.parse(view.url ?: return)
        // 送ってきたフレームのオリジン（ページの自己申告ではない）が今のページと同じときだけ
        if (!host.equals(page.host, ignoreCase = true)) return
        if (ab.isWhitePage(page, wait = false)) {
            reply(REPLY_KEEP)
            return
        }
        if (!adblockIsWallText(text)) {
            reply(REPLY_NO)
            return
        }
        if (host in autoHosts) {
            reply(REPLY_REMOVE)
            view.context.toast(R.string.wall_removed_toast)
            return
        }
        ask(view, host, text, reply)
    }

    private fun ask(view: WebView, host: String, text: String, reply: (String) -> Unit) {
        if (dialog?.isShowing == true) return
        val activity = view.context.findActivity() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        val snippet = text.trim().replace(Regex("\\s+"), " ").take(120)
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.wall_dialog_title)
            .setMessage(activity.getString(R.string.wall_dialog_message, snippet))
            .setPositiveButton(R.string.wall_remove) { _, _ -> reply(REPLY_REMOVE) }
            .setNeutralButton(R.string.wall_remove_always) { _, _ ->
                remember(host)
                reply(REPLY_REMOVE)
            }
            .setNegativeButton(R.string.wall_keep) { _, _ -> reply(REPLY_KEEP) }
            .setOnCancelListener { reply(REPLY_KEEP) }
            .show()
    }

    private fun remember(host: String) {
        if (autoHosts.size >= MAX_AUTO || !autoHosts.add(host)) return
        if (persist && savedAutoHosts.add(host)) prefs().edit().putStringSet(KEY_AUTO, HashSet(savedAutoHosts)).apply()
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * 一番上のフレームにだけ、文書の始めに入るスクリプト。`__BRIDGE__` はアプリとの受け口。
     * 送るのは画面を覆う幕の文字だけ（同じ文字は2度送らない）。返事: remove（消す）・no（壁ではない）・keep（そのまま）。
     */
    private val PAGE_SCRIPT = """
(function () {
  'use strict';
  var o = window.__BRIDGE__;
  try { delete window.__BRIDGE__; } catch (e) {}
  if (!o || window !== window.top || !/^https?:${'$'}/.test(location.protocol)) return;
  var DELAYS = [1500, 4000, 8000, 15000];
  var found = [], seen = Object.create(null), pending = false, done = false, unlockStyle = null;
  function area(e) { var r = e.getBoundingClientRect(); return Math.max(0, r.width) * Math.max(0, r.height); }
  function topLayer(e) {
    var r = null;
    for (var n = e; n && n !== document.body && n !== document.documentElement; n = n.parentElement) {
      var p = getComputedStyle(n).position;
      if (p === 'fixed' || p === 'sticky') r = n;
    }
    return r;
  }
  function locked() {
    var h = getComputedStyle(document.documentElement), b = getComputedStyle(document.body);
    return h.overflow === 'hidden' || h.overflowY === 'hidden' || b.overflow === 'hidden' ||
      b.overflowY === 'hidden' || b.position === 'fixed';
  }
  function candidates() {
    var W = innerWidth, H = innerHeight, full = W * H, list = [], big = false;
    var pts = [[W / 2, H / 2], [W / 2, H / 4], [W / 2, H * 3 / 4], [W / 4, H / 2], [W * 3 / 4, H / 2]];
    for (var i = 0; i < pts.length; i++) {
      var els = document.elementsFromPoint(pts[i][0], pts[i][1]);
      for (var j = 0; j < els.length && j < 3; j++) {
        var t = topLayer(els[j]);
        if (!t || list.indexOf(t) >= 0) continue;
        var a = area(t);
        if (a < full * 0.15) continue;
        if (a >= full * 0.5) big = true;
        list.push(t);
      }
    }
    var dl = document.querySelectorAll('dialog[open]');
    for (var k = 0; k < dl.length; k++) {
      if (list.indexOf(dl[k]) < 0 && area(dl[k]) > 0) { list.push(dl[k]); big = true; }
    }
    return big || (list.length && locked()) ? list : [];
  }
  function textOf(list) {
    var s = '';
    for (var i = 0; i < list.length; i++) {
      var e = list[i];
      s += (e.innerText || '') + '\n';
      if (e.shadowRoot) s += e.shadowRoot.textContent + '\n';
    }
    return s.slice(0, 3000);
  }
  function check() {
    if (done || pending || !document.body || document.hidden) return;
    var c = candidates();
    if (!c.length) return;
    var text = textOf(c);
    if (!text.trim() || seen[text]) return;
    seen[text] = 1;
    found = c;
    pending = true;
    o.postMessage(JSON.stringify({ t: 'wall', x: text }));
  }
  function hide(list) {
    for (var i = 0; i < list.length; i++) list[i].style.setProperty('display', 'none', 'important');
  }
  function unlock() {
    if (!unlockStyle) {
      unlockStyle = document.createElement('style');
      unlockStyle.textContent = 'html,body{overflow:auto!important;overflow-y:auto!important}';
      (document.head || document.documentElement).appendChild(unlockStyle);
    }
    var b = document.body;
    if (getComputedStyle(b).position === 'fixed') {
      var top = parseInt(b.style.top || '0', 10);
      b.style.setProperty('position', 'static', 'important');
      if (top < 0) scrollTo(0, -top);
    }
    var list = [b].concat(Array.prototype.slice.call(b.children));
    for (var i = 0; i < list.length; i++) {
      var f = getComputedStyle(list[i]).filter;
      if (f && f.indexOf('blur') >= 0) list[i].style.setProperty('filter', 'none', 'important');
    }
  }
  function remove() {
    done = true;
    hide(found);
    unlock();
    var until = Date.now() + 6000;
    (function again() {
      if (Date.now() > until) return;
      var c = candidates();
      if (c.length) { hide(c); unlock(); }
      setTimeout(again, 700);
    })();
  }
  o.addEventListener('message', function (ev) {
    var m;
    try { m = JSON.parse(ev.data); } catch (e) { return; }
    if (m.t === 'remove') remove();
    else if (m.t === 'no') pending = false;
    else if (m.t === 'keep') done = true;
  });
  function start() { for (var i = 0; i < DELAYS.length; i++) setTimeout(check, DELAYS[i]); }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true });
  else start();
})();
""".trimIndent()
}
