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

/**
 * 広告ブロックの判定の近道（JNI で Rust を直接呼ぶ。UniFFI の JNA を通さない）。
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

    /** 使えない（コアがまだ無い・文字を読めない）。UniFFI の判定に切り替える。 */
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
     * 答えも改行区切り（無ければ空）。使えないときは null（UniFFI の `resolveDynamicSelectors` に切り替える）。
     */
    @JvmStatic
    external fun hiddenSelectors(classes: String, ids: String, exceptions: String): String?
}
