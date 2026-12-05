/*
 * Copyright (C) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.resblock

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import androidx.fragment.app.DialogFragment
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.resblock.checker.NormalChecker
import jp.hazuki.yuzubrowser.legacy.resblock.data.EmptyImageData
import jp.hazuki.yuzubrowser.legacy.resblock.data.EmptyStringData

class CheckerEditDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = LayoutInflater.from(activity).inflate(R.layout.resource_block_add_dialog, null)
        val resTypeSpinner = view.findViewById<Spinner>(R.id.resTypeSpinner)
        val urlEditText = view.findViewById<EditText>(R.id.urlEditText)
        val whiteCheckBox = view.findViewById<CheckBox>(R.id.whiteCheckBox)

        @Suppress("DEPRECATION")
        val checker = arguments!!.getSerializable(CHECKER) as NormalChecker?
        if (checker != null) {
            resTypeSpinner.setSelection(checker.action.getTypeId())
            urlEditText.setText(checker.url)
            whiteCheckBox.isChecked = checker.isWhite
        }

        return AlertDialog.Builder(activity)
            .setTitle(R.string.resblock_edit)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val data: ResourceData = when (resTypeSpinner.selectedItemPosition) {
                    ResourceData.EMPTY_STRING_DATA -> EmptyStringData()
                    ResourceData.EMPTY_IMAGE_DATA -> EmptyImageData()
                    else -> throw IllegalStateException("unknown selection:" + resTypeSpinner.selectedItemPosition)
                }

                val index = arguments!!.getInt(INDEX, -1)
                val new_checker: ResourceChecker = NormalChecker(data, urlEditText.text.toString(), whiteCheckBox.isChecked)
                val parent = parentFragment
                if (parent is OnCheckerEdit) {
                    parent.onCheckerEdited(index, new_checker)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    interface OnCheckerEdit {
        fun onCheckerEdited(index: Int, checker: ResourceChecker)
    }

    companion object {
        private const val INDEX = "index"
        private const val CHECKER = "checker"

        @JvmStatic
        fun newInstance(index: Int, checker: NormalChecker?): DialogFragment {
            val dialog: DialogFragment = CheckerEditDialog()
            val bundle = Bundle()
            bundle.putInt(INDEX, index)
            bundle.putSerializable(CHECKER, checker)
            dialog.arguments = bundle
            return dialog
        }
    }
}
