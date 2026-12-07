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

import java.net.URLDecoder
import java.util.Locale

/** PDF ビューアの、Android に頼らない部分（単体テストできるように分けてある）。 */
internal object PdfSupport {

    private val PDF_MIME_TYPES = setOf("application/pdf", "application/x-pdf")

    /** 中身の種類が分からない時の名前。これなら拡張子で決める。 */
    private val GENERIC_MIME_TYPES = setOf(
        "", "application/octet-stream", "binary/octet-stream", "application/download",
        "application/force-download", "application/x-download", "application/unknown",
    )

    /** ダウンロードとして渡された物が PDF か。 */
    fun isPdf(mimeType: String?, url: String, contentDisposition: String?): Boolean =
        isPdfFile(mimeType, fileNameFromContentDisposition(contentDisposition) ?: fileNameFromUrl(url))

    /** 種類と名前から PDF か決める。種類がはっきり PDF 以外なら、名前が .pdf でも PDF としない。 */
    fun isPdfFile(mimeType: String?, fileName: String?): Boolean {
        val mime = normalizeMime(mimeType)
        if (mime in PDF_MIME_TYPES) return true
        if (mime !in GENERIC_MIME_TYPES) return false
        return fileName?.endsWith(".pdf", ignoreCase = true) == true
    }

    private fun normalizeMime(mimeType: String?): String =
        mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: ""

    /** Content-Disposition の filename*=（RFC 5987）か filename= を取り出す。 */
    fun fileNameFromContentDisposition(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        val parts = contentDisposition.split(';').map { it.trim() }
        parts.firstOrNull { it.startsWith("filename*=", ignoreCase = true) }?.let { part ->
            val value = part.substringAfter('=').trim().trim('"')
            // charset'lang'percent-encoded
            val encoded = value.substringAfterLast('\'')
            val charset = value.substringBefore('\'', "UTF-8").ifEmpty { "UTF-8" }
            runCatching { URLDecoder.decode(encoded.replace("+", "%2B"), charset) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        parts.firstOrNull { it.startsWith("filename=", ignoreCase = true) }?.let { part ->
            return part.substringAfter('=').trim().trim('"').takeIf { it.isNotBlank() }
        }
        return null
    }

    /** URL の最後の部分（? と # は除く）。 */
    fun fileNameFromUrl(url: String): String? {
        val path = url.substringBefore('#').substringBefore('?')
        if (!path.contains("://")) return null
        val afterHost = path.substringAfter("://").substringAfter('/', "")
        val last = afterHost.substringAfterLast('/')
        if (last.isEmpty()) return null
        return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last)
    }

    /** 画面のタイトルに出す名前。 */
    fun displayName(url: String, contentDisposition: String?): String =
        fileNameFromContentDisposition(contentDisposition) ?: fileNameFromUrl(url) ?: "document.pdf"

    /** アプリに入れた PDF.js のファイルの種類。モジュールの JS は正しい種類でないと読まれない。 */
    fun mimeForAsset(path: String): String = when (path.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "html" -> "text/html"
        "mjs", "js" -> "text/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "ftl" -> "text/plain"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "wasm" -> "application/wasm"
        "ttf" -> "font/ttf"
        else -> "application/octet-stream"
    }

    /** アプリに入れた PDF.js の中だけを指す、安全なパスか。 */
    fun isSafeAssetPath(path: String): Boolean {
        if (path.isEmpty() || path.startsWith('/') || path.contains('\\')) return false
        return path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }
}
