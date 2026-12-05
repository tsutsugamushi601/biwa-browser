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

object FontUtils {
    private const val SIZE_XXLARGE = 28
    private const val SIZE_XLARGE = 22
    private const val SIZE_LARGE = 20
    private const val SIZE_MEDIUM = 16
    private const val SIZE_SMALL = 14
    private const val SIZE_XSMALL = 10
    private const val SIZE_XXSMALL = 8

    @JvmStatic
    fun getTextSize(size: Int): Int = when {
        size < 0 -> -1
        size == 0 -> SIZE_XXSMALL
        size == 1 -> SIZE_XSMALL
        size == 2 -> SIZE_SMALL
        size == 3 -> SIZE_MEDIUM
        size == 4 -> SIZE_LARGE
        size == 5 -> SIZE_XLARGE
        size == 6 -> SIZE_XXLARGE
        else -> SIZE_MEDIUM
    }

    @JvmStatic
    fun getSmallerTextSize(size: Int): Int = if (size <= 0) getTextSize(size) else getTextSize(size - 1)
}
