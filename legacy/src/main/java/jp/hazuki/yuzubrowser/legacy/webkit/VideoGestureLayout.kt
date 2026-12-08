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

package jp.hazuki.yuzubrowser.legacy.webkit

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.provider.Settings
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import jp.hazuki.yuzubrowser.legacy.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 全画面の動画の上に重ねて、指の操作を足す。
 * - 左3分の1・右3分の1を2回たたく: 10秒戻す・送る（ページに頼むので [seek] が答える）
 * - 左半分を上下になぞる: 画面の明るさ（全画面をやめると元に戻る）
 * - 右半分を上下になぞる: 音量
 * それ以外のタップや横の動きは、そのまま動画（サイトの操作ボタン）に渡す。
 */
class VideoGestureLayout(
    private val activity: Activity,
    /** 秒数を受けて動画を動かし、できたかを答える（別のサイトの枠の中の動画などはできない） */
    private val seek: (seconds: Int, onResult: (Boolean) -> Unit) -> Unit,
) : FrameLayout(activity) {

    private enum class Mode { NONE, BRIGHTNESS, VOLUME, DOUBLE_TAP }

    private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val slop = ViewConfiguration.get(activity).scaledTouchSlop
    private var mode = Mode.NONE
    private var downX = 0f
    private var downY = 0f
    private var startValue = 0f
    /** 明るさを変える前の値。全画面をやめたら戻す（変えていなければ null） */
    private var originalBrightness: Float? = null

    private val indicator = TextView(activity).apply {
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        val pad = dp(14)
        setPadding(pad * 3 / 2, pad, pad * 3 / 2, pad)
        background = GradientDrawable().apply {
            setColor(0x99000000.toInt())
            cornerRadius = dp(12).toFloat()
        }
        visibility = View.GONE
    }
    private val hideIndicator = Runnable { indicator.visibility = View.GONE }

    private val detector = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val third = width / 3f
            val seconds = when {
                e.x < third -> -SEEK_SECONDS
                e.x > width - third -> SEEK_SECONDS
                else -> return false // 真ん中はサイトに任せる
            }
            mode = Mode.DOUBLE_TAP
            seek(seconds) { ok ->
                show(if (!ok) context.getString(R.string.video_gesture_seek_unavailable)
                    else if (seconds > 0) context.getString(R.string.video_gesture_seek_forward, seconds)
                    else context.getString(R.string.video_gesture_seek_back, -seconds))
            }
            return true
        }
    })

    init {
        addView(indicator, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    /** 動画（WebView が渡す全画面の View）を下に敷く */
    fun setVideoView(view: View) {
        addView(view, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            mode = Mode.NONE
            downX = ev.x
            downY = ev.y
        }
        detector.onTouchEvent(ev)

        if (mode == Mode.NONE && ev.actionMasked == MotionEvent.ACTION_MOVE && ev.pointerCount == 1) {
            val dx = ev.x - downX
            val dy = ev.y - downY
            // 上下の端は画面のバーを出す操作と重なるので使わない
            val inZone = downY > height * EDGE && downY < height * (1 - EDGE)
            if (inZone && abs(dy) > slop * 2 && abs(dy) > abs(dx) * 2) {
                mode = if (downX < width / 2f) Mode.BRIGHTNESS else Mode.VOLUME
                startValue = if (mode == Mode.BRIGHTNESS) currentBrightness() else currentVolume()
                cancelChild(ev)
            }
        }

        when (mode) {
            Mode.BRIGHTNESS, Mode.VOLUME -> {
                if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
                    // 画面の高さの 8 割をなぞると 0〜最大を動く
                    val change = (downY - ev.y) / (height * 0.8f)
                    val value = (startValue + change).coerceIn(0f, 1f)
                    if (mode == Mode.BRIGHTNESS) setBrightness(value) else setVolume(value)
                }
                return true
            }
            Mode.DOUBLE_TAP -> return true // 2回目のタップはサイトに渡さない
            Mode.NONE -> return super.dispatchTouchEvent(ev)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(hideIndicator)
        originalBrightness?.let { value ->
            val params = activity.window.attributes
            params.screenBrightness = value
            activity.window.attributes = params
            originalBrightness = null
        }
    }

    private fun cancelChild(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun currentBrightness(): Float {
        val value = activity.window.attributes.screenBrightness
        if (value >= 0) return value
        // 端末の設定のまま（-1）なら、端末の明るさから始める
        return try {
            Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Settings.SettingNotFoundException) {
            0.5f
        }
    }

    private fun setBrightness(value: Float) {
        val params = activity.window.attributes
        if (originalBrightness == null) originalBrightness = params.screenBrightness
        params.screenBrightness = value.coerceAtLeast(MIN_BRIGHTNESS)
        activity.window.attributes = params
        show(context.getString(R.string.video_gesture_brightness, (value * 100).roundToInt()))
    }

    private fun currentVolume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return if (max > 0) audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max else 0f
    }

    private fun setVolume(value: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val index = (value * max).roundToInt()
        try {
            if (index != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
            }
        } catch (e: SecurityException) {
            // おやすみモード中などは変えられない
            return
        }
        show(context.getString(R.string.video_gesture_volume, if (max > 0) index * 100 / max else 0))
    }

    private fun show(text: String) {
        indicator.text = text
        indicator.visibility = View.VISIBLE
        removeCallbacks(hideIndicator)
        postDelayed(hideIndicator, INDICATOR_MS)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val SEEK_SECONDS = 10
        private const val EDGE = 0.08f
        private const val MIN_BRIGHTNESS = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF + 0.01f
        private const val INDICATOR_MS = 700L
    }
}
