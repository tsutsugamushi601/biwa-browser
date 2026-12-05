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

package jp.hazuki.yuzubrowser.legacy.webencode

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.widget.EditText
import androidx.fragment.app.DialogFragment
import jp.hazuki.yuzubrowser.legacy.R

class EditWebTextEncodeDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = LayoutInflater.from(activity).inflate(R.layout.webencode_add, null)
        val encodeEditText = view.findViewById<EditText>(R.id.encodeEditText)

        encodeEditText.setText(arguments!!.getString(ENCODING))

        return AlertDialog.Builder(activity)
            .setTitle(R.string.add)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (TextUtils.isEmpty(encodeEditText.text))
                    return@setPositiveButton

                val parent = parentFragment
                if (parent is OnEditedWebTextEncode) {
                    parent.onEdited(arguments!!.getInt(POS), encodeEditText.text.toString())
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    interface OnEditedWebTextEncode {
        fun onEdited(position: Int, name: String)
    }

    companion object {
        private const val POS = "pos"
        private const val ENCODING = "enc"

        @JvmStatic
        fun newInstance(): EditWebTextEncodeDialog {
            return newInstance(-1, "")
        }

        @JvmStatic
        fun newInstance(pos: Int, encode: WebTextEncode): EditWebTextEncodeDialog {
            return newInstance(pos, encode.encoding)
        }

        private fun newInstance(pos: Int, encoding: String): EditWebTextEncodeDialog {
            val dialog = EditWebTextEncodeDialog()
            val bundle = Bundle()
            bundle.putInt(POS, pos)
            bundle.putString(ENCODING, encoding)
            dialog.arguments = bundle
            return dialog
        }
    }
}
