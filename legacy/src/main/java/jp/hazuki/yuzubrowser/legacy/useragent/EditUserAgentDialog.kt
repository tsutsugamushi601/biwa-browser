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

package jp.hazuki.yuzubrowser.legacy.useragent

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.text.TextUtils
import android.view.LayoutInflater
import android.widget.EditText
import androidx.fragment.app.DialogFragment
import jp.hazuki.yuzubrowser.legacy.R

class EditUserAgentDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val view = LayoutInflater.from(activity).inflate(R.layout.useragent_add, null)
        val nameEditText = view.findViewById<EditText>(R.id.nameEditText)
        val uaEditText = view.findViewById<EditText>(R.id.uaEditText)

        nameEditText.setText(arguments!!.getString(NAME))
        uaEditText.setText(arguments!!.getString(UA))

        return AlertDialog.Builder(activity)
            .setTitle(R.string.add)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (TextUtils.isEmpty(nameEditText.text))
                    return@setPositiveButton

                val parent = parentFragment
                if (parent is OnEditedUserAgent) {
                    parent.onEdited(arguments!!.getInt(POS),
                        nameEditText.text.toString()
                            .trim { it <= ' ' }.replace("\n", ""),
                        uaEditText.text.toString())
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    interface OnEditedUserAgent {
        fun onEdited(position: Int, name: String, ua: String)
    }

    companion object {
        private const val POS = "pos"
        private const val NAME = "name"
        private const val UA = "ua"

        @JvmStatic
        fun newInstance(): EditUserAgentDialog {
            return newInstance(-1, "", "")
        }

        @JvmStatic
        fun newInstance(pos: Int, userAgent: UserAgent): EditUserAgentDialog {
            return newInstance(pos, userAgent.name, userAgent.useragent)
        }

        private fun newInstance(pos: Int, name: String, ua: String): EditUserAgentDialog {
            val dialog = EditUserAgentDialog()
            val bundle = Bundle()
            bundle.putInt(POS, pos)
            bundle.putString(NAME, name)
            bundle.putString(UA, ua)
            dialog.arguments = bundle
            return dialog
        }
    }
}
