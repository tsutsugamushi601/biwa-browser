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

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.utils.savePicture
import jp.hazuki.yuzubrowser.core.utility.utils.savePictureFile
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Shown after a screenshot: the user can crop the top and bottom, then save it to the gallery,
 * share it, hand it to an image editor, or throw it away. Split pages are shown one part at a time.
 * The working files are deleted when the screen closes.
 */
class ScreenshotPreviewActivity : ThemeActivity() {

    private lateinit var files: List<File>
    private lateinit var names: List<String>
    private lateinit var format: ScreenshotFormat
    private lateinit var tops: FloatArray
    private lateinit var bottoms: FloatArray
    private var current = 0
    private var shown: Bitmap? = null
    private var busy = false

    private lateinit var cropView: CropRangeView
    private lateinit var partLabel: TextView
    private lateinit var prevButton: MaterialButton
    private lateinit var nextButton: MaterialButton
    private lateinit var busyBar: LinearProgressIndicator
    private val actionButtons = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dir = ScreenshotStore.directory(this)
        val paths = intent.getStringArrayListExtra(EXTRA_FILES).orEmpty()
        files = paths.map { File(it) }
        names = intent.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        format = runCatching { ScreenshotFormat.valueOf(intent.getStringExtra(EXTRA_FORMAT) ?: "") }.getOrDefault(ScreenshotFormat.PNG)
        // Only files this app wrote into its own screenshot folder are shown (and later deleted).
        if (dir == null || files.isEmpty() || files.size != names.size || files.any { !it.isFile || !isInside(it, dir) }) {
            finish()
            return
        }

        tops = savedInstanceState?.getFloatArray(STATE_TOPS) ?: FloatArray(files.size)
        bottoms = savedInstanceState?.getFloatArray(STATE_BOTTOMS) ?: FloatArray(files.size) { 1f }
        current = savedInstanceState?.getInt(STATE_CURRENT, 0)?.coerceIn(0, files.lastIndex) ?: 0

        supportActionBar?.setTitle(R.string.screenshot_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setContentView(buildLayout(intent.getBooleanExtra(EXTRA_SHARE_FIRST, false)))
        showPart(current)
    }

    private fun buildLayout(shareFirst: Boolean): View {
        val density = resources.displayMetrics.density
        val pad = (12 * density).toInt()

        cropView = CropRangeView(this).apply {
            contentDescription = getString(R.string.screenshot_crop_hint)
            onRangeChanged = { top, bottom ->
                tops[current] = top
                bottoms[current] = bottom
            }
        }

        partLabel = TextView(this).apply { gravity = Gravity.CENTER }
        prevButton = outlined("‹") { showPart(current - 1) }
        nextButton = outlined("›") { showPart(current + 1) }
        val partRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(prevButton)
            addView(partLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(nextButton)
            visibility = if (files.size > 1) View.VISIBLE else View.GONE
        }

        busyBar = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            visibility = View.INVISIBLE
        }

