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

/**
 * 広告ブロックの判定の近道（手書きの JNI。Rust 側は biwa-ffi/src/bridge/adblock.rs）。
 *
 * 通信のたびに呼ばれるので、UniFFI を通すと受け渡しの手間が判定そのものの何倍もかかる。
 * ここでは「止めるか」だけをビットの数字で受け取り、詳しい情報（置き換えの中身・一致したフィルタ）が
 * 要るときだけ呼び出し側が UniFFI の `checkNetworkRequest` を使う。
 * 使う前に [BiwaCore.get] でコアを作っておくこと（作る前は [UNAVAILABLE] が返る）。
 * ビットの意味は Rust の `biwa-ffi/src/adblock.rs` の `fast` と揃える。
 */
object FastAdblock {
    const val BLOCKED = 1
    const val MINING_BLOCKED = 1 shl 1
    const val HAS_REDIRECT = 1 shl 2
    const val IS_IMAGE = 1 shl 3

    /** 使えない（コアがまだ無い・文字を読めない）。コアの `checkNetworkRequest` に切り替える。 */
    const val UNAVAILABLE = -1

    init {
        System.loadLibrary("biwa_core")
    }

    /** 通信1件を調べてビットを返す。どのスレッドからでも呼べる。例外は投げない。 */
    @JvmStatic
    external fun check(
        url: String,
        sourceUrl: String,
        requestType: String?,
        secFetchDest: String?,
        accept: String?,
        isMainFrame: Boolean,
        checkMining: Boolean,
    ): Int

    /**
     * ページに現れた class・id から隠すセレクタを引く。名前はそれぞれ改行で区切った1本の文字で渡し、
     * 答えも改行区切り（無ければ空）。使えないときは null（コアの `resolveDynamicSelectors` に切り替える）。
     */
    @JvmStatic
    external fun hiddenSelectors(classes: String, ids: String, exceptions: String): String?

    /** 登録できるドメインの一覧（OkHttp の PublicSuffixDatabase の中身）を渡す。読めた規則の数（だめなら -1）。 */
    @JvmStatic
    external fun setPublicSuffixes(data: ByteArray): Int

    /** OkHttp 5 の Android 版はアプリの assets に縮めずに置く。 */
    private const val SUFFIX_ASSET = "PublicSuffixDatabase.list"

    /** OkHttp 4 までは jar の中に gzip で置いていた（中身の形は同じ）。 */
    private const val SUFFIX_RESOURCE_V4 = "okhttp3/internal/publicsuffix/publicsuffixes.gz"

    /**
     * アプリに入っている OkHttp の一覧を読んで Rust に渡す（Rust の .so に同じ一覧を持たないため）。
     * コアを作る前に1回。読めなくても広告ブロックは動く（よそのサイトの見分けが粗くなるだけ）。
     */
    @JvmStatic
    fun loadPublicSuffixes(context: Context): Int = try {
        val data = readSuffixAsset(context)
            ?: FastAdblock::class.java.classLoader?.getResourceAsStream(SUFFIX_RESOURCE_V4)
                ?.let { s -> java.util.zip.GZIPInputStream(s).use { it.readBytes() } }
        if (data == null) {
            Log.w(TAG, "public suffix list missing")
            -1
        } else {
            setPublicSuffixes(data).also { Log.i(TAG, "public suffix rules: $it") }
        }
    } catch (e: java.io.IOException) {
        Log.w(TAG, "public suffix list unreadable", e)
        -1
    }

    private fun readSuffixAsset(context: Context): ByteArray? = try {
        context.assets.open(SUFFIX_ASSET).use { it.readBytes() }
    } catch (_: java.io.FileNotFoundException) {
        null
    }

    private const val TAG = "FastAdblock"
}
