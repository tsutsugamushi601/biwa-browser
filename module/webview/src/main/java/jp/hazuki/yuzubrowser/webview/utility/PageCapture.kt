/*
 * Copyright (C) 2026 Biwa Browser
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

package jp.hazuki.yuzubrowser.webview.utility

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import jp.hazuki.yuzubrowser.webview.CustomWebView
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Arithmetic of the scroll-and-stitch capture, kept free of Android types so it can be unit tested.
 */
object CaptureMath {
    /** Tallest image written as one file; taller pages are split so every gallery app can open them. */
    const val MAX_PART_HEIGHT = 16384

    /** Most files one whole-page capture may produce; endless pages stop here. */
    const val MAX_PARTS = 6

    /** Upper bound for the memory of one part, whatever the device has free. */
    const val MAX_PART_BYTES = 96L * 1024 * 1024

    /**
     * Height of one output part for [width] px wide ARGB_8888 images within [budgetBytes].
     * Never below one viewport ([minHeight]), so a part always holds at least one screen.
     */
    fun partHeight(width: Int, minHeight: Int, budgetBytes: Long): Int {
        require(width > 0 && minHeight > 0)
        val byMemory = minOf(budgetBytes, MAX_PART_BYTES) / (width.toLong() * 4)
        return byMemory.coerceIn(minHeight.toLong(), maxOf(MAX_PART_HEIGHT, minHeight).toLong()).toInt()
    }

    /** Indexes of the parts that rows [top, bottom) of the page fall into. */
    fun partsFor(top: Int, bottom: Int, partHeight: Int): IntRange {
        require(top in 0 until bottom)
        return (top / partHeight)..((bottom - 1) / partHeight)
    }

    /**
     * Rows of the current screen that are not yet in the image: the screen shows [scrollY, scrollY + viewport),
     * rows above [covered] were taken already, and nothing at or below [limit] is taken.
     * Returns null when the screen adds nothing.
     */
    fun newRows(scrollY: Int, viewport: Int, covered: Int, limit: Int): IntRange? {
        val top = maxOf(scrollY, covered)
        val bottom = minOf(scrollY + viewport, limit)
        return if (bottom > top) top until bottom else null
    }
}

/** Outcome of a whole-page capture. Parts are top to bottom; the caller recycles them. */
class PageCaptureResult(
    val parts: List<Bitmap>,
    /** The page went on past [CaptureMath.MAX_PARTS] parts, or memory ran out; only the top was taken. */
    val truncated: Boolean,
    /** The page scrolls inside an inner box, so only the visible screen could be taken. */
    val innerScrollOnly: Boolean,
)

/**
 * Takes screenshots of a web page without `WebView.enableSlowWholeDocumentDraw`.
 *
 * The visible screen is drawn straight from the WebView. The whole page is taken one screen at a time:
 * the WebView is scrolled, each screen is drawn into place, and the parts are joined. Fixed and sticky
 * elements (headers, cookie bars) are hidden after the first screen so they are not repeated.
 * Must be called on the main thread.
 */
class PageCapture(private val web: CustomWebView) {

    /** The part of the WebView that is on screen now (a toolbar can push its bottom off the screen). */
    fun captureVisible(): Bitmap? {
        val wv = web.webView
        val visible = visibleRect(wv) ?: return null
        val bitmap = Bitmap.createBitmap(visible.width(), visible.height(), Bitmap.Config.ARGB_8888)
        // Pages without a background would otherwise come out transparent (black in JPEG).
        bitmap.eraseColor(Color.WHITE)
        val canvas = Canvas(bitmap)
        val x = wv.scrollX + visible.left
        val y = wv.scrollY + visible.top
        canvas.translate(-x.toFloat(), -y.toFloat())
        canvas.clipRect(x, y, x + visible.width(), y + visible.height())
        withoutScrollBars(wv) { it.draw(canvas) }
        return bitmap
    }

