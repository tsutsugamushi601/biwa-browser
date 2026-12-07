/*
 * Copyright (C) 2017-2021 Hazuki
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

package jp.hazuki.yuzubrowser.download.core.downloader

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import jp.hazuki.yuzubrowser.download.DOWNLOAD_TMP_TYPE
import jp.hazuki.yuzubrowser.download.core.data.DownloadFileInfo
import jp.hazuki.yuzubrowser.download.core.data.DownloadRequest
import jp.hazuki.yuzubrowser.download.core.engine.MemoryPartStore
import jp.hazuki.yuzubrowser.download.core.engine.PartStore
import okhttp3.OkHttpClient

interface Downloader {
    var downloadListener: DownloadListener?

    /** 終わるまで戻らない（IO のスレッドで呼ぶ） */
    suspend fun download(): Boolean

    fun cancel() = Unit

    fun pause() = Unit

    fun abort() = Unit

    companion object {
        fun getDownloader(
            context: Context,
            okHttpClient: OkHttpClient,
            info: DownloadFileInfo,
            request: DownloadRequest,
            partStore: PartStore = MemoryPartStore(),
        ): Downloader {
            return if (info.url.startsWith("data:")) {
                val semicolon = info.url.indexOf(';')
                if (info.url.startsWith(DOWNLOAD_TMP_TYPE, semicolon)) {
                    Base64TmpDownloader(context, info, request)
                } else {
                    Base64Downloader(context, info, request)
                }

            } else if (info.url.startsWith("http:", true) || info.url.startsWith("https:", true)) {
                HttpDownloader(context, okHttpClient, info, request, partStore)
            } else {
                UniversalDownloader(context, info, request)
            }
        }
    }

    /** 止め方。後ろほど強い（一時停止の後に取り消されたら取り消し）。 */
    enum class StopRequest {
        ABORT, PAUSE, CANCEL;

        fun stronger(other: StopRequest?): StopRequest = if (other == null || this > other) this else other

        fun applyTo(downloader: Downloader) = when (this) {
            ABORT -> downloader.abort()
            PAUSE -> downloader.pause()
            CANCEL -> downloader.cancel()
        }
    }

    interface DownloadListener {

        fun onStartDownload(info: DownloadFileInfo)

        fun onFileDownloaded(info: DownloadFileInfo, downloadedFile: DocumentFile)

        fun onFileDownloadAbort(info: DownloadFileInfo)

        fun onFileDownloadFailed(info: DownloadFileInfo, cause: String? = null)

        fun onFileDownloading(info: DownloadFileInfo, progress: Long)
    }
}
