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
import android.content.Context
import android.text.InputType
import android.view.LayoutInflater
import android.webkit.HttpAuthHandler
import android.widget.CheckBox
import android.widget.EditText
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.utility.WebViewUtils

class HttpAuthRequestDialog(private val mContext: Context) {

    fun requestHttpAuth(view: CustomWebView, handler: HttpAuthHandler, host: String?, realm: String?) {
        var username: String? = null
        var password: String? = null

        if (handler.useHttpAuthUsernamePassword()) {
            val credentials = WebViewUtils.getHttpAuthUsernamePassword(mContext, view, host, realm)
            if (credentials != null && credentials.size == 2) {
                username = credentials[0]
                password = credentials[1]
            }
        }

        if (username == null || password == null) {
            val dialogView = LayoutInflater.from(mContext).inflate(R.layout.http_auth_dialog, null)
            val nameEditText = dialogView.findViewById<EditText>(R.id.nameEditText)
            val passEditText = dialogView.findViewById<EditText>(R.id.passEditText)
            val checkBox = dialogView.findViewById<CheckBox>(R.id.checkBox)

            checkBox.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    passEditText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    passEditText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            }

            AlertDialog.Builder(mContext)
                .setTitle(R.string.login)
                .setView(dialogView)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val newUsername = nameEditText.text.toString()
                    val newPassword = passEditText.text.toString()
                    WebViewUtils.setHttpAuthUsernamePassword(mContext, view, host, realm, newUsername, newPassword)
                    handler.proceed(newUsername, newPassword)
                }
                .setNegativeButton(android.R.string.cancel) { _, _ -> handler.cancel() }
                .setOnCancelListener { handler.cancel() }
                .show()
        } else {
            handler.proceed(username, password)
        }
    }
}
