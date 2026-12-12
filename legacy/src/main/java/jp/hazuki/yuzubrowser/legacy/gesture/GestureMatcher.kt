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

import android.gesture.Gesture
import android.gesture.GestureLibrary
import android.gesture.GestureUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 一筆書きの形の点数を出す（Android の GestureLibrary.recognize と同じ計算。既定の
 * SEQUENCE_SENSITIVE・ORIENTATION_SENSITIVE の場合）。
 *
 * Android の計算は、描いた線が見本とほとんど同じだと、丸めの誤差で acos に 1 より少し大きい値を渡して
 * NaN になり、その見本との一致を捨ててしまう（はじめから入れた見本そのものや、機械で描いたまっすぐな線が
 * 読めなくなる）。ここでは値を -1〜1 に収めてから acos するので、ぴったり同じ形は最高点になる。
 */
internal object GestureMatcher {

    class Prediction(val name: String, val score: Double)

    private const val SAMPLES = 16
    private val ORIENTATIONS = floatArrayOf(
        0f, (PI / 4).toFloat(), (PI / 2).toFloat(), (PI * 3 / 4).toFloat(), PI.toFloat(),
        -0f, (-PI / 4).toFloat(), (-PI / 2).toFloat(), (-PI * 3 / 4).toFloat(), (-PI).toFloat(),
    )

    /** 点数の高い順。見本をいくつも持つ形は、いちばん近い見本の点数 */
    fun recognize(library: GestureLibrary, gesture: Gesture?): List<Prediction> {
        val v = gesture?.let(::vector) ?: return emptyList()
        val out = ArrayList<Prediction>()
        for (name in library.gestureEntries) {
            var best = 0.0
            for (sample in library.getGestures(name).orEmpty()) {
                val s = vector(sample) ?: continue
                val d = distance(s, v)
                val score = if (d == 0.0) Double.MAX_VALUE else 1 / d
                if (score > best) best = score
            }
            if (best > 0) out += Prediction(name, best)
        }
        out.sortByDescending { it.score }
        return out
    }

    /** 1本目の線を 16 点に分け、重心へ寄せ、向きを 45° 刻みにそろえて、長さ 1 にした並び */
    private fun vector(gesture: Gesture): FloatArray? {
        val stroke = gesture.strokes.firstOrNull() ?: return null
        val pts = GestureUtils.temporalSampling(stroke, SAMPLES)
        // 重心（GestureUtils.computeCentroid は外から呼べない）
        var cx = 0f
        var cy = 0f
        for (i in pts.indices step 2) {
            cx += pts[i]
            cy += pts[i + 1]
        }
        val c = floatArrayOf(cx * 2 / pts.size, cy * 2 / pts.size)
        val orientation = atan2(pts[1] - c[1], pts[0] - c[0])
        var adjustment = -orientation
        for (o in ORIENTATIONS) {
            val delta = o - orientation
            if (abs(delta) < abs(adjustment)) adjustment = delta
        }
        val cosA = cos(adjustment)
        val sinA = sin(adjustment)
        var sum = 0f
        for (i in pts.indices step 2) {
            val x = pts[i] - c[0]
            val y = pts[i + 1] - c[1]
            pts[i] = x * cosA - y * sinA
            pts[i + 1] = x * sinA + y * cosA
            sum += pts[i] * pts[i] + pts[i + 1] * pts[i + 1]
        }
        val len = sqrt(sum)
        if (len == 0f) return null
        for (i in pts.indices) pts[i] /= len
        return pts
    }

    /** 回して重ねたときの、いちばん小さい角度の差（0 で同じ形） */
    private fun distance(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size) return PI / 2
        var dot = 0.0
        var cross = 0.0
        for (i in a.indices step 2) {
            dot += a[i] * b[i] + a[i + 1] * b[i + 1]
            cross += a[i] * b[i + 1] - a[i + 1] * b[i]
        }
        if (dot == 0.0) return PI / 2
        val tan = cross / dot
        val angle = atan(tan)
        val c = cos(angle)
        return acos((dot * c + cross * c * tan).coerceIn(-1.0, 1.0))
    }
}
