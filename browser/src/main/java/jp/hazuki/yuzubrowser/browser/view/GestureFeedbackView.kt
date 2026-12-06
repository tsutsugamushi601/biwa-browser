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

package jp.hazuki.yuzubrowser.browser.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import jp.hazuki.yuzubrowser.core.utility.extensions.density
import kotlin.math.min

/**
 * ページの上に重ねる、触っても反応しない表示用の部品。
 *
 * - めくり操作の目印（いつも）: 指の動きに合わせて端から出てくる丸と矢印。線を越えると色が付く。
 * - 当たり判定（[debugEnabled] のときだけ）: クイックコントロールとフリックの受付範囲、
 *   めくりの線、最後の操作の軌跡と、成立した・しなかった理由。
 *
 * 座標はすべて画面の座標（rawX / rawY）で受け取り、ここで部品の中の座標に直す。
 */
class GestureFeedbackView(context: Context) : View(context) {

    /** フリックの受け付け方 */
    enum class FlickMode { OFF, ANYWHERE, EDGE, PAUSED }

    /** 判定の範囲（px）。左右それぞれ、端からの幅 */
    class Zones(
        val qcLeft: Int = 0,
        val qcRight: Int = 0,
        val flickMode: FlickMode = FlickMode.OFF,
        val flickLeft: Int = 0,
        val flickRight: Int = 0,
        val pageTurn: Boolean = false,
    )

    /** 凡例の文言 */
    class Labels(
        val qc: String,
        val flickAnywhere: String,
        val flickEdge: String,
        val flickOff: String,
        val flickPaused: String,
        val pageTurn: String,
    )

    var debugEnabled = false
        set(value) {
            field = value
            if (!value) result = null
            invalidate()
        }

    var zones = Zones()
        set(value) {
            field = value
            invalidate()
        }

    var labels: Labels? = null

    /** めくっている途中の紙。null なら描かない（入れ替えた古い紙の画像は捨てる） */
    var curl: PageCurl? = null
        set(value) {
            if (field !== value) field?.recycle()
            field = value
            invalidate()
        }

    private class Turn(val toLeft: Boolean, val anchorX: Float, val x: Float, val y: Float,
                       val progress: Float, val threshold: Float)

    private class Result(val x1: Float, val y1: Float, val x2: Float, val y2: Float,
                         val ok: Boolean, val message: String)

    private var turn: Turn? = null
    private var result: Result? = null

