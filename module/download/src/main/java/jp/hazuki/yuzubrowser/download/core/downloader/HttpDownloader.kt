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

package jp.hazuki.yuzubrowser.download.core.downloader

import android.content.Context
import android.webkit.CookieManager
import androidx.documentfile.provider.DocumentFile
import jp.hazuki.yuzubrowser.core.MIME_TYPE_UNKNOWN
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.storage.toDocumentFile
import jp.hazuki.yuzubrowser.download.TMP_FILE_SUFFIX
import jp.hazuki.yuzubrowser.download.core.data.DownloadFileInfo
import jp.hazuki.yuzubrowser.download.core.data.DownloadRequest
import jp.hazuki.yuzubrowser.download.core.engine.DownloadConfig
import jp.hazuki.yuzubrowser.download.core.engine.DownloadOutcome
import jp.hazuki.yuzubrowser.download.core.engine.Part
import jp.hazuki.yuzubrowser.download.core.engine.PartStore
import jp.hazuki.yuzubrowser.download.core.engine.SavedProgress
import jp.hazuki.yuzubrowser.download.core.engine.SegmentedDownloader
import jp.hazuki.yuzubrowser.download.core.utils.checkFlag
import jp.hazuki.yuzubrowser.download.core.utils.findTmpFile
import jp.hazuki.yuzubrowser.download.core.utils.openDownloadTarget
import jp.hazuki.yuzubrowser.download.core.utils.setCookie
import jp.hazuki.yuzubrowser.download.core.utils.setReferrer
import jp.hazuki.yuzubrowser.download.core.utils.setUserAgent
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * http / https のダウンロード。通信と書き込みは [SegmentedDownloader] に任せ、ここは保存先の用意と後始末をする。
 *
 * - 既定の「ダウンロード」フォルダ（[DownloadRequest.isScopedStorageMode]）：[DownloadFileInfo.root] は
 *   MediaStore の「作りかけ」のファイルそのもの。一時停止しても消さずに残し、続きから書く。
 * - 利用者が選んだフォルダ：「名前.biwadownload」に書き、終わったら名前を変える。
 *   以前の版の「.yuzudownload」も続きから使う。
 */
