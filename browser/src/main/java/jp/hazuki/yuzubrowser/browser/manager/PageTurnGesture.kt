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

package jp.hazuki.yuzubrowser.browser.manager

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import jp.hazuki.yuzubrowser.browser.view.GestureFeedbackView
import jp.hazuki.yuzubrowser.browser.view.PageCurl
import jp.hazuki.yuzubrowser.core.utility.extensions.density
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.webview.CustomWebView
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * めくり操作。ページが横にもうスクロールできないところで、さらに横へなぞると
 * ページが紙のように丸まってめくれ、線を越えて指を離すと前のページへ戻る・次のページへ進む。
 * 本と同じく、指を右へ動かすと戻る、左へ動かすと進む。何をするか・できるかは [Navigator] が決める
 * （最初のページでさらに戻るとタブを閉じる、など）。できないときは少しだけめくれて元に戻り、何もしない。
 *
 * めくり始めにページを画像に写し取り、本物のページは隠して、写した紙を [PageCurl] で丸めて描く。
 * めくり切ったあとは、新しいページに切り替わるまで本物のページを隠したままにする。
 *
 * 地図や画像の横送りなど、ページ自身が横の動きを使う場面で誤って動かないよう、
 * WebView 自身が横の端を越えた合図（[CustomWebView.horizontalOverScrollEdge]）が来たときに始める。
 * ページが画面の幅に収まっていて合図が来ないときは、指の下にそういう部品がないことをページに確かめてから始める。
 * 画面の端から始めた指はクイックコントロールが先に取るので、ここまで届かない。
 */