    private val dp = context.density
    private val location = IntArray(2)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * dp
        color = COLOR_TURN
        pathEffect = DashPathEffect(floatArrayOf(8 * dp, 6 * dp), 0f)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13 * dp
        color = Color.WHITE
    }
    private val arrow = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** めくりの途中の様子を描く */
    fun showPageTurn(toLeft: Boolean, rawAnchorX: Float, rawX: Float, rawY: Float, progress: Float, threshold: Float) {
        getLocationOnScreen(location)
        turn = Turn(toLeft, rawAnchorX - location[0], rawX - location[0], rawY - location[1], progress, threshold)
        invalidate()
    }

    fun hidePageTurn() {
        if (turn != null) {
            turn = null
            invalidate()
        }
    }

    /** 最後の操作の軌跡と結果を残す（当たり判定を表示しているときだけ） */
    fun showResult(rawX1: Float, rawY1: Float, rawX2: Float, rawY2: Float, ok: Boolean, message: String) {
        if (!debugEnabled) return
        getLocationOnScreen(location)
        val ox = location[0]
        val oy = location[1]
        result = Result(rawX1 - ox, rawY1 - oy, rawX2 - ox, rawY2 - oy, ok, message)
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?) = false

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // 画面から外れたら、めくりの途中の紙の画像を捨てる
        curl = null
        turn = null
    }

    override fun onDraw(canvas: Canvas) {
        curl?.draw(canvas)
        if (debugEnabled) drawZones(canvas)
        turn?.let { drawTurn(canvas, it) }
        if (debugEnabled) {
            result?.let { drawResult(canvas, it) }
            drawLegend(canvas)
        }
    }

    private fun drawZones(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val z = zones
        fill.color = COLOR_QC
        if (z.qcLeft > 0) canvas.drawRect(0f, 0f, z.qcLeft.toFloat(), h, fill)
        if (z.qcRight > 0) canvas.drawRect(w - z.qcRight, 0f, w, h, fill)
        if (z.flickMode == FlickMode.EDGE) {
            fill.color = COLOR_FLICK
            canvas.drawRect(z.qcLeft.toFloat(), 0f, z.flickLeft.toFloat(), h, fill)
            canvas.drawRect(w - z.flickRight, 0f, w - z.qcRight, h, fill)
        }
    }

    private fun drawTurn(canvas: Canvas, t: Turn) {
        if (debugEnabled) {
            // ここまで引いて離すとめくれる、という線
            val lineX = if (t.toLeft) t.anchorX - t.threshold else t.anchorX + t.threshold
            canvas.drawLine(lineX, 0f, lineX, height.toFloat(), dashed)
        }

        // 指が向かう側と反対の端から、引いた分だけ丸が出てくる
        val radius = 22 * dp
        val shown = min(t.progress, 1f) * (radius * 2 + 16 * dp)
        val cx = if (t.toLeft) width + radius - shown else -radius + shown
        val cy = t.y.coerceIn(radius * 2, height - radius * 2)
        val ready = t.progress >= 1f
        fill.color = if (ready) COLOR_TURN else COLOR_TURN_IDLE
        canvas.drawCircle(cx, cy, radius, fill)

        // 矢印は指の動きの向き
        val s = radius * 0.45f
        val dir = if (t.toLeft) -1 else 1
        arrow.reset()
        arrow.moveTo(cx - dir * s * 0.5f, cy - s)
        arrow.lineTo(cx + dir * s * 0.5f, cy)
        arrow.lineTo(cx - dir * s * 0.5f, cy + s)
        line.color = if (ready) Color.WHITE else COLOR_ARROW_IDLE
        line.strokeWidth = 3 * dp
        canvas.drawPath(arrow, line)
    }

    private fun drawResult(canvas: Canvas, r: Result) {
        val color = if (r.ok) COLOR_OK else COLOR_NG
        line.color = color
        line.strokeWidth = 4 * dp
        canvas.drawLine(r.x1, r.y1, r.x2, r.y2, line)
        fill.color = color
        canvas.drawCircle(r.x1, r.y1, 7 * dp, fill)
    }

    private fun drawLegend(canvas: Canvas) {
        val labels = labels ?: return
        val z = zones
        val rows = ArrayList<Pair<Int, String>>(4)
        if (z.qcLeft > 0 || z.qcRight > 0) rows += COLOR_QC_SOLID to labels.qc
        rows += when (z.flickMode) {
            FlickMode.EDGE -> COLOR_FLICK_SOLID to labels.flickEdge
            FlickMode.ANYWHERE -> 0 to labels.flickAnywhere
            FlickMode.PAUSED -> 0 to labels.flickPaused
            FlickMode.OFF -> 0 to labels.flickOff
        }
        if (z.pageTurn) rows += COLOR_TURN to labels.pageTurn
        result?.let { rows += (if (it.ok) COLOR_OK else COLOR_NG) to it.message }

        val pad = 8 * dp
        val box = 10 * dp
        val rowHeight = 20 * dp
        val left = (z.qcLeft.coerceAtLeast(z.flickLeft)) + pad
        var widest = 0f
        for ((_, label) in rows) widest = maxOf(widest, text.measureText(label))
        fill.color = COLOR_LEGEND_BG
        canvas.drawRoundRect(left, pad, left + pad * 3 + box + widest, pad * 2 + rowHeight * rows.size,
                6 * dp, 6 * dp, fill)

        var y = pad * 1.5f
        for ((color, label) in rows) {
            if (color != 0) {
                fill.color = color
                canvas.drawRect(left + pad, y + (rowHeight - box) / 2, left + pad + box, y + (rowHeight + box) / 2, fill)
            }
            canvas.drawText(label, left + pad * 2 + box, y + rowHeight * 0.7f, text)
            y += rowHeight
        }
    }

    private companion object {
        const val COLOR_QC = 0x55FF9800
        const val COLOR_QC_SOLID = 0xFFFF9800.toInt()
        const val COLOR_FLICK = 0x5543A047
        const val COLOR_FLICK_SOLID = 0xFF43A047.toInt()
        const val COLOR_TURN = 0xFF2F80ED.toInt()
        const val COLOR_TURN_IDLE = 0xE6EEEEEE.toInt()
        const val COLOR_ARROW_IDLE = 0xFF616161.toInt()
        const val COLOR_OK = 0xFF43A047.toInt()
        const val COLOR_NG = 0xFFE53935.toInt()
        const val COLOR_LEGEND_BG = 0xB3000000.toInt()
    }
}
