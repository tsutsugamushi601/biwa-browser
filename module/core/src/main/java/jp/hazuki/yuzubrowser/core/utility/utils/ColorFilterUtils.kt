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

package jp.hazuki.yuzubrowser.core.utility.utils

import kotlin.math.ln
import kotlin.math.pow

object ColorFilterUtils {

    @JvmStatic
    fun colorTemperatureToMatrix(kelvin: Int, brightness: Int): FloatArray {
        val rgb = colorTemperatureToRGB(kelvin)
        val bright = brightness / 100f / 255f

        return floatArrayOf(
            rgb[0] * bright, 0f, 0f, 0f, 0f,
            0f, rgb[1] * bright, 0f, 0f, 0f,
            0f, 0f, rgb[2] * bright, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    @JvmStatic
    fun colorTemperatureToRGB(kelvin: Int): IntArray {
        require(kelvin in 1000..40000)
        val temp = kelvin / 100.0

        val red: Int
        val green: Int
        val blue: Int
        if (temp <= 66) {
            red = 255
            green = (99.4708025861 * ln(temp) - 161.1195681661 + 0.5).toInt()
            blue = if (temp <= 19) 0 else (138.5177312231 * ln(temp - 10) - 305.0447927307 + 0.5).toInt()
        } else {
            red = (329.698727446 * (temp - 60).pow(-0.1332047592) + 0.5).toInt()
            green = (288.1221695283 * (temp - 60).pow(-0.0755148492)).toInt()
            blue = 255
        }

        return intArrayOf(red.coerceIn(0, 255), green.coerceIn(0, 255), blue.coerceIn(0, 255))
    }
}
