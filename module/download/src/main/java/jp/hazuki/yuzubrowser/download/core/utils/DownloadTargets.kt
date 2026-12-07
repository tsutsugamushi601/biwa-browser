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

package jp.hazuki.yuzubrowser.download.core.utils

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import jp.hazuki.yuzubrowser.core.utility.storage.toDocumentFile
import jp.hazuki.yuzubrowser.download.core.engine.DownloadTarget
import jp.hazuki.yuzubrowser.download.core.engine.FileChannelTarget
import jp.hazuki.yuzubrowser.download.core.engine.SequentialTarget
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream

/**
 * 保存先のファイルを書き込み用に開く。位置を指定して書ける（"rw" で開ける）ならそれを使い、
 * 開けない保存先（一部のクラウドのフォルダなど）では前から順に書く。
 */
@Throws(IOException::class)
internal fun Context.openDownloadTarget(uri: Uri): DownloadTarget {
    val resolver = contentResolver
    val pfd = try {
        resolver.openFileDescriptor(uri, "rw")
    } catch (e: FileNotFoundException) {
        null
    } catch (e: UnsupportedOperationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: SecurityException) {
        null
    }
    if (pfd != null) {
        val stream = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
        return FileChannelTarget(stream.channel, onClose = { stream.close() })
    }

    val existing = uri.toDocumentFile(this).length()
    // 作り直すときは必ず "wt"（切り詰め）で開く。"w" は保存先によっては古い中身の末尾が残り、ファイルが壊れる
    return SequentialTarget(existing) { append ->
        openStream(uri, if (append) "wa" else "wt") ?: throw IOException("Can not open file: $uri")
    }
}

private fun Context.openStream(uri: Uri, mode: String): OutputStream? = try {
    contentResolver.openOutputStream(uri, mode)
} catch (e: FileNotFoundException) {
    null
} catch (e: IllegalArgumentException) {
    null
}