    /**
     * The WebView only draws what is on screen: when the toolbar is shown, the bottom of the WebView is
     * below the screen and comes out blank. Returns that on-screen part in view coordinates.
     */
    private fun visibleRect(wv: WebView): Rect? {
        // getLocalVisibleRect would add the WebView's own scroll offset; window coordinates do not.
        val rect = Rect()
        if (!wv.getGlobalVisibleRect(rect)) return null
        val location = IntArray(2)
        wv.getLocationInWindow(location)
        rect.offset(-location[0], -location[1])
        rect.intersect(0, 0, wv.width, wv.height)
        return if (rect.width() > 0 && rect.height() > 0) rect else null
    }

    /** Runs [block] with the WebView's scroll bars hidden, so they are not drawn into the image. */
    private inline fun <T> withoutScrollBars(wv: WebView, block: (WebView) -> T): T {
        val vertical = wv.isVerticalScrollBarEnabled
        val horizontal = wv.isHorizontalScrollBarEnabled
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false
        try {
            return block(wv)
        } finally {
            wv.isVerticalScrollBarEnabled = vertical
            wv.isHorizontalScrollBarEnabled = horizontal
        }
    }

    /**
     * @param budgetBytes memory one part may use.
     * @param onProgress rows taken so far and the expected page height.
     */
    suspend fun captureWholePage(budgetBytes: Long, onProgress: (Int, Int) -> Unit): PageCaptureResult? {
        val wv = web.webView
        val width = wv.width
        val viewport = wv.height
        if (width <= 0 || viewport <= 0) return null

        val pageHeight = web.computeVerticalScrollRangeMethod()
        if (pageHeight <= viewport + 1) {
            val visible = captureVisible() ?: return null
            return PageCaptureResult(listOf(visible), truncated = false, innerScrollOnly = hasInnerScroller(wv))
        }

        val partHeight = CaptureMath.partHeight(width, viewport, budgetBytes)
        val limit = partHeight * CaptureMath.MAX_PARTS
        val parts = ArrayList<Bitmap>()
        val originX = wv.scrollX
        val originY = wv.scrollY
        var covered = 0
        var truncated = false
        var fixedHidden = false
        var finished = false
        val originTranslationY = wv.translationY
        var lifted = false

        try {
            var lastScroll = -1
            var visibleTop = 0
            while (true) {
                // Scroll so that the first on-screen row is the first row not taken yet.
                wv.scrollTo(originX, maxOf(0, covered - visibleTop))
                awaitDrawn(wv)
                val scrollY = wv.scrollY
                // A toolbar sliding in or out changes how much of the WebView is on screen: measure it now.
                // A width change would misalign the image, so keep what was taken so far.
                val visible = visibleRect(wv)
                if (wv.width != width || visible == null || visible.width() != width) {
                    truncated = true
                    break
                }
                visibleTop = visible.top

                val rows = CaptureMath.newRows(scrollY + visible.top, visible.height(), covered, limit)
                if (rows != null) {
                    for (index in CaptureMath.partsFor(rows.first, rows.last + 1, partHeight)) {
                        val part = parts.getOrNull(index) ?: try {
                            Bitmap.createBitmap(width, partHeight, Bitmap.Config.ARGB_8888).also {
                                it.eraseColor(Color.WHITE)
                                parts.add(it)
                            }
                        } catch (e: OutOfMemoryError) {
                            truncated = true
                            null
                        } ?: break
                        drawRows(wv, part, index * partHeight, rows.first, rows.last + 1)
                    }
                    if (truncated) {
                        // Rows up to the end of the last part that could be made are in the image.
                        covered = maxOf(covered, minOf(rows.last + 1, parts.size * partHeight))
                        break
                    }
                    covered = rows.last + 1
                }

                if (!fixedHidden) {
                    evaluate(wv, HIDE_FIXED_SCRIPT)
                    fixedHidden = true
                }

                val total = web.computeVerticalScrollRangeMethod()
                onProgress(covered, minOf(total, limit))
                if (covered >= total) break
                if (scrollY == lastScroll) {
                    // Scrolled to the end, but a shown toolbar pushes the bottom of the WebView off
                    // screen, where it is not drawn. Lift the WebView once to bring those rows into view.
                    val hidden = wv.height - visible.bottom
                    if (lifted || hidden <= 0) break
                    wv.translationY = originTranslationY - hidden
                    lifted = true
                    delay(LIFT_SETTLE_MS)
                    continue
                }
                if (covered >= limit) {
                    truncated = true
                    break
                }
                lastScroll = scrollY
            }
            finished = true
        } finally {
            withContext(NonCancellable) {
                if (fixedHidden) evaluate(wv, RESTORE_FIXED_SCRIPT)
                if (lifted) wv.translationY = originTranslationY
                wv.scrollTo(originX, originY)
            }
            if (!finished) parts.forEach { it.recycle() }
        }

        // Trim parts the page did not reach, and shorten the last one to the page end.
        while (parts.size > 1 && (parts.size - 1) * partHeight >= covered) parts.removeAt(parts.size - 1).recycle()
        if (parts.isEmpty() || covered == 0) {
            parts.forEach { it.recycle() }
            return null
        }
        val lastHeight = covered - (parts.size - 1) * partHeight
        if (lastHeight in 1 until partHeight) {
            // Same width and config: the top rows stay where they are, no copy needed.
            parts.last().reconfigure(width, lastHeight, Bitmap.Config.ARGB_8888)
        }
        return PageCaptureResult(parts, truncated, innerScrollOnly = false)
    }

