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

package jp.hazuki.yuzubrowser.legacy.tab.manager

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.pattern.action.WebSettingResetAction
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import jp.hazuki.yuzubrowser.webview.CustomWebView

class MainTabData : TabData {
    val tabView: View
    private val titleTextView: TextView
    private val loadingIcon: AnimatedVectorDrawable
    private val context: Context

    var resetAction: WebSettingResetAction? = null
    var isFinished = false
        private set
    private var bgTab = false
    var isStartDocument = false
    private var iconReceived = false
    var alertMode = 0
    var cookieMode = COOKIE_UNDEFINED
    var renderingMode = RENDERING_MODE_UNDEFINED

    constructor(web: CustomWebView, view: View) : super(web) {
        tabView = view
        titleTextView = view.findViewById(R.id.textView)
        context = view.context
        loadingIcon = context.getDrawable(R.drawable.ic_loading_circle_24dp) as AnimatedVectorDrawable
    }

    constructor(web: CustomWebView, view: View, data: TabIndexData) : super(web, data) {
        tabView = view
        titleTextView = view.findViewById(R.id.textView)
        context = view.context
        loadingIcon = context.getDrawable(R.drawable.ic_loading_circle_24dp) as AnimatedVectorDrawable
    }

    override fun onPageStarted(url: String?, favicon: Bitmap?) {
        super.onPageStarted(url, favicon)
        setText(url)
        isFinished = false
        isStartDocument = true
        iconReceived = false
        alertMode = ALERT_ALLOWED
        if (AppPrefs.toolbar_show_favicon.get()) {
            if (url.isInternal()) {
                removeIcon()
            } else {
                setIcon(loadingIcon)
                loadingIcon.start()
            }
        }
    }

    override fun onPageFinished(web: CustomWebView, url: String?) {
        super.onPageFinished(web, url)
        setText(title ?: url)
        isFinished = true
        if (bgTab) {
            bgTab = false
            //TODO: Restore this when Google fixes the bug where the WebView is blank after calling onPause followed by onResume.
            //if (AppPrefs.pause_web_tab_change.get())
            //    mWebView.onPause();
        }
        if (AppPrefs.toolbar_show_favicon.get() && !url.isInternal() && !iconReceived) {
            setIcon(context.getDrawable(R.drawable.ic_page_white_24px))
        }
    }

    override fun onReceivedTitle(title: String?) {
        super.onReceivedTitle(title)
        setText(this.title)
    }

    fun onReceivedIcon(bitmap: Bitmap?) {
        if (loadingIcon.isRunning) {
            loadingIcon.stop()
        }
        iconReceived = true
        if (AppPrefs.toolbar_show_favicon.get()) {
            setIcon(BitmapDrawable(context.resources, bitmap))
        }
    }

    override fun onStateChanged(title: String?, url: String?, originalUrl: String?, progress: Int, isLoading: Boolean, faviconManager: FaviconManager) {
        super.onStateChanged(title, url, originalUrl, progress, isLoading, faviconManager)
        setText(title ?: url)

        if (originalUrl != null && AppPrefs.toolbar_show_favicon.get()) {
            if (originalUrl.isInternal()) {
                removeIcon()
            } else {
                setIcon(BitmapDrawable(context.resources, faviconManager[originalUrl]))
            }
        }
    }

    fun onMoveTabToBackground(res: Resources, theme: Resources.Theme?) {
        val themedata = ThemeData.getInstance()
        val background = themedata?.tabBackgroundNormal
        if (background != null)
            tabView.background = background
        else
            tabView.setBackgroundResource(R.drawable.tab_background_normal)

        titleTextView.setTextColor(when {
            isPinning -> themedata?.tabTextColorPin.ifSet()
                ?: ResourcesCompat.getColor(res, R.color.tab_text_color_pinning, theme)
            isNavLock -> themedata?.tabTextColorLock.ifSet()
                ?: ResourcesCompat.getColor(res, R.color.tab_text_color_locked, theme)
            else -> themedata?.tabTextColorNormal.ifSet()
                ?: ResourcesCompat.getColor(res, R.color.tab_text_color_normal, theme)
        })
    }

    fun onMoveTabToForeground(res: Resources, theme: Resources.Theme?) {
        val themedata = ThemeData.getInstance()
        val background = themedata?.tabBackgroundSelect
        val accentColor = themedata?.tabAccentColor ?: 0
        if (background != null) {
            tabView.background = background
        } else if (accentColor != 0) {
            val drawable = res.getDrawable(R.drawable.tab_background_selected, theme) as LayerDrawable
            val accent = drawable.findDrawableByLayerId(R.id.tabAccent) as GradientDrawable
            val px = (res.displayMetrics.density * 3 + 0.5f).toInt()
            accent.setStroke(px, accentColor)
            tabView.background = drawable
        } else {
            tabView.setBackgroundResource(R.drawable.tab_background_selected)
        }

        val progressColor = themedata?.progressColor ?: 0
        if (progressColor != 0) {
            loadingIcon.setTint(progressColor)
        }

        titleTextView.setTextColor(when {
            isPinning -> themedata?.tabTextColorPin.ifSet()
                ?: ResourcesCompat.getColor(res, R.color.tab_text_color_pinning, theme)
            isNavLock -> themedata?.tabTextColorLock.ifSet()
                ?: ResourcesCompat.getColor(res, R.color.tab_text_color_locked, theme)
            else -> themedata?.tabTextColorSelect.ifSet()
                ?: ResourcesCompat.getColor(res, R.color.tab_text_color_selected, theme)
        })
    }

    fun invalidateView(isCurrent: Boolean, res: Resources, theme: Resources.Theme?) {
        if (isCurrent)
            onMoveTabToForeground(res, theme)
        else
            onMoveTabToBackground(res, theme)
    }

    fun setUpBgTab() {
        bgTab = true
    }

    val isEnableCookie: Boolean
        get() = if (cookieMode == COOKIE_UNDEFINED) {
            !AppPrefs.private_mode.get() && AppPrefs.accept_cookie.get()
        } else {
            cookieMode == COOKIE_ENABLE
        }

    val isAlertAllowed: Boolean
        get() = alertMode >= 0

    fun resetRenderingMode() {
        renderingMode = RENDERING_MODE_UNDEFINED
    }

    private fun setText(text: String?) {
        titleTextView.text = text
    }

    private fun setIcon(drawable: Drawable?) {
        if (drawable == null) return
        val size = titleTextView.height - titleTextView.paddingTop - titleTextView.paddingBottom
        drawable.setBounds(0, 0, size, size)
        titleTextView.setCompoundDrawables(drawable, null, null, null)
    }

    private fun removeIcon() {
        titleTextView.setCompoundDrawables(null, null, null, null)
    }

    companion object {
        const val COOKIE_ENABLE = 1
        const val COOKIE_DISABLE = 0
        const val COOKIE_UNDEFINED = -1

        const val ALERT_ALLOWED = 0
        const val ALERT_MULTIPULE = 1
        const val ALERT_BLOCKED = -1

        const val RENDERING_MODE_UNDEFINED = -1

        /** Internal pages (biwa:) get no favicon. A missing URL behaves like a normal page. */
        private fun String?.isInternal() = this?.startsWith("biwa:") == true

        /** A theme colour of 0 means "not set", so the default colour is used instead. */
        private fun Int?.ifSet(): Int? = this?.takeIf { it != 0 }
    }
}
