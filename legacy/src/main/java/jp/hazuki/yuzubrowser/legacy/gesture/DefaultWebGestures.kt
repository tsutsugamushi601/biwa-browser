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

package jp.hazuki.yuzubrowser.legacy.gesture

import android.content.Context
import android.gesture.Gesture
import android.gesture.GesturePoint
import android.gesture.GestureStroke
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * はじめから入れておく Web ジェスチャー（画面に一筆書きして操作する）。
 *
 * マウスジェスチャーでよく使われる形に合わせる。まっすぐ縦の線はスクロールと見分けられない
 * （GestureOverlayView が縦に細長い線をジェスチャーとして扱わない）ので、縦だけの形は使わない。
 *
 * - ← 戻る / → 進む
 * - ↓→（L の字）タブを閉じる / ↓← 閉じたタブを戻す
 * - ↑→ 新しいタブ
 * - 時計回りの円 再読込
 *
 * 判定（GestureLibrary）は形の縦横比の違いに弱い（L の字が 3:1 になると基準の点数を下回る）ので、
 * L の字と円は縦長・横長の見本も同じ操作に入れておく。
 */
object DefaultWebGestures {

    /** 形を描く枠の大きさ（px）と、点を置く間隔。認識は大きさによらないので、手で描いたときと同じくらいにしておく */
    private const val SIZE = 400f
    private const val STEP = 8f

    /**
     * 1つの形と操作。[variants] は見本（1つ目が基本の形。一覧にはこれが出る）。
     * 見本は 0〜1 の座標（左上が 0,0）で、描く順に並べた折れ線の角。
     */
    class Shape internal constructor(
        /** 一覧や試験の報告に出す、形を表す記号 */
        val label: String,
        val actionId: Int,
        private val variants: List<List<Pair<Float, Float>>>,
    ) {
        fun gestures(): List<Gesture> = variants.map(::gesture)

        fun action() = Action(SingleAction.makeInstance(actionId))

        /** 折れ線を細かい点に分けて、指で描いたのと同じ形のジェスチャーにする */
        private fun gesture(corners: List<Pair<Float, Float>>): Gesture {
            val points = ArrayList<GesturePoint>()
            var time = 0L
            fun add(x: Float, y: Float) {
                points += GesturePoint(x * SIZE, y * SIZE, time)
                time += 10
            }
            add(corners[0].first, corners[0].second)
            for (i in 1 until corners.size) {
                val (x0, y0) = corners[i - 1]
                val (x1, y1) = corners[i]
                val n = max(1, (hypot(x1 - x0, y1 - y0) * SIZE / STEP).toInt())
                for (k in 1..n) add(x0 + (x1 - x0) * k / n, y0 + (y1 - y0) * k / n)
            }
            return Gesture().apply { addStroke(GestureStroke(points)) }
        }
    }

    /**
     * L の字の見本3つ（ふつう・縦長・横長）。[dx] は横の向き（右 1 / 左 -1）、[dy] は縦の向き（下 1 / 上 -1）。
     * 縦横比が 1:3〜3:1 の L の字を拾える。
     */
    private fun lShapes(dx: Float, dy: Float): List<List<Pair<Float, Float>>> =
        listOf(0.8f to 0.7f, 1.0f to 0.45f, 0.45f to 0.8f).map { (down, across) ->
            val x = 0.5f - dx * across / 2
            val y = 0.5f - dy * down / 2
            listOf(x to y, x to y + dy * down, x + dx * across to y + dy * down)
        }

    /** 上から時計回りに、少しだけ閉じきらない円（[rx] [ry] は横・縦の半径。つぶれた円の見本にも使う） */
    private fun clockwiseCircle(rx: Double, ry: Double): List<Pair<Float, Float>> = (0..40).map { i ->
        val a = -PI / 2 + 2 * PI * 0.95 * i / 40
        (0.5 + rx * cos(a)).toFloat() to (0.5 + ry * sin(a)).toFloat()
    }

    val SHAPES = listOf(
        Shape("←", SingleAction.GO_BACK, listOf(listOf(0.9f to 0.5f, 0.1f to 0.5f))),
        Shape("→", SingleAction.GO_FORWARD, listOf(listOf(0.1f to 0.5f, 0.9f to 0.5f))),
        Shape("↓→", SingleAction.CLOSE_TAB, lShapes(1f, 1f)),
        Shape("↓←", SingleAction.RESTORE_TAB, lShapes(-1f, 1f)),
        Shape("↑→", SingleAction.NEW_TAB, lShapes(1f, -1f)),
        Shape("○", SingleAction.WEB_RELOAD, listOf(clockwiseCircle(0.4, 0.4), clockwiseCircle(0.45, 0.28), clockwiseCircle(0.28, 0.45))),
    )

    /** 記録がまだ何も無いとき（初めて使うとき）に入れる。消したあとには入れ直さない */
    internal fun seed(manager: GestureManager) {
        SHAPES.forEach { manager.add(it.gestures(), it.action()) }
    }

    /**
     * おすすめの形を入れ直す（「ジェスチャー重視」の構成を選んだとき）。
     * 同じような形の登録は先に消すので二重にならない。それ以外の、自分で足した形には触れない。
     */
    fun install(context: Context) {
        val manager = GestureManager.getInstance(context.applicationContext, GestureManager.GESTURE_TYPE_WEB)
        val gestures = SHAPES.map { it.gestures() }
        // 先に全部消してから足す（足した直後のおすすめどうしを消し合わないように）
        gestures.flatten().forEach { manager.removeSimilar(it) }
        SHAPES.zip(gestures).forEach { (shape, g) -> manager.add(g, shape.action()) }
    }
}
