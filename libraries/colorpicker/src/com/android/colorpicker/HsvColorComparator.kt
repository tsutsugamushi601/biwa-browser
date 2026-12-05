/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.colorpicker

import android.graphics.Color

/**
 * A color comparator which compares based on hue, saturation, and value.
 */
class HsvColorComparator : Comparator<Int> {

    override fun compare(lhs: Int, rhs: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(lhs, hsv)
        val hsv2 = FloatArray(3)
        Color.colorToHSV(rhs, hsv2)

        // hue → saturation → value の順に、大きい方を先にする
        for (i in 0..2) {
            if (hsv[i] < hsv2[i]) return 1
            if (hsv[i] > hsv2[i]) return -1
        }
        return 0
    }
}
