/*
 * Copyright (C) 2017 Hazuki
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.colorpicker

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ProgressBar
import androidx.fragment.app.DialogFragment
import com.android.colorpicker.ColorPickerSwatch.OnColorSelectedListener

/**
 * A dialog which takes in as input an array of colors and creates a palette allowing the user to
 * select a specific color swatch, which invokes a listener.
 */
open class ColorPickerDialog : DialogFragment(), OnColorSelectedListener {
    // Empty constructor required for dialog fragments.

    protected var mAlertDialog: AlertDialog? = null

    protected var mTitleResId = R.string.color_picker_default_title
    protected var mColors: IntArray? = null
    protected var mColorContentDescriptions: Array<String>? = null
    protected var mSelectedColor = 0
    protected var mColumns = 0
    protected var mSize = 0

    private var mPalette: ColorPickerPalette? = null
    private var mProgress: ProgressBar? = null

    protected var mListener: OnColorSelectedListener? = null

    fun initialize(titleResId: Int, colors: IntArray?, selectedColor: Int, columns: Int, size: Int) {
        setArguments(titleResId, columns, size)
        setColors(colors, selectedColor)
    }

    fun setArguments(titleResId: Int, columns: Int, size: Int) {
        arguments = Bundle().apply {
            putInt(KEY_TITLE_ID, titleResId)
            putInt(KEY_COLUMNS, columns)
            putInt(KEY_SIZE, size)
        }
    }

    fun setOnColorSelectedListener(listener: OnColorSelectedListener?) {
        mListener = listener
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        arguments?.let {
            mTitleResId = it.getInt(KEY_TITLE_ID)
            mColumns = it.getInt(KEY_COLUMNS)
            mSize = it.getInt(KEY_SIZE)
        }

        if (savedInstanceState != null) {
            mColors = savedInstanceState.getIntArray(KEY_COLORS)
            mSelectedColor = savedInstanceState.getInt(KEY_SELECTED_COLOR)
            mColorContentDescriptions = savedInstanceState.getStringArray(KEY_COLOR_CONTENT_DESCRIPTIONS)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val activity = activity

        val view = LayoutInflater.from(activity).inflate(R.layout.color_picker_dialog, null)
        mProgress = view.findViewById(android.R.id.progress)
        val palette: ColorPickerPalette = view.findViewById(R.id.color_picker)
        mPalette = palette
        palette.init(mSize, mColumns, this)

        if (mColors != null) {
            showPaletteView()
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(mTitleResId)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        mAlertDialog = dialog
        return dialog
    }

    override fun onColorSelected(color: Int) {
        mListener?.onColorSelected(color)

        val target = targetFragment
        val parent = parentFragment
        val activity = activity
        when {
            target is OnColorSelectedListener -> target.onColorSelected(color)
            parent is OnColorSelectedListener -> parent.onColorSelected(color)
            activity is OnColorSelectedListener -> activity.onColorSelected(color)
        }

        if (color != mSelectedColor) {
            mSelectedColor = color
            // Redraw palette to show checkmark on newly selected color before dismissing.
            mPalette?.drawPalette(mColors, mSelectedColor)
        }

        dismiss()
    }

    fun showPaletteView() {
        val progress = mProgress ?: return
        val palette = mPalette ?: return
        progress.visibility = View.GONE
        refreshPalette()
        palette.visibility = View.VISIBLE
    }

    fun showProgressBarView() {
        val progress = mProgress ?: return
        val palette = mPalette ?: return
        progress.visibility = View.VISIBLE
        palette.visibility = View.GONE
    }

    fun setColors(colors: IntArray?, selectedColor: Int) {
        if (mColors !== colors || mSelectedColor != selectedColor) {
            mColors = colors
            mSelectedColor = selectedColor
            refreshPalette()
        }
    }

    fun setColors(colors: IntArray?) {
        if (mColors !== colors) {
            mColors = colors
            refreshPalette()
        }
    }

    fun setSelectedColor(color: Int) {
        if (mSelectedColor != color) {
            mSelectedColor = color
            refreshPalette()
        }
    }

    fun setColorContentDescriptions(colorContentDescriptions: Array<String>?) {
        if (mColorContentDescriptions !== colorContentDescriptions) {
            mColorContentDescriptions = colorContentDescriptions
            refreshPalette()
        }
    }

    private fun refreshPalette() {
        val palette = mPalette ?: return
        val colors = mColors ?: return
        palette.drawPalette(colors, mSelectedColor, mColorContentDescriptions)
    }

    fun getColors(): IntArray? = mColors

    fun getSelectedColor(): Int = mSelectedColor

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putIntArray(KEY_COLORS, mColors)
        outState.putInt(KEY_SELECTED_COLOR, mSelectedColor)
        outState.putStringArray(KEY_COLOR_CONTENT_DESCRIPTIONS, mColorContentDescriptions)
    }

    companion object {
        const val SIZE_LARGE = 1
        const val SIZE_SMALL = 2

        protected const val KEY_TITLE_ID = "title_id"
        protected const val KEY_COLORS = "colors"
        protected const val KEY_COLOR_CONTENT_DESCRIPTIONS = "color_content_descriptions"
        protected const val KEY_SELECTED_COLOR = "selected_color"
        protected const val KEY_COLUMNS = "columns"
        protected const val KEY_SIZE = "size"

        @JvmStatic
        fun newInstance(titleResId: Int, colors: IntArray?, selectedColor: Int, columns: Int, size: Int): ColorPickerDialog {
            return ColorPickerDialog().apply {
                initialize(titleResId, colors, selectedColor, columns, size)
            }
        }
    }
}
