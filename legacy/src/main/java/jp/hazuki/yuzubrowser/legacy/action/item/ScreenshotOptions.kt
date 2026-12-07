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

package jp.hazuki.yuzubrowser.legacy.action.item

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.widget.CheckBox
import android.widget.RadioGroup
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import jp.hazuki.yuzubrowser.legacy.R

/**
 * Settings shared by the save and share screenshot actions.
 * JSON fields: "0" what to capture, "2" image format, "3" show the preview screen.
 * ("1" was the old save folder; it is read and dropped by the save action.)
 */
internal object ScreenshotOptions {
    const val FIELD_TYPE = "0"
    const val FIELD_FORMAT = "2"
    const val FIELD_PREVIEW = "3"

    /** Shows the settings dialog; [onOk] gets (capture all, JPEG, preview). */
    fun showDialog(
        context: Context,
        captureAll: Boolean,
        jpeg: Boolean,
        preview: Boolean,
        onOk: (Boolean, Boolean, Boolean) -> Unit,
    ) {
        val view = View.inflate(context, R.layout.action_screenshot_settings, null)
        val captureAllCheckBox = view.findViewById<CheckBox>(R.id.captureAllCheckBox)
        val formatGroup = view.findViewById<RadioGroup>(R.id.formatRadioGroup)
        val previewCheckBox = view.findViewById<CheckBox>(R.id.previewCheckBox)

        captureAllCheckBox.isChecked = captureAll
        formatGroup.check(if (jpeg) R.id.formatJpeg else R.id.formatPng)
        previewCheckBox.isChecked = preview

        AlertDialog.Builder(context)
            .setTitle(R.string.action_settings)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onOk(
                    captureAllCheckBox.isChecked,
                    formatGroup.checkedRadioButtonId == R.id.formatJpeg,
                    previewCheckBox.isChecked,
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Reads a number field, or returns null (and leaves the reader at the value) when it is not one. */
    fun readInt(reader: JsonReader): Int? =
        if (reader.peek() == JsonReader.Token.NUMBER) reader.nextInt() else null

    fun readBoolean(reader: JsonReader): Boolean? =
        if (reader.peek() == JsonReader.Token.BOOLEAN) reader.nextBoolean() else null

    fun write(writer: JsonWriter, type: Int, format: Int, preview: Boolean) {
        writer.name(FIELD_TYPE)
        writer.value(type)
        writer.name(FIELD_FORMAT)
        writer.value(format)
        writer.name(FIELD_PREVIEW)
        writer.value(preview)
    }
}
