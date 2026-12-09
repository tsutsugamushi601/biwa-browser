// Copyright (C) 2026 Biwa Browser contributors
// SPDX-License-Identifier: Apache-2.0

package jp.hazuki.yuzubrowser.download.core.utils

import android.webkit.URLUtil
import jp.hazuki.yuzubrowser.core.utility.utils.FileUtils
import java.util.Locale

/**
 * 落とす前に確かめたほうがよいファイル（入れると動くアプリ・実行できるファイル・スクリプト）。
 * サイトが `Content-Type` を偽ることがあるので、名前の拡張子と種類のどちらかが当たれば危ないとみなす。
 */
object DangerousDownload {
    private val EXTENSIONS = setOf(
        // Android のアプリ・部品
        "apk", "apks", "apkm", "xapk", "aab", "dex", "jar", "so",
        // ほかの OS の実行ファイル・インストーラ
        "exe", "msi", "msix", "appx", "scr", "com", "pif", "dll", "dmg", "pkg", "deb", "rpm", "appimage",
        // スクリプト・ショートカット
        "bat", "cmd", "ps1", "vbs", "vbe", "js", "jse", "wsf", "hta", "sh", "lnk", "url", "reg",
    )

    private val MIME_TYPES = setOf(
        "application/vnd.android.package-archive",
        "application/x-msdownload",
        "application/x-msdos-program",
        "application/x-ms-installer",
        "application/x-sh",
        "application/java-archive",
    )

    /**
     * 保存されるときと同じ読み方でファイル名を推す（`filename*=UTF-8''…` も読む）。
     * `URLUtil.guessFileName` だけだと `filename*=` を読めず、`.apk` なのに警告を素通りするため。
     */
    fun guessName(url: String, contentDisposition: String?, mimeType: String?): String {
        val fromHeader = contentDisposition?.let { guessFileNameFromContentDisposition(it) }
        return FileUtils.safeFileName(fromHeader ?: URLUtil.guessFileName(url, contentDisposition, mimeType))
    }

    fun isDangerous(fileName: String?, mimeType: String?): Boolean {
        val ext = fileName?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (ext in EXTENSIONS) return true
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return mime in MIME_TYPES
    }
}
