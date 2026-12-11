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

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import org.biwa.core.ffi.BiwaRustCore
import java.io.File
import java.util.Locale

/**
 * Rust コアをアプリで1つだけ作って配る。
 *
 * 初回の [get] で、証明書検証の準備 → BiwaRustCore の初期化を行う（数十ミリ秒。メインスレッドでも動くが、
 * できれば裏のスレッドで先に呼んでおく）。
 */
object BiwaCore {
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
        // 広告ブロックが「よそのサイトか」を見分ける一覧。コア（広告ブロックの Engine）を作る前に渡す
        FastAdblock.loadPublicSuffixes(app)
        val dataDir = File(app.noBackupFilesDir, "biwa_core")
        val cacheDir = File(app.cacheDir, "biwa_core")
        val created = BiwaRustCore(dataDir.absolutePath, cacheDir.absolutePath)
        sendUiLocale(app, created)
        // 端末の言語が変わったら送り直す（アプリの言語設定を変えたときは再起動で読み直される）
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                runCatching { sendUiLocale(app, created) }
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
        return created
    }

    /**
     * Rust コアが画面に出す文の訳（languages の strings_core.xml）と、AI に答えさせる言語の名前を渡す。
     * 言語の名前は AI が読むので英語で書く（例: "Spanish (es-ES)"）。
     */
    private fun sendUiLocale(app: Context, core: BiwaRustCore) {
        val res = app.resources
        val locale = res.configuration.locales[0] ?: Locale.getDefault()
        val messages = CoreMessages.IDS.associate { (key, id) -> key to res.getString(id) }
        core.setUiLocale(languageName(locale), messages)
    }

    private fun languageName(locale: Locale): String {
        val name = locale.getDisplayName(Locale.ENGLISH).ifEmpty { "English" }
        val tag = locale.toLanguageTag()
        return if (tag.isEmpty() || tag == "und") name else "$name ($tag)"
    }
}
