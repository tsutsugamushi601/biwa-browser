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

package jp.hazuki.yuzubrowser.download.player

import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import jp.hazuki.yuzubrowser.download.R
import jp.hazuki.yuzubrowser.download.createFileOpenIntent
import jp.hazuki.yuzubrowser.ui.widget.VideoGestureLayout

/**
 * 保存した動画を見るプレーヤー（Media3 の ExoPlayer）。
 * 画面いっぱいに出し、向きは動画に合わせる。ブラウザの全画面の動画と同じ指の操作と、ホームへ戻ると小窓。
 * 再生できない形式なら、今までどおりほかのアプリに渡す。
 */
class VideoPlayerActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private var aspect: Rational? = null
    private var handedOff = false

    private val canPictureInPicture by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: return finish()
        setTaskDescription(ActivityManager.TaskDescription(intent.getStringExtra(EXTRA_NAME)))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerShowTimeoutMs = CONTROLLER_TIMEOUT_MS
        }
        val root = VideoGestureLayout(this) { seconds, done ->
            val p = player
            if (p == null || !p.isCurrentMediaItemSeekable) {
                done(false)
            } else {
                val end = if (p.duration == C.TIME_UNSET) Long.MAX_VALUE else p.duration
                p.seekTo((p.currentPosition + seconds * 1000L).coerceIn(0L, end))
                done(true)
            }
        }
        root.setVideoView(playerView)
        setContentView(root)

        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true) // ほかのアプリが鳴り始めたら止まる
            .setHandleAudioBecomingNoisy(true) // イヤホンを抜いたら止まる
            .setSeekBackIncrementMs(VideoGestureLayout.SEEK_SECONDS * 1000L)
            .setSeekForwardIncrementMs(VideoGestureLayout.SEEK_SECONDS * 1000L)
            .build()
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) = applyVideoSize(videoSize)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                updatePictureInPictureParams() // 止めている間はホームへ戻っても小窓にしない
            }

            override fun onPlaybackStateChanged(playbackState: Int) = updatePictureInPictureParams()

            override fun onPlayerError(error: PlaybackException) = handOff()
        })
        player = exo
        playerView.player = exo
        play(uri, savedInstanceState?.getLong(KEY_POSITION) ?: 0L, savedInstanceState?.getBoolean(KEY_PLAYING) ?: true)
        updatePictureInPictureParams()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 小窓で見ている間に別の動画を開いた
        val uri = intent.data ?: return
        setIntent(intent)
        setTaskDescription(ActivityManager.TaskDescription(intent.getStringExtra(EXTRA_NAME)))
        aspect = null
        handedOff = false
        play(uri, 0L, true)
    }

    private fun play(uri: Uri, position: Long, playWhenReady: Boolean) {
        val exo = player ?: return
        exo.setMediaItem(MediaItem.fromUri(uri), position)
        exo.playWhenReady = playWhenReady
        exo.prepare()
    }

    private fun applyVideoSize(size: VideoSize) {
        if (size.width <= 0 || size.height <= 0) return
        var w = (size.width * size.pixelWidthHeightRatio).toInt().coerceAtLeast(1)
        var h = size.height
        @Suppress("DEPRECATION")
        if (size.unappliedRotationDegrees == 90 || size.unappliedRotationDegrees == 270) {
            w = h.also { h = w }
        }
        aspect = Rational(w, h)
        requestedOrientation = if (w >= h) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        updatePictureInPictureParams()
    }

    /** 再生できなかった: ほかのアプリに渡して閉じる */
    private fun handOff() {
        if (handedOff) return
        handedOff = true
        val uri = intent.data
        val name = intent.getStringExtra(EXTRA_NAME) ?: uri?.lastPathSegment ?: ""
        Toast.makeText(this, R.string.video_player_error, Toast.LENGTH_LONG).show()
        if (uri != null) {
            try {
                startActivity(createFileOpenIntent(this, uri, intent.getStringExtra(EXTRA_MIME) ?: "video/*", name))
            } catch (e: ActivityNotFoundException) {
                // 開けるアプリもない
            } catch (e: IllegalArgumentException) {
                // ファイルの場所が読めない
            }
        }
        finish()
    }

    /** 再生中（読み込み待ちを含む）だけ小窓にする。見終わった・止めた後は小窓にしない */
    private val wantsPictureInPicture: Boolean
        get() {
            val p = player ?: return false
            return p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
        }

    private fun buildPictureInPictureParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        aspect?.let {
            val ratio = it.toFloat()
            builder.setAspectRatio(when {
                ratio > 2.39f -> Rational(239, 100)
                ratio < 1 / 2.39f -> Rational(100, 239)
                else -> it
            })
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(wantsPictureInPicture)
            builder.setSeamlessResizeEnabled(false)
        }
        return builder.build()
    }

    private fun updatePictureInPictureParams() {
        if (!canPictureInPicture) return
        try {
            setPictureInPictureParams(buildPictureInPictureParams())
        } catch (e: RuntimeException) {
            // 小窓を使えない端末の設定など
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12 以降は setAutoEnterEnabled で自動で小窓になる
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && canPictureInPicture && wantsPictureInPicture) {
            try {
                enterPictureInPictureMode(buildPictureInPictureParams())
            } catch (e: RuntimeException) {
                // 小窓を使えない
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        playerView.useController = !isInPictureInPictureMode
        // 小窓を閉じた（×か、下へ払った）: 止まった状態で知らせが来る
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            player?.pause()
            finish()
        }
    }

    override fun onStop() {
        super.onStop()
        // 小窓のままでも、画面を消したら止める（このプレーヤーにはロック画面の操作がない）
        val screenOn = getSystemService(PowerManager::class.java)?.isInteractive != false
        if (!isInPictureInPictureMode || !screenOn) player?.pause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let {
            outState.putLong(KEY_POSITION, it.currentPosition)
            outState.putBoolean(KEY_PLAYING, it.playWhenReady)
        }
    }

    override fun onDestroy() {
        // 開く動画が無くてすぐ閉じたときは、画面を作る前に来る
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_NAME = "jp.hazuki.yuzubrowser.download.player.NAME"
        const val EXTRA_MIME = "jp.hazuki.yuzubrowser.download.player.MIME"
        private const val KEY_POSITION = "position"
        private const val KEY_PLAYING = "playing"
        private const val CONTROLLER_TIMEOUT_MS = 2500
    }
}