    private fun drawRows(wv: WebView, part: Bitmap, partTop: Int, top: Int, bottom: Int) {
        val canvas = Canvas(part)
        val x = wv.scrollX
        canvas.translate(-x.toFloat(), -partTop.toFloat())
        canvas.clipRect(x, top, x + wv.width, bottom)
        withoutScrollBars(wv) { it.draw(canvas) }
    }

    private suspend fun hasInnerScroller(wv: WebView): Boolean =
        evaluate(wv, INNER_SCROLL_SCRIPT) == "true"

    /** Waits until the page has drawn the current scroll position, then a moment for images to settle. */
    private suspend fun awaitDrawn(wv: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.VISUAL_STATE_CALLBACK)) {
            withTimeoutOrNull(VISUAL_STATE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    WebViewCompat.postVisualStateCallback(wv, 0L) { if (cont.isActive) cont.resume(Unit) }
                }
            }
        }
        delay(SETTLE_MS)
    }

    private suspend fun evaluate(wv: WebView, script: String): String? =
        withTimeoutOrNull(SCRIPT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                wv.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) }
            }
        }

    companion object {
        private const val SETTLE_MS = 150L
        private const val LIFT_SETTLE_MS = 600L
        private const val VISUAL_STATE_TIMEOUT_MS = 1500L
        private const val SCRIPT_TIMEOUT_MS = 2000L

        // Hides fixed and sticky elements by inline style, remembering the old value for RESTORE_FIXED_SCRIPT.
        private const val HIDE_FIXED_SCRIPT = """(function(){
var all=document.body?document.body.getElementsByTagName('*'):[];
for(var i=0;i<all.length&&i<20000;i++){var e=all[i];var p=getComputedStyle(e).position;
if(p==='fixed'||p==='sticky'){e.setAttribute('data-biwa-ss',e.style.getPropertyValue('visibility')+'|'+e.style.getPropertyPriority('visibility'));
e.style.setProperty('visibility','hidden','important');}}})();"""

        private const val RESTORE_FIXED_SCRIPT = """(function(){
var all=document.querySelectorAll('[data-biwa-ss]');
for(var i=0;i<all.length;i++){var e=all[i];var v=e.getAttribute('data-biwa-ss').split('|');
if(v[0])e.style.setProperty('visibility',v[0],v[1]||'');else e.style.removeProperty('visibility');
e.removeAttribute('data-biwa-ss');}})();"""

        // True when a large inner box scrolls although the page itself does not.
        private const val INNER_SCROLL_SCRIPT = """(function(){
var vh=innerHeight;var all=document.body?document.body.getElementsByTagName('*'):[];
for(var i=0;i<all.length&&i<5000;i++){var e=all[i];
if(e.clientHeight>vh*0.5&&e.scrollHeight>e.clientHeight+50){var o=getComputedStyle(e).overflowY;
if(o==='auto'||o==='scroll')return true;}}return false;})()"""
    }
}
