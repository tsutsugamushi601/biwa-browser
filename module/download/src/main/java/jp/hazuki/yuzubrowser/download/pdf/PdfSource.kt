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

package jp.hazuki.yuzubrowser.download.pdf

import android.net.Uri
import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/** PDF ビューアで開く物。 */
internal sealed class PdfSource : Parcelable {
    abstract val name: String

    /** ページの PDF リンク。保存せず、読み込みながら表示する。 */
    @Parcelize
    data class Remote(
        val url: String,
        val referrer: String?,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
        val contentLength: Long,
        override val name: String,
    ) : PdfSource()

    /**
     * 端末の中の PDF。
     * [downloaded] はダウンロード一覧から開いた物（ほかのアプリへは受け渡し口を通して渡す）。
     * false はほかのアプリから渡された物（受け取った読み取りの許可をそのまま渡す）。
     */
    @Parcelize
    data class Local(
        val uri: Uri,
        override val name: String,
        val mimeType: String,
        val downloaded: Boolean,
    ) : PdfSource()
}
