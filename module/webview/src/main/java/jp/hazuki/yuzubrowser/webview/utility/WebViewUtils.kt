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

package jp.hazuki.yuzubrowser.webview.utility

import android.content.Context
import android.webkit.WebViewDatabase
import jp.hazuki.yuzubrowser.webview.CustomWebView

object WebViewUtils {

    @JvmStatic
    @Suppress("DEPRECATION")
    fun getHttpAuthUsernamePassword(context: Context, webView: CustomWebView, host: String?, realm: String?): Array<String>? {
        return WebViewDatabase.getInstance(context).getHttpAuthUsernamePassword(host, realm)
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun setHttpAuthUsernamePassword(context: Context, webView: CustomWebView,
                                    host: String?, realm: String?, username: String?, password: String?) {
        WebViewDatabase.getInstance(context).setHttpAuthUsernamePassword(host, realm, username, password)
    }
}
