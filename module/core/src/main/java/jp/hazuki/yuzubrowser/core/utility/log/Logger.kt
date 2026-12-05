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

package jp.hazuki.yuzubrowser.core.utility.log

import android.util.Log
import java.net.URISyntaxException

object Logger {
    @JvmField
    var isDebug = true

    private fun concat(msg: Array<out Any?>): String = buildString {
        for (m in msg) {
            if (m != null) append(m.toString())
        }
    }

    @JvmStatic
    fun d(tag: String?, vararg msg: Any?) {
        if (isDebug) {
            Log.d(tag, concat(msg))
        }
    }

    @JvmStatic
    fun d(tag: String?, msg: String?) {
        if (isDebug) {
            Log.d(tag, msg!!)
        }
    }

    @JvmStatic
    fun d(tag: String?, msg: Any?) {
        if (isDebug) {
            Log.d(tag, msg.toString())
        }
    }

    @JvmStatic
    fun i(tag: String?, msg: String?) {
        if (isDebug) {
            Log.d(tag, msg!!)
        }
    }

    @JvmStatic
    fun w(tag: String?, msg: String?) {
        if (isDebug) {
            Log.w(tag, msg!!)
        }
    }

    @JvmStatic
    fun w(tag: String?, vararg msg: Any?) {
        if (isDebug) {
            Log.w(tag, concat(msg))
        }
    }

    @JvmStatic
    fun w(tag: String?, e: Exception?, vararg msg: Any?) {
        if (isDebug) {
            Log.w(tag, concat(msg), e)
        }
    }

    @JvmStatic
    fun e(tag: String?, msg: String?) {
        if (isDebug) {
            Log.e(tag, msg!!)
        }
    }

    @JvmStatic
    fun e(tag: String?, s: String?, e: URISyntaxException?) {
        if (isDebug) {
            Log.d(tag, s, e)
        }
    }
}
