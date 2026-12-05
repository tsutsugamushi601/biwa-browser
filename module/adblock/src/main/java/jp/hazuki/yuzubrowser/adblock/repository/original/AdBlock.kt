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

package jp.hazuki.yuzubrowser.adblock.repository.original

import org.biwa.core.ffi.adblockDecodeLines
import java.io.Serializable

data class AdBlock(var id: Int, var match: String, var isEnable: Boolean) : Serializable {

    constructor(match: String) : this(-1, match, true)

    override fun equals(other: Any?): Boolean = this === other || other is AdBlock && id == other.id

    companion object {
        /**
         * 読み込んだ文字を1行1件にする（hosts の `127.0.0.1` / `0.0.0.0` は `h` に。読み方は Rust コア）。
         * @param skipComments `#` か `//` で始まる行を捨てる
         */
        @JvmStatic
        fun decode(text: String, skipComments: Boolean): List<AdBlock> =
            adblockDecodeLines(text, skipComments).map(::AdBlock)
    }
}
