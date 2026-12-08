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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import jp.hazuki.yuzubrowser.browser.R
import jp.hazuki.yuzubrowser.core.utility.log.Logger

/**
 * アプリを閉じてもページの音を続ける間の通知と、ロック画面・イヤホンのボタンからの操作（MediaSession）。
 * 再生の中身はページ（WebView）のまま。ここは表示と操作の受け口だけで、操作は [controls] へ渡す。
 * 一時停止中も通知は残し（×で閉じる）、しばらく止まったままなら自分で閉じる。
 */
class MediaPlaybackService : Service() {

    interface Controls {
        fun play()
        fun pause()
        fun seekTo(ms: Long)
        /** 通知の×・止まったまま時間が過ぎた: ページを止めて、このサービスを閉じる */
        fun close()
    }

    private lateinit var session: MediaSession
    private val handler = Handler(Looper.getMainLooper())
    private val closeIdle = Runnable { close() }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel(this)
        session = MediaSession(this, "BiwaMedia").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { controls?.play() }
                override fun onPause() { controls?.pause() }
                override fun onSeekTo(pos: Long) { controls?.seekTo(pos) }
                override fun onStop() { close() }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                    if (action == ACTION_CLOSE) close()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> controls?.play()
            ACTION_PAUSE -> controls?.pause()
            ACTION_CLOSE -> {
                // 前面のサービスとして始めた直後でも、一度は通知を出してから閉じる
                show(current ?: PLACEHOLDER)
                close()
                return START_NOT_STICKY
            }
        }
        val media = current
        if (media == null) {
            show(PLACEHOLDER)
            stopSelf()
        } else {
            show(media)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(closeIdle)
        handler.removeCallbacks(showPending)
        stopForeground(STOP_FOREGROUND_REMOVE)
        session.isActive = false
        session.release()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun close() {
        val c = controls
        if (c != null) c.close() else stopSelf()
    }

    private fun show(media: PageMedia) {
        val durationMs = if (media.durationSec > 0) (media.durationSec * 1000).toLong() else -1L
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, media.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, media.artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            .build())
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (durationMs > 0) actions = actions or PlaybackState.ACTION_SEEK_TO
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (media.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                (media.positionSec * 1000).toLong(),
                if (media.playing) media.rate else 0f,
                SystemClock.elapsedRealtime(),
            )
            .addCustomAction(PlaybackState.CustomAction.Builder(
                ACTION_CLOSE, getString(R.string.media_close), android.R.drawable.ic_menu_close_clear_cancel).build())
            .build())

        shownPlaying = media.playing
        val notification = buildNotification(media)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: RuntimeException) {
            // Android 12 以降で裏から前面にできないとき（ForegroundServiceStartNotAllowedException）。
            // 前面になれないまま残すと落とされるので、ここで終える
            Logger.w(TAG, "startForeground: ${e.message}")
            current = null
            stopSelf()
            return
        }

        handler.removeCallbacks(closeIdle)
        if (!media.playing) handler.postDelayed(closeIdle, IDLE_CLOSE_MS)
    }

    private var shownPlaying: Boolean? = null
    private val showPending = Runnable { current?.let { show(it) } }

    /**
     * 再生・一時停止が変わったときはすぐ、位置や音量だけの変化はまとめて出し直す
     * （ページが知らせを連打しても通知の書き換えが詰まらないように）
     */
    private fun showSoon(media: PageMedia) {
        handler.removeCallbacks(showPending)
        if (shownPlaying != media.playing) show(media) else handler.postDelayed(showPending, COALESCE_MS)
    }

    private fun buildNotification(media: PageMedia): Notification {
        val toggle = if (media.playing) {
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                getString(R.string.media_pause), servicePending(ACTION_PAUSE)).build()
        } else {
            Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_play),
                getString(R.string.media_play), servicePending(ACTION_PLAY)).build()
        }
        val close = Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            getString(R.string.media_close), servicePending(ACTION_CLOSE)).build()
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_yuzubrowser_white)
            .setContentTitle(media.title.ifEmpty { media.artist })
            .setContentText(media.artist)
            .setContentIntent(open)
            .setOngoing(media.playing)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(toggle)
            .addAction(close)
            .setStyle(Notification.MediaStyle()
                .setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1))
            .build()
    }

    private fun servicePending(action: String): PendingIntent =
        PendingIntent.getService(this, action.hashCode(),
            Intent(this, MediaPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        private const val TAG = "MediaPlaybackService"
        private const val CHANNEL_ID = "media_playback"
        private const val NOTIFICATION_ID = 0x6d656469
        private const val ACTION_PLAY = "jp.hazuki.yuzubrowser.media.PLAY"
        private const val ACTION_PAUSE = "jp.hazuki.yuzubrowser.media.PAUSE"
        private const val ACTION_CLOSE = "jp.hazuki.yuzubrowser.media.CLOSE"
        /** 止まったままこれだけ経ったら通知を閉じる */
        private const val IDLE_CLOSE_MS = 10 * 60 * 1000L
        private const val COALESCE_MS = 400L
        private val PLACEHOLDER = PageMedia("", false, false, "", "", -1.0, 0.0, 1f)

        /** 操作の受け先（UI スレッドだけで読み書きする） */
        var controls: Controls? = null

        private var instance: MediaPlaybackService? = null
        private var current: PageMedia? = null

        /** 通知を出す・書き換える。まだ出ていなければ、再生中のときだけ前面のサービスとして始める */
        fun update(context: Context, media: PageMedia) {
            current = media
            val running = instance
            if (running != null) {
                running.showSoon(media)
                return
            }
            if (!media.playing) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, MediaPlaybackService::class.java))
            } catch (e: RuntimeException) {
                // 裏にいて始められないとき（IllegalStateException・ForegroundServiceStartNotAllowedException）
                Logger.w(TAG, "start: ${e.message}")
            }
        }

        fun stop(context: Context) {
            current = null
            if (instance != null) context.stopService(Intent(context, MediaPlaybackService::class.java))
        }

        private fun createChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, context.getString(R.string.media_channel), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            })
        }
    }
}
