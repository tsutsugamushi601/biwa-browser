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

package jp.hazuki.yuzubrowser.webview

import android.content.Context
import android.view.ContextThemeWrapper

/**
 * タブの WebView に渡す Context。
 *
 * targetSdk 33 以降の WebView は、渡された Context のテーマが暗い（isLightTheme=false）時だけ
 * ページを暗くし（algorithmic darkening）、ページに prefers-color-scheme: dark を伝える。
 * アプリが明るいテーマのままでも「Webテーマ」でページを暗くできるよう、
 * タブごとにこの Context のテーマだけを切り替える。
 */
class WebThemeContext(base: Context, dark: Boolean) :
    ContextThemeWrapper(base, if (dark) R.style.BiwaWebContent_Dark else R.style.BiwaWebContent_Light) {

    var isDark: Boolean = dark
        private set

    /** 暗いかどうかを変える。変わった時は true（WebView に設定を読み直させる必要がある）。 */
    fun setDark(dark: Boolean): Boolean {
        if (isDark == dark) return false
        isDark = dark
        theme.applyStyle(if (dark) R.style.BiwaWebContent_Dark else R.style.BiwaWebContent_Light, true)
        return true
    }

    companion object {
        /** その Web テーマで、ページを暗い側として扱うか。 */
        fun isDarkWebTheme(webTheme: Int): Boolean = when (webTheme) {
            YuzuWebSettings.WEB_THEME_DARK,
            YuzuWebSettings.WEB_THEME_PREFER_WEB_OVER_FORCE_DARK,
            YuzuWebSettings.WEB_THEME_FORCE_DARK -> true
            else -> false
        }
    }
}
