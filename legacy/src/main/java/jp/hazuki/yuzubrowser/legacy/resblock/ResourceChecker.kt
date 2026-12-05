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

package jp.hazuki.yuzubrowser.legacy.resblock

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import com.squareup.moshi.JsonReader
import jp.hazuki.yuzubrowser.legacy.resblock.checker.NormalChecker
import jp.hazuki.yuzubrowser.legacy.utils.matcher.AbstractPatternChecker
import java.io.IOException

abstract class ResourceChecker : AbstractPatternChecker<ResourceData> {

    protected constructor(data: ResourceData?) : super(data)

    @Throws(IOException::class)
    protected constructor(reader: JsonReader) : super(ResourceData.newInstance(reader))

    abstract fun check(url: Uri): Int

    fun getResource(context: Context): WebResourceResponse? {
        return action.getResource(context)
    }

    companion object {
        const val NORMAL_CHECKER = 0

        const val SHOULD_RUN = 0
        const val SHOULD_BREAK = 1
        const val SHOULD_CONTINUE = 2

        @JvmStatic
        @Throws(IOException::class)
        fun newInstance(reader: JsonReader): ResourceChecker? {
            if (reader.peek() != JsonReader.Token.NUMBER) return null
            return when (reader.nextInt()) {
                NORMAL_CHECKER -> NormalChecker(reader)
                else -> null
            }
        }
    }
}
