/*
 * Copyright (C) 2017 Hazuki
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
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import jp.hazuki.yuzubrowser.ui.widget.VideoGestureLayout

/**
 * ページの動画を全画面で見せる（WebChromeClient.onShowCustomView）。
 * 画面のバーを隠すのは呼ぶ側（BrowserActivity の SystemUiController）が受け持つ。
 * ここでは、動画を前に出す・画面の向き・カメラ穴まで使う・画面を消さない、を出し入れする。
 */
class WebCustomViewHandler(private val fullscreenLayout: ViewGroup) {
    private var customView: View? = null
    /** fullscreenLayout に足した View（指の操作を重ねたときは、その入れ物） */
    private var shownView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var oldOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var oldKeepScreenOn = false
    private var oldCutoutMode = 0

    val isCustomViewShowing: Boolean
        get() = customView != null

    /** 動画の縦横の比（わかったときだけ）。小窓の形に使う */
    var videoAspect: Rational? = null
        private set

    /**
     * @param orientation 画面の向き。[ORIENTATION_MATCH_VIDEO] なら、ここでは向きを変えず、
     *   動画の大きさがわかってから [applyVideoSize] で決める
     * @param seek null でなければ、指の操作（[VideoGestureLayout]）を重ね、2回タップで動画を送るときにこれを呼ぶ
     * @return 表示したら true（もう表示中なら、新しい方はすぐ閉じて false）
     */
    fun showCustomView(
        activity: Activity,
        view: View,
        orientation: Int,
        callback: WebChromeClient.CustomViewCallback,
        seek: ((Int, (Boolean) -> Unit) -> Unit)? = null,
    ): Boolean {
        if (customView != null) {
            callback.onCustomViewHidden()
            return false
        }

        oldOrientation = activity.requestedOrientation
        if (orientation != ORIENTATION_MATCH_VIDEO) activity.requestedOrientation = orientation

        val window = activity.window
        val params = window.attributes
        oldKeepScreenOn = params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // カメラ穴（ノッチ）のある端まで動画を広げる
            oldCutoutMode = params.layoutInDisplayCutoutMode
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = params
        }

        fullscreenLayout.setBackgroundColor(Color.BLACK)
        fullscreenLayout.visibility = View.VISIBLE
        val shown = if (seek != null) {
            VideoGestureLayout(activity, seek).apply { setVideoView(view) }
        } else {
            view
        }
        fullscreenLayout.addView(shown, FULLSCREEN_LP)
        fullscreenLayout.bringToFront()

        customView = view
        shownView = shown
        customViewCallback = callback
        videoAspect = null
        return true
    }

    /**
     * 動画の大きさがわかったら呼ぶ。小窓の形を覚え、[matchOrientation] なら向きも合わせる
     * （横長なら横、縦長なら縦。どちらも端末の傾きで上下を決める）。
     */
    fun applyVideoSize(activity: Activity, width: Int, height: Int, matchOrientation: Boolean) {
        if (customView == null || width <= 0 || height <= 0) return
        videoAspect = Rational(width, height)
        if (matchOrientation) {
            activity.requestedOrientation = if (width >= height) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }
    }

    fun hideCustomView(activity: Activity) {
        if (customView == null) return
        val shown = shownView
        customView = null
        shownView = null
        videoAspect = null

        activity.requestedOrientation = oldOrientation

        val window = activity.window
        if (!oldKeepScreenOn) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val params = window.attributes
            params.layoutInDisplayCutoutMode = oldCutoutMode
            window.attributes = params
        }

        fullscreenLayout.visibility = View.GONE
        fullscreenLayout.removeView(shown)

        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    companion object {
        /** 設定「全画面の動画の向き」の「動画に合わせる」。Android の向きの値と重ならない数にした */
        const val ORIENTATION_MATCH_VIDEO = 100

        /**
         * 全画面の要素から動画を探して v に入れる（見つからなければ null）。全画面の要素がまだなければ 'wait' を返す。
         * 同じサイトの枠（iframe）の中も見る。別のサイトの枠の中は見られない
         */
        private const val FIND_VIDEO =
            "var e=document.fullscreenElement||document.webkitFullscreenElement;" +
            "if(!e)return 'wait';" +
            "try{if(e.tagName==='IFRAME'){var d=e.contentDocument;e=d&&(d.fullscreenElement||d.body);}}catch(x){e=null;}" +
            "var v=e?(e.tagName==='VIDEO'?e:e.querySelector('video')):null;"

        /**
         * 全画面になっている動画の幅と高さを [w,h] で返す。
         * onShowCustomView の時点ではページ側の全画面の要素がまだ決まっていないことがあり、そのときは "wait"。
         * 全画面の要素はあるのに動画が見えない（別のサイトの枠 iframe の中など）ときは null
         */
        const val VIDEO_SIZE_SCRIPT = "(function(){" + FIND_VIDEO +
            "return v?[v.videoWidth,v.videoHeight]:null;})()"

        /** 全画面の動画を [seconds] 秒動かす。できたら true（動画が見えないなど、できなければ false か 'wait'） */
        fun seekScript(seconds: Int) = "(function(){" + FIND_VIDEO +
            "if(!v||!isFinite(v.currentTime))return false;" +
            "var t=v.currentTime+($seconds);" +
            "if(isFinite(v.duration))t=Math.min(t,v.duration);" +
            "v.currentTime=Math.max(0,t);return true;})()"

        private val FULLSCREEN_LP = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }
}
