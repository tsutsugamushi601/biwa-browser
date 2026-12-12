/*
 * Copyright (C) 2017-2019 Hazuki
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

import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import android.content.Context
import android.content.Intent
import android.gesture.Gesture
import android.gesture.GestureOverlayView
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.view.ContextMenu
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.annotation.StringRes
import jp.hazuki.yuzubrowser.browser.isHomePageUrl
import jp.hazuki.yuzubrowser.browser.view.GestureFeedbackView
import jp.hazuki.yuzubrowser.browser.view.GestureFrameLayout
import jp.hazuki.yuzubrowser.core.utility.common.listener.OnTouchEventListener
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.utils.MathUtils
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.manager.*
import jp.hazuki.yuzubrowser.legacy.browser.BrowserController
import jp.hazuki.yuzubrowser.legacy.browser.ui.PieManager
import jp.hazuki.yuzubrowser.legacy.gesture.GestureManager
import jp.hazuki.yuzubrowser.legacy.gesture.multiFinger.data.MultiFingerGestureManager
import jp.hazuki.yuzubrowser.legacy.gesture.multiFinger.detector.MultiFingerGestureDetector
import jp.hazuki.yuzubrowser.legacy.gesture.multiFinger.detector.MultiFingerGestureInfo
import jp.hazuki.yuzubrowser.legacy.utils.extensions.setClipboardWithToast
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import jp.hazuki.yuzubrowser.ui.widget.MultiTouchGestureDetector
import jp.hazuki.yuzubrowser.webview.CustomOnCreateContextMenuListener
import jp.hazuki.yuzubrowser.webview.CustomWebView
import java.io.UnsupportedEncodingException
import java.net.URLEncoder
import kotlin.math.abs

class UserActionManager(private val context: Context, private val browser: BrowserController, private val controller: ActionController, iconManager: ActionIconManager) : MultiFingerGestureDetector.OnMultiFingerGestureListener, GestureOverlayView.OnGestureListener, GestureOverlayView.OnGesturePerformedListener {

    val onCreateContextMenuListener: CustomOnCreateContextMenuListener = MyOnCreateContextMenuListener()

    private val pieManager = PieManager(context, controller, iconManager)
    private val hardButton = HardButtonActionManager.getInstance(context.applicationContext)
    private val gestureDetector = MultiTouchGestureDetector(context, MyGestureListener())

    private var mWebGestureManager: GestureManager? = null
    /** いまのダブルタップの2回目の指が触れた時刻。この指の動きは Web ジェスチャーに渡さない */
    private var doubleTapDownTime = -1L
    /** 一筆書きを始めた所（画面の座標）と、そのときのページの横の位置 */
    private var strokeStartRawX = 0f
    private var strokeStartRawY = 0f
    private var strokeStartScrollX = 0
    private var multiFingerGestureManager: MultiFingerGestureManager? = null
    private var multiFingerGestureDetector: MultiFingerGestureDetector? = null

    var isPieEnabled = false
        private set

    /** クイックコントロールが開いているか。 */
    val isPieOpen: Boolean
        get() = isPieEnabled && pieManager.isOpen
    private var isShowActionName = false

    /** めくりの目印と当たり判定を描く、ページの上に重ねる部品 */
    private val feedbackView = GestureFeedbackView(context)

    /**
     * めくりは本と同じ向きに固定する（指を右へ＝戻る、左へ＝進む）。フリックの設定とは切り離す。
     * 最初のページまで戻ったところでさらに戻ると、タブを閉じる。最後の1枚なら、
     * ホームページ（初めはスピードダイヤル）だけの新しいタブに入れ替える（すでにホームページなら何もしない）。
     * アプリを終える、といった動きはしない。
     */
    private val pageTurn = PageTurnGesture(context, feedbackView, object : PageTurnGesture.Navigator {
        override fun canTurn(web: CustomWebView, back: Boolean) = when {
            !back -> web.canGoForward()
            web.canGoBack() -> true
            else -> canCloseForPageTurn(web)
        }

        override fun turn(back: Boolean) {
            val web = browser.currentTabData?.mWebView ?: return
            val id = when {
                !back -> SingleAction.GO_FORWARD
                web.canGoBack() -> SingleAction.GO_BACK
                canCloseForPageTurn(web) -> SingleAction.CLOSE_TAB
                else -> return
            }
            BiwaProbe.event("gesture", if (back) "page_turn_back" else "page_turn_forward")
            controller.run(SingleAction.makeInstance(id))
        }
    })

    /** 戻る先がないときに、めくりでタブを閉じられるか（固定したタブや、最後の1枚のホームページは閉じない） */
    private fun canCloseForPageTurn(web: CustomWebView): Boolean {
        val tab = browser.getTabOrNull(web) ?: return false
        if (tab.isPinning) return false
        return browser.tabSize > 1 || !isHomePageUrl(web.getUrl())
    }

    /**
     * WebView に届いた指の動きを、めくり操作とジェスチャー判定に渡す。
     * めくりが指を引き取ったら、ジェスチャー判定には取り消しを1回だけ伝えて、それ以降は渡さない
     * （長押しやダブルタップが同時に起きないように）。
     */
    private val webTouchListener = object : OnTouchEventListener {
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (AppPrefs.page_turn_enable.get()) {
                val web = browser.currentTabData?.mWebView
                if (web != null) {
                    val wasTakingOver = pageTurn.isTakingOver
                    if (pageTurn.onTouchEvent(web, ev)) {
                        if (!wasTakingOver) {
                            val cancel = MotionEvent.obtain(ev)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            gestureDetector.onTouchEvent(cancel)
                            cancel.recycle()
                            // 指を離した合図はもう届かないので、下部バーをここで出す・隠すのどちらかに収める
                            browser.toolbarManager.onWebViewTapUp()
                        }
                        return true
                    }
                }
            }
            return gestureDetector.onTouchEvent(ev)
        }
    }

    /** 横になぞってめくろうとしている途中か（引っ張って再読み込みなど、縦の操作に取らせない） */
    val isPageTurnSideways: Boolean
        get() = AppPrefs.page_turn_enable.get() && pageTurn.isSideways

    /** ページが外されたとき・画面を閉じるときに、めくりの途中の状態を片付ける */
    fun resetPageTurn() {
        pageTurn.reset()
    }

    fun setPieEnable(isEnable: Boolean, root: ViewGroup) {
        if (isEnable != isPieEnabled) {
            isPieEnabled = isEnable
            if (isEnable) {
                pieManager.attachToLayout(root)
                pieManager.onPreferenceReset()
                pieManager.onThemeChanged(ThemeData.getInstance())
            } else {
                pieManager.detachFromLayout(root)
            }
        }
        refreshFeedback()
    }

    /** めくりの目印・当たり判定の部品をページの上に置く（置いてあれば何もしない） */
    fun attachFeedbackView(root: ViewGroup) {
        if (feedbackView.parent == null) {
            root.addView(feedbackView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        refreshFeedback()
    }

    /** 設定に合わせて、当たり判定の表示を描き直す */
    private fun refreshFeedback() {
        val qcLeft = if (isPieEnabled) pieManager.leftEdgeSlop else 0
        val qcRight = if (isPieEnabled) pieManager.rightEdgeSlop else 0
        val pageTurnOn = AppPrefs.page_turn_enable.get()
        val flickMode = when {
            !AppPrefs.flick_enable.get() -> GestureFeedbackView.FlickMode.OFF
            pageTurnOn -> GestureFeedbackView.FlickMode.PAUSED
            AppPrefs.flick_edge.get() -> GestureFeedbackView.FlickMode.EDGE
            else -> GestureFeedbackView.FlickMode.ANYWHERE
        }
        val (flickLeft, flickRight) = if (flickMode == GestureFeedbackView.FlickMode.EDGE) flickEdgeWidths() else 0 to 0
        feedbackView.labels = GestureFeedbackView.Labels(
                qc = context.getString(R.string.gesture_debug_qc),
                flickAnywhere = context.getString(R.string.gesture_debug_flick_anywhere),
                flickEdge = context.getString(R.string.gesture_debug_flick_edge),
                flickOff = context.getString(R.string.gesture_debug_flick_off),
                flickPaused = context.getString(R.string.gesture_debug_flick_paused),
                pageTurn = context.getString(R.string.gesture_debug_page_turn_on))
        feedbackView.zones = GestureFeedbackView.Zones(qcLeft, qcRight, flickMode, flickLeft, flickRight, pageTurnOn)
        feedbackView.debugEnabled = AppPrefs.gesture_debug_overlay.get()
    }

    /**
     * 画面端判定のときに、フリックを始められる左右の端の幅（px）。
     * 端に触れた指はクイックコントロールが先に取るので、その側は取られる幅のすぐ内側から数える
     * （そうしないとフリックを始められる幅がほぼ無くなる）。
     */
    private fun flickEdgeWidths(): Pair<Int, Int> {
        val slop = browser.resourcesByInfo.getDimension(R.dimen.flick_slop).toInt()
        return if (isPieEnabled) {
            slop + pieManager.leftEdgeSlop to slop + pieManager.rightEdgeSlop
        } else {
            slop to slop
        }
    }

    /** 左右フリック（めくり操作も同じ）に割り当てた操作をする。toLeft = 指を左へ動かした */
    private fun runFlickAction(toLeft: Boolean) {
        val manager = FlickActionManager.getInstance(browser.applicationContextInfo)
        controller.run(if (toLeft) manager.flick_left.action else manager.flick_right.action)
    }

    private class FlickVerdict(val accepted: Boolean, val toLeft: Boolean, val message: String)

    var isEnableMultiFingerGesture: Boolean
        get() = multiFingerGestureDetector != null
        set(enable) {
            if (enable) {
                multiFingerGestureManager = MultiFingerGestureManager(context)
                if (multiFingerGestureDetector == null)
                    multiFingerGestureDetector = MultiFingerGestureDetector(context, this)
                multiFingerGestureDetector!!.setShowName(AppPrefs.multi_finger_gesture_show_name.get())
                multiFingerGestureDetector!!.setSensitivity(AppPrefs.multi_finger_gesture_sensitivity.get())
            } else {
                multiFingerGestureManager = null
                multiFingerGestureDetector = null
            }
        }

    fun setEnableGesture(gestureLayout: GestureFrameLayout) {
        if (AppPrefs.gesture_enable_web.get()) {
            mWebGestureManager = GestureManager.getInstance(context.applicationContext, GestureManager.GESTURE_TYPE_WEB).apply { load() }

            gestureLayout.isEnabled = true
            gestureLayout.setGestureVisible(AppPrefs.gesture_line_web.get())

            gestureLayout.removeAllOnGestureListeners()
            gestureLayout.removeAllOnGesturePerformedListeners()

            gestureLayout.addOnGestureListener(this)
            gestureLayout.addOnGesturePerformedListener(this)
        } else {
            if (mWebGestureManager != null)
                mWebGestureManager = null

            gestureLayout.removeAllOnGestureListeners()
            gestureLayout.removeAllOnGesturePerformedListeners()
            gestureLayout.isEnabled = false
        }
    }

    fun onPreferenceReset() {
        pieManager.onPreferenceReset()
        refreshFeedback()
    }

    fun onThemeChanged(themeData: ThemeData?) {
        pieManager.onThemeChanged(themeData)
    }

    fun setGestureDetector(web: CustomWebView) {
        web.setWebViewTouchDetector(webTouchListener)
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        return if (pieManager.isOpen) {
            multiFingerGestureDetector?.run {
                if (isTracking) {
                    stopTracking()
                }
            }
            false
        } else {
            multiFingerGestureDetector?.onTouchEvent(event) == true
        }
    }

    fun onVolumeKey(isUp: Boolean) =
            BiwaProbe.event("key", if (isUp) "volume_up" else "volume_down").let { controller.run(if (isUp) hardButton.volume_up.action else hardButton.volume_down.action) }

    fun isVolumeActionNotEmpty(isUp: Boolean) =
            (if (isUp) hardButton.volume_up.action else hardButton.volume_down.action).isNotEmpty()

    fun onCameraKey() = controller.run(hardButton.camera_press.action)

    fun onBackKey() {
        controller.run(hardButton.back_press.action)
    }

    fun onBackKeyLong() {
        controller.run(hardButton.back_lpress.action)
    }

    fun onSearchKey() {
        controller.run(hardButton.search_press.action)
    }

    /** Gesture */
    override fun onGestureStarted(overlay: GestureOverlayView, event: MotionEvent) {
        if (browser.toolbarManager.isContainsWebToolbar(event))
            overlay.cancelGesture()
        strokeStartRawX = event.rawX
        strokeStartRawY = event.rawY
        strokeStartScrollX = browser.currentTabData?.mWebView?.webScrollX ?: 0
    }

    override fun onGestureCancelled(overlay: GestureOverlayView?, event: MotionEvent?) {}

    override fun onGestureEnded(overlay: GestureOverlayView?, event: MotionEvent?) {}

    override fun onGesture(overlay: GestureOverlayView, event: MotionEvent) {
        if (event.pointerCount > 1)
            overlay.cancelGesture()//multiple touch is disabled
        else if (AppPrefs.double_tap_flick_enable.get() && event.downTime == doubleTapDownTime)
            overlay.cancelGesture() // ダブルタップしてはじく途中の線を、一筆書きとして読まない（両方が動かないように）
    }

    override fun onGesturePerformed(overlay: GestureOverlayView?, gesture: Gesture?) {
        val recognized = mWebGestureManager?.recognize(gesture)
        if (recognized == null) {
            BiwaProbe.event("gesture_rejected", "stroke")
            return
        }
        val web = browser.currentTabData?.mWebView
        if (web == null) {
            BiwaProbe.event("gesture", "stroke")
            controller.run(recognized)
            return
        }
        // 一筆書きの線は、ページを横に動かしたときの指の動きと同じ形になる（とくに ← → の横線）。
        // ページそのものが大きく横に動いた（拡大中・横に広いページを動かした）ときは、一筆書きとして扱わない。
        // 画面より数 px だけ広いページは多いので、描いた線の横幅の 1/3 に届かない小さなずれは気にしない
        val pageMoved = abs(web.webScrollX - strokeStartScrollX)
        // Gesture.boundingBox は高さ 0 のまっすぐな横線を足し忘れて幅 0 になるので、線ごとの箱から測る
        val strokes = gesture?.strokes.orEmpty()
        val strokeWidth = if (strokes.isEmpty()) 0f
            else strokes.maxOf { it.boundingBox.right } - strokes.minOf { it.boundingBox.left }
        if (pageMoved > 0 && pageMoved * 3 >= strokeWidth) {
            BiwaProbe.event("gesture_rejected", "stroke: ページが横に動いた ${pageMoved}px / 線の幅 ${strokeWidth.toInt()}px")
            return
        }
        // 指を置いた所が、横に動く欄・地図・動画・スライダーなど、自分で指の動きを使う部品なら扱わない。
        // ページに聞いて答えを待つ（返事が来ないときは、少し待ってから動かす）
        val tab = browser.currentTabData
        if (web.view.width <= 0 || !web.view.isAttachedToWindow) {
            BiwaProbe.event("gesture", "stroke")
            controller.run(recognized)
            return
        }
        val loc = IntArray(2)
        web.view.getLocationOnScreen(loc)
        val x = strokeStartRawX - loc[0]
        val y = strokeStartRawY - loc[1]
        var settled = false
        // 画面から外れた View の postDelayed は、つけ直すまで止まってしまうので、画面の処理の Handler で待つ
        val handler = Handler(Looper.getMainLooper())
        val run = Runnable {
            if (settled) return@Runnable
            settled = true
            handler.removeCallbacksAndMessages(null)
            // 待つ間に別のタブへ移った・タブを閉じたときは、ほかのタブで動かさない
            if (browser.currentTabData !== tab) {
                BiwaProbe.event("gesture_rejected", "stroke: 待つ間にタブが変わった")
                return@Runnable
            }
            BiwaProbe.event("gesture", "stroke")
            controller.run(recognized)
        }
        web.evaluateJavascript("($TOUCH_OWNER_JS)($x,$y,${web.view.width})") { result ->
            if (settled) return@evaluateJavascript
            if (result == "1") {
                settled = true
                handler.removeCallbacksAndMessages(null)
                BiwaProbe.event("gesture_rejected", "stroke: 横に動く部品の上")
            } else {
                run.run()
            }
        }
        handler.postDelayed(run, 300)
    }

    override fun onGesturePerformed(info: MultiFingerGestureInfo): Boolean {
        if (!pieManager.isOpen) {
            multiFingerGestureManager?.run {
                gestureItems.forEach {
                    if (info.match(it)) {
                        BiwaProbe.event("gesture", "multi_finger")
                        controller.run(it.action)
                        return true
                    }
                }
            }
        }
        return false
    }

    override fun onShowGestureName(info: MultiFingerGestureInfo) {
        multiFingerGestureManager?.run {
            gestureItems.forEach {
                if (info.match(it)) {
                    isShowActionName = true
                    browser.showActionName(browser.actionNameArray[it.action])
                    return
                }
            }
        }

        if (isShowActionName) {
            isShowActionName = false
            browser.hideActionName()
        }
    }

    override fun onDismissGestureName() {
        if (isShowActionName) {
            isShowActionName = false
            browser.hideActionName()
        }
    }

    private inner class MyOnCreateContextMenuListener : CustomOnCreateContextMenuListener() {
        override fun onCreateContextMenu(menu: ContextMenu, webView: CustomWebView, menuInfo: ContextMenu.ContextMenuInfo?) {
            val result = webView.getHitTestResult() ?: return
            BiwaProbe.event("context_menu", result.type.toString())

            val manager = LongPressActionManager.getInstance(browser.applicationContextInfo)

            when (result.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE -> controller.run(manager.link.action, ActionController.HitTestResultTargetInfo(webView, result))
                WebView.HitTestResult.IMAGE_TYPE -> controller.run(manager.image.action, ActionController.HitTestResultTargetInfo(webView, result))
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> controller.run(manager.image_link.action, ActionController.HitTestResultTargetInfo(webView, result))
                WebView.HitTestResult.PHONE_TYPE -> {
                    val extra = result.extra
                    menu.setHeaderTitle(Uri.decode(extra))
                    menu.add(R.string.dial).setOnMenuItemClickListener {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(WebView.SCHEME_TEL + extra))
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        browser.startActivity(intent)
                        false
                    }
                    menu.add(R.string.add_contact).setOnMenuItemClickListener {
                        val intent = Intent(Intent.ACTION_INSERT_OR_EDIT)
                        intent.putExtra(ContactsContract.Intents.Insert.PHONE, Uri.decode(extra))
                        intent.type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        browser.startActivity(intent)
                        false
                    }
                    menu.add(R.string.copy_phone_num).setOnMenuItemClickListener {
                        browser.applicationContextInfo.setClipboardWithToast(Uri.decode(extra))
                        false
                    }
                }

                WebView.HitTestResult.EMAIL_TYPE -> {
                    val extra = result.extra
                    menu.setHeaderTitle(extra)
                    menu.add(R.string.email).setOnMenuItemClickListener {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(WebView.SCHEME_MAILTO + extra))
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        browser.startActivity(intent)
                        false
                    }
                    menu.add(R.string.add_contact).setOnMenuItemClickListener {
                        val intent = Intent(Intent.ACTION_INSERT_OR_EDIT)
                        intent.putExtra(ContactsContract.Intents.Insert.EMAIL, extra)
                        intent.type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        browser.startActivity(intent)
                        false
                    }
                    menu.add(R.string.copy_email_address).setOnMenuItemClickListener {
                        browser.applicationContextInfo.setClipboardWithToast(extra)
                        false
                    }
                }

                WebView.HitTestResult.GEO_TYPE -> {
                    val extra = result.extra
                    menu.setHeaderTitle(extra)
                    menu.add(R.string.open_map).setOnMenuItemClickListener {
                        try {
                            browser.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(WebView.SCHEME_GEO + URLEncoder.encode(extra, "UTF-8"))))
                        } catch (e: UnsupportedEncodingException) {
                            ErrorReport.printAndWriteLog(e)
                        }

                        false
                    }
                    menu.add(R.string.copy_map_address).setOnMenuItemClickListener {
                        browser.applicationContextInfo.setClipboardWithToast(extra)
                        false
                    }
                }

                WebView.HitTestResult.UNKNOWN_TYPE -> controller.run(manager.others.action)
            }
        }
    }

    private inner class MyGestureListener : MultiTouchGestureDetector.OnMultiTouchGestureListener, MultiTouchGestureDetector.OnMultiTouchDoubleTapListener {
        /** 指を置いた回数（フリックを少し待って決める間に、次の指が置かれたかを見る） */
        private var touchCount = 0

        override fun onSingleTapUp(e: MotionEvent) = false

        override fun onShowPress(e: MotionEvent) {}

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (e1 == null)
                return false
            // めくりにつながる横の動きでは、指の小さな縦ぶれで下部バーを動かさない
            if (AppPrefs.page_turn_enable.get() && pageTurn.isSideways)
                return false

            val tab = browser.currentTabData
            if (tab != null) {
                browser.toolbarManager.onWebViewScroll(tab.mWebView, e1, e2, distanceX, distanceY)
            }
            return false
        }

        override fun onLongPress(e: MotionEvent) {}

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (e1 == null)
                return false

            val tab = browser.currentTabData ?: return false

            if (e1.pointerCount <= 1 || e2.pointerCount <= 1) {
                // めくり操作がオンの間は、同じ横の動きで二重に動かないよう左右フリックを止める
                if (AppPrefs.page_turn_enable.get())
                    return false

                val verdict = judgeFlick(e1, e2, velocityX, velocityY, tab.isMoved, tab.mWebView.view.width)
                val x1 = e1.rawX
                val y1 = e1.rawY
                val x2 = e2.rawX
                val y2 = e2.rawY
                val web = tab.mWebView
                if (verdict.accepted && AppPrefs.flick_disable_scroll.get() && web.horizontalOverScrollEdge == 0) {
                    // ページの中の横に動く部品（カルーセルなど）が指の動きを使い切ると、WebView へ横の余りが回ってこない。
                    // 余りは指を離した少し後に届くこともあるので、少し待ってから決める
                    val touch = touchCount
                    web.view.postDelayed({
                        // 待つ間にタブが変わったら、別のタブで動かさない
                        if (browser.currentTabData?.mWebView !== web) return@postDelayed
                        when {
                            web.horizontalOverScrollEdge != 0 -> finishFlick(x1, y1, x2, y2, verdict)
                            // 待つ間に次の指が置かれると合図が消えるので、これまでどおり成立とする
                            touchCount != touch -> finishFlick(x1, y1, x2, y2, verdict)
                            else -> finishFlick(x1, y1, x2, y2, FlickVerdict(false, verdict.toLeft,
                                    context.getString(R.string.gesture_debug_inner_scroll)))
                        }
                    }, FLICK_CONFIRM_DELAY)
                } else {
                    finishFlick(x1, y1, x2, y2, verdict)
                }
            } else {
                if (!AppPrefs.webswipe_enable.get())
                    return false

                val manager = WebSwipeActionManager.getInstance(browser.applicationContextInfo)

                val distX0 = e2.getX(0) - e1.getX(0)
                val distX1 = e2.getX(1) - e1.getX(1)
                val distY0 = e2.getY(0) - e1.getY(0)
                val distY1 = e2.getY(1) - e1.getY(1)

                val senseSpeed = AppPrefs.webswipe_sensitivity_speed.get() * 100
                val senseDist = AppPrefs.webswipe_sensitivity_distance.get() * 10

                if (checkWebSwipe(senseSpeed, senseDist, velocityX, distX0, distX1)) {
                    if (checkWebSwipe(senseSpeed, senseDist, velocityY, distY0, distY1))
                        return false
                    if (distX0 < 0)
                        { BiwaProbe.event("gesture", "two_finger_left"); controller.run(manager.double_left.action) }
                    else
                        { BiwaProbe.event("gesture", "two_finger_right"); controller.run(manager.double_right.action) }
                    return true
                }

                if (checkWebSwipe(senseSpeed, senseDist, velocityY, distY0, distY1)) {
                    if (checkWebSwipe(senseSpeed, senseDist, velocityX, distX0, distX1))
                        return false
                    if (distY0 < 0)
                        { BiwaProbe.event("gesture", "two_finger_up"); controller.run(manager.double_up.action) }
                    else
                        { BiwaProbe.event("gesture", "two_finger_down"); controller.run(manager.double_down.action) }
                    return true
                }
            }

            return false
        }

        private fun finishFlick(x1: Float, y1: Float, x2: Float, y2: Float, verdict: FlickVerdict) {
            feedbackView.showResult(x1, y1, x2, y2, verdict.accepted, verdict.message)
            if (verdict.accepted) BiwaProbe.event("gesture", if (verdict.toLeft) "flick_left" else "flick_right")
            else BiwaProbe.event("gesture_rejected", "flick: ${verdict.message}")
            if (verdict.accepted)
                runFlickAction(verdict.toLeft)
        }

        /** 1本指の左右フリックが成立するかを、成立しない理由つきで決める。 */
        private fun judgeFlick(e1: MotionEvent, e2: MotionEvent, velocityX: Float, velocityY: Float,
                               pageMoved: Boolean, width: Int): FlickVerdict {
            val dist = e2.x - e1.x
            val toLeft = dist < 0
            fun no(@StringRes id: Int, vararg args: Any) = FlickVerdict(false, toLeft, context.getString(id, *args))

            if (!AppPrefs.flick_enable.get())
                return no(R.string.gesture_debug_flick_off)
            if (AppPrefs.flick_disable_scroll.get() && pageMoved)
                return no(R.string.gesture_debug_scrolled)

            val speed = Math.abs(velocityX)
            if (Math.abs(velocityY) > speed)
                return no(R.string.gesture_debug_vertical)
            val needSpeed = AppPrefs.flick_sensitivity_speed.get() * 100
            if (speed < needSpeed)
                return no(R.string.gesture_debug_too_slow, speed.toInt(), needSpeed)
            val needDist = AppPrefs.flick_sensitivity_distance.get() * 10
            if (Math.abs(dist) < needDist)
                return no(R.string.gesture_debug_too_short, Math.abs(dist).toInt(), needDist)
            val took = e2.eventTime - e1.eventTime
            if (took > FLICK_MAX_TIME)
                return no(R.string.gesture_debug_too_long, took.toInt(), FLICK_MAX_TIME.toInt())

            // 画面の端に触れた指はクイックコントロールが取る。同じなぞりでフリックまで動かさない
            // （ジェスチャーナビの端末では端をシステムが先に取るので目立たないが、3つのボタンの端末で両方動いた）。
            // 開いたまま指を遠くへ動かすと、閉じてその位置から触れ直した形で指が渡ってくるので、触れた時刻でも見る
            if (isPieEnabled && (pieManager.isOpen || e1.downTime <= pieManager.lastOpenedAt ||
                            e1.x < pieManager.leftEdgeSlop || e1.x > width - pieManager.rightEdgeSlop))
                return no(R.string.gesture_debug_qc_edge)

            if (AppPrefs.flick_edge.get()) {
                val (leftEdge, rightEdge) = flickEdgeWidths()
                if (e1.x <= width - rightEdge && e1.x >= leftEdge)
                    return no(R.string.gesture_debug_not_edge)
            }

            return FlickVerdict(true, toLeft, context.getString(
                    if (toLeft) R.string.gesture_debug_flick_left else R.string.gesture_debug_flick_right))
        }

        private fun checkWebSwipe(sense_speed: Int, sense_dist: Int, velocity: Float, dist0: Float, dist1: Float) =
                Math.abs(velocity) >= sense_speed && MathUtils.equalsSign(dist0, dist1) && Math.abs(dist0) >= sense_dist && Math.abs(dist1) >= sense_dist

        override fun onUp(e: MotionEvent) {
            browser.toolbarManager.onWebViewTapUp()
        }

        override fun onDown(e: MotionEvent): Boolean {
            touchCount++
            browser.stopAutoScroll()

            val tabData = browser.currentTabData ?: return false

            tabData.onDown()

            browser.tabManager.takeThumbnailIfNeeded(tabData)
            return false
        }

        override fun onPointerDown(e: MotionEvent) = false

        override fun onPointerUp(e: MotionEvent) = false

        override fun onSingleTapConfirmed(e: MotionEvent) = false

        override fun onDoubleTap(e: MotionEvent) = false

        override fun onDoubleTapEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) doubleTapDownTime = e.downTime
            val tab = browser.currentTabData ?: return false

            tab.mWebView.setDoubleTapFling(e.pointerCount == 1)
            return false
        }

        override fun onDoubleTapScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float) = false

        override fun onDoubleTapFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (!AppPrefs.double_tap_flick_enable.get())
                return false

            if (e1 == null)
                return false

            if (e2.eventTime - e1.eventTime > FLICK_MAX_TIME)
                return false

            if (e1.pointerCount <= 1 || e2.pointerCount <= 1) {

                val dx = Math.abs(velocityX)
                val dy = Math.abs(velocityY)

                val distX = e2.x - e1.x
                val distY = e2.y - e1.y

                val manager = DoubleTapFlickActionManager.getInstance(browser.applicationContextInfo)

                val returnValue: Boolean
                if (dy > dx) {
                    if (dy < AppPrefs.double_tap_flick_sensitivity_speed.get() * 100)
                        return false
                    if (Math.abs(distY) < AppPrefs.double_tap_flick_sensitivity_distance.get() * 10)
                        return false

                    BiwaProbe.event("gesture", if (distY < 0) "double_tap_flick_up" else "double_tap_flick_down")
                    returnValue = if (distY < 0)
                        controller.run(manager.flick_up.action)
                    else
                        controller.run(manager.flick_down.action)
                } else {
                    if (dx < AppPrefs.double_tap_flick_sensitivity_speed.get() * 100)
                        return false
                    if (Math.abs(distX) < AppPrefs.double_tap_flick_sensitivity_distance.get() * 10)
                        return false

                    BiwaProbe.event("gesture", if (distX < 0) "double_tap_flick_left" else "double_tap_flick_right")
                    returnValue = if (distX < 0)
                        controller.run(manager.flick_left.action)
                    else
                        controller.run(manager.flick_right.action)
                }
                return returnValue

            }
            return false
        }
    }

    private companion object {
        /** フリックとして数える、指を置いてから離すまでの長さの上限（ミリ秒） */
        const val FLICK_MAX_TIME = 300L

        /** 横の余りが WebView に届くのを待つ時間（指を離した後） */
        const val FLICK_CONFIRM_DELAY = 100L

        /**
         * (x, y, 幅) は WebView の中の点（px）と WebView の幅。その点の部品か、その親のどれかが
         * 指の横の動きを自分で使うなら 1 を返す:
         * 横にスクロールできる欄・touch-action で横の動きを取る部品（カルーセルの部品の多くがそうする）・
         * スライダー・canvas・iframe（地図や動画の埋め込み）・video。
         */
        const val TOUCH_OWNER_JS = "function(x,y,w){var v=window.visualViewport,s=(v?v.width:innerWidth)/w;" +
            "var e=document.elementFromPoint(x*s+(v?v.offsetLeft:0),y*s+(v?v.offsetTop:0));" +
            "for(;e&&e.nodeType===1;e=e.parentElement){var c=getComputedStyle(e),t=c.touchAction||'';" +
            "if(t.indexOf('none')>=0||(t.indexOf('pan-y')>=0&&t.indexOf('pan-x')<0))return 1;" +
            "if(/^(CANVAS|IFRAME|EMBED|OBJECT|VIDEO)$/.test(e.tagName))return 1;" +
            "if(e.tagName==='INPUT'&&e.type==='range')return 1;" +
            "var o=c.overflowX;if((o==='auto'||o==='scroll')&&e.scrollWidth>e.clientWidth+1)return 1;}" +
            "return 0;}"
    }
}
