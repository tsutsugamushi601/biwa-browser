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

package jp.hazuki.yuzubrowser.browser.screenshot

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Shows a whole screenshot scaled to fit and lets the user drag a top and a bottom line to choose
 * the rows to keep. The range is kept as fractions of the image height, so it does not depend on
 * the size of the preview bitmap.
 */
class CropRangeView(context: Context) : View(context) {

    /** Called with (top, bottom) fractions whenever the user moves a line. */
    var onRangeChanged: ((Float, Float) -> Unit)? = null

    var rangeTop = 0f
        private set
    var rangeBottom = 1f
        private set

    private var bitmap: Bitmap? = null
    private val density = resources.displayMetrics.density
    private val imageRect = RectF()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply { color = 0xAA000000.toInt() }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E88E5.toInt()
        strokeWidth = 3 * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1E88E5.toInt() }
    private val handleRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }
    private val touchSlop = 32 * density
    private var dragging = DRAG_NONE

    fun setImage(bitmap: Bitmap?, top: Float, bottom: Float) {
        this.bitmap = bitmap
        rangeTop = top
        rangeBottom = bottom
        requestLayout()
        invalidate()
    }

    fun resetRange() {
        rangeTop = 0f
        rangeBottom = 1f
        onRangeChanged?.invoke(rangeTop, rangeBottom)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        layoutImage(bmp)
        canvas.drawBitmap(bmp, null, imageRect, bitmapPaint)

        val topY = yOf(rangeTop)
        val bottomY = yOf(rangeBottom)
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, topY, dimPaint)
        canvas.drawRect(imageRect.left, bottomY, imageRect.right, imageRect.bottom, dimPaint)
        drawLine(canvas, topY)
        drawLine(canvas, bottomY)
    }

    private fun drawLine(canvas: Canvas, y: Float) {
        canvas.drawLine(imageRect.left, y, imageRect.right, y, linePaint)
        val cx = imageRect.centerX()
        val radius = 10 * density
        canvas.drawCircle(cx, y, radius, handlePaint)
        canvas.drawCircle(cx, y, radius, handleRim)
    }

    /** Fits the image in the view, leaving room for the handles above and below. */
    private fun layoutImage(bmp: Bitmap) {
        val margin = 16 * density
        val availW = width - paddingLeft - paddingRight - 2 * margin
        val availH = height - paddingTop - paddingBottom - 2 * margin
        if (availW <= 0 || availH <= 0) return
        val scale = minOf(availW / bmp.width, availH / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val left = paddingLeft + margin + (availW - w) / 2
        val top = paddingTop + margin + (availH - h) / 2
        imageRect.set(left, top, left + w, top + h)
    }

    private fun yOf(fraction: Float) = imageRect.top + imageRect.height() * fraction

    private fun fractionOf(y: Float) =
        if (imageRect.height() <= 0) 0f else ((y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null || imageRect.height() <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val toTop = abs(event.y - yOf(rangeTop))
                val toBottom = abs(event.y - yOf(rangeBottom))
                dragging = when {
                    toTop > touchSlop && toBottom > touchSlop -> DRAG_NONE
                    toTop <= toBottom -> DRAG_TOP
                    else -> DRAG_BOTTOM
                }
                if (dragging == DRAG_NONE) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                // Keep at least a sliver of the image between the lines.
                val minGap = (MIN_GAP_PX / imageRect.height()).coerceAtMost(0.5f)
                val f = fractionOf(event.y)
                when (dragging) {
                    DRAG_TOP -> rangeTop = f.coerceAtMost(rangeBottom - minGap).coerceAtLeast(0f)
                    DRAG_BOTTOM -> rangeBottom = f.coerceAtLeast(rangeTop + minGap).coerceAtMost(1f)
                    else -> return false
                }
                onRangeChanged?.invoke(rangeTop, rangeBottom)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragging
                dragging = DRAG_NONE
                return was != DRAG_NONE
            }
        }
        return false
    }

    companion object {
        private const val DRAG_NONE = 0
        private const val DRAG_TOP = 1
        private const val DRAG_BOTTOM = 2
        private const val MIN_GAP_PX = 24f
    }
}
