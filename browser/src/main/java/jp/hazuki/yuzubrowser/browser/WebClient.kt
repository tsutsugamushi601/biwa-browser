/*
 * Copyright (C) 2017-2021 Hazuki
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

import jp.hazuki.yuzubrowser.browser.security.SslWarning
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import jp.hazuki.yuzubrowser.browser.media.MediaBridge
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.View
import android.webkit.*
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewMediaIntegrityApiStatusConfig
import android.widget.TextView
import android.widget.Toast
import jp.hazuki.yuzubrowser.adblock.*
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.adblock.ui.abp.AbpFilterSubscribeDialog
import jp.hazuki.yuzubrowser.adblock.ui.original.AdBlockActivity
import jp.hazuki.yuzubrowser.bookmark.view.BookmarkActivity
import jp.hazuki.yuzubrowser.core.cache.SoftCache
import jp.hazuki.yuzubrowser.core.toCurrentInternalUrl
import jp.hazuki.yuzubrowser.core.utility.extensions.*
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import jp.hazuki.yuzubrowser.core.utility.utils.ui
import jp.hazuki.yuzubrowser.download.*
import jp.hazuki.yuzubrowser.core.utility.utils.FileUtils
import jp.hazuki.yuzubrowser.download.core.data.DownloadFile
import jp.hazuki.yuzubrowser.download.core.utils.DangerousDownload
import jp.hazuki.yuzubrowser.download.core.data.DownloadRequest
import jp.hazuki.yuzubrowser.download.core.data.EncodedImage
import jp.hazuki.yuzubrowser.download.pdf.PdfViewer
import jp.hazuki.yuzubrowser.download.ui.DownloadListActivity
import jp.hazuki.yuzubrowser.download.ui.FastDownloadActivity
import jp.hazuki.yuzubrowser.download.ui.fragment.DownloadDialog
import jp.hazuki.yuzubrowser.favicon.FaviconAsyncManager
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import jp.hazuki.yuzubrowser.history.presenter.BrowserHistoryActivity
import jp.hazuki.yuzubrowser.history.repository.BrowserHistoryAsyncManager
import jp.hazuki.yuzubrowser.legacy.Constants
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.browser.*
import jp.hazuki.yuzubrowser.legacy.debug.DebugActivity
import jp.hazuki.yuzubrowser.legacy.help.getHelpResponse
import jp.hazuki.yuzubrowser.legacy.help.isHelpUrl
import jp.hazuki.yuzubrowser.legacy.pattern.action.OpenOthersPatternAction
import jp.hazuki.yuzubrowser.legacy.pattern.action.WebSettingPatternAction
import jp.hazuki.yuzubrowser.legacy.pattern.action.WebSettingResetAction
import jp.hazuki.yuzubrowser.legacy.pattern.url.PatternUrlManager
import jp.hazuki.yuzubrowser.legacy.readitlater.ReadItLaterActivity
import jp.hazuki.yuzubrowser.legacy.resblock.ResourceBlockListActivity
import jp.hazuki.yuzubrowser.legacy.resblock.ResourceBlockManager
import jp.hazuki.yuzubrowser.legacy.resblock.ResourceChecker
import jp.hazuki.yuzubrowser.legacy.settings.activity.MainSettingsActivity
import jp.hazuki.yuzubrowser.legacy.speeddial.SpeedDialAsyncManager
import jp.hazuki.yuzubrowser.legacy.speeddial.SpeedDialHtml
import jp.hazuki.yuzubrowser.legacy.tab.manager.MainTabData
import jp.hazuki.yuzubrowser.legacy.toolbar.sub.GeolocationPermissionToolbar
import jp.hazuki.yuzubrowser.legacy.userjs.UserScript
import jp.hazuki.yuzubrowser.legacy.userjs.UserScriptDatabase
import jp.hazuki.yuzubrowser.legacy.utils.DisplayUtils
import jp.hazuki.yuzubrowser.legacy.utils.WebDownloadUtils
import jp.hazuki.yuzubrowser.legacy.utils.WebUtils
import jp.hazuki.yuzubrowser.legacy.utils.extensions.setClipboardWithToast
import jp.hazuki.yuzubrowser.legacy.webkit.TabType
import jp.hazuki.yuzubrowser.legacy.webkit.WebUploadHandler
import jp.hazuki.yuzubrowser.legacy.webrtc.WebPermissionsDao
import jp.hazuki.yuzubrowser.legacy.webrtc.WebRtcPermission
import jp.hazuki.yuzubrowser.ui.dialog.JsAlertDialog
import jp.hazuki.yuzubrowser.ui.extensions.blockObscuredTouches
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.settings.PreferenceConstants
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import jp.hazuki.yuzubrowser.ui.utils.checkStoragePermission
import jp.hazuki.yuzubrowser.ui.widget.longToast
import jp.hazuki.yuzubrowser.webview.PageColorFilter
import jp.hazuki.yuzubrowser.webview.CustomWebChromeClient
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.CustomWebViewClient
import jp.hazuki.yuzubrowser.webview.WebNavigation
import jp.hazuki.yuzubrowser.webview.WebViewRenderingManager
import jp.hazuki.yuzubrowser.webview.utility.WebViewUtility
import jp.hazuki.yuzubrowser.webview.utility.getUserAgent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.biwa.core.miningShouldBlock
import org.biwa.core.urlStripTracking
import java.net.URISyntaxException
import java.text.DateFormat
import java.util.*
import kotlin.concurrent.thread

class WebClient(
    private val activity: BrowserBaseActivity,
    private val controller: BrowserController,
    private val abpDatabase: AbpDatabase,
    private val webPermissionsDao: WebPermissionsDao,
    faviconManager: FaviconManager
) : WebViewUtility {
    /** [onWebReady] の後か。それまでは CookieManager に触らない */
    private var webReady = false
    private val patternManager = PatternUrlManager(activity.applicationContext)
    private val speedDialManager = SpeedDialAsyncManager(activity.applicationContext)
    private val speedDialHtml = SpeedDialHtml(activity.applicationContext)
    private val faviconManager = FaviconAsyncManager(faviconManager)
    private val webViewRenderingManager = WebViewRenderingManager()
    private val scrollableToolbarHeight = { controller.appBarLayout.totalScrollRange + controller.pagePaddingHeight }
    private var browserHistoryManager: BrowserHistoryAsyncManager? = null
    private var resourceCheckerList: ArrayList<ResourceChecker>? = null
    private var adBlockController: AdBlockController? = null
        set(value) {
            field = value
            AdBlockWebBridge.controller = value
            AdShieldGuard.enabled = value != null
        }
    /** マイニング対策（組み込みの一覧と照合は Rust コアの biwa-adblock の mining）。 */
    @Volatile
    private var miningProtect = false
    /** 記録係用: タブ（WebView の番号）ごとの読み込み開始の時刻 */
    private val pageStartNanos = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val adblockStats = RequestCheckStats("adblock")
    private val miningStats = RequestCheckStats("mining")
    private var userScriptList: ArrayList<UserScript>? = null
    private var webUploadHandler: WebUploadHandler? = null

    init {
        // WebView を作る前に（見た目の非表示のスクリプトと Service Worker の遮断）
        AdBlockWebBridge.install()
        // Ad-Shield 入りと分かったサイトにだけ文書の始めに入れるスクリプト
        AdShieldGuard.init(activity)
        // 「広告ブロックを切ってください」の幕を、聞いてから消す
        WallGuard.install(activity)
        // https で開けなかったサイトの覚え（7日）を読む
        HttpsFirst.init(activity)
        // ページの動画・音声の再生をアプリへ知らせる（アプリを閉じても音を続けるため）
        MediaBridge.install()
    }

    var isEnableHistory
        get() = browserHistoryManager != null
        set(enable) {
            if (enable == (browserHistoryManager != null)) return

            browserHistoryManager = if (enable) {
                BrowserHistoryAsyncManager(activity)
            } else {
                browserHistoryManager?.destroy()
                null
            }
        }

    var isEnableUserScript
        get() = userScriptList != null
        set(value) {
            if (value == isEnableUserScript) return

            resetUserScript(value)
        }

    var isEnableAdBlock
        get() = adBlockController != null
        set(value) {
            if (value == isEnableAdBlock) return

            adBlockController = if (value) AdBlockController(activity, abpDatabase.abpDao()) else null
        }

    /** 証明書エラーの警告（進むを選んだサイトも覚えておき、ページ情報で使う） */
    val sslWarning by lazy { SslWarning(activity) }

    fun updateAdBlockList() {
        adBlockController?.update()
    }

    fun destroy() {
        sslWarning.dismiss()
        if (AdBlockWebBridge.controller === adBlockController) AdBlockWebBridge.controller = null
        browserHistoryManager?.destroy()
        browserHistoryManager = null
        webUploadHandler?.destroy()
        webUploadHandler = null
        speedDialManager.destroy()
        faviconManager.destroy()
    }

    fun webUploadResult(resultCode: Int, data: Intent?) {
        webUploadHandler?.onActivityResult(resultCode, data)
    }

    fun onPreferenceReset() {
        patternManager.load(activity.applicationContext)
        webViewRenderingManager.onPreferenceReset(
            AppPrefs.rendering.get(),
            AppPrefs.night_mode_color.get(),
            AppPrefs.night_mode_bright.get())

        isEnableHistory = !AppPrefs.private_mode.get() && AppPrefs.save_history.get()
        AdShieldGuard.persist = isEnableHistory
        WallGuard.persist = isEnableHistory

        resourceCheckerList = if (AppPrefs.resblock_enable.get()) {
            ResourceBlockManager(activity.applicationContext).list
        } else {
            null
        }

        adBlockController = if (AppPrefs.ad_block.get()) {
            AdBlockController(activity.applicationContext, abpDatabase.abpDao())
        } else {
            null
        }
        miningProtect = AppPrefs.mining_protect.get()

        controller.tabManager.loadedData.forEach {
            val webView = it.mWebView
            initWebSetting(webView)
            webView.onPreferenceReset()
        }

        controller.tabManager.currentTabData?.let {
            controller.toolbarManager.notifyChangeWebState(it)
        }

        if (webReady) applyCookiePolicy()

        resetUserScript(AppPrefs.userjs_enable.get())
    }

    /**
     * WebView の読み込みが済んだ（BrowserActivity が最初のタブを作る直前）。CookieManager は WebView の起動を
     * 画面のスレッドで済ませてしまうので、それまでは触らない（Cookie の設定はここで当てる。ページはまだ開いていない）。
     */
    fun onWebReady() {
        webReady = true
        applyCookiePolicy()
    }

    private fun applyCookiePolicy() {
        val cookie = if (AppPrefs.private_mode.get())
            AppPrefs.accept_cookie.get() && AppPrefs.accept_cookie_private.get()
        else
            AppPrefs.accept_cookie.get()

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(cookie)

        val thirdCookie = cookie && AppPrefs.accept_third_cookie.get()
        controller.tabManager.loadedData.forEach {
            it.mWebView.setAcceptThirdPartyCookies(cookieManager, thirdCookie)
        }
    }

    fun initWebSetting(web: CustomWebView) {
        web.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY)
        web.setOverScrollModeMethod(View.OVER_SCROLL_IF_CONTENT_SCROLLS)

        applyRenderingMode(web, webViewRenderingManager.defaultMode)
        webViewRenderingManager.setWebViewRendering(web)
        web.setScrollableHeight(scrollableToolbarHeight)

        web.setMyWebChromeClient(MyWebChromeClient())
        web.setMyWebViewClient(mWebViewClient)

        web.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            onDownloadStart(web, url, userAgent, contentDisposition, mimetype, contentLength)
        }

        val setting = web.webSettings
        setting.setNeedInitialFocus(false)
        setting.defaultFontSize = 16
        setting.defaultFixedFontSize = 13
        setting.minimumLogicalFontSize = AppPrefs.minimum_font.get()
        setting.minimumFontSize = AppPrefs.minimum_font.get()

        setting.mixedContentMode = AppPrefs.mixed_content.get()
        setting.setSupportMultipleWindows(AppPrefs.newtab_blank.get() != BrowserManager.LOAD_URL_TAB_CURRENT)
        setting.textZoom = AppPrefs.text_size.get()
        setting.javaScriptEnabled = AppPrefs.javascript.get()


        setting.allowContentAccess = AppPrefs.allow_content_access.get()
        setting.defaultTextEncodingName = AppPrefs.default_encoding.get()
        setting.userAgentString =
            activity.getRealUserAgent(AppPrefs.user_agent.get(), AppPrefs.fake_chrome.get())
        setting.loadWithOverviewMode = AppPrefs.load_overview.get()
        setting.useWideViewPort = AppPrefs.web_wideview.get()
        setting.displayZoomButtons = AppPrefs.show_zoom_button.get()
        setting.cacheMode = AppPrefs.web_cache.get()
        setting.javaScriptCanOpenWindowsAutomatically = AppPrefs.web_popup.get()
        // 今の WebView が対応するのは NORMAL と TEXT_AUTOSIZING だけ（古い SINGLE_COLUMN・NARROW_COLUMNS は NORMAL 扱い）
        setting.layoutAlgorithm = when (AppPrefs.layout_algorithm.get()) {
            "TEXT_AUTOSIZING" -> WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            else -> WebSettings.LayoutAlgorithm.NORMAL
        }
        setting.loadsImagesAutomatically = !AppPrefs.block_web_images.get()

        val noPrivate = !AppPrefs.private_mode.get()
        setting.databaseEnabled = noPrivate && AppPrefs.web_db.get()
        setting.domStorageEnabled = noPrivate && AppPrefs.web_dom_db.get()
        setting.geolocationEnabled = noPrivate && AppPrefs.web_geolocation.get()
        setting.webTheme = AppPrefs.webTheme.get()

        setting.safeBrowsingEnabled = AppPrefs.safe_browsing.get()
        disableWebViewTracking(web.webView.settings)

        var webViewTheme: CustomWebView.WebViewTheme? = null
        val theme = ThemeData.getInstance()
        if (theme != null && theme.progressColor != 0) {
            val color = theme.progressColor
            val isDark = if (theme.refreshUseDark) activity.getResColor(R.color.deep_gray) else 0
            webViewTheme = CustomWebView.WebViewTheme(color, isDark)
        }
        web.setWebViewTheme(webViewTheme)
        web.swipeEnable = AppPrefs.pull_to_refresh.get()

        //if add to this, should also add to AbstractCacheWebView#settingWebView
    }

    fun loadUrl(tab: MainTabData, rawUrl: String, handleOpenInBrowser: Boolean) {
        val url = rawUrl.toCurrentInternalUrl()
        // ブックマークやアドレス欄から直接開いたときは shouldOverrideUrlLoading を通らないので、ここでも見る
        if (handOffGoogleSignIn(tab, Uri.parse(url))) return
        if (tab.isNavLock && !url.shouldLoadSameTabUser()) {
            controller.performNewTabLink(BrowserManager.LOAD_URL_TAB_NEW_RIGHT, tab, url, TabType.WINDOW)
            return
        }
        if (!checkUrl(tab, url, Uri.parse(url))) {
            if (!checkLoadPagePatternMatch(tab, url, handleOpenInBrowser))
                tab.mWebView.loadUrl(upgradeToHttps(tab.mWebView, url) ?: url)
        }
    }

    /**
     * Google のログイン画面は WebView では断られるので、設定が有効なら外部ブラウザで開く。
     * 渡せたら true。ログインのためだけに開いた空のタブは閉じる。
     */
    private fun handOffGoogleSignIn(data: MainTabData?, uri: Uri): Boolean {
        if (!AppPrefs.google_signin_handoff.get() || !ExternalBrowser.isGoogleSignIn(uri)) return false
        if (!ExternalBrowser.open(activity, uri)) return false

        activity.longToast(R.string.google_signin_handoff_toast)
        if (data != null && (data.mWebView.getUrl() == null || data.mWebView.isBackForwardListEmpty)) {
            controller.removeTab(controller.indexOf(data.id))
        }
        return true
    }

    /** 設定が入っていれば、追跡用の引数を外した URL（外す物が無ければ null）。 */
    private fun stripTracking(url: String): String? {
        if (!AppPrefs.strip_tracking_params.get()) return null
        return try {
            urlStripTracking(url)?.also { BiwaProbe.event("tracking_stripped", BiwaProbe.hostOf(url)) }
        } catch (e: RuntimeException) {
            null
        }
    }

    fun loadUrl(tab: MainTabData, rawUrl: String, target: Int, type: Int) {
        val url = rawUrl.toCurrentInternalUrl().let { stripTracking(it) ?: it }
        if (!checkNewTabLinkUser(target, tab, url, type))
            loadUrl(tab, url, target == BrowserManager.LOAD_URL_TAB_CURRENT_FORCE)
    }

    private fun checkNewTabLinkUser(perform: Int, tab: MainTabData, url: String, @TabType type: Int): Boolean {
        if (perform < 0)
            return false

        return when (perform) {
            BrowserManager.LOAD_URL_TAB_CURRENT, BrowserManager.LOAD_URL_TAB_CURRENT_FORCE -> false
            else -> !url.shouldLoadSameTabUser() && controller.performNewTabLink(perform, tab, url, type)
        }
    }

    private val mWebViewClient = object : CustomWebViewClient() {
        // Google はこの種類のブラウザでのログインを禁止しているので、ログイン画面は別のブラウザへ渡す（仕様 2-5）
        override fun shouldOpenExternally(web: CustomWebView, uri: Uri): Boolean =
            handOffGoogleSignIn(controller.getTabOrNull(web), uri)

        // リンクを開くとき、追跡用の引数（utm_source・fbclid など）を外し、http なら先に https で開き直す
        override fun rewriteMainFrameUrl(web: CustomWebView, url: String): String? {
            val stripped = stripTracking(url)
            val target = stripped ?: url
            if (httpsFirstEnabled()) {
                // https に上げたサイトが、同じホストの http へ転送して戻してきた（https に対応していない）
                HttpsFirst.redirectedBackToHttp(web.identityId, target)?.let { a ->
                    if (!AppPrefs.https_only.get()) {
                        HttpsFirst.allowHttp(a.host, remember = rememberHttpHosts())
                        return stripped
                    }
                    // 厳格モード: 黙って http で開かず、人に確かめる（同じ URL を返すとこの移動は止まる）
                    fallBackToHttp(web, a.copy(httpUrl = target), navigationCancelled = true)
                    return url
                }
            }
            return upgradeToHttps(web, target) ?: stripped
        }

        override fun shouldOverrideUrlLoading(web: CustomWebView, url: String, uri: Uri): Boolean {
            val data = controller.getTabOrNull(web) ?: return true

            val patternResult = checkLoadPagePatternMatch(data, url, false)

            if (patternResult || checkNewTabLinkAuto(getNewTabPerformType(data), data, url)) {
                if (web.getUrl() == null || data.mWebView.isBackForwardListEmpty) {
                    controller.removeTab(controller.indexOf(data.id))
                }
                return true
            }

            return checkUrl(data, url, uri)
        }

        override fun onPageStarted(web: CustomWebView, url: String, favicon: Bitmap?) {
            if (BiwaProbe.enabled) {
                pageStartNanos[web.identityId] = System.nanoTime()
                BiwaProbe.event("page_started", BiwaProbe.hostOf(url))
                BiwaProbe.span("page.onStarted") { handlePageStarted(web, url, favicon) }
            } else {
                handlePageStarted(web, url, favicon)
            }
        }

        private fun handlePageStarted(web: CustomWebView, url: String, favicon: Bitmap?) {
            // 戻る・進む（一番上のページの通信が来ない）や転送の後も、親ページの URL を今のページに合わせる
            web.mainFrameUrl = url
            val data = controller.getTabOrNull(web) ?: return

            if (AppPrefs.toolbar_auto_open.get()) {
                controller.expandToolbar()
                data.mWebView.isNestedScrollingEnabledMethod = false
            }
            if (controller.isEnableFindOnPage && controller.isFindOnPageAutoClose) {
                controller.isEnableFindOnPage = false
            }
            checkSettingsPatternMatch(data, url)

            applyUserScript(web, url, UserScript.RunAt.START)
            applySiteRules(web, url, atStart = true)

            data.onPageStarted(url, favicon)

            if (data === controller.currentTabData) {
                controller.notifyChangeWebState(data)
            }

            if (controller.isActivityPaused) {
                resumeWebViewTimers(data)
            }

            controller.stopAutoScroll()

            data.onStartPage()

            if (AppPrefs.save_tabs_for_crash.get())
                controller.tabManager.saveData()

            controller.tabManager.removeThumbnailCache(url)
        }

        override fun onDomContentLoaded(web: CustomWebView) {
            val data = controller.getTabOrNull(web) ?: return
            applyJavascriptInjection(data, web, data.url ?: web.getUrl() ?: "")
        }

        override fun onPageFinished(web: CustomWebView, url: String) {
            HttpsFirst.onPageFinished(web.identityId, url)
            if (BiwaProbe.enabled) {
                pageStartNanos.remove(web.identityId)?.let { BiwaProbe.record("page.load", System.nanoTime() - it) }
                BiwaProbe.span("page.onFinished") { handlePageFinished(web, url) }
                BiwaProbe.event("page_finished", BiwaProbe.hostOf(url))
            } else {
                handlePageFinished(web, url)
            }
        }

        private fun handlePageFinished(web: CustomWebView, url: String) {
            controller.onPageFinished()
            RequestCheckStats.log(adblockStats, miningStats, AdBlockWebBridge.cosmeticRustStats,
                AdBlockWebBridge.cosmeticAllStats, AdBlockWebBridge.dynamicUiStats, AdBlockWebBridge.dynamicRustStats, AdBlockWebBridge.dynamicAllStats)
            val data = controller.getTabOrNull(web) ?: return
            controller.onTabPageFinished(data)
            applyUserScript(web, url, UserScript.RunAt.IDLE)

            if (controller.isActivityPaused) {
                pauseWebViewTimers(data)
            }
            // 裏で開いたタブ・起動時に戻したタブは、読み込みが終わったら止める（表に出すと onResume）
            if (data !== controller.currentTabData && AppPrefs.pause_web_tab_change.get()) {
                web.onPause()
            }

            data.onPageFinished(web, url)

            controller.requestAdjustWebView()

            if (data === controller.currentTabData) {
                controller.notifyChangeWebState(data)

                web.view.postDelayed({
                    // 50ms の間にタブが替わったり、表示が止まって作り直したりしていたら何もしない
                    if (data === controller.currentTabData && data.mWebView === web) controller.adjustBrowserPadding(data)
                }, 50)
            }

            controller.tabManager.takeThumbnailIfNeeded(data)

            if (AppPrefs.save_tabs_for_crash.get())
                controller.tabManager.saveData()

            val originalUrl = data.originalUrl
            if (originalUrl != null && speedDialManager.isNeedUpdate(originalUrl)) {
                web.evaluateJavascript(Scripts.GET_ICON_URL) {
                    val iconUrl = if (it.startsWith('"') && it.endsWith('"')) it.substring(1, it.length - 1) else it

                    if (iconUrl.isEmpty() || iconUrl == "null") {
                        speedDialManager.updateAsync(originalUrl, faviconManager[originalUrl])
                    } else {
                        if (iconUrl.startsWith("data", ignoreCase = true)) {
                            EncodedImage(iconUrl)?.let { image ->
                                speedDialManager.updateAsync(originalUrl, image.image)
                            }
                        } else {
                            val userAgent = data.mWebView.getUserAgent()
                            GlobalScope.launch(Dispatchers.IO) {
                                val cookie = CookieManager.getInstance().getCookie(url)
                                val icon = controller.okHttpClient
                                    .getImage(iconUrl, userAgent, url, cookie)
                                speedDialManager.updateAsync(originalUrl, icon)
                            }
                        }
                    }
                }
            }
        }

        private fun applyJavascriptInjection(tab: MainTabData, web: CustomWebView, url: String) {
            if (tab.renderingMode >= 0) {
                applyRenderingMode(web, tab.renderingMode)
                tab.resetRenderingMode()
            }
            if (web.isInvertMode) {
                // 文書の始めに入っているはず。入れる機能がない古い WebView のための保険
                PageColorFilter.reapply(web.webView, web.renderingMode)
            }
            applyUserScript(web, url, UserScript.RunAt.END)
            applySiteRules(web, url, atStart = false)
        }

        override fun onPageChanged(web: CustomWebView, url: String, originalUrl: String, progress: Int, isLoading: Boolean) {
            controller.getTabOrNull(web)?.let { tab ->
                tab.onStateChanged(web.getTitle(), url, originalUrl, progress, isLoading, faviconManager)
                if (tab == controller.currentTabData) {
                    controller.notifyChangeWebState(tab)
                }
                checkSettingsPatternMatch(tab, url)
            }
            if (controller.isEnableFindOnPage && controller.isFindOnPageAutoClose) {
                controller.isEnableFindOnPage = false
            }
        }

        override fun onFormResubmission(web: CustomWebView, dontResend: Message, resend: Message) {
            AlertDialog.Builder(activity)
                .setTitle(web.getUrl())
                .setMessage(R.string.form_resubmit)
                .setPositiveButton(android.R.string.ok) { _, _ -> resend.sendToTarget() }
                .setNegativeButton(android.R.string.cancel) { _, _ -> dontResend.sendToTarget() }
                .setOnCancelListener { dontResend.sendToTarget() }
                .show()
        }

        override fun doUpdateVisitedHistory(web: CustomWebView, url: String, isReload: Boolean) {
            // 移動が決まった（サーバーが応えた）: https を試していたなら待ち時間での切り替えをやめる
            HttpsFirst.onCommitted(web.identityId, url)
            val data = controller.getTabOrNull(web)?.originalUrl ?: return

            browserHistoryManager?.add(data)
        }

        override fun onReceivedHttpAuthRequest(web: CustomWebView, handler: HttpAuthHandler, host: String, realm: String) {
            HttpAuthRequestDialog(activity).requestHttpAuth(web, handler, host, realm)
        }

        override fun onReceivedError(view: CustomWebView, errorCode: Int, description: CharSequence, url: Uri) {
            // https に上げて試したページが開けなかった: http に戻す（厳格モードなら人に確かめる）
            HttpsFirst.onMainFrameFailed(view.identityId, url.toString())?.let {
                fallBackToHttp(view, it)
                return
            }
            if (errorCode == ERROR_UNSUPPORTED_SCHEME && url.toString().equals("biwa:speeddial", true)) {
                view.view.postDelayed({ view.reload() }, 50)
            } else if (errorCode == ERROR_UNSUPPORTED_SCHEME && "yuzu".equals(url.scheme, true)) {
                // 更新前に保存したタブの yuzu: のページ。biwa: で読み直す
                view.loadUrl(url.toString().toCurrentInternalUrl())
            }
        }

        override fun onReceivedSslError(web: CustomWebView, handler: SslErrorHandler, error: SslError) {
            // こちらが勝手に https に上げたページの証明書が合わない（https を用意していないサイト）なら、警告ではなく http に戻す
            error.url?.let { HttpsFirst.onMainFrameFailed(web.identityId, it) }?.let {
                handler.cancel()
                fallBackToHttp(web, it)
                return
            }
            if (!AppPrefs.ssl_error_alert.get()) {
                handler.cancel()
                return
            }

            // 今のブラウザと同じく全画面で止める。進むのは「詳細」の奥から
            sslWarning.show(error, handler, error.getErrorMessages(activity))
        }

        override fun onRenderProcessGone(web: CustomWebView, didCrash: Boolean): Boolean {
            // true を返さないとアプリごと終わる。WebView は controller 側で捨てて作り直す
            controller.onRenderProcessGone(web, didCrash)
            return true
        }

        override fun shouldInterceptRequest(web: CustomWebView, request: WebResourceRequest): WebResourceResponse? {
            // span は記録を止めているときも、Perfetto で記録中なら区間だけ出す（:benchmark が読む）
            return BiwaProbe.span("net.intercept") { interceptRequest(web, request) }
        }

        private fun interceptRequest(web: CustomWebView, request: WebResourceRequest): WebResourceResponse? {
            if ("biwa".equals(request.url.scheme, ignoreCase = true)) {
                if (request.url.isHelpUrl()) {
                    return request.url.getHelpResponse(activity)
                }
                val action = request.url.schemeSpecificPart

                if (action != null) {
                    when {
                        "speeddial".equals(action, ignoreCase = true) -> return speedDialHtml.createResponse()
                        "speeddial/base.css" == action -> return speedDialHtml.baseCss
                        "speeddial/custom.css" == action -> return speedDialHtml.customCss
                        action.startsWith("speeddial/img/") -> return speedDialHtml.getImage(action)
                    }
                }
            }

            if ("file".equals(request.url.scheme, ignoreCase = true)) {
                return WebResourceResponse("text/text", "UTF-8", EmptyInputStream())
            }

            val tabIndexData = controller.tabManager.getIndexData(web.identityId) ?: return null

            // マイニング対策を広告ブロックの判定と一緒に済ませたか（Rust を呼ぶのを1回にする）
            var miningChecked = false
            adBlockController?.run {
                if (request.isForMainFrame) {
                    // Ad-Shield の壁のページへ移されたら、元のページへ戻す（そのサイトでは tinyShield をやめる）
                    AdShieldGuard.recoverFromWall(web, request.url)?.let { return it }
                    // タブの URL（UI スレッドで後から変わる）ではなく、ここで覚えた URL を親ページとして使う
                    web.mainFrameUrl = request.url.toString()
                    web.isBlock = !isWhitePage(request.url)
                    AdShieldGuard.onMainFrame(web, request.url, web.isBlock)
                }

                if (web.isBlock) {
                    // 出したページ: メインフレームなら無し、それ以外は今読んでいる一番上のページ
                    val pageUrl = if (request.isForMainFrame) "" else web.mainFrameUrl ?: tabIndexData.url ?: ""
                    if (!request.isForMainFrame) AdShieldGuard.onSubresource(web, request.url, pageUrl)
                    // メインフレームは出したページの扱いが違う（下の単独の判定はタブの URL を使う）ので一緒にしない
                    val withMining = miningProtect && !request.isForMainFrame
                    val decision = adblockStats.measure { check(request, pageUrl, withMining) }
                    if (decision.blocked) {
                        if (BiwaProbe.enabled) BiwaProbe.event("blocked", BiwaProbe.hostOf(request.url.toString()))
                        return if (request.isForMainFrame) {
                            createMainFrameDummy(activity, request.url, decision.matchedFilter ?: "")
                        } else {
                            createDummy(decision)
                        }
                    }
                    if (decision.miningBlocked) {
                        return WebResourceResponse("text/plain", "UTF-8", EmptyInputStream())
                    }
                    miningChecked = withMining
                }
            }

            if (miningProtect && !miningChecked &&
                miningStats.measure { miningShouldBlock(request.url.toString(), tabIndexData.url ?: "") }) {
                return WebResourceResponse("text/plain", "UTF-8", EmptyInputStream())
            }

            resourceCheckerList?.forEach {
                when (it.check(request.url)) {
                    ResourceChecker.SHOULD_RUN -> return it.getResource(activity.applicationContext)
                    ResourceChecker.SHOULD_BREAK -> return null
                    ResourceChecker.SHOULD_CONTINUE -> return@forEach
                    else -> throw RuntimeException("unknown : " + it.check(request.url))
                }
            }
            return null
        }
    }

    fun checkLoadPagePatternMatch(tab: MainTabData, url: String?, handleOpenInBrowser: Boolean): Boolean {
        if (url == null) return false

        for (item in patternManager.list) {
            if (item.action is WebSettingPatternAction) continue
            if (!item.isMatchUrl(url)) continue

            if (handleOpenInBrowser && item.action is OpenOthersPatternAction) {
                continue
            } else if (item.action.run(activity, tab, url))
                return true
        }
        return false
    }

    fun checkSettingsPatternMatch(tab: MainTabData, url: String?) {
        if (url == null) return
        var normalSettings = true
        var changeSetting = false

        for (item in patternManager.list) {
            if (item.action !is WebSettingPatternAction) continue
            if (!item.isMatchUrl(url)) continue

            val current = tab.resetAction
            if (current != null && current.patternAction == item.action) {
                normalSettings = false
                continue
            }

            /* save normal settings */
            val resetAction = current ?: WebSettingResetAction(tab).also { tab.resetAction = it }
            resetAction.patternAction = item.action as WebSettingPatternAction

            /* change web settings */
            item.action.run(activity, tab, url)
            changeSetting = true
        }

        if (changeSetting) return

        /* reset to normal */
        val resetAction = tab.resetAction
        if (normalSettings && resetAction != null) {
            resetAction.reset(tab)
            tab.resetAction = null
            controller.notifyChangeWebState()
        }
    }

    private fun onDownloadStart(web: CustomWebView, url: String, userAgent: String, contentDisposition: String, mimetype: String, contentLength: Long) {
        val referrer = web.getUrl()
        if (url.startsWith("blob")) {
            if (controller.applicationContextInfo.checkStoragePermission()) {
                web.evaluateJavascript(activity.getBlobDownloadJavaScript(url, controller.secretKey), null)
            } else {
                ui {
                    if (controller.requestStoragePermission()) {
                        web.evaluateJavascript(activity.getBlobDownloadJavaScript(url, controller.secretKey), null)
                    }
                }
            }
            return
        }

        // アプリ（.apk）や実行できるファイルは、落とす前に「端末に害を与えるおそれ」を確かめる
        val guessedName = DangerousDownload.guessName(url, contentDisposition, mimetype)
        if (DangerousDownload.isDangerous(guessedName, mimetype)) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.download_dangerous_title)
                .setMessage(activity.getString(R.string.download_dangerous_message, FileUtils.safeFileName(guessedName)))
                .setPositiveButton(R.string.download_dangerous_continue) { _, _ ->
                    startDownloadAction(web, url, referrer, userAgent, contentDisposition, mimetype, contentLength)
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    if (web.isBackForwardListEmpty) controller.removeTab(controller.indexOf(web.identityId))
                }
                .show()
                .blockObscuredTouches()
            return
        }
        startDownloadAction(web, url, referrer, userAgent, contentDisposition, mimetype, contentLength)
    }

    private fun startDownloadAction(web: CustomWebView, url: String, referrer: String?, userAgent: String, contentDisposition: String, mimetype: String, contentLength: Long) {
        if (PdfViewer.openRemote(activity, url, referrer, userAgent, contentDisposition, mimetype, contentLength)) {
            // PDF はアプリの中のビューアで開いた（設定「PDF をアプリ内で開く」）
        } else when (AppPrefs.download_action.get()) {
            PreferenceConstants.DOWNLOAD_DO_NOTHING -> {
            }
            PreferenceConstants.DOWNLOAD_AUTO -> if (WebDownloadUtils.shouldOpen(contentDisposition)) {
                actionOpen(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
            } else {
                actionDownload(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
            }
            PreferenceConstants.DOWNLOAD_DOWNLOAD -> actionDownload(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
            PreferenceConstants.DOWNLOAD_OPEN -> actionOpen(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
            PreferenceConstants.DOWNLOAD_SHARE -> actionShare(url)
            PreferenceConstants.DOWNLOAD_SELECT -> {

                AlertDialog.Builder(activity)
                    .setTitle(R.string.download)
                    .setItems(
                        arrayOf(getString(R.string.download), getString(R.string.open), getString(R.string.share))
                    ) { _, which ->
                        when (which) {
                            0 -> actionDownload(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
                            1 -> actionOpen(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
                            2 -> actionShare(url)
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        if (web.isBackForwardListEmpty) {
            controller.removeTab(controller.indexOf(web.identityId))
        }
    }

    private fun actionDownload(url: String, referrer: String?, userAgent: String, contentDisposition: String, mimetype: String, contentLength: Long) {
        if (controller.applicationContextInfo.checkStoragePermission()) {
            activity.showDialog(DownloadDialog(url, userAgent, contentDisposition, mimetype, contentLength, referrer), "download")
        } else {
            ui {
                if (controller.requestStoragePermission()) {
                    activity.showDialog(DownloadDialog(url, userAgent, contentDisposition, mimetype, contentLength, referrer), "download")
                }
            }
        }
    }

    private fun actionOpen(url: String, referrer: String?, userAgent: String, contentDisposition: String, mimetype: String, contentLength: Long) {
        if (!WebDownloadUtils.openFile(activity, url, mimetype)) {
            //application not found
            Toast.makeText(activity.applicationContext, R.string.app_notfound, Toast.LENGTH_SHORT).show()
            actionDownload(url, referrer, userAgent, contentDisposition, mimetype, contentLength)
        }
    }

    private fun actionShare(url: String) {
        WebUtils.shareWeb(activity, url, null)
    }

    private inner class MyWebChromeClient : CustomWebChromeClient() {
        private var geoView: GeolocationPermissionToolbar? = null

        override fun onProgressChanged(web: CustomWebView, newProgress: Int) {
            val data = controller.getTabOrNull(web) ?: return

            data.onProgressChanged(newProgress)

            if (data === controller.currentTabData) {
                if (data.isInPageLoad)
                    controller.notifyChangeProgress(data)
                else
                    controller.notifyChangeWebState(data)
            }

            if (data.isStartDocument) {
                data.isStartDocument = false
                web.onPageDocumentStart()
            }
        }

        override fun onReceivedTitle(web: CustomWebView, title: String) {
            val data = controller.getTabOrNull(web) ?: return

            data.onReceivedTitle(title)

            browserHistoryManager?.update(data.originalUrl, title)
        }

        override fun onReceivedIcon(web: CustomWebView, icon: Bitmap) {
            val data = controller.getTabOrNull(web) ?: return

            faviconManager.updateAsync(data.originalUrl, icon)

            data.onReceivedIcon(icon)
        }

        override fun onRequestFocus(web: CustomWebView) {
            val i = controller.indexOf(web.identityId)
            if (i >= 0)
                controller.setCurrentTab(i)
        }


        override fun onCreateWindow(view: CustomWebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            controller.checkNewTabLink(AppPrefs.newtab_blank.get(), resultMsg.obj as WebView.WebViewTransport)
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(web: CustomWebView) {
            val i = controller.indexOf(web.identityId)
            if (i >= 0)
                controller.removeTab(i)
        }

        override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>?>, fileChooserParams: FileChooserParams): Boolean {
            if (webUploadHandler == null)
                webUploadHandler = WebUploadHandler()

            try {
                controller.startActivity(Intent.createChooser(webUploadHandler!!.onShowFileChooser(filePathCallback, fileChooserParams), getString(R.string.select_file)), BrowserController.REQUEST_WEB_UPLOAD)
            } catch (e: ActivityNotFoundException) {
                e.printStackTrace()
                // 返事をしないと、そのページのファイル欄がずっと反応しなくなる
                webUploadHandler!!.destroy()
                Toast.makeText(activity.applicationContext, R.string.app_notfound, Toast.LENGTH_SHORT).show()
            }

            return true
        }

        override fun onJsAlert(view: CustomWebView, url: String, message: String, result: JsResult): Boolean {
            val tab = controller.getTabOrNull(view) ?: return true
            if (tab.isAlertAllowed && !activity.isFinishing) {
                JsAlertDialog(activity)
                    .setAlertMode(url, message, tab.alertMode == MainTabData.ALERT_MULTIPULE) { dialogResult, blockAlert ->
                        if (dialogResult) result.confirm() else result.cancel()
                        if (blockAlert) tab.alertMode = MainTabData.ALERT_BLOCKED
                    }
                    .show()
                tab.alertMode = MainTabData.ALERT_MULTIPULE
            } else {
                result.cancel()
            }
            return true
        }

        override fun onJsConfirm(view: CustomWebView, url: String, message: String, result: JsResult): Boolean {
            val tab = controller.getTabOrNull(view) ?: return true
            if (tab.isAlertAllowed && !activity.isFinishing) {
                JsAlertDialog(activity)
                    .setConfirmMode(url, message, tab.alertMode == MainTabData.ALERT_MULTIPULE) { dialogResult, blockAlert ->
                        if (dialogResult) result.confirm() else result.cancel()
                        if (blockAlert) tab.alertMode = MainTabData.ALERT_BLOCKED
                    }
                    .show()
                tab.alertMode = MainTabData.ALERT_MULTIPULE
            } else {
                result.cancel()
            }
            return true
        }

        override fun onJsPrompt(view: CustomWebView, url: String, message: String, defaultValue: String, result: JsPromptResult): Boolean {
            val tab = controller.getTabOrNull(view) ?: return true
            if (tab.isAlertAllowed && !activity.isFinishing) {
                JsAlertDialog(activity)
                    .setPromptMode(url, message, defaultValue, tab.alertMode == MainTabData.ALERT_MULTIPULE) { dialogResult, blockAlert ->
                        if (dialogResult != null) result.confirm(dialogResult) else result.cancel()
                        if (blockAlert) tab.alertMode = MainTabData.ALERT_BLOCKED
                    }
                    .show()
                tab.alertMode = MainTabData.ALERT_MULTIPULE
            } else {
                result.cancel()
            }
            return true
        }


        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            controller.showCustomView(view, callback)
        }

        override fun onHideCustomView() {
            controller.hideCustomView()
        }

        override fun getVideoLoadingProgressView(): View? = controller.getVideoLoadingProgressView()

        override fun onGeolocationPermissionsHidePrompt() {
            geoView?.let {
                controller.toolbarManager.hideGeolocationPermissionPrompt(it)
                geoView = null
            }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            if (geoView == null) {
                geoView = object : GeolocationPermissionToolbar(activity, controller) {
                    override fun onHideToolbar() {
                        controller.toolbarManager.hideGeolocationPermissionPrompt(geoView!!)
                        geoView = null
                    }
                }
                controller.toolbarManager.showGeolocationPermissionPrompt(geoView!!)
            }
            geoView!!.onGeolocationPermissionsShowPrompt(origin, callback)
        }

        override fun getVisitedHistory(callback: ValueCallback<Array<String>>) {
            browserHistoryManager?.run {
                thread {
                    callback.onReceiveValue(getHistoryArray(3000))
                }
            }
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            if (AppPrefs.webRtc.get()) {
                WebRtcPermission.getInstance(webPermissionsDao).requestPermission(request, controller.webRtcRequest)
            } else {
                ui { request.deny() }
            }
        }

        /**
         * 再生前の動画に出す絵。透明な1点にして、Chrome と同じく黒地に再生ボタンだけを出す
         * （null だと WebView の灰色の絵が出る。前は図形データを写真として読んで毎回 null だった）
         */
        override fun getDefaultVideoPoster(): Bitmap = emptyVideoPoster
    }

    private fun checkUrl(data: MainTabData, url: String, uri: Uri): Boolean {
        val scheme = uri.scheme ?: return false

        when (scheme.lowercase(Locale.ENGLISH)) {
            "intent" -> {
                try {
                    val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    if (intent != null) {
                        openExternalApp(data, intent, intent.getStringExtra("browser_fallback_url"))
                        return true
                    }
                } catch (e: URISyntaxException) {
                    Logger.e(TAG, "Can't resolve intent://", e)
                }
                return true
            }
            "yuzu" -> {
                // 更新前の yuzu: のリンク。biwa: に直して読み込み直す
                controller.loadUrl(data, url.toCurrentInternalUrl())
                return true
            }
            "biwa" -> {
                // アプリの中の画面（設定・デバッグなど）は、ページのスクリプトからは勝手に開かせない
                if (WebNavigation.byUser == false) {
                    Logger.w(TAG, "blocked biwa: navigation without a user gesture")
                    return true
                }
                var action = uri.schemeSpecificPart

                val intent: Intent
                if (action.isNullOrEmpty()) {
                    return false
                } else
                    if (action.indexOf('/') > -1) {
                        action = action.substring(0, action.indexOf('/'))
                    }
                when (action.lowercase(Locale.ENGLISH)) {
                    "settings", "setting" -> intent = Intent(activity, MainSettingsActivity::class.java)
                    "histories", "history" -> {
                        intent = Intent(activity, BrowserHistoryActivity::class.java)
                        intent.putExtra(Constants.intent.EXTRA_MODE_FULLSCREEN, controller.isFullscreenMode && DisplayUtils.isNeedFullScreenFlag())
                        intent.putExtra(Constants.intent.EXTRA_MODE_ORIENTATION, controller.requestedOrientationByCtrl)
                        controller.startActivity(intent, BrowserController.REQUEST_HISTORY)
                        return true
                    }
                    "downloads", "download" -> {
                        intent = Intent(activity, DownloadListActivity::class.java).apply {
                            putExtra(Constants.intent.EXTRA_MODE_FULLSCREEN, controller.isFullscreenMode && DisplayUtils.isNeedFullScreenFlag())
                            putExtra(Constants.intent.EXTRA_MODE_ORIENTATION, controller.requestedOrientationByCtrl)
                        }
                    }
                    "debug" -> intent = Intent(activity, DebugActivity::class.java)
                    "bookmarks", "bookmark" -> {
                        intent = Intent(activity, BookmarkActivity::class.java).apply {
                            putExtra(Constants.intent.EXTRA_MODE_FULLSCREEN, controller.isFullscreenMode && DisplayUtils.isNeedFullScreenFlag())
                            putExtra(Constants.intent.EXTRA_MODE_ORIENTATION, controller.requestedOrientationByCtrl)
                        }
                        controller.startActivity(intent, BrowserController.REQUEST_BOOKMARK)
                        return true
                    }
                    "search" -> {
                        controller.showSearchBox("", controller.indexOf(data.id), 0, "reverse".equals(uri.fragment, ignoreCase = true))
                        return true
                    }
                    "speeddial" -> return false
                    "home" -> {
                        val home = AppPrefs.home_page.get().toCurrentInternalUrl()
                        if ("biwa:home".equals(home, ignoreCase = true) || "biwa://home".equals(home, ignoreCase = true)) {
                            AppPrefs.home_page.set("about:blank")
                            AppPrefs.commit(activity, AppPrefs.home_page)
                        }
                        controller.loadUrl(data, AppPrefs.home_page.get())
                        return true
                    }
                    "resblock" -> intent = Intent(activity, ResourceBlockListActivity::class.java)
                    "adblock" -> intent = Intent(activity, AdBlockActivity::class.java)
                    "readitlater" -> intent = Intent(activity, ReadItLaterActivity::class.java)
                    "download-file" -> {
                        val keyData = uri.schemeSpecificPart.substring(action.length + 1)

                        val items = keyData.split('&', limit = 3)
                        if (items.size == 3 && items[0] == controller.secretKey) {
                            when (items[1]) {
                                "0" -> onDownloadStart(data.mWebView, items[2], "", "", "", -1)
                                "1" -> DownloadDialog(items[2], data.mWebView.webSettings.userAgentString)//TODO referer
                                    .show(controller.activity.supportFragmentManager, "download")
                                "2" -> {
                                    val file = DownloadFile(items[2], null, DownloadRequest(null, data.mWebView.webSettings.userAgentString, null))
                                    controller.activity.download(getDownloadFolderUri(controller.applicationContextInfo), file, null)
                                }
                                "3" -> {
                                    val downloader = FastDownloadActivity
                                        .intent(controller.activity,
                                            items[2],
                                            data.mWebView.getUrl(),
                                            data.mWebView.getUserAgent(),
                                            ".jpg")
                                    controller.startActivity(downloader, BrowserController.REQUEST_SHARE_IMAGE)
                                }
                            }
                        }
                        return true
                    }
                    else -> return false
                }
                activity.startActivity(intent)
                return true
            }
            "mailto" -> {
                if (WebNavigation.byUser == false) return true
                try {
                    activity.startActivity(Intent(Intent.ACTION_SENDTO, uri))
                } catch (e: ActivityNotFoundException) {
                    controller.activity.longToast(R.string.app_notfound)
                }
                return true
            }
            "tel" -> {
                if (WebNavigation.byUser == false) return true
                try {
                    activity.startActivity(Intent(Intent.ACTION_DIAL, uri))
                } catch (e: ActivityNotFoundException) {
                    controller.activity.longToast(R.string.app_notfound)
                }
                return true
            }
            "abp" -> {
                if (uri.host == "subscribe") {
                    if (subscribeAdBlockFilter(uri)) {
                        return true
                    }
                }
            }
            "http", "https" -> {
                if (uri.host == "subscribe.adblockplus.org" && uri.path == "/") {
                    if (subscribeAdBlockFilter(uri)) {
                        return true
                    }
                }
            }
        }

        if (AppPrefs.share_unknown_scheme.get()) {
            if (WebUtils.isOverrideScheme(uri)) {
                openExternalApp(data, Intent(Intent.ACTION_VIEW, uri), null)
                return true
            }
        }
        data.url = url

        return false
    }

    /**
     * WebView に後から入った、ブラウザには要らない追跡・識別の仕組みを止める（端末の WebView が対応しているときだけ）。
     * - 広告効果の測定（Attribution Reporting）: ページとアプリをまたいだ広告の成果の記録
     * - メディア整合性 API: ページにアプリと端末の素性を確かめさせる仕組み
     */
    private fun disableWebViewTracking(settings: WebSettings) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ATTRIBUTION_REGISTRATION_BEHAVIOR)) {
                WebSettingsCompat.setAttributionRegistrationBehavior(settings, WebSettingsCompat.ATTRIBUTION_BEHAVIOR_DISABLED)
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEBVIEW_MEDIA_INTEGRITY_API_STATUS)) {
                WebSettingsCompat.setWebViewMediaIntegrityApiStatus(
                    settings,
                    WebViewMediaIntegrityApiStatusConfig.Builder(
                        WebViewMediaIntegrityApiStatusConfig.WEBVIEW_MEDIA_INTEGRITY_API_DISABLED
                    ).build()
                )
            }
        } catch (e: RuntimeException) {
            // 古い WebView の作りの違いで失敗しても、ページは開けるようにする
            Logger.w(TAG, "could not disable WebView tracking features: ${e.javaClass.simpleName}")
        }
    }

    private fun httpsFirstEnabled() =AppPrefs.https_first.get() || AppPrefs.https_only.get()

    /** https で開けなかったページを http で開く。「HTTPS のみ」の設定なら、先に人に確かめる。 */
    /**
     * http の移動を https に上げるなら、その URL（上げないなら null）。上げたら、応えが来るのを
     * [HttpsFirst.RESPONSE_TIMEOUT_MS] だけ待ち、来なければ http で開き直す（厳格モードでは待ち続ける）。
     */
    private fun upgradeToHttps(web: CustomWebView, url: String): String? {
        val https = HttpsFirst.upgrade(web.identityId, url, httpsFirstEnabled())
        if (https == null) {
            HttpsFirst.onOtherNavigation(web.identityId, url)
            return null
        }
        val a = HttpsFirst.attempt(web.identityId)
        if (a != null && !AppPrefs.https_only.get()) {
            web.view.postDelayed({
                // 人が読み込みを止めた・別のページへ移った・タブを閉じた後は何もしない
                if (activity.isDestroyed || controller.getTabOrNull(web) == null) return@postDelayed
                if (web.webView.progress < 100 && HttpsFirst.onTimeout(web.identityId, a)) {
                    HttpsFirst.allowHttp(a.host) // 遅いだけかもしれないので端末には覚えない
                    web.stopLoading()
                    web.loadUrl(a.httpUrl)
                }
            }, HttpsFirst.RESPONSE_TIMEOUT_MS)
        }
        return https
    }

    /** https で開けなかったサイトを端末に覚えてよいか（シークレットの間は覚えない）。 */
    private fun rememberHttpHosts() = !AppPrefs.private_mode.get() && !controller.isPrivateMode

    private fun fallBackToHttp(web: CustomWebView, a: HttpsFirst.Attempt, navigationCancelled: Boolean = false) {
        if (!AppPrefs.https_only.get()) {
            // つながらなかった・証明書が合わなかったサイトは7日覚える（シークレットでは覚えない）
            HttpsFirst.allowHttp(a.host, remember = rememberHttpHosts())
            // 読み込み失敗の知らせの中から直接開き直さない（WebView の処理を抜けてから）
            web.view.post { web.loadUrl(a.httpUrl) }
            return
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.https_only_title)
            .setMessage(activity.getString(R.string.https_only_message, a.host))
            .setPositiveButton(R.string.https_only_open_http) { _, _ ->
                HttpsFirst.allowHttp(a.host, remember = rememberHttpHosts())
                web.loadUrl(a.httpUrl)
            }
            .setNegativeButton(R.string.https_only_back) { _, _ ->
                // 移動を止めた場合は前のページのままなので戻らない（戻ると1つ余計に戻る）
                if (!navigationCancelled && web.canGoBack()) web.goBack()
            }
            .show()
            .blockObscuredTouches()
    }

    /** 外部アプリを開く確認を出している間は、次の確認を重ねない（ページが連打しても1つだけ）。 */
    private var externalAppDialog: AlertDialog? = null

    /**
     * ページが求めた外部アプリの起動（intent:// や独自スキーム）を、無害にしてから人に確かめて開く。
     * - 部品名・selector・権限を渡す印を消し、BROWSABLE を付ける（ページから Biwa 自身や他アプリの非公開画面を開かせない）
     * - Biwa 自身宛ては開かない。人のタップから来ていない移動では開かない
     * - 開けないときの代わりの URL は http/https だけ
     */
    private fun openExternalApp(data: MainTabData, raw: Intent, fallbackUrl: String?) {
        val fallback = fallbackUrl?.takeIf {
            val s = Uri.parse(it).scheme?.lowercase(Locale.ENGLISH)
            s == "http" || s == "https"
        }
        if (WebNavigation.byUser == false) {
            Logger.w(TAG, "blocked an external app launch without a user gesture")
            return
        }
        val intent = sanitizeExternalIntent(raw)
        if (intent == null) {
            Logger.w(TAG, "refused an intent that targets this app")
            fallback?.let { controller.loadUrl(data, it) }
            return
        }
        if (externalAppDialog?.isShowing == true) return

        val target = intent.data?.let { u -> u.host?.takeIf { it.isNotEmpty() } ?: u.scheme } ?: intent.`package` ?: intent.action ?: ""
        externalAppDialog = AlertDialog.Builder(activity)
            .setTitle(R.string.external_app_title)
            .setMessage(activity.getString(R.string.external_app_message, target))
            .setPositiveButton(R.string.external_app_open) { _, _ ->
                try {
                    activity.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    if (fallback != null) controller.loadUrl(data, fallback) else activity.longToast(R.string.app_notfound)
                } catch (e: RuntimeException) {
                    // SecurityException・FileUriExposedException など
                    Logger.w(TAG, "external app launch failed: ${e.javaClass.simpleName}")
                    activity.longToast(R.string.app_notfound)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { externalAppDialog = null }
            .show()
            .blockObscuredTouches()
    }

    /** 外へ渡してよい形に直した Intent。Biwa 自身を狙っていたら null。 */
    private fun sanitizeExternalIntent(raw: Intent): Intent? {
        val own = activity.packageName
        if (raw.`package` == own || raw.component?.packageName == own || raw.selector?.`package` == own ||
            raw.selector?.component?.packageName == own) return null
        return Intent(raw).apply {
            component = null
            selector = null
            clipData = null
            // ページが書いた FLAG_GRANT_*（Biwa の中のファイルを読ませる印）などは全部外し、新しいタスクだけにする
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
    }

    fun resetUserScript(enable: Boolean) {
        if (enable) {
            userScriptList = UserScriptDatabase(activity.applicationContext).enableJsDataList
        } else {
            if (userScriptList != null)
                userScriptList = null
        }
    }

    private fun applyUserScript(web: CustomWebView, url: String, runAt: UserScript.RunAt) {
        userScriptList?.let {
            for (script in it) {
                if (runAt != script.runAt)
                    continue

                if (script.matches(url)) {
                    web.evaluateJavascript(script.runnable, null)
                }
            }
        }
    }

    private var lastSiteInjection: Pair<String, org.biwa.core.ffi.SiteInjectionJs>? = null

    /** AI のカスタマイズで足したサイト別の見た目・スクリプト（検査と JS の組み立ては Rust）。 */
    private fun applySiteRules(web: CustomWebView, url: String, atStart: Boolean) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        // One call into Rust per page: the answer from the page start is reused at DOMContentLoaded.
        val cached = lastSiteInjection
        val injection = if (!atStart && cached != null && cached.first == url) {
            cached.second
        } else {
            try {
                org.biwa.core.BiwaCore.get(activity).siteInjection(url)
            } catch (e: Exception) {
                android.util.Log.w("WebClient", "site rules", e)
                return
            }.also { lastSiteInjection = url to it }
        }
        for (js in if (atStart) injection.startJs else injection.endJs) {
            web.evaluateJavascript(js, null)
        }
    }

    private fun subscribeAdBlockFilter(uri: Uri): Boolean {
        val url = uri.getQueryParameter("location") ?: return false
        val title = uri.getQueryParameter("title") ?: url

        AbpFilterSubscribeDialog.create(title, url)
            .show(controller.activity.supportFragmentManager, "subscribe")

        return true
    }

    private fun checkNewTabLinkAuto(perform: Int, tab: MainTabData, url: String): Boolean {
        if (tab.isNavLock && !url.shouldLoadSameTabAuto()) {
            controller.performNewTabLink(BrowserManager.LOAD_URL_TAB_NEW_RIGHT, tab, url, TabType.WINDOW)
            return true
        }

        if (perform == BrowserManager.LOAD_URL_TAB_CURRENT)
            return false

        if (url.shouldLoadSameTabAuto())
            return false

        return if (url.shouldLoadSameTabScheme()) false else !((url == tab.url) || tab.mWebView.isBackForwardListEmpty) && controller.performNewTabLink(perform, tab, url, TabType.WINDOW)
    }

    private fun getNewTabPerformType(tab: MainTabData): Int {
        return if ((tab.originalUrl ?: tab.url ?: "").isSpeedDial()) {
            AppPrefs.newtab_speeddial.get()
        } else {
            AppPrefs.newtab_link.get()
        }
    }

    fun pauseWebViewTimers(tab: MainTabData?): Boolean {
        Logger.d(TAG, "pauseWebViewTimers")
        if (tab == null) return true
        // PDF ビューアが前に出ている間は止めない（pauseTimers はアプリの中の全 WebView に効く）
        if (PdfViewer.isOnScreen) return false
        if (!tab.isInPageLoad) {
            Logger.d(TAG, "pauseTimers")
            tab.mWebView.pauseTimers()
            return true
        }
        return false
    }

    fun resumeWebViewTimers(tab: MainTabData?): Boolean {
        Logger.d(TAG, "resumeWebViewTimers")
        if (tab == null) return true
        val inLoad = tab.isInPageLoad
        val paused = controller.isActivityPaused
        if (!paused && !inLoad || paused && inLoad) {
            Logger.d(TAG, "resumeTimers")
            tab.mWebView.resumeTimers()
            return true
        }
        return false
    }

    var defaultRenderingMode: Int
        get() = webViewRenderingManager.defaultMode
        set(value) {
            webViewRenderingManager.defaultMode = value
        }

    fun applyRenderingMode(webView: CustomWebView, mode: Int) {
        if (webView.renderingMode == mode) return

        webViewRenderingManager.setWebViewRendering(webView, mode)
    }

    private fun getString(id: Int): String = activity.getString(id)

    private fun SslError.getErrorMessages(context: Context): String {
        val builder = StringBuilder()
        if (hasError(SslError.SSL_DATE_INVALID)) {
            builder.appendError(context.getText(R.string.ssl_error_certificate_date_invalid))
        }
        if (hasError(SslError.SSL_EXPIRED)) {
            builder.appendError(context.getText(R.string.ssl_error_certificate_expired))
                .appendErrorInfo(context.getText(R.string.ssl_error_certificate_expired_info), DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.DEFAULT).format(certificate.validNotAfterDate))
        }
        if (hasError(SslError.SSL_IDMISMATCH)) {
            builder.appendError(context.getText(R.string.ssl_error_certificate_domain_mismatch))
                .appendErrorInfo(context.getText(R.string.ssl_error_certificate_domain_mismatch_info), certificate.issuedTo.cName)
        }
        if (hasError(SslError.SSL_NOTYETVALID)) {
            builder.appendError(context.getText(R.string.ssl_error_certificate_not_yet_valid))
                .appendErrorInfo(context.getText(R.string.ssl_error_certificate_not_yet_valid_info), DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.DEFAULT).format(certificate.validNotBeforeDate))
        }
        if (hasError(SslError.SSL_UNTRUSTED)) {
            builder.appendError(context.getText(R.string.ssl_error_certificate_untrusted))
                .appendErrorInfo(context.getText(R.string.ssl_error_certificate_untrusted_info), certificate.issuedBy.dName)
        }
        if (hasError(SslError.SSL_INVALID)) {
            builder.appendError(context.getText(R.string.ssl_error_certificate_invalid))
        }
        return builder.toString()
    }

    private fun StringBuilder.appendError(sequence: CharSequence): StringBuilder {
        append(" - ").append(sequence).append("\n")
        return this
    }

    private fun StringBuilder.appendErrorInfo(sequence: CharSequence, info: CharSequence): StringBuilder {
        append("   ").append(sequence).append(info).append('\n')
        return this
    }

    fun String.isSpeedDialUrl(): Boolean {
        return "biwa:speeddial".equals(this, ignoreCase = true)
    }

    companion object {
        private const val TAG = "WebClient"

        /** 動画の仮画像（透明な1点）。全部の動画で使い回す */
        private val emptyVideoPoster: Bitmap by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
    }
}
