/*
 * Copyright (C) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.utils

object HtmlUtils {
    @JvmStatic
    fun sanitize(str: String): String {
        var index = indexOfMeta(str, 0)
        if (index < 0) return str

        val sb = StringBuilder(str.length)
        var offset = 0
        do {
            sb.append(str, offset, index)
            when (str[index]) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
            }
            offset = index + 1
            index = indexOfMeta(str, offset)
        } while (0 <= index)
        sb.append(str, offset, str.length)
        return sb.toString()
    }

    private fun indexOfMeta(str: String, offset: Int): Int {
        for (i in offset until str.length) {
            when (str[i]) {
                '&', '<', '>', '"', '\'' -> return i
            }
        }
        return -1
    }
}
