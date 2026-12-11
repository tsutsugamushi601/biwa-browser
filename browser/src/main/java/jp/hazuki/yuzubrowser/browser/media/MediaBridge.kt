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

package jp.hazuki.yuzubrowser.browser.media

import android.net.Uri
import android.webkit.WebView
import jp.hazuki.yuzubrowser.webview.PageScriptBridge
import org.json.JSONException
import org.json.JSONObject

/** ページで鳴っている動画・音声のようす（[MediaBridge] がページから受け取る） */
data class PageMedia(
    /** 送ってきたフレームの目印（フレームごとにページ側で決めた乱数） */
    val frame: String,
    val playing: Boolean,
    /** 消音でなく、音量が 0 でない */
    val audible: Boolean,
    val title: String,
    val artist: String,
    /** 秒。わからない・ライブなら負 */
    val durationSec: Double,
    val positionSec: Double,
    val rate: Float,
)

/**
 * ページの動画・音声の再生・一時停止をアプリへ知らせ、アプリからの操作（再生・一時停止・位置）をページへ伝える。
 * アプリを閉じても音を続けるとき（[BackgroundMedia]）に使う。どのフレームにも入る（埋め込みの動画も扱う）。
 * アプリの裏にいる間は、ページに「見えている」と答えて、見えなくなると止めるサイトでも続くようにする。
 */
object MediaBridge : PageScriptBridge {
    /** ページから届いた知らせ（UI スレッド）。reply はそのフレームへの返事 */
    var listener: ((view: WebView, media: PageMedia, reply: (String) -> Unit) -> Unit)? = null

    fun install() = PageScriptBridge.register(this)

    override val id = "media"

    override val script: String
        get() = PAGE_SCRIPT

    override fun onMessage(view: WebView, data: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit) {
        val l = listener ?: return
        // 埋め込みの動画（別サイトの iframe）も扱うので送り主のサイトは問わないが、http/https の本物のページに限る
        // （data: や about:blank、サンドボックスの iframe のような持ち主の分からない所からの知らせは受けない）
        val scheme = sourceOrigin.scheme?.lowercase()
        if ((scheme != "https" && scheme != "http") || sourceOrigin.host.isNullOrEmpty()) return
        val msg = try {
            JSONObject(data)
        } catch (e: JSONException) {
            return
        }
        if (msg.optString("t") != "m") return
        val media = PageMedia(
            frame = msg.optString("f").take(32),
            playing = msg.optInt("p") == 1,
            audible = msg.optInt("a") == 1,
            title = msg.optString("ti").trim().take(MAX_TEXT),
            artist = msg.optString("ar").trim().take(MAX_TEXT),
            durationSec = msg.optDouble("d", -1.0).let { if (it.isNaN()) -1.0 else it },
            positionSec = msg.optDouble("c", 0.0).let { if (it.isNaN() || it < 0) 0.0 else it },
            rate = msg.optDouble("r", 1.0).toFloat().let { if (it.isNaN() || it <= 0f) 1f else it },
        )
        l(view, media, reply)
    }

    const val CMD_PLAY = """{"t":"play"}"""
    const val CMD_PAUSE = """{"t":"pause"}"""
    const val CMD_BACKGROUND_ON = """{"t":"bg","on":1}"""
    const val CMD_BACKGROUND_OFF = """{"t":"bg","on":0}"""
    fun seekCommand(ms: Long) = """{"t":"seek","v":${ms / 1000.0}}"""

    private const val MAX_TEXT = 200

    /**
     * 文書の始めに入るスクリプト。`__BRIDGE__` はアプリとの受け口。
     * 最後に再生を始めた動画・音声を覚え、再生・一時停止などが起きるたびに知らせる。
     * 返事: play・pause・seek（位置）・bg（アプリの裏にいる間はページに「見えている」と答える）
     */
    private val PAGE_SCRIPT = """
(function () {
  'use strict';
  var o = window.__BRIDGE__;
  try { delete window.__BRIDGE__; } catch (e) {}
  if (!o || !/^https?:${'$'}/.test(location.protocol)) return;
  var active = null, bg = false, frame = Math.random().toString(36).slice(2);
  // 通知に出す値打ちのある音（消音でなく、5秒以上かライブ）
  function worth(m) { return !m.muted && m.volume > 0 && (!isFinite(m.duration) || m.duration >= 5); }
  function busy(m) { return m && !m.paused && !m.ended && worth(m); }
  function keepVisible(name, value) {
    var d = Object.getOwnPropertyDescriptor(Document.prototype, name);
    if (!d || !d.get) return;
    try {
      Object.defineProperty(document, name, { configurable: true, get: function () { return bg ? value : d.get.call(this); } });
    } catch (e) {}
  }
  keepVisible('hidden', false);
  keepVisible('webkitHidden', false);
  keepVisible('visibilityState', 'visible');
  keepVisible('webkitVisibilityState', 'visible');
  ['visibilitychange', 'webkitvisibilitychange'].forEach(function (n) {
    window.addEventListener(n, function (e) { if (bg) e.stopImmediatePropagation(); }, true);
  });
  function send(m) {
    var md = null;
    try { md = navigator.mediaSession && navigator.mediaSession.metadata; } catch (e) {}
    o.postMessage(JSON.stringify({
      t: 'm', f: frame, p: !m.paused && !m.ended ? 1 : 0, a: !m.muted && m.volume > 0 ? 1 : 0,
      ti: (md && md.title) || document.title || '', ar: (md && md.artist) || location.hostname,
      d: isFinite(m.duration) ? m.duration : -1, c: m.currentTime || 0, r: m.playbackRate || 1
    }));
  }
  function onPlay(e) {
    var m = e.target;
    if (!(m instanceof HTMLMediaElement)) return;
    // 音のある物が鳴っている間は、消音の背景動画や短い効果音に乗り換えない
    if (m !== active && busy(active) && !worth(m)) return;
    active = m;
    send(m);
  }
  function onChange(e) { if (e.target === active) send(active); }
  document.addEventListener('playing', onPlay, true);
  ['pause', 'ended', 'volumechange', 'ratechange', 'seeked', 'durationchange', 'emptied'].forEach(function (n) {
    document.addEventListener(n, onChange, true);
  });
  o.addEventListener('message', function (ev) {
    var c;
    try { c = JSON.parse(ev.data); } catch (e) { return; }
    if (c.t === 'bg') { bg = !!c.on; return; }
    var m = active;
    if (!m) return;
    if (c.t === 'play') { var p = m.play(); if (p && p.catch) p.catch(function () {}); }
    else if (c.t === 'pause') m.pause();
    else if (c.t === 'seek' && isFinite(c.v)) m.currentTime = Math.max(0, c.v);
  });
})();
"""
}
