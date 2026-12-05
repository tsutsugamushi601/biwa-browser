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

import kotlin.math.sign

object MathUtils {
    @JvmStatic
    fun equalsSign(a: Int, b: Int): Boolean = a.sign == b.sign

    @JvmStatic
    fun equalsSign(a: Long, b: Long): Boolean = a.sign == b.sign

    @JvmStatic
    fun equalsSign(a: Float, b: Float): Boolean = Math.signum(a) == Math.signum(b)

    @JvmStatic
    fun equalsSign(a: Double, b: Double): Boolean = Math.signum(a) == Math.signum(b)
}
