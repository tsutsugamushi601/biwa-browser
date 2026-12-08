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

import android.content.Context
import android.webkit.WebView
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import java.lang.ref.WeakReference

/**
 * 今のタブで音の出る動画・音声が鳴っている間は通知（[MediaPlaybackService]）を出し、
 * アプリを閉じてもそのタブだけは止めずに音を続ける。
 * 通知が出せるのはアプリが前にいる間に限られるので、鳴り始めたときに出しておく。
 *
 * @param currentWebView 今のタブの WebView
 * @param pauseInBackground アプリの裏で通知を閉じたとき、続けていたタブをふつうどおり止める
 */
class BackgroundMedia(
    context: Context,
    private val currentWebView: () -> WebView?,
    private val pauseInBackground: () -> Unit,
) : MediaPlaybackService.Controls {
    private val context = context.applicationContext
    private var web: WeakReference<WebView>? = null
    private var reply: ((String) -> Unit)? = null
    private var media: PageMedia? = null
    private var showing = false
    private var isForeground = true
    /**
     * ページに「見えている」と答えさせている（通知を出している間ずっと）。
     * アプリの裏へ回ったとページが知るのは onStop より先なので、裏へ回ってからでは間に合わない
     */
    private var keptVisible = false
    private val listener: (WebView, PageMedia, (String) -> Unit) -> Unit = ::onPageMedia

    fun attach() {
        MediaBridge.listener = listener
        MediaPlaybackService.controls = this
    }

    fun detach() {
        if (MediaBridge.listener === listener) MediaBridge.listener = null
        if (MediaPlaybackService.controls === this) MediaPlaybackService.controls = null
        stop(pause = false)
    }

    private fun onPageMedia(view: WebView, page: PageMedia, r: (String) -> Unit) {
        if (view !== currentWebView()) return // 見ていないタブ（切り替えたときに止めている）
        val worth = page.audible && (page.durationSec < 0 || page.durationSec >= MIN_SECONDS)
        if (page.playing && worth) {
            if (!AppPrefs.web_media_background.get()) return
            web = WeakReference(view)
            reply = r
            media = page
            showing = true
            if (!keptVisible) {
                send(MediaBridge.CMD_BACKGROUND_ON)
                keptVisible = true
            }
            MediaPlaybackService.update(context, page)
            return
        }
        if (web?.get() !== view || !showing) return
        // 鳴っていた物が止まった・消音になった
        reply = r
        val paused = page.copy(playing = false)
        media = paused
        if (isForeground) {
            stop(pause = false) // 前にいるなら通知はいらない
        } else {
            MediaPlaybackService.update(context, paused)
        }
    }

    /** アプリが裏へ回った。true なら今のタブを止めずに続ける */
    fun onActivityStop(): Boolean {
        isForeground = false
        return showing && media?.playing == true
    }

    fun onActivityStart() {
        isForeground = true
        if (showing && media?.playing != true) stop(pause = false)
    }

    /** タブを切り替えた・閉じた。そのタブで鳴らしていたなら止める */
    fun onWebViewDetached(view: WebView) {
        if (showing && web?.get() === view) stop(pause = true)
    }

    override fun play() = send(MediaBridge.CMD_PLAY)

    override fun pause() = send(MediaBridge.CMD_PAUSE)

    override fun seekTo(ms: Long) = send(MediaBridge.seekCommand(ms))

    override fun close() {
        val inBackground = !isForeground
        stop(pause = true)
        if (inBackground) pauseInBackground()
    }

    private fun stop(pause: Boolean) {
        if (pause) send(MediaBridge.CMD_PAUSE)
        if (keptVisible) send(MediaBridge.CMD_BACKGROUND_OFF)
        keptVisible = false
        showing = false
        media = null
        reply = null
        web = null
        MediaPlaybackService.stop(context)
    }

    private fun send(command: String) {
        val r = reply ?: return
        try {
            r(command)
        } catch (e: RuntimeException) {
            // 描画のプロセスが落ちた・WebView を捨てた後など
        }
    }

    companion object {
        /** これより短い音（効果音など）では通知を出さない */
        private const val MIN_SECONDS = 5.0
    }
}
