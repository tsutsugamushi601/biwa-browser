/*
 * Copyright (C) 2026 Biwa Browser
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

package jp.hazuki.yuzubrowser.browser.screenshot

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import jp.hazuki.yuzubrowser.ui.BrowserApplication
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Image format of a screenshot. JPEG has no transparency; captures are drawn on white first. */
enum class ScreenshotFormat(val extension: String, val mimeType: String, val compressFormat: Bitmap.CompressFormat, val quality: Int) {
    PNG("png", "image/png", Bitmap.CompressFormat.PNG, 100),
    JPEG("jpg", "image/jpeg", Bitmap.CompressFormat.JPEG, 90);

    fun write(bitmap: Bitmap, file: File) {
        val ok = file.outputStream().use { bitmap.compress(compressFormat, quality, it) }
        if (!ok) throw IOException("Could not encode $file")
    }
}

/** File names, pure so they can be unit tested. */
object ScreenshotNames {
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    private const val MAX_HOST_LENGTH = 40

    /** "Biwa_2026-12-07_15-30-12_example.com.png", with "_2of3" before the extension for split pages. */
    fun fileName(time: LocalDateTime, host: String?, part: Int, parts: Int, extension: String): String {
        val builder = StringBuilder("Biwa_").append(TIME_FORMAT.format(time))
        val safeHost = safeHost(host)
        if (safeHost.isNotEmpty()) builder.append('_').append(safeHost)
        if (parts > 1) builder.append('_').append(part).append("of").append(parts)
        return builder.append('.').append(extension).toString()
    }

    /** Keeps letters, digits, dots and hyphens of the host so the name is safe on every file system. */
    fun safeHost(host: String?): String {
        if (host.isNullOrEmpty()) return ""
        return host.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' }
            .trim('.')
            .take(MAX_HOST_LENGTH)
    }
}

/** Turns the crop lines of the preview into image rows. */
object ScreenshotCrop {
    /** Rows kept between fractions [top] and [bottom] of an image [height] rows tall; never empty. */
    fun rows(top: Float, bottom: Float, height: Int): IntRange {
        require(height > 0)
        val first = (top.coerceIn(0f, 1f) * height).roundToInt().coerceIn(0, height - 1)
        val end = (bottom.coerceIn(0f, 1f) * height).roundToInt().coerceIn(first + 1, height)
        return first until end
    }
}

/** Where screenshot files wait before they are saved or shared, and how they are handed to other apps. */
object ScreenshotStore {
    private const val DIR_NAME = "screenshots"
    private const val MAX_AGE_MS = 60 * 60 * 1000L

    /**
     * App-specific external cache: the download provider only hands out files outside the app's
     * private data folder, and other apps can still not list this folder.
     */
    fun directory(context: Context): File? {
        val base = context.externalCacheDir ?: return null
        val dir = File(base, DIR_NAME)
        return if (dir.isDirectory || dir.mkdirs()) dir else null
    }

    /** A fresh empty folder for one batch of files, so names never clash. */
    fun newBatch(context: Context, prefix: String): File? {
        val dir = directory(context) ?: return null
        val batch = File(dir, "${prefix}_${System.nanoTime()}")
        return if (batch.mkdirs()) batch else null
    }

    /** Removes batches older than an hour; by then the app that received a share has read it. */
    fun deleteOld(context: Context) {
        val dir = directory(context) ?: return
        val limit = System.currentTimeMillis() - MAX_AGE_MS
        dir.listFiles()?.forEach { if (it.lastModified() < limit) it.deleteRecursively() }
        // Shares from before this folder existed were left directly in the cache.
        context.externalCacheDir?.listFiles { f -> f.isFile && f.name.startsWith("ss_") && f.name.endsWith(".png") }
            ?.forEach { it.delete() }
    }

    fun uriFor(context: Context, file: File): Uri =
        (context.applicationContext as BrowserApplication).providerManager.downloadFileProvider.getUriForFile(file)

    /** Shares the files with read access only, through the standard chooser (which carries the grant). */
    fun share(activity: Activity, files: List<File>, format: ScreenshotFormat) {
        if (files.isEmpty()) return
        val uris = files.map { uriFor(activity, it) }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = format.mimeType
        intent.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(Intent.createChooser(intent, null))
        } catch (e: ActivityNotFoundException) {
            e.printStackTrace()
        }
    }

    /** Opens the file in an image editor of the user's choice (read access only; editors save a copy). */
    fun edit(activity: Activity, file: File, format: ScreenshotFormat): Boolean {
        val intent = Intent(Intent.ACTION_EDIT)
            .setDataAndType(uriFor(activity, file), format.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            activity.startActivity(Intent.createChooser(intent, null))
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    /** Shows an image already saved to the gallery. */
    fun view(activity: Activity, uri: Uri, format: ScreenshotFormat) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, format.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            e.printStackTrace()
        }
    }
}
