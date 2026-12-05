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

package jp.hazuki.yuzubrowser.legacy.useragent

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import jp.hazuki.yuzubrowser.legacy.R

class DeleteUserAgentDialog : DialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return AlertDialog.Builder(activity)
            .setTitle(R.string.delete_ua)
            .setMessage(R.string.delete_ua_confirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val parent = parentFragment
                if (parent is OnDelete) {
                    parent.onDelete(arguments!!.getInt(POS))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    interface OnDelete {
        fun onDelete(position: Int)
    }

    companion object {
        private const val POS = "pos"

        @JvmStatic
        fun newInstance(pos: Int): DeleteUserAgentDialog {
            val deleteUserAgentDialog = DeleteUserAgentDialog()
            val bundle = Bundle()
            bundle.putInt(POS, pos)
            deleteUserAgentDialog.arguments = bundle
            return deleteUserAgentDialog
        }
    }
}
