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

package jp.hazuki.yuzubrowser.legacy.utils.matcher

import android.content.Context
import com.squareup.moshi.JsonWriter
import java.io.IOException
import java.io.Serializable

abstract class AbstractPatternChecker<T : AbstractPatternAction> protected constructor(
    pattern_action: T?,
) : Serializable {

    // The action is null when the saved data could not be read; Java let that through, so this does too.
    private val mPatternAction: T = uncheckedNullable(pattern_action)

    val action: T
        get() = mPatternAction

    abstract fun getTitle(context: Context): String?

    abstract fun isEnable(): Boolean

    abstract fun setEnable(enable: Boolean)

    open fun getActionTitle(context: Context): String? {
        return mPatternAction.getTitle(context)
    }

    @Throws(IOException::class)
    abstract fun write(writer: JsonWriter): Boolean
}

/** Returns [value] as [T] without a null check, the way a Java field assignment would. */
@Suppress("UNCHECKED_CAST")
internal fun <T> uncheckedNullable(value: Any?): T = value as T
