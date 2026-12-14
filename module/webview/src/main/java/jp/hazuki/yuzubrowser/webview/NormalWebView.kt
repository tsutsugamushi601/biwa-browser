/*
 * Copyright (C) 2017-2021 Hazuki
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

package jp.hazuki.yuzubrowser.webview

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.ActionMode
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.core.view.NestedScrollingChildHelper
import androidx.core.view.ViewCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.core.utility.common.listener.OnTouchEventListener
import jp.hazuki.yuzubrowser.webview.listener.OnScrollChangedListener
import jp.hazuki.yuzubrowser.webview.listener.OnScrollableChangeListener
import kotlin.math.abs

internal class NormalWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = android.R.attr.webViewStyle, id: Long = -1
) : WebView(context, attrs, defStyle), CustomWebView, WebViewCallback.OnWebViewListener {

    private var titleBar: View? = null
    private var nestedOffsetY = 0
    private var doubleTapFling = false
    private var firstY = 0
    private var lastY = 0
    private var downScrollY = 0
    private val mScrollOffset = IntArray(2)
    private val mScrollConsumed = IntArray(2)
    private var scrollExcessPlay = false
    private var nestedScrolled = false
    private var firstScroll = true
    override var swipeEnable = false
    private val webViewCallback = WebViewCallback(this)
    private var customWebViewClient: CustomWebViewClient? = null
    override val webSettings = YuzuWebSettings(settings, context as? WebThemeContext)
    override var theme: CustomWebView.WebViewTheme? = null
        private set

    private var touchDetector: OnTouchEventListener? = null
    private var onScrollChangedListener: OnScrollChangedListener? = null
    override var scrollableChangeListener: OnScrollableChangeListener? = null

    private val childHelper = NestedScrollingChildHelper(this)
    private val scrollSlop: Int = ViewConfiguration.get(context).scaledPagingTouchSlop
    private var scrollableHeight: (() -> Int)? = null

    /** 文書の始めに入れる機能がない古い WebView のときだけ true（ページごとに手で入れる）。 */
    private val bridgesNeedManualInject: Boolean

    // Members that used to live in the Java bridge. getTitle(), getUrl() and the other
    // CustomWebView functions of the same name come from WebView itself.
    override val webScrollX: Int
        get() = scrollX

    override val webScrollY: Int
        get() = scrollY

    override val webView: WebView
        get() = this

    override val view: View
        get() = this

    override fun requestWebFocus(): Boolean = requestFocus()

    override fun saveWebArchiveMethod(filename: String): Boolean {
        saveWebArchive(filename)
        return true
    }

    override fun setOverScrollModeMethod(arg: Int): Boolean {
        overScrollMode = arg
        return true
    }

    override fun setAcceptThirdPartyCookies(manager: CookieManager, accept: Boolean) {
        manager.setAcceptThirdPartyCookies(this, accept)
    }

    override var isNestedScrollingEnabledMethod: Boolean
        get() = isNestedScrollingEnabled
        set(value) {
            isNestedScrollingEnabled = value
        }

    override fun computeVerticalScrollRangeMethod(): Int = computeVerticalScrollRange()

    override fun computeVerticalScrollOffsetMethod(): Int = computeVerticalScrollOffset()

    override fun computeVerticalScrollExtentMethod(): Int = computeVerticalScrollExtent()

    override fun computeHorizontalScrollRangeMethod(): Int = computeHorizontalScrollRange()

    override fun computeHorizontalScrollOffsetMethod(): Int = computeHorizontalScrollOffset()

    override fun computeHorizontalScrollExtentMethod(): Int = computeHorizontalScrollExtent()

    init {
        isNestedScrollingEnabled = true
        webViewCallback.install(this)
        bridgesNeedManualInject = !PageScriptBridge.install(this)
        ScopedDocumentStartScript.refresh(this)
        // 見えている間だけページの処理（レンダラー）を大事にしてもらい、裏に回ったら OS がメモリを
        // 取り戻しやすくする（設計資料「WebView・Kotlin・Rust 高速化」4.3）。全タブで1つのレンダラーを
        // 共有するので、見えているタブが1つでもあれば優先度は保たれる。
        setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, true)
        // 戻る・進むでページを読み直さず、そのまま出す（BFCache。同 3.3）
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            WebSettingsCompat.setBackForwardCacheEnabled(settings, true)
        }
        // ページの表示の速さ（FCP・LCP）を記録する（同 5.1・6）
        PageMetrics.install(this)
    }

    override val isBackForwardListEmpty: Boolean
        get() = copyBackForwardList().size == 0

    override val overScrollModeMethod: Int
        get() = overScrollMode

    override var identityId: Long = if (id >= 0) id else System.currentTimeMillis()
        set(value) {
            if (field > value) {
                field = value
            }
        }

    override var verticalScrollRange: Int = -1
        get() {
            if (field == -1) computeVerticalScrollRange()
            return field
        }

    override var isTouching: Boolean = false
        private set
    override var isScrollable: Boolean = false
        private set
    override var isToolbarShowing: Boolean = false
    /** 色の反転のために文書の始めへ入れたスクリプト */
    private var colorFilterScript: androidx.webkit.ScriptHandler? = null

    override var renderingMode = 0
        set(value) {
            val old = field
            field = value
            // 反転はページの CSS で行う（写真や動画は元の色のまま）
            colorFilterScript = PageColorFilter.onModeChanged(this, old, value, colorFilterScript)
        }

    @Volatile
    override var isBlock = false

    @Volatile
    override var mainFrameUrl: String? = null
    private var isOverScrolling = false

    override val canPullToRefresh: Boolean
        get() = swipeEnable && isOverScrolling

    override fun copyMyBackForwardList(): CustomWebBackForwardList = CustomWebBackForwardList(copyBackForwardList())

    override fun setMyWebChromeClient(client: CustomWebChromeClient?) {
        webChromeClient = client
    }

    override fun setMyWebViewClient(client: CustomWebViewClient) {
        customWebViewClient = client
        webViewClient = client
    }

    override fun setOnMyCreateContextMenuListener(webContextMenuListener: CustomOnCreateContextMenuListener?) {
        setOnCreateContextMenuListener(webContextMenuListener)
    }

    override fun setWebViewTouchDetector(d: OnTouchEventListener?) {
        touchDetector = d
    }

    override fun setMyOnScrollChangedListener(l: OnScrollChangedListener?) {
        onScrollChangedListener = l
    }

    fun setOnScrollableChangeListener(listener: OnScrollableChangeListener) {
        scrollableChangeListener = listener
    }

    override fun setEmbeddedTitleBarMethod(view: View?): Boolean {
        if (titleBar !== view) {
            if (titleBar != null) {
                removeView(titleBar)
            }
            if (view != null) {
                if (view.parent != null) {
                    (view.parent as ViewGroup).removeView(view)
                }
                @Suppress("DEPRECATION")
                addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 0, 0))
                view.translationX = scrollX.toFloat()//can move X
            }
            titleBar = view
        }
        return true
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollChangedListener?.invoke(this, l, t, oldl, oldt)
        titleBar?.translationX = l.toFloat() //can move X
    }

    override fun notifyFindDialogDismissedMethod(): Boolean = false

    override fun setWebViewTheme(theme: CustomWebView.WebViewTheme?) {
        this.theme = theme
    }

    override fun onPreferenceReset() {}

    override fun setDoubleTapFling(fling: Boolean) {
        doubleTapFling = fling
    }

    override fun scrollTo(x: Int, y: Int) {
        val px = when {
            x < 0 -> 0
            x > computeHorizontalScrollRange() - computeHorizontalScrollExtent() -> computeHorizontalScrollRange() - computeHorizontalScrollExtent()
            else -> x
        }
        val py = when {
            y < 0 -> 0
            y > computeVerticalScrollRange() - computeVerticalScrollExtent() -> computeVerticalScrollRange() - computeVerticalScrollExtent()
            else -> y
        }

        super.scrollTo(px, py)
    }

    override fun scrollBy(x: Int, y: Int) {
        scrollTo(x + scrollX, y + scrollY)
    }

    override var horizontalOverScrollEdge = 0
        private set

    /** この指の動きをアプリ側が引き取り、ページへ取り消しを伝え済みか */
    private var touchTakenOver = false

    /** 直前に WebView が端の先へ回してきた横の動きの向き（負 = 左端の先へ、正 = 右端の先へ） */
    private var lastOverScrollDeltaX = 0

    override fun overScrollBy(deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int, scrollRangeX: Int, scrollRangeY: Int,
                              maxOverScrollX: Int, maxOverScrollY: Int, isTouchEvent: Boolean): Boolean {
        lastOverScrollDeltaX = deltaX
        return super.overScrollBy(deltaX, deltaY, scrollX, scrollY, scrollRangeX, scrollRangeY,
                maxOverScrollX, maxOverScrollY, isTouchEvent)
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        isOverScrolling = scrollY <= 0
        // WebView はページが使わなかった横の動きだけをここへ回してくる。
        // ページが画面にちょうど収まっている（横に動けない）ときは左右どちらの端でも scrollX が 0 なので、
        // 位置ではなく動きの向きでどちらの端かを決める
        if (clampedX) {
            horizontalOverScrollEdge = when {
                lastOverScrollDeltaX < 0 -> -1
                lastOverScrollDeltaX > 0 -> 1
                scrollX <= 0 -> -1
                else -> 1
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    /** 文字を選んだときの浮くメニューに、画面（ブラウザ）の項目を足す。 */
    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? {
        val extender = if (callback != null && type == ActionMode.TYPE_FLOATING) context.findSelectionMenuExtender() else null
        val wrapped = if (callback != null && extender != null) SelectionActionModeCallback(callback, this, extender) else callback
        return super.startActionMode(wrapped, type)
    }

    override fun onTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.actionMasked == MotionEvent.ACTION_DOWN) {
            horizontalOverScrollEdge = 0
            touchTakenOver = false
        }

        val touchDetector = touchDetector
        if (touchDetector != null && ev != null && touchDetector.onTouchEvent(ev)) {
            // 指の動きをアプリ側が引き取った。ページには取り消しを1回だけ伝え、
            // 指を離したときと同じ後始末をする（受け取った ev 自体は書き換えない）
            if (!touchTakenOver) {
                touchTakenOver = true
                val cancel = MotionEvent.obtain(ev)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.onTouchEvent(cancel)
                cancel.recycle()
                isTouching = false
                isOverScrolling = false
                stopNestedScroll()
            }
            return true
        }

        val event = MotionEvent.obtain(ev)
        val action = event.actionMasked

        if (doubleTapFling) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_OUTSIDE)
                doubleTapFling = false
            return super.onTouchEvent(ev)
        }

        val returnValue: Boolean
        if (action == MotionEvent.ACTION_DOWN) {
            nestedOffsetY = 0
            isTouching = true
        }
        val eventY = event.y.toInt()
        event.offsetLocation(0f, nestedOffsetY.toFloat())
        when (action) {
            MotionEvent.ACTION_MOVE -> if (event.pointerCount != 1) {
                returnValue = super.onTouchEvent(event)
            } else if (scrollExcessPlay && abs(firstY - eventY) < scrollSlop || downScrollY != 0 && downScrollY == scrollY) {
                returnValue = super.onTouchEvent(ev)
                lastY = eventY
            } else {
                var deltaY = lastY - eventY
                if (scrollExcessPlay) {
                    scrollExcessPlay = false
                    // start NestedScroll
                    startNestedScroll(ViewCompat.SCROLL_AXIS_VERTICAL)
                }

                // NestedPreScroll
                if (dispatchNestedPreScroll(0, deltaY, mScrollConsumed, mScrollOffset)) {
                    deltaY -= mScrollConsumed[1]
                    lastY = eventY - mScrollOffset[1]
                    event.offsetLocation(0f, (-mScrollOffset[1]).toFloat())
                    nestedOffsetY = mScrollOffset[1]
                }
                returnValue = super.onTouchEvent(event)

                // NestedScroll
                if (dispatchNestedScroll(0, mScrollConsumed[1], 0, deltaY, mScrollOffset)) {
                    event.offsetLocation(0f, mScrollOffset[1].toFloat())
                    nestedOffsetY = mScrollOffset[1]
                    lastY -= deltaY
                    nestedScrolled = true
                } else {
                    nestedScrolled = false
                }
            }
            MotionEvent.ACTION_DOWN -> {
                returnValue = super.onTouchEvent(ev)
                scrollExcessPlay = true
                if (firstScroll) {
                    lastY = eventY - 5
                    firstScroll = false
                } else {
                    lastY = eventY
                }
                firstY = eventY
                downScrollY = scrollY
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isTouching = false
                isOverScrolling = false
                returnValue = super.onTouchEvent(ev)
                // end NestedScroll
                stopNestedScroll()
            }
            else -> returnValue = super.onTouchEvent(ev)
        }
        return returnValue
    }

    override fun destroy() {
        PageHtmlBridge.forget(this)
        setDownloadListener(null)
        setEmbeddedTitleBarMethod(null)
        setWebViewTouchDetector(null)
        setMyWebChromeClient(null)
        setOnMyCreateContextMenuListener(null)
        setMyOnScrollChangedListener(null)

        post { super.destroy() }
    }

    // Nested Scroll implements
    override fun setNestedScrollingEnabled(enabled: Boolean) {
        childHelper.isNestedScrollingEnabled = enabled
    }

    override fun isNestedScrollingEnabled(): Boolean = childHelper.isNestedScrollingEnabled

    override fun startNestedScroll(axes: Int): Boolean = childHelper.startNestedScroll(axes)

    override fun stopNestedScroll() {
        childHelper.stopNestedScroll()
    }

    override fun hasNestedScrollingParent(): Boolean = childHelper.hasNestedScrollingParent()

    override fun dispatchNestedScroll(dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int, offsetInWindow: IntArray?): Boolean =
            childHelper.dispatchNestedScroll(dxConsumed, dyConsumed, dxUnconsumed, dyUnconsumed, offsetInWindow)

    override fun dispatchNestedPreScroll(dx: Int, dy: Int, consumed: IntArray?, offsetInWindow: IntArray?): Boolean =
            childHelper.dispatchNestedPreScroll(dx, dy, consumed, offsetInWindow)

    override fun dispatchNestedFling(velocityX: Float, velocityY: Float, consumed: Boolean): Boolean =
            childHelper.dispatchNestedFling(velocityX, velocityY, consumed)

    override fun dispatchNestedPreFling(velocityX: Float, velocityY: Float): Boolean =
            childHelper.dispatchNestedPreFling(velocityX, velocityY)

    override fun computeVerticalScrollRange(): Int {
        val scrollRange = super.computeVerticalScrollRange()
        verticalScrollRange = scrollRange
        val old = isScrollable
        isScrollable = scrollRange > height + scrollSlop + (scrollableHeight?.invoke() ?: 0)
        if (old != isScrollable) {
            scrollableChangeListener?.onScrollableChanged(isScrollable)
        }

        if (isScrollable && !isNestedScrollingEnabled) {
            isNestedScrollingEnabledMethod = true
        }

        return scrollRange
    }

    override fun setScrollableHeight(listener: (() -> Int)?) {
        scrollableHeight = listener
    }

    override fun saveStateLimited(outState: Bundle, maxBytes: Int) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAVE_STATE)) {
            WebViewCompat.saveState(this, outState, maxBytes, true)
        } else {
            saveState(outState)
        }
    }

    override fun onPageDocumentStart() {
        if (webViewCallback.needsManualInject) {
            evaluateJavascript(webViewCallback.createInjectScript(), null)
        }
        if (bridgesNeedManualInject) {
            PageScriptBridge.manualScripts().forEach { evaluateJavascript(it, null) }
        }
    }

    override fun onDomContentLoaded() {
        customWebViewClient?.onDomContentLoaded(this)
    }
}
