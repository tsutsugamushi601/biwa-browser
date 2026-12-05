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

package jp.hazuki.yuzubrowser.ui.extensions

import android.net.Uri
import android.text.TextPaint
import org.biwa.core.ffi.urlForDisplay
import org.biwa.core.ffi.urlHostForDisplay
import org.biwa.core.ffi.urlToAscii

// URL の表示用の戻し方・保存用の直し方は Rust コア（biwa-url）。なりすましに使われやすい
// 国際化ドメインは xn-- のまま出し、%XX を戻すと制御文字・向きを変える文字になる部分は戻さない。

/** 画面に出すホスト名（国際化ドメインは読める字に）。無ければ null。 */
fun String.decodePunyCodeUrlHost(): String? = urlHostForDisplay(this)

fun String.getHost(): String? {
    return Uri.parse(this).host
}

/** 画面に出す URL（%XX と国際化ドメインを読める字に）。 */
fun String?.decodePunyCodeUrl(): String? = this?.let { urlForDisplay(it) }

/** 保存用の URL（ホスト名を xn-- の形に）。 */
fun String.toPunyCodeUrl(): String = urlToAscii(this)

fun CharSequence.ellipsizeUrl(p: TextPaint, avail: Float): CharSequence {
    val len = length

    val wid = p.measureText(this, 0, len)
    if (wid <= avail) {
        return this
    }

    val fit = p.breakText(this, 0, len, true, avail, null)

    return toString().substring(0, fit)
}