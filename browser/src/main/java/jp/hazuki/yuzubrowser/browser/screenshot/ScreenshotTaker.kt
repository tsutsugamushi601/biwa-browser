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

import android.app.ActivityManager
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.utils.savePicture
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.utility.PageCapture
import jp.hazuki.yuzubrowser.webview.utility.PageCaptureResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime

/**
 * Runs one screenshot from the browser screen: takes it, then opens the preview, or saves / shares it
 * straight away. The capture is cancelled when the browser leaves the screen.
 */
class ScreenshotTaker(
    private val activity: AppCompatActivity,
    private val web: CustomWebView,
    private val url: String?,
) {

    fun start(wholePage: Boolean, format: ScreenshotFormat, preview: Boolean, share: Boolean) {
        if (running?.isActive == true) return
        val progress = ProgressUi(activity)
        val job = activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { ScreenshotStore.deleteOld(activity) }
                val result = capture(wholePage, progress) ?: run {
                    toast(R.string.screenshot_failed)
                    return@launch
                }
                if (result.truncated) toast(R.string.screenshot_truncated)
                if (result.innerScrollOnly) toast(R.string.screenshot_inner_scroll)

                try {
                    progress.showWorking()
                    val names = nameParts(result.parts.size, format)
                    when {
                        preview -> openPreview(result.parts, names, format, share)
                        share -> shareNow(result.parts, names, format)
                        else -> saveNow(result.parts, names, format)
                    }
                } finally {
                    // Also when cancelled before the images were written out.
                    result.parts.forEach { if (!it.isRecycled) it.recycle() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                ErrorReport.printAndWriteLog(e)
                toast(R.string.screenshot_save_failed)
            } catch (e: OutOfMemoryError) {
                toast(R.string.screenshot_save_failed)
            } finally {
                progress.dismiss()
            }
        }
        running = job
        progress.onCancel = { job.cancel() }

        // Leaving the browser while scrolling would leave the page half-captured: stop instead.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) job.cancel()
        }
        activity.lifecycle.addObserver(observer)
        job.invokeOnCompletion {
            activity.runOnUiThread {
                activity.lifecycle.removeObserver(observer)
                if (running === job) running = null
            }
        }
    }

    private suspend fun capture(wholePage: Boolean, progress: ProgressUi): PageCaptureResult? {
        val capture = PageCapture(web)
        return try {
            if (wholePage) {
                progress.showCapturing()
                capture.captureWholePage(partBudget()) { done, total -> progress.update(done, total) }
            } else {
                capture.captureVisible()?.let { PageCaptureResult(listOf(it), truncated = false, innerScrollOnly = false) }
            }
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Memory one image part may use: a quarter of what the device has free, at most the hard limit. */
    private fun partBudget(): Long {
        val info = ActivityManager.MemoryInfo()
        activity.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        return if (info.availMem > 0) info.availMem / 4 else 32L * 1024 * 1024
    }

    private fun nameParts(count: Int, format: ScreenshotFormat): List<String> {
        val now = LocalDateTime.now()
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
        return List(count) { ScreenshotNames.fileName(now, host, it + 1, count, format.extension) }
    }

    private suspend fun openPreview(parts: List<Bitmap>, names: List<String>, format: ScreenshotFormat, share: Boolean) {
        val files = writeAll(parts, names, format, "work") ?: return
        activity.startActivity(ScreenshotPreviewActivity.intent(activity, files, names, format, share))
    }

    private suspend fun shareNow(parts: List<Bitmap>, names: List<String>, format: ScreenshotFormat) {
        val files = writeAll(parts, names, format, "share") ?: return
        ScreenshotStore.share(activity, files, format)
    }

    /** Writes every part to a new batch folder and recycles the bitmaps; null (after a message) on failure. */
    private suspend fun writeAll(parts: List<Bitmap>, names: List<String>, format: ScreenshotFormat, prefix: String): List<File>? {
        val files = withContext(Dispatchers.IO) {
            try {
                val dir = ScreenshotStore.newBatch(activity, prefix) ?: throw IOException("No cache folder")
                parts.mapIndexed { i, bitmap -> File(dir, names[i]).also { format.write(bitmap, it) } }
            } finally {
                parts.forEach { it.recycle() }
            }
        }
        return files
    }

    private suspend fun saveNow(parts: List<Bitmap>, names: List<String>, format: ScreenshotFormat) {
        val resolver = activity.contentResolver
        val uris = withContext(Dispatchers.IO) {
            try {
                parts.mapIndexed { i, bitmap ->
                    resolver.savePicture(names[i], bitmap, format.compressFormat, format.mimeType, format.quality)
                }
            } finally {
                parts.forEach { it.recycle() }
            }
        }
        val first = uris.firstOrNull()
        if (first == null || uris.any { it == null }) {
            toast(R.string.screenshot_save_failed)
            return
        }
        val message = if (uris.size > 1) {
            activity.getString(R.string.screenshot_saved_parts, uris.size)
        } else {
            activity.getString(R.string.screenshot_saved)
        }
        val root = activity.findViewById<View>(android.R.id.content)
        Snackbar.make(root, message, Snackbar.LENGTH_LONG)
            .setAction(R.string.screenshot_open) { ScreenshotStore.view(activity, first, format) }
            .show()
    }

    private fun toast(message: Int) {
        Toast.makeText(activity.applicationContext, message, Toast.LENGTH_LONG).show()
    }

    /** Modal progress with a cancel button; it also keeps touches off the page while it scrolls. */
    private class ProgressUi(private val activity: AppCompatActivity) {
        var onCancel: (() -> Unit)? = null
        private var dialog: AlertDialog? = null
        private var bar: LinearProgressIndicator? = null
        private var label: TextView? = null

        private fun ensure() {
            if (dialog != null || activity.isFinishing || activity.isDestroyed) return
            val pad = (24 * activity.resources.displayMetrics.density).toInt()
            val label = TextView(activity).also { this.label = it }
            val bar = LinearProgressIndicator(activity).apply { isIndeterminate = true }.also { this.bar = it }
            val layout = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad / 2)
                addView(label)
                addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = pad / 2
                })
            }
            dialog = AlertDialog.Builder(activity)
                .setView(layout)
                .setCancelable(false)
                .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel?.invoke() }
                .show()
        }

        fun showCapturing() {
            ensure()
            label?.setText(R.string.screenshot_capturing)
        }

        fun showWorking() {
            ensure()
            label?.setText(R.string.screenshot_working)
            bar?.isIndeterminate = true
        }

        fun update(done: Int, total: Int) {
            val bar = bar ?: return
            if (total <= 0) return
            if (bar.isIndeterminate) {
                bar.isIndeterminate = false
                bar.max = 1000
            }
            bar.setProgressCompat((done.toLong() * 1000 / total).toInt().coerceIn(0, 1000), true)
        }

        fun dismiss() {
            // After the browser screen is gone the dialog's window is gone too.
            if (!activity.isDestroyed) dialog?.takeIf { it.isShowing }?.dismiss()
            dialog = null
        }
    }

    companion object {
        /** Only one screenshot at a time, across tabs. */
        private var running: Job? = null
    }
}