internal class PageTurnGesture(
    private val context: Context,
    private val feedback: GestureFeedbackView,
    private val navigator: Navigator,
) {
    /** 戻る・進むを行う相手 */
    interface Navigator {
        fun canTurn(web: CustomWebView, back: Boolean): Boolean
        fun turn(back: Boolean)
    }

    /** ABSORB: めくりを2本目の指で取りやめたあと、指を離すまで動きを引き取り続ける */
    private enum class Mode { IDLE, UNDECIDED, HORIZONTAL, TURNING, IGNORED, ABSORB }

    private val density = context.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout()
    private val minThreshold = 51 * density
    private val location = IntArray(2)

    private var mode = Mode.IDLE
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastX = 0f
    private var lastY = 0f

    private var target: View? = null
    private var targetWeb: CustomWebView? = null
    private var curl: PageCurl? = null
    private var toLeft = false

    /** 指を右へ動かしている（＝戻る） */
    private val back: Boolean
        get() = !toLeft

    /** その向きに戻る先・進む先があるか */
    private var canGo = false

    /**
     * 指を置いた所の下に、横の動きを自分で使う部品（横送りの画像・地図・横にスクロールする枠など）があるか。
     * null はまだ分からない（調べている途中か、調べていない）。
     */
    private var sidewaysUser: Boolean? = null

    /** 古い指の分の調べ結果を捨てるための番号 */
    private var probeSerial = 0

    /** 新しいページに切り替わるのを待っている確かめ（まだ終わっていないもの） */
    private var pendingWait: Runnable? = null
    private var anchorX = 0f
    private var progress = 0f
    private var animator: ValueAnimator? = null

    /** 本物のページを隠している間、そのページ（必ず元に戻す） */
    private var hiddenView: View? = null

    /** めくり切ったあとに行う操作（まだ行っていないもの） */
    private var pendingTurn: Runnable? = null
    private val handler = Handler(Looper.getMainLooper())

    /** この指の動きが、めくりにつながる横の動きと分かっているか（縦のスクロールとして扱わない） */
    val isSideways: Boolean
        get() = mode == Mode.HORIZONTAL || mode == Mode.TURNING || mode == Mode.ABSORB

    /** めくりを確定させたか（ページを写し取って隠し、指の動きを引き取ったか） */
    private var committed = false

    /** 指の速さを測る */
    private var velocity: VelocityTracker? = null

    /** 指を置いたとき、ページがもう左端・右端にいたか */
    private var leftEdgeAtDown = false
    private var rightEdgeAtDown = false

    /** この指の動きを、すでにこちらが引き取ったか（true を返したことがあるか） */
    var isTakingOver = false
        private set

    /** true を返している間は、指の動きをこちらが引き取る（WebView にはキャンセルが届く）。 */
    fun onTouchEvent(web: CustomWebView, ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            isTakingOver = false
            (velocity ?: VelocityTracker.obtain().also { velocity = it }).clear()
            // 指を置いたとき、ページがもう左右の端にいたか
            val offset = web.computeHorizontalScrollOffsetMethod()
            leftEdgeAtDown = offset <= EDGE_TOLERANCE
            rightEdgeAtDown = offset + web.computeHorizontalScrollExtentMethod() >=
                    web.computeHorizontalScrollRangeMethod() - EDGE_TOLERANCE
        }
        // 画面の座標で速さを測る（ページの中の座標は、ツールバーの動きなどでずれることがある）
        velocity?.let {
            val moved = MotionEvent.obtain(ev)
            moved.setLocation(ev.rawX, ev.rawY)
            it.addMovement(moved)
            moved.recycle()
        }
        val taken = handle(web, ev)
        if (taken) isTakingOver = true
        return taken
    }

    private fun handle(web: CustomWebView, ev: MotionEvent): Boolean {
        // ページの中の座標ではなく、画面の座標で追う
        val x = ev.rawX
        val y = ev.rawY
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 指を離した合図が届かないまま次の指が来たときは、前のめくりを取りやめる
                if (mode == Mode.TURNING) cancel()
                // 新しいページを待っている途中なら、待つのをやめて本物のページを見せる
                pendingWait?.let {
                    handler.removeCallbacks(it)
                    pendingWait = null
                    hiddenView?.let { view -> finishCurl(view, fadeIn = false) }
                }
                // 前のめくりの動きが残っていれば、すぐに終わらせる
                animator?.end()
                mode = Mode.UNDECIDED
                downX = x
                downY = y
                downTime = ev.downTime
                lastX = x
                lastY = y
                // 前の指の分の答えは捨てる
                probeSerial++
                sidewaysUser = null
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // 2本指はズームなどに使うので、めくりはやめる
                if (mode == Mode.TURNING) {
                    if (!committed) {
                        // まだ確定する前（触れてすぐ）なら、何もなかったことにしてページのズームに任せる
                        abandon()
                        return false
                    }
                    // ページ側はもう取りやめているので、指を離すまでこちらで引き取り続ける
                    cancel()
                    mode = Mode.ABSORB
                }
                if (mode == Mode.ABSORB) return true
                mode = Mode.IGNORED
            }

            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.ABSORB) return true
                if (mode == Mode.UNDECIDED) {
                    decide(x, y, ev.eventTime)
                    // 横になぞる動きと分かってから、ページに尋ねる（2本指のズームなどの出だしを邪魔しない）
                    // 尋ねるのは指を置いた所（ページの中の座標に直す）
                    if (mode == Mode.HORIZONTAL) probeSideways(web, ev.x - (x - downX), ev.y - (y - downY))
                }
                if (mode == Mode.HORIZONTAL) tryStart(web, x, y)
                lastX = x
                lastY = y
                if (mode == Mode.TURNING) {
                    if (!committed) {
                        // 触れてすぐは、まだページに指の動きを渡し続け、めくりの見た目も出さない
                        // （2本指のズームは1本目が少し動いてから2本目が触れることが多い。
                        // 斜めの縦スクロールが、横の動きでめくりと取り違えられることもある）。
                        // 縦の動きが大きくなったら、スクロールだったとみなしてページに任せる
                        if (abs(y - downY) > abs(x - downX) * VERTICAL_RATIO) {
                            abandon()
                            return false
                        }
                        if (ev.eventTime - downTime < START_GRACE) {
                            update(x, y)
                            return false
                        }
                        commit(y)
                    }
                    update(x, y)
                    return true
                }
            }

            MotionEvent.ACTION_POINTER_UP -> if (mode == Mode.ABSORB) return true

            MotionEvent.ACTION_UP -> {
                if (mode == Mode.ABSORB) {
                    mode = Mode.IDLE
                    return true
                }
                var taken = false
                if (mode == Mode.TURNING) {
                    taken = release(x, y)
                } else if (mode == Mode.HORIZONTAL) {
                    feedback.showResult(downX, downY, x, y, false,
                            context.getString(R.string.gesture_debug_turn_not_started))
                }
                mode = Mode.IDLE
                return taken
            }

            MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.TURNING) cancel()
                mode = Mode.IDLE
            }
        }
        return false
    }

    /** 指が少し動いたところで、横の操作か（縦のスクロールや長押しでないか）を決める。 */
    private fun decide(x: Float, y: Float, eventTime: Long) {
        val dx = x - downX
        val dy = y - downY
        if (dx * dx + dy * dy <= touchSlop * touchSlop) {
            // 動かないまま長押しになったら文字選択などに任せる
            if (eventTime - downTime > longPressTimeout) mode = Mode.IGNORED
            return
        }
        mode = if (abs(dx) > abs(dy)) Mode.HORIZONTAL else Mode.IGNORED
    }

    /** ページが横にまったく動けない（画面の幅にぴったり収まっている）か */
    private fun fitsWidth(web: CustomWebView) =
            web.computeHorizontalScrollRangeMethod() - web.computeHorizontalScrollExtentMethod() <= EDGE_TOLERANCE

    /**
     * ページが画面の幅に収まっているときだけ、指を置いた所の下に横の動きを使う部品があるかをページに尋ねる。
     * 横になぞる動きと分かったときに尋ね、答えはめくりを確定させるころには届く。JavaScript が使えないなど答えが分からないときは「ある」とみなす（安全側）。
     */
    private fun probeSideways(web: CustomWebView, localX: Float, localY: Float) {
        val serial = ++probeSerial
        sidewaysUser = null
        if (!fitsWidth(web)) return
        val script = String.format(Locale.US, SIDEWAYS_PROBE, localX, localY)
        try {
            web.evaluateJavascript(script) { result ->
                if (serial == probeSerial) sidewaysUser = result != "0"
            }
        } catch (e: RuntimeException) {
            sidewaysUser = true
        }
    }

    private fun tryStart(web: CustomWebView, x: Float, y: Float) {
        val step = x - lastX
        val edge = web.horizontalOverScrollEdge
        val start = when (edge) {
            // 左端を越えて、指が右へ動いている
            // （拡大率によっては数値に1〜2 px の端数が出るので、少し余裕を見る）
            -1 -> step > 0 && web.computeHorizontalScrollOffsetMethod() <= EDGE_TOLERANCE
            // 右端を越えて、指が左へ動いている
            1 -> step < 0 && web.computeHorizontalScrollOffsetMethod() +
                    web.computeHorizontalScrollExtentMethod() >= web.computeHorizontalScrollRangeMethod() - EDGE_TOLERANCE
            // ページが画面の幅にぴったり収まっている（全体を表示している）と、WebView は端を越えた合図を
            // 出さないことがある。そのときは、指の下に横の動きを自分で使う部品がないと確かめられた場合だけ始める
            else -> sidewaysUser == false && fitsWidth(web) && abs(x - downX) >= touchSlop * 2
        }
        if (!start) return

        val view = web.view
        target = view
        targetWeb = web
        toLeft = if (edge != 0) step < 0 else x < downX
        canGo = navigator.canTurn(web, back)
        anchorX = x
        progress = 0f
        committed = false
        mode = Mode.TURNING
    }

    /** めくりを確定させる: ページを写し取って本物を隠し、ここから指の動きを引き取る */
    private fun commit(y: Float) {
        val view = target ?: return
        val web = targetWeb ?: return
        committed = true
        // 指がページの上半分なら上の角から、下半分なら下の角からめくれ上がる
        view.getLocationOnScreen(location)
        val fromTop = y - location[1] < view.height / 2f
        // ページを写し取って、本物は隠す（写せないときは目印だけでめくる）
        val newCurl = PageCurl.capture(view, web.webView, toLeft, fromTop, density)
        curl = newCurl
        feedback.curl = newCurl
        if (newCurl != null) {
            view.alpha = 0f
            hiddenView = view
        }
    }

    /** 確定する前のめくりを、何もなかったことにしてページに任せる（まだ何も隠していない） */
    private fun abandon() {
        target = null
        targetWeb = null
        feedback.hidePageTurn()
        mode = Mode.IGNORED
    }

    private fun update(x: Float, y: Float) {
        val view = target ?: return
        val threshold = threshold(view)
        val pulled = max(0f, if (toLeft) anchorX - x else x - anchorX)
        progress = pulled / threshold
        if (!committed) return
        curl?.let {
            // 戻る先・進む先がないときは、重たく少しだけめくれて、それ以上は動かない
            it.curlLength = if (canGo) pulled * FOLLOW else min(pulled * FOLLOW * 0.3f, threshold * 0.25f)
            feedback.invalidate()
        }
        feedback.showPageTurn(toLeft, anchorX, x, y, if (canGo) progress else min(progress, 0.5f), threshold)
    }

    /**
     * 指を離したときの処理。指を離した合図をこちらで引き取るなら true
     * （確定前で、めくりにもならなかったときは false にして、ページにふつうに指を離させる）。
     */
    private fun release(upX: Float, upY: Float): Boolean {
        val view = target ?: return false
        val web = targetWeb
        target = null
        targetWeb = null
        feedback.hidePageTurn()

        // WebView が端を越えた合図を出すのは指がかなり進んでからなので、素早いめくりでは
        // めくり始めの位置から測ると線に届かない。指を置いたときにもうページがその端にいたなら
        // （ページは動いていないので）指を置いた所から測り、勢いよく払ったときも成立とする。
        // 途中までページが横にスクロールしていたときは、うっかり戻らないよう線を越えたときだけにする
        val atEdgeFromDown = if (toLeft) rightEdgeAtDown else leftEdgeAtDown
        val travel = if (toLeft) downX - upX else upX - downX
        val threshold = threshold(view)
        val vx = velocity?.run {
            computeCurrentVelocity(1000)
            xVelocity
        } ?: 0f
        val speed = if (toLeft) -vx else vx
        val flung = speed >= FLING_SPEED * density && travel >= threshold * 0.5f
        val reached = progress >= 1f || atEdgeFromDown && (travel >= threshold || flung)
        val percent = (max(progress, if (atEdgeFromDown) travel / threshold else 0f) * 100).roundToInt()
        if (!canGo || !reached || web == null) {
            val message = when {
                !canGo -> if (back) R.string.gesture_debug_turn_no_back else R.string.gesture_debug_turn_no_forward
                else -> R.string.gesture_debug_turn_short
            }
            feedback.showResult(downX, downY, lastX, lastY, false, context.getString(message, percent))
            if (!committed) return false
            animateBack(view)
            return true
        }

        // 素早く払って、確定する前に指が離れたときは、ここで写し取ってめくり切る
        if (!committed) {
            target = view
            targetWeb = web
            commit(upY)
            target = null
            targetWeb = null
        }

        feedback.showResult(downX, downY, lastX, lastY, true, context.getString(when {
            back && !web.canGoBack() -> R.string.gesture_debug_turn_close_tab
            back -> R.string.gesture_debug_turn_back
            else -> R.string.gesture_debug_turn_forward
        }))
        val goBack = back
        val c = curl
        if (c == null) {
            navigator.turn(goBack)
            return true
        }

        // 紙をゆるめながら、勢いよく最後までめくり切る（ペロン）
        val from = c.curlLength
        val to = c.fullLength
        runAnimation(PathInterpolator(0.25f, 0.55f, 0.3f, 1f), FLIP_DURATION, step = { t ->
            c.curlLength = from + (to - from) * t
            c.radius = c.baseRadius * (1f + 0.6f * t)
        }, onEnd = {
            // 次の指が触れて途中で終わらせたときも、その指の処理の最中に操作（タブを閉じるなど）が
            // 走らないよう、今の処理が終わってから行う
            val turn = Runnable {
                pendingTurn = null
                val before = web.getUrl()
                navigator.turn(goBack)
                when {
                    // タブを閉じたなどで、もう片付けが済んでいる
                    hiddenView !== view -> Unit
                    // 次の指がもう触れている（めくり切る途中で触れた）ときは、待たずに本物のページを見せる
                    mode != Mode.IDLE -> finishCurl(view, fadeIn = false)
                    else -> waitForNewPage(web, view, before)
                }
            }
            pendingTurn = turn
            handler.post(turn)
        })
        return true
    }

    /**
     * 戻る・進むのあと、ページが切り替わる（アドレスが変わる）まで本物のページを隠したままにして、
     * 切り替わって少し描かれてから見せる。古いページが一瞬戻って見えて「戻れていない」ように感じないように。
     * 長く待っても変わらないときは、そのまま見せる。
     */
    private fun waitForNewPage(web: CustomWebView, view: View, before: String?) {
        val start = SystemClock.uptimeMillis()
        val check = object : Runnable {
            private var settle = -1

            override fun run() {
                if (settle < 0 && web.getUrl() != before) settle = SETTLE_CHECKS
                val timedOut = SystemClock.uptimeMillis() - start > PAGE_WAIT_MAX
                if (settle == 0 || timedOut || !view.isAttachedToWindow) {
                    pendingWait = null
                    finishCurl(view, fadeIn = true)
                    return
                }
                if (settle > 0) settle--
                handler.postDelayed(this, CHECK_INTERVAL)
            }
        }
        pendingWait = check
        handler.post(check)
    }

    private fun cancel() {
        val view = target ?: return
        target = null
        targetWeb = null
        feedback.hidePageTurn()
        animateBack(view)
    }

    /** 取りやめたときは、紙がふわっと平らに戻る */
    private fun animateBack(view: View) {
        val c = curl
        if (c == null) {
            finishCurl(view, fadeIn = false)
            return
        }
        val from = c.curlLength
        val duration = (from / max(view.width, 1) * 600).toLong().coerceIn(90, 220)
        runAnimation(DecelerateInterpolator(), duration, step = { t ->
            c.curlLength = from * (1f - t)
        }, onEnd = {
            finishCurl(view, fadeIn = false)
        })
    }

    private fun runAnimation(interpolator: TimeInterpolator, duration: Long,
                             step: (Float) -> Unit, onEnd: () -> Unit) {
        animator?.end()
        ValueAnimator.ofFloat(0f, 1f).apply {
            this.interpolator = interpolator
            this.duration = duration
            addUpdateListener {
                step(it.animatedValue as Float)
                feedback.invalidate()
            }
            // 端末の設定でアニメーションが切られているとすぐ終わるので、始める前に終わりの処理を付ける
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                    onEnd()
                }
            })
            animator = this
            start()
        }
    }

    /**
     * タブの切り替え・閉じ・画面の終わりのときに、めくりの途中の状態をすべて片付ける。
     * 割り当てた操作はしない。
     */
    fun reset() {
        // 速さを測る道具は共有の置き場へ返す（次に指が触れたときに借り直す）
        velocity?.recycle()
        velocity = null
        animator?.let {
            animator = null
            it.removeAllListeners()
            it.cancel()
        }
        pendingTurn?.let { handler.removeCallbacks(it) }
        pendingTurn = null
        pendingWait?.let { handler.removeCallbacks(it) }
        pendingWait = null
        targetWeb = null
        hiddenView?.let {
            it.animate().cancel()
            it.alpha = 1f
        }
        hiddenView = null
        target = null
        curl = null
        feedback.curl = null
        feedback.hidePageTurn()
        mode = Mode.IDLE
    }

    /** 写した紙を片付けて、本物のページを見せる */
    private fun finishCurl(view: View, fadeIn: Boolean) {
        hiddenView = null
        curl = null
        feedback.curl = null
        // めくった先のページはすっと見せる。操作でタブが閉じたときなどは画面から外れているので、すぐ戻す
        if (fadeIn && view.isAttachedToWindow) {
            view.alpha = 0f
            view.animate().alpha(1f).setInterpolator(DecelerateInterpolator()).setDuration(140).start()
        } else {
            view.animate().cancel()
            view.alpha = 1f
        }
    }

    private fun threshold(view: View) = max(minThreshold, view.width * 0.155f)

    private companion object {
        /** ページの端にいるとみなす余裕（px） */
        const val EDGE_TOLERANCE = 2

        /** 指が触れてから、ページから指の動きを取り上げてよくなるまでの時間（ミリ秒）。2本目の指を待つ */
        const val START_GRACE = 120L

        /** これより速く払って離したら、線に届かなくてもめくる（dp/秒） */
        const val FLING_SPEED = 600f

        /** 確定する前に、横の動きに対する縦の動きがこれを超えたら、スクロールとみなしてめくりをやめる */
        const val VERTICAL_RATIO = 0.5f

        /**
         * 指の位置（WebView の中の px）の下に、横の動きを自分で使う部品があれば 1、なければ 0 を返すページ用の式。
         * 横にスクロールできる枠と、横の動きを止める touch-action（横送りの画像や地図がよく使う）を探す。
         */
        const val SIDEWAYS_PROBE = "(function(px,py){try{" +
                "var v=window.visualViewport,r=window.devicePixelRatio||1,s=v?v.scale:1;" +
                "var e=document.elementFromPoint((v?v.offsetLeft:0)+px/(r*s),(v?v.offsetTop:0)+py/(r*s));" +
                "for(;e&&e.nodeType==1;e=e.parentElement){var c=getComputedStyle(e),o=c.overflowX,t=c.touchAction||'';" +
                "if((o=='auto'||o=='scroll')&&e.scrollWidth>e.clientWidth+1)return 1;" +
                "if(t&&t!='auto'&&t!='manipulation'&&!/pan-(x|left|right)/.test(t))return 1;}" +
                "return 0}catch(_){return 1}})(%.1f,%.1f)"

        /** 指が動いた長さに対して、紙がめくれる長さ */
        const val FOLLOW = 0.75f

        /** めくり切る動きの長さ（ミリ秒） */
        const val FLIP_DURATION = 300L

        /** 新しいページに切り替わるのを待つ長さの上限（ミリ秒） */
        const val PAGE_WAIT_MAX = 800L

        /** 切り替わりを確かめる間隔（ミリ秒） */
        const val CHECK_INTERVAL = 16L

        /** 切り替わったあと、新しいページが描かれるまで待つ回数 */
        const val SETTLE_CHECKS = 4
    }
}
