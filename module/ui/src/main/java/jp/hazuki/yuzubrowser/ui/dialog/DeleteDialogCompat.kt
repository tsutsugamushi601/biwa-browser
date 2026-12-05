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

package jp.hazuki.yuzubrowser.ui.dialog

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.os.Bundle
import androidx.fragment.app.DialogFragment

class DeleteDialogCompat : DialogFragment() {

    private var canOkPress = true

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val arguments = requireArguments()
        return AlertDialog.Builder(activity)
            .setTitle(arguments.getString(TITLE))
            .setMessage(arguments.getString(MES))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (canOkPress) {
                    canOkPress = false
                    (parentFragment as? OnDelete)?.onDelete(arguments.getInt(POS))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    fun interface OnDelete {
        fun onDelete(position: Int)
    }

    companion object {
        private const val POS = "pos"
        private const val TITLE = "title"
        private const val MES = "mes"

        @JvmStatic
        fun newInstance(context: Context?, title: Int, message: Int, pos: Int): DeleteDialogCompat =
            newInstance(context!!.getString(title), context.getString(message), pos)

        @JvmStatic
        fun newInstance(title: String?, message: String?, pos: Int): DeleteDialogCompat {
            return DeleteDialogCompat().apply {
                arguments = Bundle().apply {
                    putString(TITLE, title)
                    putString(MES, message)
                    putInt(POS, pos)
                }
            }
        }
    }
}
