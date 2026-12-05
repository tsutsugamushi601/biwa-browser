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
import androidx.annotation.IntDef
import androidx.fragment.app.DialogFragment
import jp.hazuki.yuzubrowser.legacy.R

class SelectActionDialog : DialogFragment() {

    @Retention(AnnotationRetention.SOURCE)
    @IntDef(EDIT, DELETE)
    annotation class ActionMode

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        @Suppress("DEPRECATION")
        val ua = arguments!!.getSerializable(ENCODING) as WebTextEncode
        val builder = AlertDialog.Builder(activity)
        builder.setTitle(ua.encoding)
            .setItems(R.array.edit_user_agent) { _, which ->
                val parent = parentFragment
                if (parent is OnActionSelect) {
                    parent.onActionSelected(which, arguments!!.getInt(POS), ua)
                }
            }
            .setNegativeButton(R.string.cancel, null)
        return builder.create()
    }

    interface OnActionSelect {
        fun onActionSelected(@ActionMode mode: Int, position: Int, userAgent: WebTextEncode)
    }

    companion object {
        private const val POS = "pos"
        private const val ENCODING = "enc"

        const val EDIT = 0
        const val DELETE = 1

        @JvmStatic
        fun newInstance(position: Int, encode: WebTextEncode): SelectActionDialog {
            val dialog = SelectActionDialog()
            val bundle = Bundle()
            bundle.putInt(POS, position)
            bundle.putSerializable(ENCODING, encode)
            dialog.arguments = bundle
            return dialog
        }
    }
}
