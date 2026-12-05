/*
 * Copyright (C) 2026 Biwa Browser contributors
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

package jp.hazuki.yuzubrowser.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import java.util.Locale

/**
 * この WebView では開けない（開かせてもらえない）ページを、自分以外のブラウザへ渡す。
 *
 * Biwa 自身も「ブラウザ」として登録されているので、宛先を指定せずに渡すと Biwa に戻ってきてしまう。
 * そのため、自分以外で Custom Tabs に対応したブラウザを探して名指しで渡す（無ければ普通のブラウザ）。
 */
object ExternalBrowser {

    /**
     * Google のログイン画面か。Google は WebView でのログインを禁止している（disallowed_useragent）。
     * ページ全体の移動だけで判定する前提（iframe の中の accounts.google.com は対象外にすること）。
     */
    fun isGoogleSignIn(uri: Uri): Boolean {
        if (uri.scheme?.lowercase(Locale.ENGLISH) != "https") return false
        return uri.host?.lowercase(Locale.ENGLISH) == "accounts.google.com"
    }

    /** 渡せたら true。渡せるブラウザが無ければ false（そのまま WebView で開く）。 */
    fun open(context: Context, uri: Uri): Boolean {
        val browsers = findOtherBrowsers(context, uri)
        if (browsers.isEmpty()) return false

        val customTabsPackage = CustomTabsClient.getPackageName(context, browsers, true)
        try {
            if (customTabsPackage != null) {
                val intent = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                intent.intent.setPackage(customTabsPackage)
                intent.launchUrl(context, uri)
            } else {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage(browsers.first())
                    addCategory(Intent.CATEGORY_BROWSABLE)
                })
            }
            return true
        } catch (e: ActivityNotFoundException) {
            return false
        }
    }

    /** この URL を開けるブラウザのうち、自分以外の物。既定のブラウザを先頭にする。 */
    private fun findOtherBrowsers(context: Context, uri: Uri): List<String> {
        val pm = context.packageManager
        val self = context.packageName
        val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        val default = pm.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val all = pm.queryIntentActivities(view, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
            .filter { it != self && it != "android" }
            .distinct()
        return if (default != null && default in all) listOf(default) + (all - default) else all
    }
}
