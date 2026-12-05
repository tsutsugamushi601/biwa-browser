/*
 * Copyright (c) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.settings.preference

import android.content.Context
import android.content.DialogInterface
import android.content.res.TypedArray
import android.util.AttributeSet
import androidx.appcompat.app.AlertDialog
import androidx.preference.DialogPreference
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.preference.SeekBarPreferenceController
import jp.hazuki.yuzubrowser.ui.preference.YuzuPreferenceDialog

class WebTextSizePreference(context: Context, attrs: AttributeSet?) : DialogPreference(context, attrs) {
    private var mValue = 0

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any? {
        return a.getInt(index, -1)
    }

    @Deprecated("Deprecated in Java")
    override fun onSetInitialValue(restorePersistedValue: Boolean, defaultValue: Any?) {
        setValue(if (restorePersistedValue) getPersistedInt(mValue) else defaultValue as Int)
    }

    fun setValue(value: Int) {
        mValue = value
        persistInt(value)
    }

    class SizeDialog : YuzuPreferenceDialog() {
        private var mSeekbarController: SeekBarPreferenceController? = null

        override fun onPrepareDialogBuilder(builder: AlertDialog.Builder) {
            val pref = getParentPreference<WebTextSizePreference>()

            val controller = object : SeekBarPreferenceController(context!!) {
                override fun onClick(dialog: DialogInterface, which: Int) {
                    super.onClick(dialog, which)
                }
            }
            mSeekbarController = controller
            controller.setSeekMin(1)
            controller.setSeekMax(300)
            controller.value = pref.mValue
            controller.onPrepareDialogBuilder(builder)
            builder.setTitle(R.string.pref_text_size)
        }

        override fun onDialogClosed(positiveResult: Boolean) {
            if (positiveResult) {
                val pref = getParentPreference<WebTextSizePreference>()
                val value = getLastValue()
                if (value >= 0) {
                    if (pref.callChangeListener(value)) {
                        mSeekbarController?.value = value
                        pref.setValue(value)
                    }
                }
            }
        }

        private fun getLastValue(): Int {
            return mSeekbarController!!.currentValue
        }

        companion object {
            @JvmStatic
            fun newInstance(preference: Preference): YuzuPreferenceDialog {
                return newInstance(SizeDialog(), preference)
            }
        }
    }
}