        val hintRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(TextView(this@ScreenshotPreviewActivity).apply { setText(R.string.screenshot_crop_hint) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(text(R.string.screenshot_reset_crop) { cropView.resetRange() })
        }

        val save = if (shareFirst) outlined(R.string.screenshot_save) { save() } else filled(R.string.screenshot_save) { save() }
        val share = if (shareFirst) filled(R.string.screenshot_share) { share() } else outlined(R.string.screenshot_share) { share() }
        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, 0, pad, pad)
            listOf(
                outlined(R.string.screenshot_discard) { finish() },
                outlined(R.string.screenshot_edit) { edit() },
                share,
                save,
            ).forEach {
                // Four buttons share one row: keep each label on one line.
                it.isAllCaps = false
                it.maxLines = 1
                it.setPadding(pad / 3, it.paddingTop, pad / 3, it.paddingBottom)
                actionButtons.add(it)
                addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = pad / 3
                    marginEnd = pad / 3
                })
            }
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(busyBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(partRow)
            addView(cropView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(hintRow)
            addView(buttonRow)
        }
    }

    private fun filled(text: Int, onClick: () -> Unit) = MaterialButton(this).apply {
        setText(text)
        setOnClickListener { onClick() }
    }

    private fun outlined(text: Int, onClick: () -> Unit) = outlined(getString(text), onClick)

    private fun outlined(text: String, onClick: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = text
            setOnClickListener { onClick() }
        }

    private fun text(text: Int, onClick: () -> Unit) =
        MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            setText(text)
            setOnClickListener { onClick() }
        }

    private fun showPart(index: Int) {
        if (index !in files.indices) return
        current = index
        partLabel.text = getString(R.string.screenshot_part, index + 1, files.size)
        prevButton.isEnabled = index > 0
        nextButton.isEnabled = index < files.lastIndex
        val maxWidth = resources.displayMetrics.widthPixels
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { decodePreview(files[index], maxWidth) }
            if (current != index) {
                bitmap?.recycle()
                return@launch
            }
            cropView.setImage(bitmap, tops[index], bottoms[index])
            shown?.recycle()
            shown = bitmap
        }
    }

    private fun setBusy(busy: Boolean) {
        this.busy = busy
        busyBar.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        actionButtons.forEach { it.isEnabled = !busy }
    }

    private fun save() {
        setBusy(true)
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                files.indices.map { i ->
                    try {
                        exportToGallery(i)
                    } catch (e: IOException) {
                        ErrorReport.printAndWriteLog(e)
                        null
                    } catch (e: OutOfMemoryError) {
                        null
                    }
                }
            }
            setBusy(false)
            if (saved.any { it == null }) {
                Toast.makeText(applicationContext, R.string.screenshot_save_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            val message = if (saved.size > 1) getString(R.string.screenshot_saved_parts, saved.size) else getString(R.string.screenshot_saved)
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun share() = handOut(files.indices.toList()) { ScreenshotStore.share(this, it, format) }

    private fun edit() = handOut(listOf(current)) {
        if (!ScreenshotStore.edit(this, it[0], format)) {
            Toast.makeText(applicationContext, R.string.screenshot_no_editor, Toast.LENGTH_SHORT).show()
        }
    }

    /** Writes the cropped parts as new files (other apps may still read them after this screen closes). */
    private fun handOut(indexes: List<Int>, use: (List<File>) -> Unit) {
        setBusy(true)
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) {
                try {
                    val dir = ScreenshotStore.newBatch(this@ScreenshotPreviewActivity, "share") ?: throw IOException("No cache folder")
                    indexes.map { i -> File(dir, names[i]).also { writeCropped(i, it) } }
                } catch (e: IOException) {
                    ErrorReport.printAndWriteLog(e)
                    null
                } catch (e: OutOfMemoryError) {
                    null
                }
            }
            setBusy(false)
            if (out == null) {
                Toast.makeText(applicationContext, R.string.screenshot_save_failed, Toast.LENGTH_LONG).show()
            } else {
                use(out)
            }
        }
    }

    private fun exportToGallery(i: Int): android.net.Uri? {
        val (top, bottom, height) = cropRows(i)
        if (top == 0 && bottom == height) {
            return contentResolver.savePictureFile(names[i], files[i], format.mimeType)
        }
        val bitmap = decodeRows(files[i], top, bottom)
        return try {
            contentResolver.savePicture(names[i], bitmap, format.compressFormat, format.mimeType, format.quality)
        } finally {
            bitmap.recycle()
        }
    }

    private fun writeCropped(i: Int, target: File) {
        val (top, bottom, height) = cropRows(i)
        if (top == 0 && bottom == height) {
            files[i].copyTo(target, overwrite = true)
            return
        }
        val bitmap = decodeRows(files[i], top, bottom)
        try {
            format.write(bitmap, target)
        } finally {
            bitmap.recycle()
        }
    }

    /** (first row, end row, image height) of part [i] after cropping. */
    private fun cropRows(i: Int): Triple<Int, Int, Int> {
        val height = imageSize(files[i]).second
        val rows = ScreenshotCrop.rows(tops[i], bottoms[i], height)
        return Triple(rows.first, rows.last + 1, height)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::tops.isInitialized) {
            outState.putFloatArray(STATE_TOPS, tops)
            outState.putFloatArray(STATE_BOTTOMS, bottoms)
            outState.putInt(STATE_CURRENT, current)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        shown?.recycle()
        shown = null
        // While a save or share is still reading the files, leave them to ScreenshotStore.deleteOld.
        if (isFinishing && !busy && ::files.isInitialized) {
            val batch = files.firstOrNull()?.parentFile
            val dir = ScreenshotStore.directory(this)
            if (batch != null && dir != null && isInside(batch, dir)) {
                Thread { batch.deleteRecursively() }.start()
            }
        }
    }

    companion object {
        private const val EXTRA_FILES = "files"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_FORMAT = "format"
        private const val EXTRA_SHARE_FIRST = "shareFirst"
        private const val STATE_TOPS = "tops"
        private const val STATE_BOTTOMS = "bottoms"
        private const val STATE_CURRENT = "current"
        private const val MAX_PREVIEW_HEIGHT = 4096

        fun intent(context: Context, files: List<File>, names: List<String>, format: ScreenshotFormat, shareFirst: Boolean): Intent =
            Intent(context, ScreenshotPreviewActivity::class.java)
                .putStringArrayListExtra(EXTRA_FILES, ArrayList(files.map { it.absolutePath }))
                .putStringArrayListExtra(EXTRA_NAMES, ArrayList(names))
                .putExtra(EXTRA_FORMAT, format.name)
                .putExtra(EXTRA_SHARE_FIRST, shareFirst)

        private fun isInside(file: File, dir: File): Boolean = try {
            val parent = dir.canonicalPath + File.separator
            file.canonicalPath.startsWith(parent)
        } catch (e: IOException) {
            false
        }

        private fun imageSize(file: File): Pair<Int, Int> {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("Unreadable image $file")
            return options.outWidth to options.outHeight
        }

        /** A smaller copy for the screen: a 16,000 px tall part does not need full size to be cropped. */
        private fun decodePreview(file: File, maxWidth: Int): Bitmap? = try {
            val (width, height) = imageSize(file)
            var sample = 1
            while (height / sample > MAX_PREVIEW_HEIGHT || width / sample > maxWidth.coerceAtLeast(1)) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: IOException) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }

        private fun decodeRows(file: File, top: Int, bottom: Int): Bitmap {
            val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(file.path)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(file.path, false)
            } ?: throw IOException("Cannot open $file")
            try {
                return decoder.decodeRegion(Rect(0, top, decoder.width, bottom), null)
                    ?: throw IOException("Cannot decode $file")
            } finally {
                decoder.recycle()
            }
        }
    }
}
