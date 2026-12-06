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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.webkit.WebView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 写し取ったページの画像を、紙が丸まるようにめくって描く。
 *
 * 折り目は少し斜めで、角からめくれ上がる。折り目から先は半径 [radius] の筒に巻き付くように
 * 手前へ持ち上がり、筒を越えた分は裏返って折り目の手前に重なる（本のページをめくったときの形）。
 *
 * 計算はいつも「右下の角から左へめくる」形で行い、右めくり・上の角からのめくりは、
 * 写すときと描くときの両方で上下左右を入れ替えて同じ形にする（重なりの順番が正しくなるように）。
 */
class PageCurl private constructor(
    private val bitmap: Bitmap,
    private val left: Float,
    private val top: Float,
    private val width: Float,
    private val height: Float,
    private val mirrorX: Boolean,
    private val mirrorY: Boolean,
    density: Float,
) {
    /** めくれた長さ（px）。いちばん先にめくれる角から、折り目までを、めくる向きに測る。0 で平ら */
    var curlLength = 0f

    /** 丸まりの半径（px） */
    var radius = max(width * 0.07f, 20 * density)

    /** 初めの半径。めくり切るときに少しずつゆるめる基準 */
    val baseRadius = radius

    // めくる向き（右下へ少し傾けた向き）。めくれが進むほど傾きが浅くなり、まっすぐに戻っていく
    private var tilt = TILT
    private var ux = cos(TILT)
    private var uy = sin(TILT)

    /** めくる向きに測った、ページのいちばん奥の角（右下）までの長さ */
    private var farthest = width * ux + height * uy

    /** ページが最後までめくれて画面から消えるまでの長さ（そのころには傾きはなくなっている） */
    val fullLength: Float
        get() = width + PI.toFloat() * baseRadius * 1.6f

    /** めくれた長さに合わせて傾きを決める。角を持ち上げたあと、ページはまっすぐになりながら返る */
    private fun updateTilt() {
        val t = (curlLength / (width * STRAIGHTEN_AT)).coerceIn(0f, 1f)
        tilt = TILT * (1f - t * t * (3f - 2f * t))
        ux = cos(tilt)
        uy = sin(tilt)
        farthest = width * ux + height * uy
    }

    private val verts = FloatArray((MESH_W + 1) * (MESH_H + 1) * 2)
    private val colors = IntArray((MESH_W + 1) * (MESH_H + 1))
    private val meshPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowWidth = 24 * density
    private val shadowHidden = 6 * density
    private val point = FloatArray(3)
    private val backPath = Path()

    fun recycle() {
        bitmap.recycle()
    }

    fun draw(canvas: Canvas) {
        updateTilt()
        val fold = farthest - curlLength
        val r = radius

        canvas.save()
        canvas.translate(left, top)
        canvas.clipRect(0f, 0f, width, height)
        canvas.scale(if (mirrorX) -1f else 1f, if (mirrorY) -1f else 1f, width / 2f, height / 2f)

        // めくれて見えてくる下の面
        fill.shader = null
        fill.color = COLOR_UNDER
        canvas.drawRect(0f, 0f, width, height, fill)

        // 持ち上がった紙が下の面に落とす影（筒のいちばん外側から先）
        val outer = if (curlLength >= PI.toFloat() * r / 2) fold + r else fold + r * sin(curlLength / r)
        drawShadow(canvas, outer)

        // 紙そのもの
        var k = 0
        for (row in 0..MESH_H) {
            val y0 = height * row / MESH_H
            for (col in 0..MESH_W) {
                map(width * col / MESH_W, y0, fold, r)
                verts[k * 2] = point[0]
                verts[k * 2 + 1] = point[1]
                val g = (point[2].coerceIn(0f, 1f) * 255).roundToInt()
                colors[k] = Color.rgb(g, g, g)
                k++
            }
        }
        canvas.drawBitmapMesh(bitmap, MESH_W, MESH_H, verts, 0, colors, 0, meshPaint)

        // 裏を向いた紙は白っぽく、文字がうっすら透けて見える
        if (buildBackPath(fold, r)) {
            fill.color = COLOR_BACK_WASH
            canvas.drawPath(backPath, fill)
        }
        canvas.restore()
    }

    /**
     * 平らなページ上の点 (x, y) が、めくったあとにどこへ来るかを [point] に入れる
     * （[0] = x, [1] = y, [2] = 明るさ）。
     */
    private fun map(x: Float, y: Float, fold: Float, r: Float) {
        val s = x * ux + y * uy // めくる向きに測った位置
        val d = s - fold        // 折り目から紙の上を測った長さ
        val newS: Float
        val z: Float
        val shade: Float
        when {
            d <= 0f -> {
                newS = s
                z = 0f
                shade = 1f
            }
            d < PI.toFloat() * r -> {
                // 筒に巻き付く。表は外へ向くほど暗く、裏は少し暗い
                val a = d / r
                newS = fold + r * sin(a)
                z = r * (1 - cos(a))
                shade = if (a < PI.toFloat() / 2) 1f - 0.35f * sin(a) else 0.8f - 0.12f * cos(a)
            }
            else -> {
                // 裏返って折り目の手前に重なる
                newS = fold - (d - PI.toFloat() * r)
                z = 2 * r
                shade = 0.92f
            }
        }
        val move = newS - s
        // 手前に来た分だけ、ほんの少しだけ大きく見せる（迫りすぎない程度）
        val grow = 1f + z * PERSPECTIVE / max(width, 1f)
        val halfH = height / 2
        point[0] = x + move * ux
        point[1] = halfH + (y + move * uy - halfH) * grow
        point[2] = shade
    }

    /** 影。めくる向きに、from から先へ薄くなる帯 */
    private fun drawShadow(canvas: Canvas, from: Float) {
        canvas.save()
        canvas.rotate(Math.toDegrees(tilt.toDouble()).toFloat())
        val reach = width + height
        // 影の始まりは紙の下にもぐらせて、紙のふちに沿った硬い線が見えないようにする。
        // 薄くなり方もなめらかにする
        val start = from - shadowHidden
        val end = from + shadowWidth
        val a = shadowHidden / (end - start)
        fill.shader = LinearGradient(start, 0f, end, 0f,
                intArrayOf(COLOR_SHADOW, COLOR_SHADOW, COLOR_SHADOW_MID, Color.TRANSPARENT),
                floatArrayOf(0f, a, a + (1f - a) * 0.4f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(start, -reach, end, reach, fill)
        fill.shader = null
        canvas.restore()
    }

    /**
     * 裏を向いた紙の形（折り目から 1/4 周より先の部分を、めくったあとの位置へ写した形）を [backPath] に作る。
     * 裏を向いた部分がなければ false。
     */
    private fun buildBackPath(fold: Float, r: Float): Boolean {
        val limit = fold + PI.toFloat() * r / 2
        // ページの四角から、めくる向きに limit より先の部分だけを切り出す
        val corners = floatArrayOf(0f, 0f, width, 0f, width, height, 0f, height)
        val poly = ArrayList<Float>(12)
        for (i in 0 until 4) {
            val ax = corners[i * 2]
            val ay = corners[i * 2 + 1]
            val bx = corners[(i * 2 + 2) % 8]
            val by = corners[(i * 2 + 3) % 8]
            val sa = ax * ux + ay * uy - limit
            val sb = bx * ux + by * uy - limit
            if (sa > 0) {
                poly += ax
                poly += ay
            }
            if ((sa > 0) != (sb > 0)) {
                val t = sa / (sa - sb)
                poly += ax + (bx - ax) * t
                poly += ay + (by - ay) * t
            }
        }
        if (poly.size < 6) return false

        // 辺を細かく分けて写すと、筒に巻き付いた所も丸く写る
        backPath.rewind()
        val n = poly.size / 2
        for (i in 0 until n) {
            val ax = poly[i * 2]
            val ay = poly[i * 2 + 1]
            val bx = poly[(i * 2 + 2) % poly.size]
            val by = poly[(i * 2 + 3) % poly.size]
            for (step in 0 until EDGE_STEPS) {
                val t = step.toFloat() / EDGE_STEPS
                map(ax + (bx - ax) * t, ay + (by - ay) * t, fold, r)
                if (i == 0 && step == 0) backPath.moveTo(point[0], point[1]) else backPath.lineTo(point[0], point[1])
            }
        }
        backPath.close()
        return true
    }

    companion object {
        // 斜めの折り目でも陰影と輪郭が段々にならないよう、細かく分ける
        private const val MESH_W = 64
        private const val MESH_H = 56
        private const val EDGE_STEPS = 12

        /** 折り目の傾き（ラジアン）。角からめくれ上がる */
        private const val TILT = 0.21f

        /** ページ幅のこの割合までめくれたところで、傾きがなくなる */
        private const val STRAIGHTEN_AT = 0.6f

        /** 紙が持ち上がったときに大きく見える度合い（ページ幅に対して） */
        private const val PERSPECTIVE = 0.12f

        private const val COLOR_UNDER = 0xFFE9E9E9.toInt()
        private const val COLOR_BACK_WASH = 0x99FAFAFA.toInt()
        private const val COLOR_SHADOW = 0x40000000
        private const val COLOR_SHADOW_MID = 0x14000000

        /**
         * いま見えているページを、半分の大きさで写し取る。写せないときは null。
         *
         * @param toLeft 指を左へ動かしてめくる（右の辺がめくれ上がる）
         * @param fromTop 上の角からめくる（指がページの上半分にある）
         */
        fun capture(page: View, webView: WebView, toLeft: Boolean, fromTop: Boolean, density: Float): PageCurl? {
            val w = page.width
            val h = page.height
            if (w <= 0 || h <= 0 || webView.width <= 0 || webView.height <= 0) return null
            val scale = 0.5f
            val bitmap = try {
                Bitmap.createBitmap((w * scale).roundToInt(), (h * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            } catch (e: OutOfMemoryError) {
                return null
            }
            val mirrorX = !toLeft
            val canvas = Canvas(bitmap)
            // 描くときに入れ替えるので、写すときも同じように入れ替えておく
            canvas.scale(if (mirrorX) -1f else 1f, if (fromTop) -1f else 1f, bitmap.width / 2f, bitmap.height / 2f)
            canvas.scale(scale, scale)
            canvas.drawColor(Color.WHITE)
            canvas.translate(-webView.scrollX.toFloat(), -webView.scrollY.toFloat())
            webView.draw(canvas)
            return PageCurl(bitmap, page.x, page.y, w.toFloat(), h.toFloat(), mirrorX, fromTop, density)
        }
    }
}
