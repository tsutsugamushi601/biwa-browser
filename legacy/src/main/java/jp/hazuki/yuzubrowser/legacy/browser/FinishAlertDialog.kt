/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.browser

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.os.Bundle
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.TextView
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.preference.CustomDialogPreference
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

class FinishAlertDialog private constructor(
    context: Context,
    attrs: AttributeSet?,
    private val mShowMessage: Boolean
) : CustomDialogPreference(context, attrs) {
    private var mPositiveLabel = android.R.string.ok
    private var mNegativeLabel = android.R.string.cancel
    private var mNeutralLabel = 0
    private var clearTabNo = -1

    fun interface OnClickListener {
        fun onClick(dialog: DialogInterface, which: Int, new_value: Int)
    }

    constructor(context: Context) : this(context, null, true)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, false)

    constructor(context: Context, showMessage: Boolean) : this(context, null, showMessage)

    fun setPositiveButton(id: Int): FinishAlertDialog {
        mPositiveLabel = id
        return this
    }

    fun setNegativeButton(id: Int): FinishAlertDialog {
        mNegativeLabel = id
        return this
    }

    fun setNeutralButton(id: Int): FinishAlertDialog {
        mNeutralLabel = id
        return this
    }

    fun setClearTabNo(clearTabNo: Int): FinishAlertDialog {
        this.clearTabNo = clearTabNo
        return this
    }

    override fun crateCustomDialog(): CustomDialogFragment {
        return FinishDialog.newInstance(mShowMessage, mPositiveLabel, mNegativeLabel, mNeutralLabel, clearTabNo)
    }

    class FinishDialog : CustomDialogFragment() {
        private var callBack: OnFinishDialogCallBack? = null

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val arguments = arguments!!
            val showMessage = arguments.getBoolean(SHOW_MESSAGE)
            val positive = arguments.getInt(POSITIVE)
            val negative = arguments.getInt(NEGATIVE)
            val neutral = arguments.getInt(NEUTRAL)
            val clearTabNo = arguments.getInt(CLEAR_TAB)

            val view = LayoutInflater.from(context).inflate(R.layout.finish_alert, null)
            val textView = view.findViewById<TextView>(R.id.textView)
            val cacheCheckBox = view.findViewById<CheckBox>(R.id.cacheCheckBox)
            val cookieCheckBox = view.findViewById<CheckBox>(R.id.cookieCheckBox)
            val databaseCheckBox = view.findViewById<CheckBox>(R.id.databaseCheckBox)
            val passwordCheckBox = view.findViewById<CheckBox>(R.id.passwordCheckBox)
            val formdataCheckBox = view.findViewById<CheckBox>(R.id.formdataCheckBox)
            val faviconCheckBox = view.findViewById<CheckBox>(R.id.faviconCheckBox)
            val closeallCheckBox = view.findViewById<CheckBox>(R.id.closeallCheckBox)
            val historyCheckBox = view.findViewById<CheckBox>(R.id.deleteHistoryCheckBox)
            val searchCheckBox = view.findViewById<CheckBox>(R.id.deleteSearchQueryCheckBox)
            val geoCheckBox = view.findViewById<CheckBox>(R.id.removeAllGeoPermissions)

            if (!showMessage)
                textView.visibility = View.GONE

            val def = AppPrefs.finish_alert_default.get()
            cacheCheckBox.isChecked = def and 0x01 != 0
            cookieCheckBox.isChecked = def and 0x02 != 0
            databaseCheckBox.isChecked = def and 0x04 != 0
            passwordCheckBox.isChecked = def and 0x08 != 0
            formdataCheckBox.isChecked = def and 0x10 != 0
            historyCheckBox.isChecked = def and 0x20 != 0
            searchCheckBox.isChecked = def and 0x40 != 0
            geoCheckBox.isChecked = def and 0x80 != 0
            faviconCheckBox.isChecked = def and 0x100 != 0

            if (!AppPrefs.save_last_tabs.get())
                closeallCheckBox.visibility = View.GONE
            //else
            //	closeallCheckBox.setChecked((def & 0x1000) != 0);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                formdataCheckBox.visibility = View.GONE
                formdataCheckBox.isChecked = false
            }

            val builder = AlertDialog.Builder(activity)
            builder.setTitle(if (showMessage) R.string.confirm else R.string.pref_clear_data_at_finish)
                .setView(view)
                .setPositiveButton(positive) { _, _ ->
                    var newSettings = 0
                    if (cacheCheckBox.isChecked)
                        newSettings = newSettings or 0x01
                    if (cookieCheckBox.isChecked)
                        newSettings = newSettings or 0x02
                    if (databaseCheckBox.isChecked)
                        newSettings = newSettings or 0x04
                    if (passwordCheckBox.isChecked)
                        newSettings = newSettings or 0x08
                    if (formdataCheckBox.isChecked)
                        newSettings = newSettings or 0x10
                    if (historyCheckBox.isChecked)
                        newSettings = newSettings or 0x20
                    if (searchCheckBox.isChecked)
                        newSettings = newSettings or 0x40
                    if (geoCheckBox.isChecked)
                        newSettings = newSettings or 0x80
                    if (faviconCheckBox.isChecked)
                        newSettings = newSettings or 0x100
                    if (closeallCheckBox.isChecked)
                        newSettings = newSettings or 0x1000

                    AppPrefs.finish_alert_default.set(newSettings)
                    AppPrefs.commit(context, AppPrefs.finish_alert_default)

                    callBack?.onFinishPositiveButtonClicked(clearTabNo, newSettings)
                }
                .setNegativeButton(negative, null)

            if (neutral != 0)
                builder.setNeutralButton(neutral) { _, _ ->
                    callBack?.onFinishNeutralButtonClicked(clearTabNo, def)
                }

            return builder.create()
        }

        override fun onAttach(context: Context) {
            super.onAttach(context)
            val activity = activity
            if (activity is OnFinishDialogCallBack)
                callBack = activity
        }

        override fun onDetach() {
            super.onDetach()
            callBack = null
        }

        companion object {
            private const val SHOW_MESSAGE = "message"
            private const val POSITIVE = "positive"
            private const val NEGATIVE = "negative"
            private const val NEUTRAL = "neutral"
            private const val CLEAR_TAB = "tab"

            @JvmStatic
            fun newInstance(showMessage: Boolean, positive: Int, negative: Int, neutral: Int, tabNo: Int): FinishDialog {
                val dialog = FinishDialog()
                val bundle = Bundle()
                bundle.putBoolean(SHOW_MESSAGE, showMessage)
                bundle.putInt(POSITIVE, positive)
                bundle.putInt(NEGATIVE, negative)
                bundle.putInt(NEUTRAL, neutral)
                bundle.putInt(CLEAR_TAB, tabNo)
                dialog.arguments = bundle
                return dialog
            }
        }
    }

    interface OnFinishDialogCallBack {
        fun onFinishPositiveButtonClicked(clearTabNo: Int, newSetting: Int)

        fun onFinishNeutralButtonClicked(clearTabNo: Int, newSetting: Int)
    }
}
