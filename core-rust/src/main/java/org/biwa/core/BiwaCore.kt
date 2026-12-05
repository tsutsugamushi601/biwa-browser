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


package org.biwa.core

import android.content.Context
import android.util.Log
import org.biwa.core.ffi.BiwaRustCore
import org.biwa.core.ffi.NativeLogSink
import java.io.File

/**
 * Rust コアをアプリで1つだけ作って配る。
 *
 * 初回の [get] で、証明書検証の準備 → BiwaRustCore の初期化を行う（数十ミリ秒。メインスレッドでも動くが、
 * できれば裏のスレッドで先に呼んでおく）。
 */
object BiwaCore {
    private const val TAG = "BiwaCore"

    /** 作り済みならそれを、まだなら null（ここでは作らない）。 */
    @JvmStatic
    fun peek(): BiwaRustCore? = core

    @Volatile
    private var core: BiwaRustCore? = null

    @JvmStatic
    fun get(context: Context): BiwaRustCore {
        core?.let { return it }
        return synchronized(this) {
            core ?: create(context.applicationContext).also { core = it }
        }
    }

    private fun create(app: Context): BiwaRustCore {
        BiwaNative.initPlatformVerifier(app)
        val dataDir = File(app.noBackupFilesDir, "biwa_core")
        val cacheDir = File(app.cacheDir, "biwa_core")
        return BiwaRustCore(dataDir.absolutePath, cacheDir.absolutePath, LogcatSink)
    }

    /** Rust のログを logcat へ。 */
    private object LogcatSink : NativeLogSink {
        override fun onLog(level: String, target: String, message: String) {
            val priority = when (level) {
                "ERROR" -> Log.ERROR
                "WARN" -> Log.WARN
                "INFO" -> Log.INFO
                "DEBUG" -> Log.DEBUG
                else -> Log.VERBOSE
            }
            if (Log.isLoggable(TAG, priority) || priority >= Log.INFO) {
                Log.println(priority, TAG, "[$target] $message")
            }
        }
    }
}
