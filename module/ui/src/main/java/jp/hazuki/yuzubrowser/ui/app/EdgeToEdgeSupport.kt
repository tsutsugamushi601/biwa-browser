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

package jp.hazuki.yuzubrowser.ui.app

import android.app.Activity
import android.app.Application
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import jp.hazuki.yuzubrowser.ui.R

/**
 * Android 15 (API 35) 以降は全画面（Edge-to-Edge）表示が強制され、アプリの画面がステータスバーや
 * ナビゲーションバーの下にまで広がる。古い Yuzu の画面はそれを前提にしていないため、ここで全 Activity に
 *  1) enableEdgeToEdge() を掛け、
 *  2) 画面の中身（android.R.id.content）にシステムバー・切り欠き・キーボードの分だけ余白を付け、
 *  3) その余白に、以前ステータスバー・ナビゲーションバーの色として塗っていた色を描く。
 * バーを隠したとき（全画面表示）は余白が 0 になるので、中身が画面いっぱいに広がる。
 */
object EdgeToEdgeSupport {

    /** Application.onCreate で1回呼ぶ。 */
    fun register(application: Application) {
        application.registerActivityLifecycleCallbacks(Callbacks)
    }

    /**
     * バーの部分に塗る色を変える。API 35 以降は Window.setStatusBarColor が効かないため
     * SystemUiController から呼ばれる。install 前の Activity では何もしない。
     */
    fun setBarColors(window: Window, statusBarColor: Int, navigationBarColor: Int) {
        val content = window.decorView.findViewById<View>(android.R.id.content) ?: return
        val scrim = content.getTag(R.id.edge_to_edge_scrim) as? BarScrimDrawable ?: return
        scrim.statusBarColor = statusBarColor
        scrim.navigationBarColor = navigationBarColor
    }

    private fun install(activity: Activity) {
        val window = activity.window ?: return
        val content = window.decorView.findViewById<View>(android.R.id.content) ?: return
        if (content.getTag(R.id.edge_to_edge_scrim) != null) return

        // enableEdgeToEdge はバーを透明にするので、その前にテーマのバーの色を取っておく
        @Suppress("DEPRECATION")
        val scrim = BarScrimDrawable(window.statusBarColor, window.navigationBarColor)
        if (activity is ComponentActivity) {
            activity.enableEdgeToEdge()
        } else {
            androidx.core.view.WindowCompat.enableEdgeToEdge(window)
        }

        content.setTag(R.id.edge_to_edge_scrim, scrim)
        content.background = scrim

        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val padding = Insets.of(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            scrim.setBarInsets(padding.top, if (ime.bottom > bars.bottom) 0 else padding.bottom, padding.left, padding.right)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(content)
    }

    private object Callbacks : Application.ActivityLifecycleCallbacks {
        // 画面の中身（setContentView）ができた後に付けたいので、API 29 以上は onCreate の直後に付ける
        override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
            install(activity)
        }

        override fun onActivityStarted(activity: Activity) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) install(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /**
     * 中身の上の余白にステータスバー色、下の余白にナビゲーションバー色を描く。
     * 左右の余白（横向きのときの切り欠きやナビゲーションバー）は黒にする。動画の全画面でも自然に見えるように。
     */
    private class BarScrimDrawable(statusBarColor: Int, navigationBarColor: Int) : Drawable() {
        private val paint = Paint()
        private var top = 0
        private var bottom = 0
        private var left = 0
        private var right = 0

        var statusBarColor = statusBarColor
            set(value) {
                if (field != value) {
                    field = value
                    invalidateSelf()
                }
            }

        var navigationBarColor = navigationBarColor
            set(value) {
                if (field != value) {
                    field = value
                    invalidateSelf()
                }
            }

        fun setBarInsets(top: Int, bottom: Int, left: Int, right: Int) {
            if (this.top != top || this.bottom != bottom || this.left != left || this.right != right) {
                this.top = top
                this.bottom = bottom
                this.left = left
                this.right = right
                invalidateSelf()
            }
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (top > 0) {
                paint.color = statusBarColor
                canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), (b.top + top).toFloat(), paint)
            }
            if (bottom > 0) {
                paint.color = navigationBarColor
                canvas.drawRect(b.left.toFloat(), (b.bottom - bottom).toFloat(), b.right.toFloat(), b.bottom.toFloat(), paint)
            }
            if (left > 0 || right > 0) {
                // 上下のバーの色の角は残し、その間だけ黒くする
                paint.color = Color.BLACK
                val sideTop = (b.top + top).toFloat()
                val sideBottom = (b.bottom - bottom).toFloat()
                if (left > 0) canvas.drawRect(b.left.toFloat(), sideTop, (b.left + left).toFloat(), sideBottom, paint)
                if (right > 0) canvas.drawRect((b.right - right).toFloat(), sideTop, b.right.toFloat(), sideBottom, paint)
            }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