class HttpDownloader(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val info: DownloadFileInfo,
    private val downloadRequest: DownloadRequest,
    private val partStore: PartStore,
    private val config: DownloadConfig = DownloadConfig(),
) : Downloader {
    override var downloadListener: Downloader.DownloadListener? = null

    @Volatile
    private var engine: SegmentedDownloader? = null

    /** 始まる前に押された一時停止・取り消し */
    private var pendingStop: Downloader.StopRequest? = null

    override suspend fun download(): Boolean {
        val baseRequest = try {
            Request.Builder()
                .url(info.url)
                .get()
                .setCookie(CookieManager.getInstance().getCookie(info.url))
                .setReferrer(downloadRequest.referrer)
                .setUserAgent(context, downloadRequest.userAgent)
                .build()
        } catch (e: IllegalArgumentException) {
            return fail("Invalid url: ${info.url}", deleteFile = null)
        }

        val rootFile = info.root.toDocumentFile(context)
        val file = if (downloadRequest.isScopedStorageMode) {
            rootFile
        } else {
            prepareTmpFile(rootFile) ?: return fail("Unable to create file, file name:${info.name}", deleteFile = null)
        }

        val target = try {
            context.openDownloadTarget(file.uri)
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
            return fail("Can not open file. filename:${file.name}, Uri:${file.uri}", deleteFile = null)
        }

        val engine = SegmentedDownloader(okHttpClient, baseRequest, target, partStore, EngineListener(), config)
        synchronized(this) {
            this.engine = engine
            pendingStop?.let { applyStop(engine, it) }
        }

        val outcome = target.use { engine.run() }

        return when (outcome) {
            DownloadOutcome.Completed -> finish(rootFile, file)
            DownloadOutcome.Paused -> {
                info.state = DownloadFileInfo.STATE_PAUSED
                downloadListener?.onFileDownloadAbort(info)
                false
            }
            DownloadOutcome.Canceled -> {
                info.state = DownloadFileInfo.STATE_CANCELED
                deleteQuietly(file)
                downloadListener?.onFileDownloadAbort(info)
                false
            }
            DownloadOutcome.Aborted -> {
                if (engine.resumable) {
                    info.state = DownloadFileInfo.STATE_UNKNOWN_ERROR or DownloadFileInfo.STATE_PAUSED
                } else {
                    info.state = DownloadFileInfo.STATE_UNKNOWN_ERROR
                    partStore.clear()
                    deleteQuietly(file)
                }
                downloadListener?.onFileDownloadAbort(info)
                false
            }
            is DownloadOutcome.Failed -> {
                if (outcome.resumable) {
                    info.state = DownloadFileInfo.STATE_UNKNOWN_ERROR or DownloadFileInfo.STATE_PAUSED
                    downloadListener?.onFileDownloadFailed(info, outcome.message)
                    false
                } else {
                    partStore.clear()
                    fail(outcome.message, deleteFile = file)
                }
            }
        }
    }

    /** 利用者が選んだフォルダの途中ファイルを探すか作る */
    private fun prepareTmpFile(rootFile: DocumentFile): DocumentFile? {
        val existTmp = rootFile.findTmpFile(info.name)
        if (existTmp == null) {
            // 途中ファイルが無いなら、残っている記録は使えない
            partStore.clear()
            val mimeType = info.mimeType.ifEmpty { MIME_TYPE_UNKNOWN }
            return rootFile.createFile(mimeType, "${info.name}$TMP_FILE_SUFFIX")
        }

        if (partStore.load() == null && info.resumable && info.checkFlag(DownloadFileInfo.STATE_PAUSED)) {
            // 以前の版で一時停止した途中ファイル。区間の記録が無いので、ファイルの長さを1本目の進み具合にする
            val length = existTmp.length()
            if (length > 0) {
                val end = if (info.size > 0) info.size - 1 else -1
                partStore.save(SavedProgress(listOf(Part(0, 0, end, length)), null))
            }
        }
        return existTmp
    }

    private fun finish(rootFile: DocumentFile, file: DocumentFile): Boolean {
        val downloadedFile = if (downloadRequest.isScopedStorageMode) {
            rootFile
        } else {
            if (!file.renameTo(info.name) && rootFile.findFile(info.name) == null) {
                return fail("Rename is failed. name:\"${info.name}\", download path:${rootFile.uri}", deleteFile = null)
            }
            rootFile.findFile(info.name)
                ?: return fail("File not found. name:\"${info.name}\", download path:${rootFile.uri}", deleteFile = null)
        }
        info.state = DownloadFileInfo.STATE_DOWNLOADED
        downloadListener?.onFileDownloaded(info, downloadedFile)
        return true
    }

    private fun fail(message: String?, deleteFile: DocumentFile?): Boolean {
        if (deleteFile != null && !downloadRequest.isScopedStorageMode) deleteQuietly(deleteFile)
        info.state = DownloadFileInfo.STATE_UNKNOWN_ERROR
        downloadListener?.onFileDownloadFailed(info, message)
        return false
    }

    private fun deleteQuietly(file: DocumentFile) {
        try {
            if (downloadRequest.isScopedStorageMode) {
                context.contentResolver.delete(file.uri, null, null)
            } else if (file.exists()) {
                file.delete()
            }
        } catch (e: RuntimeException) {
            ErrorReport.printAndWriteLog(e)
        }
    }

    override fun cancel() = stop(Downloader.StopRequest.CANCEL)

    override fun pause() = stop(Downloader.StopRequest.PAUSE)

    override fun abort() = stop(Downloader.StopRequest.ABORT)

    @Synchronized
    private fun stop(request: Downloader.StopRequest) {
        pendingStop = request.stronger(pendingStop)
        engine?.let { applyStop(it, request) }
    }

    private fun applyStop(engine: SegmentedDownloader, request: Downloader.StopRequest) = when (request) {
        Downloader.StopRequest.ABORT -> engine.abort()
        Downloader.StopRequest.PAUSE -> engine.pause()
        Downloader.StopRequest.CANCEL -> engine.cancel()
    }

    private inner class EngineListener : SegmentedDownloader.Listener {
        override fun onStart(total: Long, downloaded: Long, resumable: Boolean) {
            if (total >= 0) info.size = total
            info.resumable = resumable
            info.currentSize = downloaded
            info.transferSpeed = 0
            downloadListener?.onStartDownload(info)
        }

        override fun onProgress(downloaded: Long, total: Long, bytesPerSecond: Long) {
            info.currentSize = downloaded
            info.transferSpeed = bytesPerSecond
            downloadListener?.onFileDownloading(info, downloaded)
        }
    }
}
