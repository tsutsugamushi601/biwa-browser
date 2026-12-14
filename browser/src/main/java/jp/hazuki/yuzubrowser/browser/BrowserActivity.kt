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

import jp.hazuki.yuzubrowser.browser.security.PageInfoDialog
import android.text.format.DateUtils
import jp.hazuki.yuzubrowser.core.tab.ClosedTabStore
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.gesture.GestureOverlayView
import android.graphics.Color
import android.media.AudioManager
import android.os.*
import android.print.PrintManager
import android.text.TextUtils
import android.util.Log
import android.util.Rational
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.lifecycle.Lifecycle
import androidx.core.app.ActivityCompat
import androidx.core.view.OneShotPreDrawListener
import androidx.documentfile.provider.DocumentFile
import com.google.android.material.appbar.AppBarLayout
import com.squareup.moshi.Moshi
import dagger.hilt.android.AndroidEntryPoint
import jp.hazuki.asyncpermissions.AsyncPermissions
import jp.hazuki.asyncpermissions.PermissionResult
import jp.hazuki.yuzubrowser.adblock.BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA
import jp.hazuki.yuzubrowser.adblock.filter.abp.checkNeedUpdate
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.adblock.service.AbpUpdateService
import jp.hazuki.yuzubrowser.adblock.ui.original.AddAdBlockDialog
import jp.hazuki.yuzubrowser.bookmark.view.showAddBookmarkDialog
import jp.hazuki.yuzubrowser.browser.behavior.BottomBarBehavior
import jp.hazuki.yuzubrowser.browser.behavior.WebViewBehavior
import jp.hazuki.yuzubrowser.browser.connecter.openable.BrowserOpenable
import jp.hazuki.yuzubrowser.browser.connecter.openable.forEach
import jp.hazuki.yuzubrowser.browser.databinding.BrowserActivityBinding
import jp.hazuki.yuzubrowser.browser.media.BackgroundMedia
import jp.hazuki.yuzubrowser.browser.manager.UserActionManager
import jp.hazuki.yuzubrowser.browser.tab.BackgroundLoads
import jp.hazuki.yuzubrowser.browser.tab.TabManagerFactory
import jp.hazuki.yuzubrowser.browser.view.Toolbar
import jp.hazuki.yuzubrowser.core.eventbus.LocalEventBus
import jp.hazuki.yuzubrowser.core.utility.extensions.getRealUserAgent
import jp.hazuki.yuzubrowser.core.utility.extensions.getResColor
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import jp.hazuki.yuzubrowser.core.utility.utils.ui
import jp.hazuki.yuzubrowser.download.core.data.DownloadFile
import jp.hazuki.yuzubrowser.download.repository.DownloadsDao
import jp.hazuki.yuzubrowser.download.ui.FastDownloadActivity
import jp.hazuki.yuzubrowser.download.ui.fragment.SaveWebArchiveDialog
import jp.hazuki.yuzubrowser.favicon.FaviconManager
import jp.hazuki.yuzubrowser.history.repository.BrowserHistoryManager
import jp.hazuki.yuzubrowser.legacy.Constants
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.ai.AiOnboarding
import jp.hazuki.yuzubrowser.legacy.action.ActionNameMap
import jp.hazuki.yuzubrowser.legacy.action.item.AutoPageScrollAction
import jp.hazuki.yuzubrowser.legacy.action.item.OpenOptionsMenuAction
import jp.hazuki.yuzubrowser.legacy.action.item.TabListSingleAction
import jp.hazuki.yuzubrowser.legacy.action.manager.ActionIconManager
import jp.hazuki.yuzubrowser.legacy.action.manager.MenuActionManager
import jp.hazuki.yuzubrowser.legacy.action.view.ActionActivity
import jp.hazuki.yuzubrowser.legacy.browser.*
import jp.hazuki.yuzubrowser.legacy.gesture.GestureManager
import jp.hazuki.yuzubrowser.legacy.menuwindow.MenuWindow
import jp.hazuki.yuzubrowser.legacy.readitlater.readItLater
import jp.hazuki.yuzubrowser.legacy.settings.data.AppData
import jp.hazuki.yuzubrowser.legacy.tab.BrowserTabManager
import jp.hazuki.yuzubrowser.legacy.tab.TabListLayout
import jp.hazuki.yuzubrowser.legacy.tab.UiTabManager
import jp.hazuki.yuzubrowser.legacy.tab.manager.MainTabData
import jp.hazuki.yuzubrowser.legacy.tab.manager.TabManager
import jp.hazuki.yuzubrowser.legacy.tab.manager.WebViewProvider
import jp.hazuki.yuzubrowser.legacy.toolbar.ToolbarManager
import jp.hazuki.yuzubrowser.legacy.toolbar.sub.WebViewFindDialog
import jp.hazuki.yuzubrowser.legacy.toolbar.sub.WebViewFindDialogFactory
import jp.hazuki.yuzubrowser.legacy.toolbar.sub.WebViewPageFastScroller
import jp.hazuki.yuzubrowser.legacy.utils.DisplayUtils
import jp.hazuki.yuzubrowser.legacy.utils.WebUtils
import jp.hazuki.yuzubrowser.legacy.utils.extensions.saveArchive
import jp.hazuki.yuzubrowser.legacy.utils.network.ConnectionStateMonitor
import jp.hazuki.yuzubrowser.legacy.webkit.*
import jp.hazuki.yuzubrowser.legacy.webrtc.WebPermissionsDao
import jp.hazuki.yuzubrowser.legacy.webrtc.WebRtcPermissionHandler
import jp.hazuki.yuzubrowser.legacy.webrtc.core.WebRtcRequest
import jp.hazuki.yuzubrowser.search.presentation.search.SearchActivity
import jp.hazuki.yuzubrowser.ui.*
import jp.hazuki.yuzubrowser.ui.app.SystemUiController
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import jp.hazuki.yuzubrowser.ui.utils.*
import jp.hazuki.yuzubrowser.ui.widget.PointerView
import jp.hazuki.yuzubrowser.webview.CustomWebHistoryItem
import jp.hazuki.yuzubrowser.webview.CustomWebView
import jp.hazuki.yuzubrowser.webview.SelectionMenuExtender
import jp.hazuki.yuzubrowser.webview.WebViewFactory
import jp.hazuki.yuzubrowser.webview.WebViewType
import jp.hazuki.yuzubrowser.webview.Speculation
import jp.hazuki.yuzubrowser.webview.WebViewWarmup
import jp.hazuki.yuzubrowser.webview.listener.OnScrollChangedListener
import jp.hazuki.yuzubrowser.webview.listener.OnScrollableChangeListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.*
import javax.inject.Inject
import kotlin.random.Random

@AndroidEntryPoint
class BrowserActivity : BrowserBaseActivity(), BrowserController, FinishAlertDialog.OnFinishDialogCallBack, AddAdBlockDialog.OnAdBlockListUpdateListener, WebRtcRequest, SaveWebArchiveDialog.OnSaveWebViewListener, WebViewProvider, SelectionMenuExtender.Provider {

    private lateinit var asyncPermissions: AsyncPermissions
    private val handler = Handler(Looper.getMainLooper())
    /** 裏で開くタブの読み込みは同時に2枚まで（残りは待たせる） */
    private val backgroundLoads = BackgroundLoads(
        handler,
        start = { tab, url -> loadUrl(tab, url, false) },
        isOpen = { tab -> tabManagerIn.indexOf(tab.id) >= 0 },
        isLive = { id -> tabManagerIn.loadedData.any { it.id == id } },
    )

    /** タブごとの、表示のプロセスが落ちた時刻（[RENDERER_CRASH_WINDOW_MS] より古い物は捨てる）。 */
    private val rendererCrashes = HashMap<Long, ArrayDeque<Long>>()
    private val speculationTab: () -> WebView? = { tabManagerIn.currentTabData?.mWebView?.webView }
    private lateinit var actionController: ActionExecutor
    private val iconManager = ActionIconManager(this)
    private val connectionStateMonitor = ConnectionStateMonitor { isAvailable ->
        handler.post {
            for (tab in tabManager.loadedData) {
                tab.mWebView.setNetworkAvailable(isAvailable)
            }
        }
    }

    private val saveTabsRunnable = object : Runnable {
        override fun run() {
            if (tabsReady) tabManagerIn.saveData()

            val delay = AppPrefs.auto_tab_save_delay.get()
            if (delay > 0)
                handler.postDelayed(this, (delay * 1000).toLong())
        }
    }
    private val saveAfterTabSwitch = Runnable { if (tabsReady) tabManagerIn.saveData() }
    private val takeCurrentTabScreen = Runnable {
        tabManagerIn.currentTabData?.run {
            if (isShotThumbnail) {
                tabManagerIn.forceTakeThumbnail(this)
            }
        }
    }
    private val paddingReset = Runnable {
        tabManagerIn.currentTabData?.let {
            adjustBrowserPadding(it)
        }
    }
    private var scrollableChangeListener = object : OnScrollableChangeListener {
        override fun onScrollableChanged(scrollable: Boolean) {
            val tab = currentTabData ?: return
            // ズームで「縦にスクロールできる・できない」が入れ替わるたびにページの大きさ（余白）を変えると、
            // ページの配置がやり直しになり、その間（0.3 秒ほど）は次のズームが効かない。
            // 指で触っている間と、指を離して少しの間は後回しにして、操作が落ち着いてからまとめて直す
            if (tab.mWebView.isTouching || adjustAfterTouchPending) return
            adjustBrowserPadding(tab)
        }
    }

    /** 指を離してから、ページの大きさ（余白）を直すまでの間に、次の操作がなかったか待っている */
    private var adjustAfterTouchPending = false

    private val adjustAfterTouch = Runnable {
        adjustAfterTouchPending = false
        requestAdjustWebView()
    }

    /** 画面に触れた指の動き。指を離したら少し待ってからページの大きさを直す（続けてズームしている間は直さない） */
    private fun scheduleAdjustAfterTouch(action: Int) {
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                // 触っている間は WebView の isTouching が止めるので、ここでは待ちを取り消すだけ
                // （指を離した合図が届かなくても、直すのが止まったままにならないように）
                handler.removeCallbacks(adjustAfterTouch)
                adjustAfterTouchPending = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(adjustAfterTouch)
                adjustAfterTouchPending = true
                handler.postDelayed(adjustAfterTouch, ADJUST_AFTER_TOUCH_DELAY)
            }
        }
    }

    private val scrollChangedListener: OnScrollChangedListener = { webView, _, t, _, _ ->
        binding.apply {
            webViewFastScroller.onPageScroll()
            webViewPageFastScroller?.onScrollWebView(webView)
            if (!bottomAlwaysOverlayToolbarPadding.forceHide) {
                val padding = if (bottomAlwaysOverlayToolbarPadding.visible) bottomAlwaysOverlayToolbar.height else 0
                if (t + webView.computeVerticalScrollExtentMethod() + padding > webView.verticalScrollRange - bottomAlwaysOverlayToolbar.height - scrollSlop) {
                    if (!bottomAlwaysOverlayToolbarPadding.visible) {
                        bottomAlwaysOverlayToolbarPadding.visible = true
                        bottomAlwaysOverlayToolbarPadding.height = bottomAlwaysOverlayToolbar.height
                    }
                } else {
                    bottomAlwaysOverlayToolbarPadding.visible = false
                }
            }
        }
    }

    private lateinit var browserState: BrowserState
    private lateinit var toolbar: Toolbar
    private lateinit var tabManagerIn: UiTabManager
    private lateinit var userActionManager: UserActionManager
    private lateinit var webViewBehavior: WebViewBehavior
    private lateinit var bottomBarBehavior: BottomBarBehavior
    private lateinit var webClient: WebClient

    /** アプリを閉じても今のタブの音を続ける（通知から操作） */
    private val backgroundMedia by lazy {
        BackgroundMedia(this, { tabManagerIn.currentTabData?.mWebView?.view as? WebView }, ::pauseCurrentTabInBackground)
    }
    private lateinit var menuWindow: MenuWindow
    private lateinit var uiController: SystemUiController
    private var scrollSlop: Int = 0

    private var isActivityDestroyed = false

    /** 保存したタブを戻し終えたか（[onWebReady]）。それまではタブを保存しない（空で上書きしない）・届いた URL は取っておく */
    private var tabsReady = false
    private val pendingIntents = ArrayList<Intent>()
    private val webReadyFallback = Runnable { onWebReady() }
    private var isResumed = false
    override var isActivityPaused: Boolean = true
        private set

    private val closedTabStore by lazy { ClosedTabStore.get(this) }
    private var webViewFindDialog: WebViewFindDialog? = null
    private var webViewPageFastScroller: WebViewPageFastScroller? = null
    private var webViewAutoScrollManager: WebViewAutoScrollManager? = null
    private var subGestureView: GestureOverlayView? = null
    private var tabListView: TabListLayout? = null
    private var webCustomViewHandler: WebCustomViewHandler? = null
    private var videoLoadingProgressView: View? = null
    private var mouseCursorView: PointerView? = null
    private var findOnPage: WebViewFindDialog? = null
    private var delayAction: Action? = null
    override val secretKey = Random.nextInt().toString(36)

    @Inject
    internal lateinit var webViewFactory: WebViewFactory

    @Inject
    internal lateinit var moshi: Moshi

    @Inject
    internal lateinit var abpDatabase: AbpDatabase

    @Inject
    internal lateinit var faviconManager: FaviconManager

    @Inject
    internal lateinit var okHttp: OkHttpClient

    @Inject
    internal lateinit var downloadsDao: DownloadsDao

    @Inject
    internal lateinit var webPermissionsDao: WebPermissionsDao

    private lateinit var binding: BrowserActivityBinding

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = BrowserActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        uiController = SystemUiController.create(window)
        //Crash workaround for pagePaddingHeight...
        binding.toolbarPadding.visibility = View.GONE

        actionController = ActionExecutor(this, faviconManager)
        browserState = (applicationContext as BrowserApplication).browserState

        if (browserState.isNeedLoad) {
            AppData.init(this, moshi, abpDatabase)
            browserState.isNeedLoad = false
        }

        // WebView の読み込みの残り（画面のスレッドの仕事）は最初の画面を描いた後に流す。
        // セーフブラウジングは各 WebView の設定（safeBrowsingEnabled）が受け持つので、
        // 起動の途中で startSafeBrowsing（非推奨・画面のスレッドを止める）は呼ばない。
        // 最初のタブ（WebView）も、WebView の読み込みが済んでから作る（下の onWebReady）。前は最初の画面の前に
        // 作っていて、裏で準備中の WebView の起動を画面のスレッドが待っていた（起動が約 30 ms 遅れていた）
        OneShotPreDrawListener.add(binding.root) {
            binding.root.post {
                WebViewWarmup.afterFirstFrame(applicationContext) {
                    handler.post {
                        if (isActivityDestroyed) return@post
                        Speculation.configure(applicationContext)
                        onWebReady()
                    }
                }
            }
        }
        // 万一 WebView から知らせが来なくても、タブは必ず作る
        handler.postDelayed(webReadyFallback, WEB_READY_TIMEOUT_MS)
        // 検索画面が「いちばん有力な候補」を今のタブの裏で描いておけるように
        Speculation.attach(speculationTab)

        userActionManager = UserActionManager(this, this, actionController, iconManager)
        tabManagerIn = BrowserTabManager(TabManagerFactory.newInstance(this, webViewFactory, faviconManager), this)
        webClient = WebClient(this, this, abpDatabase, webPermissionsDao, faviconManager)
        backgroundMedia.attach()

        toolbar = Toolbar(this, binding, this, actionController, iconManager)
        toolbar.addToolbarView(resources)

        webViewBehavior = (binding.webGestureOverlayView.layoutParams as CoordinatorLayout.LayoutParams).behavior as WebViewBehavior
        bottomBarBehavior = (binding.bottomOverlayLayout.layoutParams as CoordinatorLayout.LayoutParams).behavior as BottomBarBehavior
        binding.superFrameLayout.setOnImeShownListener { visible ->
            if (isImeShown != visible) {
                isImeShown = visible
                webViewBehavior.isImeShown = visible
                val tab = tabManagerIn.currentTabData
                if (tab != null) {
                    toolbar.notifyChangeWebState(tab)
                    adjustBrowserPadding(tab)
                }
                toolbar.onImeChanged(visible)

                if (!visible) {
                    uiController.apply {
                        barState = getScreenState()
                        updateConfigure()
                    }
                }
            }
        }
        binding.topToolbar.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                binding.topToolbar.viewTreeObserver.removeOnGlobalLayoutListener(this)
                binding.coordinator.setToolbarHeight(binding.topToolbar.height)
                tabManager.onLayoutCreated()
                binding.bottomAlwaysOverlayToolbarPadding.height = binding.bottomAlwaysOverlayToolbar.height
            }
        })

        binding.pullToRefresh.apply {
            setOnChildScrollUpCallback { _, _ ->
                // クイックコントロールを開いている間は、下向きの指の動きを再読み込みに取られないようにする
                if (userActionManager.isPieOpen) return@setOnChildScrollUpCallback true
                // 横になぞってめくろうとしている間は、指の小さな下向きのぶれで再読み込みに取られないようにする
                if (userActionManager.isPageTurnSideways) return@setOnChildScrollUpCallback true
                val tab = tabManagerIn.currentTabData ?: return@setOnChildScrollUpCallback true
                !(tab.mWebView?.canPullToRefresh ?: false) || !tab.isFinished
            }
            setOnRefreshListener {
                ui {
                    tabManagerIn.currentTabData?.apply {
                        mWebView.reload()
                        delay(RELOAD_ICON_TIME_LIMIT)
                    }
                    binding.pullToRefresh.isRefreshing = false
                }
            }
        }

        binding.webViewFastScroller.attachAppBarLayout(binding.coordinator, binding.appbar)
        binding.webGestureOverlayView.setWebFrame(binding.appbar)

        onPreferenceReset()

        if (savedInstanceState != null) {
            // 作り直し（回転・メモリ不足のあと）。WebView は読み込み済みのことが多いので、すぐ戻す
            tabsReady = true
            webClient.onWebReady()
            restoreWebState()
            openHomeIfNoTab()
        }
        toolbar.notifyChangeWebState()

        webViewBehavior.setController(this)
        webViewBehavior.isLayoutHeld = {
            adjustAfterTouchPending || tabManagerIn.currentTabData?.mWebView?.isTouching == true
        }

        binding.webGestureOverlayView.setOnTouchListener { _, event ->
            scheduleAdjustAfterTouch(event.actionMasked)
            userActionManager.onTouchEvent(event)
        }
        scrollSlop = ViewConfiguration.get(this).scaledPagingTouchSlop

        // 初回の軽いセットアップ（飛ばせる）。プリセットを写したらブラウザの設定を読み直す。
        // 最初の言語選びで言語を変えると（Android 13 以降）画面が作り直されるので、セットアップが済むまでは作り直しでも続ける
        if (savedInstanceState == null || !AiOnboarding.isDone(this)) {
            AiOnboarding.startIfNeeded(this) { reloadAllPreferences() }
        }
    }

    /**
     * WebView の読み込みが済んだ（最初の画面の後）。保存したタブを戻し、起動時に渡された URL を開く。
     * それまでに届いた URL（onNewIntent）もここで開く。2回目からは何もしない。
     */
    private fun onWebReady() {
        if (tabsReady || isActivityDestroyed) return
        tabsReady = true
        handler.removeCallbacks(webReadyFallback)
        webClient.onWebReady()
        CookieManager.getInstance().removeSessionCookies(null)

        tabManagerIn.loadData()
        // リンクから開かれたときは、先にそのページのタブを開く。前回の今のタブは一覧に戻すだけで、
        // 選ばれるまで読み込まない（前は同時に読み込み直して、頼まれたページの読み込みと取り合っていた）
        val restoredNo = tabManagerIn.currentTabNo
        handleIntent(intent)
        pendingIntents.forEach { handleIntent(it) }
        pendingIntents.clear()
        if (tabManagerIn.currentTabDataIfLoaded == null &&
            restoredNo >= 0 && restoredNo < tabManagerIn.size() && restoredNo == tabManagerIn.currentTabNo) {
            setCurrentTab(restoredNo)
            toolbar.scrollTabTo(restoredNo)
        }
        openHomeIfNoTab()
        toolbar.notifyChangeWebState()

        val tab = tabManagerIn.currentTabData ?: return
        if (isActivityPaused) {
            // 準備の間にアプリの裏へ回った。onStop と同じに止めておく（onStart で戻る）
            pauseCurrentTabInBackground()
        } else {
            webClient.resumeWebViewTimers(tab)
        }
    }

    private fun openHomeIfNoTab() {
        if (!tabManagerIn.isEmpty) return
        val tab = addNewTab(TabType.DEFAULT)
        setCurrentTab(0)
        loadUrl(tab, AppPrefs.home_page.get())
    }

    override fun onStart() {
        super.onStart()

        if (AppPrefs.auto_tab_save_delay.get() > 0)
            handler.post(saveTabsRunnable)

        backgroundMedia.onActivityStart()
        if (isActivityPaused) {
            isActivityPaused = false
            tabManagerIn.currentTabData?.let {
                it.mWebView.onResume()
                webClient.resumeWebViewTimers(it)
            }
        } else {
            Logger.w(TAG, "Activity is already started")
        }


        if (AppPrefs.proxy_set.get()) {
            val http = AppPrefs.proxy_address.get()
            val https = if (AppPrefs.proxy_https_set.get()) AppPrefs.proxy_https_address.get() else null
            WebViewProxy.setProxy(http, https)
        } else {
            WebViewProxy.clearProxy()
        }

        connectionStateMonitor.enable(this)

        val tab = tabManagerIn.currentTabData
        if (tab != null && tab.mWebView.view.parent == null) {
            setCurrentTab(tabManagerIn.currentTabNo)
        }

        LocalEventBus.getDefault().observe(this, this::onNotifyEvent)
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        BiwaProbe.watchFrames(this)
        BiwaProbe.event("browser_resumed")
        // 「アクション一覧」で選んだ操作。結果は onStart の後・onResume の前に届くので、
        // onStart で見ていた時は、次にアプリを開き直すまで動かなかった
        delayAction?.let {
            delayAction = null
            actionController.run(it)
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        setFullscreenIfEnable()
        toolbar.resetToolBar()
        asyncPermissions = AsyncPermissions(this)
        if (!checkBrowserPermission()) {
            ui { requestBrowserPermissions(asyncPermissions) }
        }
        ui { requestNotificationPermissionOnce(asyncPermissions) }
        // アプリを開いていなくても期限が来たら更新する（広告ブロックを切っていれば取り消す）
        AbpUpdateService.schedulePeriodic(this)
        if (AppPrefs.ad_block.get()) {
            ui {
                val lists = abpDatabase.abpDao().getAll()
                if (lists.checkNeedUpdate()) {
                    AbpUpdateService.updateAll(this@BrowserActivity)
                }
                AbpUpdateService.refreshBuiltinOnce(this@BrowserActivity, lists)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        isResumed = false
    }

    override fun onStop() {
        super.onStop()
        tabListView?.closeSnackBar()

        handler.removeCallbacks(saveAfterTabSwitch)
        if (tabsReady) tabManagerIn.saveData()
        handler.removeCallbacks(saveTabsRunnable)
        faviconManager.save()

        GlobalScope.launch(Dispatchers.IO) {
            CookieManager.getInstance().flush()
        }

        if (isActivityPaused) {
            Logger.w(TAG, "Activity is already stopped")
            return
        }

        // 音を続けるなら、今のタブは止めない（通知の×で閉じたときに止める）
        val keepMedia = backgroundMedia.onActivityStop()
        if (AppPrefs.pause_web_background.get()) {
            isActivityPaused = true
            if (!keepMedia) pauseCurrentTabInBackground()
        }

        WebViewProxy.clearProxy()

        connectionStateMonitor.disable(this)
    }

    /** アプリの裏にいる間、今のタブを止める（設定「バックグラウンドで止める」のとき） */
    private fun pauseCurrentTabInBackground() {
        if (!isActivityPaused || isActivityDestroyed) return
        val tab = tabManagerIn.currentTabData ?: return
        tab.mWebView.onPause()
        webClient.pauseWebViewTimers(tab)
    }

    override fun onDestroy() {
        Logger.d(TAG, "onDestroy()")
        BiwaProbe.unwatchFrames(this)
        Speculation.detach(speculationTab)
        backgroundLoads.clear()
        super.onDestroy()
        destroy()
    }

    private fun destroy() {
        if (isActivityDestroyed)
            return

        userActionManager.resetPageTurn()
        handler.removeCallbacks(adjustAfterTouch)
        handler.removeCallbacks(saveAfterTabSwitch)
        webCustomViewHandler?.run {
            hideCustomView(this@BrowserActivity)
            webCustomViewHandler = null
        }
        backgroundMedia.detach()
        binding.webFrameLayout.removeAllViews()
        binding.webGestureOverlayView.removeAllViews()
        tabManagerIn.destroy()
        webClient.destroy()
        isActivityDestroyed = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus)
            setFullscreenIfEnable()
    }

    private fun setFullscreenIfEnable() {
        uiController.barState = getScreenState()
        uiController.updateConfigure()
    }

    private fun getScreenState(): SystemUiController.State {
        // 全画面の動画を見ている間は、ブラウザの全画面の設定にかかわらずバーを全部隠す
        if (webCustomViewHandler?.isCustomViewShowing == true) return SystemUiController.State.HIDE_ALL_BAR
        return if (isFullscreenMode) {
            when (AppPrefs.fullscreen_hide_mode.get()) {
                1 -> SystemUiController.State.HIDE_NAVIGATION_BAR
                2 -> SystemUiController.State.HIDE_ALL_BAR
                else -> SystemUiController.State.HIDE_STATUS_BAR
            }
        } else {
            SystemUiController.State.NORMAL
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!tabsReady) {
            pendingIntents += intent
            return
        }
        handleIntent(intent)
    }

    override fun onSaveInstanceState(bundle: Bundle) {
        super.onSaveInstanceState(bundle)
        saveWebState()
    }

    private fun saveWebState(): Boolean {
        if (isActivityDestroyed || !tabsReady)
            return false
        tabListView?.run {
            closeSnackBar()
        }
        tabManagerIn.saveData()
        return true
    }

    private fun restoreWebState() {
        tabManagerIn.loadData()
        if (!tabManagerIn.isEmpty) {
            toolbar.scrollTabTo(tabManagerIn.currentTabNo)
            toolbar.notifyChangeWebState()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        toolbar.onActivityConfigurationChanged(newConfig)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        videoLoadingProgressView = null
        tabManagerIn.trimLiveTabs(1)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 裏に回ってメモリが足りなくなってきたら、いまのタブ以外の WebView を保存して捨てる
        // （Android 14 以降は UI_HIDDEN と BACKGROUND しか届かない）
        @Suppress("DEPRECATION")
        if (level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            tabManagerIn.trimLiveTabs(1)
        }
    }

    override fun onRenderProcessGone(web: CustomWebView, didCrash: Boolean) {
        Log.w(TAG, "renderer gone (crash=$didCrash)")
        val tab = tabManagerIn.findLoaded(web)
        if (tab == null) {
            (web.view.parent as? ViewGroup)?.removeView(web.view)
            web.destroy()
            return
        }
        // currentTabData は使わない。今のタブを捨てた後に別のタブの知らせが来ると、
        // currentTabData がその場で WebView を作り直し、落ちたプロセスにつながってしまう
        val isCurrent = tabManagerIn.indexOf(tab.id) == tabManagerIn.currentTabNo
        // 同じタブが短い間に何度も落ちるなら、読み込み直してもまた落ちる。作り直した後は
        // ページを開かず「止まりました」の案内だけ出す（読み込み直しの繰り返しで電池と通信を使わない）
        val now = SystemClock.elapsedRealtime()
        val times = rendererCrashes.getOrPut(tab.id) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() > RENDERER_CRASH_WINDOW_MS) times.removeFirst()
        times.addLast(now)
        val repeated = times.size >= RENDERER_CRASH_LIMIT
        if (isCurrent) {
            closeCustomView() // 全画面の動画は落ちたページの物
            detachWebView(tab, pause = false)
        }
        backgroundLoads.onFinished(tab) // 裏で読み込んでいた枠を空ける
        tabManagerIn.discardWebView(tab)
        if (isCurrent && !isActivityDestroyed) {
            // 最後に保存した状態（無ければ URL）から作り直して表示する。
            // setCurrentTab は使わない（今のタブを取り直すと新しい WebView が「前のタブ」扱いになる）
            webViewFindDialog?.run { if (isVisible) hide() }
            webViewPageFastScroller?.close()
            webViewAutoScrollManager?.stop()
            // 落ちたプロセスの後片付け（同じプロセスの WebView 全部に知らせが来る）が済んでから作る。
            // この知らせの中で作ると、新しい WebView が片付け中のプロセスにつながることがある
            handler.post {
                if (isActivityDestroyed) return@post
                val no = tabManagerIn.currentTabNo
                val newTab = tabManagerIn[no] ?: return@post
                if (newTab.mWebView.view.parent != null) return@post // ほかの操作がもう付け直した
                attachWebView(newTab)
                toolbar.changeCurrentTab(no, null, newTab)
                adjustBrowserPadding(newTab)
                if (repeated && newTab.id == tab.id) {
                    showRendererStoppedPage(newTab.mWebView, tab.url)
                    Toast.makeText(applicationContext, R.string.tab_renderer_gone_repeated, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(applicationContext, R.string.tab_renderer_gone_reloaded, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** 何度も落ちたページの代わりに出す案内。もう一度開くリンクだけ置く（スクリプトなし）。 */
    private fun showRendererStoppedPage(web: CustomWebView, url: String?) {
        web.stopLoading()
        val link = url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val html = buildString {
            append("<!DOCTYPE html><meta charset=utf-8><meta name=viewport content='width=device-width'>")
            append("<body style='font-family:sans-serif;padding:24px;line-height:1.6'>")
            append("<h2>").append(TextUtils.htmlEncode(getString(R.string.tab_renderer_gone_page_title))).append("</h2>")
            append("<p>").append(TextUtils.htmlEncode(getString(R.string.tab_renderer_gone_page_text))).append("</p>")
            if (link != null) {
                append("<p><a href=\"").append(TextUtils.htmlEncode(link)).append("\">")
                append(TextUtils.htmlEncode(getString(R.string.tab_renderer_gone_page_retry))).append("</a></p>")
                append("<p style='color:#777;word-break:break-all'>").append(TextUtils.htmlEncode(link)).append("</p>")
            }
            append("</body>")
        }
        web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (requestCode) {
            BrowserController.REQUEST_WEB_UPLOAD -> webClient.webUploadResult(resultCode, data)
            BrowserController.REQUEST_SEARCHBOX -> {
                if (resultCode != RESULT_OK || data == null) {
                    Speculation.settle(null)
                    return
                }
                val query = data.getStringExtra(SearchActivity.EXTRA_QUERY)!!
                val searchUrl = data.getStringExtra(SearchActivity.EXTRA_SEARCH_URL)!!

                if (TextUtils.isEmpty(query)) {
                    Speculation.settle(null)
                    return
                }

                val url = when (data.getIntExtra(SearchActivity.EXTRA_SEARCH_MODE, SearchActivity.SEARCH_MODE_AUTO)) {
                    SearchActivity.SEARCH_MODE_URL -> query.makeUrl()
                    SearchActivity.SEARCH_MODE_WORD -> WebUtils.makeSearchUrlFromQuery(query, searchUrl, "%s")!!
                    else -> query.makeUrlFromQuery(searchUrl, "%s")
                }
                val appdata = data.getBundleExtra(SearchActivity.EXTRA_APP_DATA)!!
                val target = appdata.getInt(EXTRA_DATA_TARGET, -1)
                val tab = tabManagerIn.get(target)
                val openMode = data.getIntExtra(SearchActivity.EXTRA_OPEN_NEW_TAB, 0)
                // 裏で描いておいたページは、今のタブで同じページを開くときだけ使われる
                Speculation.settle(url.takeIf {
                    tab != null && tab === tabManagerIn.currentTabData && openMode == SearchActivity.TAB_TYPE_CURRENT
                })
                if (tab == null) {
                    openInNewTab(url, TabType.DEFAULT)
                } else {
                    when (openMode) {
                        SearchActivity.TAB_TYPE_CURRENT -> loadUrl(tab, url)
                        SearchActivity.TAB_TYPE_NEW_TAB -> openInNewTab(url, TabType.DEFAULT)
                        SearchActivity.TAB_TYPE_NEW_RIGHT_TAB -> openInRightNewTab(url, TabType.WINDOW)
                    }
                }
            }
            BrowserController.REQUEST_BOOKMARK, BrowserController.REQUEST_HISTORY -> {
                if (resultCode != RESULT_OK || data == null) return
                val openable = data.getParcelableExtra<BrowserOpenable>(INTENT_EXTRA_OPENABLE)
                    ?: return
                openable.forEach { loadUrl(it, openable.target) }
            }
            BrowserController.REQUEST_SETTING -> {
                AppData.init(applicationContext, moshi, abpDatabase)
                onPreferenceReset()
            }
            BrowserController.REQUEST_USERAGENT -> {
                if (resultCode != RESULT_OK || data == null) return
                val ua = data.getStringExtra(Intent.EXTRA_TEXT)
                val tab = tabManagerIn.currentTabData
                tab!!.mWebView.webSettings.userAgentString = getRealUserAgent(ua, AppPrefs.fake_chrome.get())
                tab.mWebView.reload()
            }
            BrowserController.REQUEST_DEFAULT_USERAGENT -> {
                if (resultCode != RESULT_OK || data == null) return
                val ua = data.getStringExtra(Intent.EXTRA_TEXT)
                AppPrefs.user_agent.set(ua ?: "")
                val browserUA = getRealUserAgent(ua, AppPrefs.fake_chrome.get())
                AppPrefs.commit(this, AppPrefs.user_agent)
                for (tabData in tabManagerIn.loadedData) {
                    tabData.mWebView.webSettings.userAgentString = browserUA
                    tabData.mWebView.reload()
                }
            }
            BrowserController.REQUEST_USERJS_SETTING -> webClient.resetUserScript(AppPrefs.userjs_enable.get())
            BrowserController.REQUEST_WEB_ENCODE_SETTING -> {
                if (resultCode != RESULT_OK || data == null) return
                val encoding = data.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val tab = tabManagerIn.currentTabData
                tab!!.mWebView.webSettings.defaultTextEncodingName = encoding
                tab.mWebView.reload()
            }
            BrowserController.REQUEST_SHARE_IMAGE -> {
                if (resultCode != RESULT_OK || data == null) return
                var uri = data.data ?: return
                val mineType = data.getStringExtra(FastDownloadActivity.EXTRA_MINE_TYPE)

                if (uri.scheme == "file") {
                    val provider = (applicationContext as BrowserApplication).providerManager.downloadFileProvider
                    uri = provider.getUriFromPath(uri.path ?: "")
                }

                val open = Intent(Intent.ACTION_SEND)
                if (mineType != null)
                    open.type = mineType
                else
                    open.type = "image/*"

                open.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                open.putExtra(Intent.EXTRA_STREAM, uri)
                open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(open, getText(R.string.share)))
            }
            BrowserController.REQUEST_ACTION_LIST -> {
                if (resultCode != RESULT_OK || data == null) return
                val action = data.getParcelableExtra<Action>(ActionActivity.EXTRA_ACTION)
                if (action == null) {
                    Logger.w(TAG, "Action is null")
                    return
                }
                if (isResumed)
                    actionController.run(action)
                else
                    delayAction = action
            }
            else -> super.onActivityResult(requestCode, resultCode, data)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (AppPrefs.volume_default_playing.get() && (getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive) {
                return super.onKeyDown(keyCode, event)

            } else if (webCustomViewHandler?.isCustomViewShowing != true) {
                if (userActionManager.onVolumeKey(true))
                    return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (AppPrefs.volume_default_playing.get() && (getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive) {
                return super.onKeyDown(keyCode, event)

            } else if (webCustomViewHandler?.isCustomViewShowing != true) {
                if (userActionManager.onVolumeKey(false))
                    return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (webCustomViewHandler?.isCustomViewShowing != true) {
                if (userActionManager.isVolumeActionNotEmpty(true))
                    return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (webCustomViewHandler?.isCustomViewShowing != true) {
                if (userActionManager.isVolumeActionNotEmpty(false))
                    return true
            }
            KeyEvent.KEYCODE_CAMERA ->
                if (!event.isCanceled && userActionManager.onCameraKey()) {
                    return true
                }
            KeyEvent.KEYCODE_MENU -> if (!event.isCanceled) {
                if (menuWindow.isShowing) {
                    menuWindow.dismiss()
                } else {
                    menuWindow.show(findViewById(R.id.superFrameLayout), OpenOptionsMenuAction.getGravity(AppPrefs.menu_btn_list_mode.get()))
                }
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onBackKeyPressed() {
        if (menuWindow.isShowing) {
            menuWindow.dismiss()
        } else if (webCustomViewHandler?.isCustomViewShowing == true) {
            closeCustomView()
        } else if (subGestureView != null) {
            binding.superFrameLayout.removeView(subGestureView)
            subGestureView = null
        } else if (mouseCursorView?.backFinish == true) {
            mouseCursorView!!.setView(null)
            binding.webFrameLayout.removeView(mouseCursorView)
            mouseCursorView = null
        } else if (tabListView != null) {
            tabListView!!.close()
        } else if (findOnPage != null && findOnPage!!.isVisible) {
            findOnPage!!.hide()
        } else if (webViewPageFastScroller != null) {
            webViewPageFastScroller!!.close()
        } else if (webViewAutoScrollManager != null) {
            webViewAutoScrollManager!!.stop()
        } else if (tabManagerIn.currentTabData?.mWebView?.canGoBack() == true) {
            tabManagerIn.currentTabData!!.mWebView.goBack()
            handler.postDelayed(takeCurrentTabScreen, 500)
            handler.postDelayed(paddingReset, 50)
        } else {
            userActionManager.onBackKey()
        }
    }

    override fun onBackKeyLongPressed() {
        userActionManager.onBackKeyLong()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == KeyEvent.KEYCODE_SEARCH && !event.isCanceled) {
            userActionManager.onSearchKey()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun adjustBrowserPadding(tab: MainTabData) {
        val mode = tab.mWebView.isInvertMode
        binding.toolbarPadding.setBlackColorMode(mode)
        binding.bottomAlwaysOverlayToolbarPadding.setBlackColorMode(mode)

        webViewBehavior.adjustWebView(tab, binding.topToolbar.height + binding.bottomOverlayLayout.height)
    }

    override fun onPageFinished() {
        binding.pullToRefresh.isRefreshing = false
    }

    override fun onTabPageFinished(tab: MainTabData) {
        backgroundLoads.onFinished(tab)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        if (intent == null) return false

        val action = intent.action
        setIntent(Intent())
        if (action == null) return false
        if (Constants.intent.ACTION_FINISH == action) {
            restartBrowser()
            return false
        }
        if (Constants.intent.ACTION_NEW_TAB == action) {
            tabListView?.close()
            openInNewTab(AppPrefs.home_page.get(), TabType.DEFAULT)
            return false
        }
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
            return false
        }
        if (Intent.ACTION_VIEW == action) {
            var url = intent.dataString
            val window = intent.getBooleanExtra(EXTRA_WINDOW_MODE, false)
            if (url.isNullOrEmpty())
                url = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!url.isNullOrEmpty())
                openInNewTab(url, if (window) TabType.WINDOW else TabType.INTENT, intent.getBooleanExtra(EXTRA_SHOULD_OPEN_IN_NEW_TAB, false))
            else {
                Logger.w(TAG, "ACTION_VIEW : url is null or empty.")
                return false
            }
        } else if (Constants.intent.ACTION_OPEN_DEFAULT == action) {
            val url = intent.dataString ?: return false
            openInNewTab(url, TabType.DEFAULT)
        } else {
            return false
        }
        tabListView?.close()
        return true
    }

    private fun restartBrowser() {
        browserState.isNeedLoad = true
        if (parent == null) {
            ActivityCompat.recreate(this)
        } else {
            val restart = Intent(this, BrowserActivity::class.java)
            finish()
            startActivity(restart)
        }
    }

    private fun initTheme() {
        ThemeData.createInstanceIfNeed(applicationContext, AppPrefs.theme_setting.get())?.let { themeData ->
            toolbar.onThemeChanged(themeData)
            userActionManager.onThemeChanged(themeData)
            toolbar.notifyChangeWebState()

            if (themeData.statusBarColor != 0) {
                window.run {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        @Suppress("DEPRECATION")
                        clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
                    }
                    addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                    uiController.statusBarColor = themeData.statusBarColor
                    uiController.isLightStatusBar = themeData.isLightStatusBar
                }
            }

            val navigationColorType = AppPrefs.navigationBarColorType.get()

            val navigationBarColor = when (navigationColorType) {
                0 -> {
                    if (themeData.toolbarBackgroundColor != 0) {
                        themeData.toolbarBackgroundColor
                    } else {
                        getResColor(R.color.deep_gray)
                    }
                }
                1 -> if (themeData.statusBarColor != 0) themeData.statusBarColor else Color.BLACK
                2 -> Color.BLACK
                else -> throw IllegalStateException("navigation color type is invalid")
            }

            uiController.navigationBarColor = navigationBarColor
            uiController.isLightNavigationBar = when (navigationColorType) {
                0 -> ThemeData.isColorLight(navigationBarColor)
                1 -> themeData.isLightStatusBar
                2 -> false
                else -> throw IllegalStateException("navigation color type is invalid")
            }

            if (themeData.scrollbarAccentColor != 0) {
                binding.webViewFastScroller.handlePressedColor = themeData.scrollbarAccentColor
            } else if (themeData.tabAccentColor != 0) {
                binding.webViewFastScroller.handlePressedColor = themeData.tabAccentColor
            }
        }

        uiController.updateConfigure()
    }

    override fun reloadAllPreferences() {
        AppData.init(applicationContext, moshi, abpDatabase)
        onPreferenceReset()
    }

    private fun onPreferenceReset() {
        toolbar.onPreferenceReset()
        tabManagerIn.onPreferenceReset()
        userActionManager.onPreferenceReset()

        initTheme()

        binding.superFrameLayout.setWhiteBackgroundMode(AppPrefs.whiteBackground.get())

        menuWindow = MenuWindow(this, MenuActionManager.getInstance(applicationContext).browser_activity.list, actionController, iconManager)

        webClient.onPreferenceReset()
        isEnableQuickControl = AppPrefs.qc_enable.get()
        userActionManager.attachFeedbackView(binding.webFrameLayout)
        requestedOrientation = AppPrefs.oritentation.get()
        isFullscreenMode = AppPrefs.fullscreen.get()
        isEnableMultiFingerGesture = AppPrefs.multi_finger_gesture.get()
        userActionManager.setEnableGesture(binding.webGestureOverlayView)

        applyPrivateScreenGuard()

        if (AppPrefs.keep_screen_on.get())
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val touchScrollbar = AppPrefs.touch_scrollbar.get()
        if (touchScrollbar >= 0) {
            binding.webViewFastScroller.setScrollEnabled(true)
            binding.webViewFastScroller.isShowLeft = touchScrollbar == 1
        } else {
            binding.webViewFastScroller.setScrollEnabled(false)
        }

        ErrorReport.setDetailedLog(AppPrefs.detailed_log.get())
    }

    override fun getTabOrNull(target: Int): MainTabData? = tabManagerIn[target]

    override fun getTabOrNull(target: CustomWebView): MainTabData? = tabManagerIn[target]

    override fun indexOf(id: Long): Int = tabManagerIn.indexOf(id)

    override fun setCurrentTab(target: Int) {
        if (!BiwaProbe.enabled) return switchTab(target)
        BiwaProbe.span("tab.switch") { switchTab(target) }
        BiwaProbe.event("tab_switched", target.toString())
    }

    private fun switchTab(target: Int) {
        // 全画面の動画（小窓を含む）はそのタブの物。タブが替わるならやめる（外のアプリからリンクを開いた時など）
        closeCustomView()
        // 前のタブの WebView がまだ無いなら作らない（作るとすぐ外すのに、保存したページを読み込み始める）
        val oldTab = tabManagerIn.currentTabDataIfLoaded
        val newTab = tabManagerIn[target]

        tabManagerIn.setCurrentTab(target, oldTab, newTab!!)
        backgroundLoads.onSelected(newTab)
        // Save after the switch has been drawn, and only once when tabs are flipped quickly.
        handler.removeCallbacks(saveAfterTabSwitch)
        handler.postDelayed(saveAfterTabSwitch, SAVE_AFTER_TAB_SWITCH_DELAY_MS)

        webViewFindDialog?.run {
            if (isVisible)
                hide()
        }

        webViewPageFastScroller?.close()
        webViewAutoScrollManager?.stop()

        oldTab?.let { detachWebView(it) }
        attachWebView(newTab)

        if (oldTab == null || oldTab.mWebView.isScrollable != newTab.mWebView.isScrollable) {
            adjustBrowserPadding(newTab)
        }
    }

    /**
     * 表示中のタブの WebView を画面から外す。
     * pause: 見ていないタブの動画・アニメーションなどを止める（attachWebView の onResume で戻る）。
     * 描画のプロセスが落ちた WebView は捨てるだけなので止めない（もう呼んではいけない）。
     */
    private fun detachWebView(tab: MainTabData, pause: Boolean = true) {
        userActionManager.resetPageTurn()
        tab.mWebView.run {
            setOnMyCreateContextMenuListener(null)
            setWebViewTouchDetector(null)
            scrollableChangeListener = null
            binding.webFrameLayout.removeView(view)
            (view as? WebView)?.let { backgroundMedia.onWebViewDetached(it) }
            if (pause && AppPrefs.pause_web_tab_change.get()) onPause()
        }
        webViewBehavior.setWebView(null)
        binding.webViewFastScroller.detachWebView()
    }

    /** タブの WebView を画面に付けて、操作の受け口をつなぐ。 */
    private fun attachWebView(tab: MainTabData) {
        tab.mWebView.let {
            it.resumeTimers()
            it.onResume()
            (it.view.parent as? ViewGroup)?.removeView(it.view)
            binding.webFrameLayout.addView(it.view, 0)
            webViewBehavior.setWebView(it)
            binding.webViewFastScroller.attachWebView(it)

            it.setOnMyCreateContextMenuListener(userActionManager.onCreateContextMenuListener)
            //TODO Rewrite
            it.setMyOnScrollChangedListener(scrollChangedListener)
            it.scrollableChangeListener = scrollableChangeListener
            userActionManager.setGestureDetector(it)
        }
        CookieManager.getInstance().setAcceptCookie(tab.isEnableCookie)
    }

    private fun addTab(index: Int, tab: MainTabData) {
        tabManager.addTab(index, tab)
        if (AppPrefs.save_closed_tab.get()) {
            closedTabStore.dropNewest()
        }
    }

    override fun removeTab(target: Int, error: Boolean, destroy: Boolean): Boolean {
        if (!BiwaProbe.enabled) return closeTab(target, error, destroy)
        return BiwaProbe.span("tab.close") { closeTab(target, error, destroy) }.also { BiwaProbe.event("tab_closed", it.toString()) }
    }

    private fun closeTab(target: Int, error: Boolean, destroy: Boolean): Boolean {
        if (tabManagerIn.size() <= 1) { // Last tab
            return false
        }

        val oldData = tabManagerIn[target]

        if (oldData!!.isPinning) {
            if (error) Toast.makeText(applicationContext, R.string.pinned_tab_warning, Toast.LENGTH_SHORT).show()
            return true
        }

        if (tabManagerIn.currentTabData == oldData) {
            setCurrentTab(getNewTabNo(target, oldData))
        }
        backgroundLoads.onRemoved(oldData)

        val oldWeb = oldData.mWebView
        HttpsFirst.forget(oldWeb.identityId)
        oldWeb.onPause()

        if (AppPrefs.save_closed_tab.get()) {
            val outState = Bundle()
            oldWeb.saveStateLimited(outState, CLOSED_TAB_STATE_LIMIT)
            outState.putInt(TAB_TYPE, oldData.tabType)
            // アプリを閉じても残す（プライベートモード中はファイルに書かない）
            closedTabStore.push(outState, oldData.url ?: oldData.originalUrl, oldData.title, oldData.tabType, isPrivateMode)
        }

        oldWeb.setEmbeddedTitleBarMethod(null)

        tabManagerIn.remove(target)
        toolbar.notifyChangeWebState()

        if (destroy)
            oldWeb.destroy()
        return true
    }

    private fun getNewTabNo(no: Int, oldData: MainTabData): Int {
        if (AppPrefs.move_to_parent.get() && oldData.tabType == TabType.WINDOW && oldData.parent != 0L) {
            val newNo = tabManagerIn.searchParentTabNo(oldData.parent)
            if (newNo >= 0) {
                return newNo
            }
        }
        return if (AppPrefs.move_to_left_tab.get()) {
            if (no == 0) 1 else no - 1
        } else {
            if (no == tabManagerIn.lastTabNo) no - 1 else no + 1
        }
    }

    override fun swapTab(i: Int, j: Int) {
        tabManagerIn.swap(i, j)
    }

    override fun loadUrl(url: String, target: Int) {
        loadUrl(tabManagerIn.currentTabData!!, url, target, TabType.WINDOW)
    }

    override fun loadUrl(tab: MainTabData, url: String, shouldOpenInNewTab: Boolean) {
        webClient.loadUrl(tab, url, shouldOpenInNewTab)
    }

    override fun loadUrl(tab: MainTabData, url: String, target: Int, type: Int) {
        webClient.loadUrl(tab, url, target, type)
    }

    override fun onAdBlockListUpdate() {
        webClient.updateAdBlockList()
    }

    override fun showTabList(action: TabListSingleAction) {
        if (tabListView != null) return

        tabListView = TabListLayout(this, action.mode, action.isLeftButton, action.lastTabMode).apply {
            setTabManager(tabManagerIn)
            setCallback(object : TabListLayout.Callback {
                override fun requestTabListClose() {
                    binding.superFrameLayout.removeView(tabListView)
                    tabListView = null
                }

                override fun requestShowTabHistory(no: Int) {
                    showTabHistory(no)
                }

                override fun requestAddTab(index: Int, data: MainTabData) {
                    addTab(index, data)
                }

                override fun requestSelectTab(no: Int) {
                    setCurrentTab(no)
                    toolbar.scrollTabTo(no)
                }

                override fun requestAddTab() {
                    openInNewTab(AppPrefs.home_page.get(), TabType.DEFAULT)
                }

                override fun requestMoveTab(positionFrom: Int, positionTo: Int) {
                    moveTab(positionFrom, positionTo)
                }

                override fun requestRemoveTab(no: Int, destroy: Boolean) {
                    removeTab(no, false, destroy)
                }

                override fun requestCloseAllTab() {
                    openInNewTab(AppPrefs.home_page.get(), TabType.DEFAULT)
                    for (i in tabManagerIn.lastTabNo - 1 downTo 0) {
                        removeTab(i, false)
                    }
                }

                override fun requestFinish(alert: Boolean) {
                    if (alert) {
                        finishAlert(-1)
                    } else {
                        finishQuick(-1)
                    }
                }
            })
        }
        binding.superFrameLayout.addView(tabListView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    override fun showTabHistory(target: Int) {
        val tab = tabManagerIn[target]
        val historyList = tab!!.mWebView.copyMyBackForwardList()

        val adapter = object : ArrayAdapter<CustomWebHistoryItem>(applicationContext, 0, historyList) {
            override fun getView(position: Int, view: View?, parent: ViewGroup): View {
                val v = view ?: layoutInflater.inflate(R.layout.tab_history_list_item, parent, false)

                val item = getItem(position)
                if (item != null) {
                    (v.findViewById<View>(R.id.siteTitleText) as TextView).text = item.title
                    (v.findViewById<View>(R.id.siteUrlText) as TextView).text = item.url
                    (v.findViewById<View>(R.id.siteIconImageView) as ImageView).setImageBitmap(item.favicon)
                }
                return v
            }
        }

        val listView = ListView(this).also { it.adapter = adapter }

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.tab_history)
            .setView(listView)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val next = position - historyList.current
            if (tab.mWebView.canGoBackOrForward(next)) {
                if (tab.isNavLock) {
                    val item = historyList.getBackOrForward(next)
                    if (item != null)
                        performNewTabLink(BrowserManager.LOAD_URL_TAB_NEW_RIGHT, tab, item.url, TabType.DEFAULT)
                    else
                        tab.mWebView.goBackOrForward(next)
                } else {
                    tab.mWebView.goBackOrForward(next)
                }
                handler.postDelayed(paddingReset, 50)
            }
            dialog.dismiss()
        }

        dialog.show()
    }

    override fun restoreTab() {
        val closed = closedTabStore.pollNewest()
        if (closed == null) {
            showNoClosedTab()
        } else {
            reopenClosedTab(closed.first, closed.second)
        }
    }

    override fun showClosedTabs() {
        val entries = closedTabStore.list
        if (entries.isEmpty()) {
            showNoClosedTab()
            return
        }

        val adapter = object : ArrayAdapter<ClosedTabStore.Entry>(this, 0, entries) {
            override fun getView(position: Int, view: View?, parent: ViewGroup): View {
                val v = view ?: layoutInflater.inflate(R.layout.tab_history_list_item, parent, false)
                val item = getItem(position) ?: return v
                val now = System.currentTimeMillis()
                val ago = if (now - item.closedAt < DateUtils.MINUTE_IN_MILLIS) getString(R.string.closed_tab_just_now)
                    else DateUtils.getRelativeTimeSpanString(item.closedAt, now, DateUtils.MINUTE_IN_MILLIS)
                v.findViewById<TextView>(R.id.siteTitleText).text = if (item.title.isNullOrEmpty()) item.url else item.title
                v.findViewById<TextView>(R.id.siteUrlText).text = getString(R.string.closed_tab_item_detail, ago, item.url)
                val icon = v.findViewById<ImageView>(R.id.siteIconImageView)
                icon.setImageBitmap(faviconManager.getCached(item.url))
                icon.tag = item.url
                if (icon.drawable == null) {
                    faviconManager.loadAsync(item.url) { bitmap ->
                        if (icon.tag == item.url) icon.setImageBitmap(bitmap)
                    }
                }
                return v
            }
        }

        val listView = ListView(this).also { it.adapter = adapter }

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.closed_tabs)
            .setView(listView)
            .setNeutralButton(R.string.closed_tabs_clear) { _, _ -> closedTabStore.clear() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            val entry = adapter.getItem(position) ?: return@setOnItemClickListener
            val closed = closedTabStore.take(entry.id) ?: return@setOnItemClickListener
            reopenClosedTab(closed.first, closed.second)
        }

        dialog.show()
    }

    override fun showPageInfo(target: Int) {
        val tab = tabManagerIn[target] ?: return
        PageInfoDialog.show(this, tab.title, tab.url, tab.mWebView.webView.certificate,
            webClient.sslWarning.bypassedHosts, webPermissionsDao)
    }

    private fun showNoClosedTab() {
        if (AppPrefs.save_closed_tab.get())
            Toast.makeText(applicationContext, R.string.tab_restored_failed, Toast.LENGTH_SHORT).show()
        else
            Toast.makeText(applicationContext, R.string.tab_restored_setting_error, Toast.LENGTH_LONG).show()
    }

    /** 戻る履歴つきで開く。状態が読めないとき（別の版の WebView が書いた物など）は URL から開き直す */
    private fun reopenClosedTab(entry: ClosedTabStore.Entry, state: Bundle?) {
        when {
            state != null && !state.isEmpty -> openInNewTab(state)
            entry.url.isNotEmpty() -> openInNewTab(entry.url, entry.tabType)
            else -> {
                Toast.makeText(applicationContext, R.string.tab_restored_failed, Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(applicationContext, R.string.tab_restored_succeed, Toast.LENGTH_SHORT).show()
    }

    override fun showSearchBox(query: String, target: Int, openTabType: Int, reverse: Boolean) {
        val data = Bundle().apply {
            putInt(EXTRA_DATA_TARGET, target)
        }

        val intent = Intent(applicationContext, SearchActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(SearchActivity.EXTRA_QUERY, query)
            putExtra(Constants.intent.EXTRA_MODE_FULLSCREEN, isFullscreenMode && DisplayUtils.isNeedFullScreenFlag())
            putExtra(SearchActivity.EXTRA_REVERSE, reverse)
            putExtra(SearchActivity.EXTRA_APP_DATA, data)
            putExtra(SearchActivity.EXTRA_OPEN_NEW_TAB, openTabType)
        }

        startActivity(intent, BrowserController.REQUEST_SEARCHBOX)
    }

    override fun showSubGesture() {
        val manager = GestureManager.getInstance(applicationContext, GestureManager.GESTURE_TYPE_SUB)

        subGestureView = GestureOverlayView(this).apply {
            isEventsInterceptionEnabled = true
            gestureStrokeType = GestureOverlayView.GESTURE_STROKE_TYPE_MULTIPLE
            gestureStrokeWidth = 8.0f
            setBackgroundColor(0x70000000)
            addOnGesturePerformedListener { _, gesture ->
                manager.recognize(gesture)?.let {
                    actionController.run(it)
                    binding.superFrameLayout.removeView(subGestureView)
                    subGestureView = null
                }
            }
        }

        binding.superFrameLayout.addView(subGestureView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    override fun showMenu(button: View?, action: OpenOptionsMenuAction) {
        if (button != null) {
            menuWindow.showAsDropDown(button)
        } else {
            menuWindow.show(binding.superFrameLayout, action.gravity)
        }
    }

    override fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        val custom = webCustomViewHandler
            ?: WebCustomViewHandler(binding.fullscreenLayout).also { webCustomViewHandler = it }
        val orientation = AppPrefs.web_customview_oritentation.get()
        val seek = if (AppPrefs.web_video_gesture.get()) ::seekFullscreenVideo else null
        if (!custom.showCustomView(this, view, orientation, callback, seek)) return
        fullscreenVideoSession++
        setFullscreenIfEnable() // 画面のバーを全部隠す（getScreenState）
        measureFullscreenVideo(orientation == WebCustomViewHandler.ORIENTATION_MATCH_VIDEO)
        updatePictureInPictureParams()
    }

    override fun hideCustomView() {
        closeCustomView()
    }

    /** 全画面の動画をやめて、画面のバーと小窓の設定を元に戻す */
    private fun closeCustomView() {
        val custom = webCustomViewHandler ?: return
        if (!custom.isCustomViewShowing) return
        fullscreenVideoSession++ // 聞き直しの途中の答えを捨てる
        custom.hideCustomView(this)
        setFullscreenIfEnable()
        updatePictureInPictureParams()
    }

    /**
     * 全画面の動画の大きさをページに聞いて、向き（設定が「動画に合わせる」のとき）と小窓の形を決める。
     * ページ側の全画面がまだ決まっていない・読み込み前で大きさが 0 のときは、少しずつ待って聞き直す。
     * わからなければ（別のサイトの枠の中の動画など）今までどおり横にする
     */
    private fun measureFullscreenVideo(
        matchOrientation: Boolean,
        attempt: Int = 0,
        session: Int = fullscreenVideoSession,
    ) {
        if (session != fullscreenVideoSession) return
        val web = tabManagerIn.currentTabData?.mWebView
        if (web == null) {
            if (matchOrientation) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            return
        }
        web.evaluateJavascript(WebCustomViewHandler.VIDEO_SIZE_SCRIPT) { result ->
            val custom = webCustomViewHandler
            if (isActivityDestroyed || custom == null || !custom.isCustomViewShowing) return@evaluateJavascript
            if (session != fullscreenVideoSession) return@evaluateJavascript // もう別の全画面になった
            val size = result?.let { VIDEO_SIZE_RESULT.find(it) }
            val w = size?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val h = size?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val notYet = result == "\"wait\"" || (size != null && (w == 0 || h == 0))
            when {
                w > 0 && h > 0 -> {
                    custom.applyVideoSize(this, w, h, matchOrientation)
                    updatePictureInPictureParams()
                }
                notYet && attempt < VIDEO_SIZE_MAX_ATTEMPTS -> handler.postDelayed({
                    measureFullscreenVideo(matchOrientation, attempt + 1, session)
                }, VIDEO_SIZE_RETRY_MS)
                matchOrientation -> requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    /** 指の操作（2回タップ）から、全画面の動画を [seconds] 秒送る・戻す */
    private fun seekFullscreenVideo(seconds: Int, onResult: (Boolean) -> Unit) {
        val web = tabManagerIn.currentTabData?.mWebView ?: return onResult(false)
        web.evaluateJavascript(WebCustomViewHandler.seekScript(seconds)) { result ->
            if (!isActivityDestroyed) onResult(result == "true")
        }
    }

    /** 全画面の動画を出すたび・やめるたびに増やす。遅れて届いた答えが別の全画面に効かないように */
    private var fullscreenVideoSession = 0

    private val canPictureInPicture: Boolean by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    /** 全画面の動画を見ているときだけ、ホームに戻ると小窓で続ける */
    private val wantsPictureInPicture: Boolean
        get() = canPictureInPicture && AppPrefs.web_video_pip.get() &&
            webCustomViewHandler?.isCustomViewShowing == true

    private fun buildPictureInPictureParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        webCustomViewHandler?.videoAspect?.let { aspect ->
            // 小窓の縦横比は 1:2.39〜2.39:1 まで（外れると例外になる）
            val ratio = aspect.toFloat()
            builder.setAspectRatio(when {
                ratio > 2.39f -> Rational(239, 100)
                ratio < 1 / 2.39f -> Rational(100, 239)
                else -> aspect
            })
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(wantsPictureInPicture)
            builder.setSeamlessResizeEnabled(false) // 動画は形を変えるとき一度消した方がきれい
        }
        return builder.build()
    }

    private fun updatePictureInPictureParams() {
        if (!canPictureInPicture) return
        try {
            setPictureInPictureParams(buildPictureInPictureParams())
        } catch (e: IllegalArgumentException) {
            Logger.w(TAG, "PiP params: ${e.message}")
        } catch (e: IllegalStateException) {
            Logger.w(TAG, "PiP params: ${e.message}")
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12 以降は setAutoEnterEnabled で自動で小窓になる
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && wantsPictureInPicture) {
            try {
                enterPictureInPictureMode(buildPictureInPictureParams())
            } catch (e: IllegalStateException) {
                Logger.w(TAG, "PiP: ${e.message}")
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // 小窓を閉じた（×か、下へ払った）ときは止まった状態で知らせが来る。全画面もやめてページに戻しておく
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            closeCustomView()
        }
    }

    override fun requestAdjustWebView() {
        val data = tabManagerIn.currentTabData ?: return
        data.mWebView.computeVerticalScrollRangeMethod()
        adjustBrowserPadding(data)
    }

    override fun expandToolbar() {
        appBarLayout.setExpanded(true, false)
        bottomBarBehavior.setExpanded(true)
    }

    override fun getVideoLoadingProgressView(): View? {
        if (videoLoadingProgressView == null) {
            videoLoadingProgressView = View.inflate(this, R.layout.video_loading, null)
        }
        return videoLoadingProgressView
    }

    override fun finishAlert(clearTabNo: Int) {
        FinishAlertDialog(this)
            .setPositiveButton(android.R.string.ok)
            .setNegativeButton(android.R.string.cancel)
            .setNeutralButton(R.string.minimize)
            .setClearTabNo(clearTabNo)
            .show(supportFragmentManager)
    }

    override fun onFinishPositiveButtonClicked(clearTabNo: Int, newSetting: Int) {
        finishQuick(clearTabNo, newSetting)
    }

    override fun onFinishNeutralButtonClicked(clearTabNo: Int, newSetting: Int) {
        if (clearTabNo >= 0 && tabManagerIn.size() >= 2)
            removeTab(clearTabNo)
        moveTaskToBack(true)
    }

    override fun finishQuick(clearTabNo: Int, finish_clear: Int) {
        if (clearTabNo >= 0) {
            if (tabManagerIn.size() >= 2)
                removeTab(clearTabNo)
        }

        if (finish_clear and 0x01 != 0) {
            BrowserManager.clearCache(applicationContext)
        }
        if (finish_clear and 0x02 != 0) {
            CookieManager.getInstance().removeAllCookies(null)
        }
        if (finish_clear and 0x04 != 0) {
            BrowserManager.clearWebDatabase()
        }
        if (finish_clear and 0x08 != 0) {
            WebViewDatabase.getInstance(applicationContext).clearHttpAuthUsernamePassword()
        }
        if (finish_clear and 0x20 != 0) {
            val manager = BrowserHistoryManager.getInstance(this)
            manager.deleteAll()
            closedTabStore.clear()
            HttpsFirst.clearRemembered()
        }
        if (finish_clear and 0x40 != 0) {
            contentResolver.delete((applicationContext as BrowserApplication).providerManager.suggestProvider.uriLocal, null, null)
        }
        if (finish_clear and 0x80 != 0) {
            BrowserManager.clearGeolocation()
        }
        if (finish_clear and 0x100 != 0) {
            faviconManager.clear()
        }

        handler.removeCallbacks(saveTabsRunnable)
        handler.removeCallbacks(saveAfterTabSwitch)
        handler.removeCallbacks(webReadyFallback)
        if (!tabsReady) {
            // タブを戻す前に閉じた。保存してあるタブはそのまま残す
        } else if (AppPrefs.save_last_tabs.get() && finish_clear and 0x1000 == 0) {
            tabManagerIn.saveData()
        } else if (AppPrefs.save_pinned_tabs.get()) {
            tabManagerIn.clearExceptPinnedTab()
            tabManagerIn.saveData()
        } else {
            tabManagerIn.clear()
        }

        browserState.isNeedLoad = true
        finish()
    }

    private fun addNewTab(@TabType type: Int): MainTabData {
        return addNewTab(webViewFactory.mode, type)
    }

    private fun addNewTab(@WebViewType cacheType: Int, @TabType type: Int): MainTabData {
        if (!BiwaProbe.enabled) return createTab(cacheType, type)
        return BiwaProbe.span("tab.new") { createTab(cacheType, type) }.also { BiwaProbe.event("tab_added") }
    }

    private fun createTab(@WebViewType cacheType: Int, @TabType type: Int): MainTabData {
        val web = makeWebView(cacheType)
        val tab = tabManagerIn.add(web, type)
        if (ThemeData.isEnabled())
            tab.onMoveTabToBackground(resources, theme)

        toolbar.notifyChangeWebState()
        if (AppPrefs.toolbar_auto_open.get()) expandToolbar()
        return tab
    }

    private fun moveTab(a: Int, b: Int): Boolean {
        if (a == b) return false
        tabManagerIn.move(a, b)
        return true
    }

    override fun makeWebView(@WebViewType cacheType: Int): CustomWebView {
        if (!BiwaProbe.enabled) return createWebView(cacheType)
        return BiwaProbe.span("tab.webview_create") { createWebView(cacheType) }
    }

    private fun createWebView(@WebViewType cacheType: Int): CustomWebView {
        val web = webViewFactory.create(this, cacheType)
        web.view.id = View.generateViewId()
        web.webView.isFocusableInTouchMode = true
        web.webView.isFocusable = true
        web.webView.setBackgroundColor(0)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            web.webView.isDrawingCacheEnabled = false
            web.webView.setWillNotCacheDrawing(true)
        }
        webClient.initWebSetting(web)
        val enableCookie = if (AppPrefs.private_mode.get())
            AppPrefs.accept_cookie.get() && AppPrefs.accept_cookie_private.get()
        else
            AppPrefs.accept_cookie.get()
        web.setAcceptThirdPartyCookies(CookieManager.getInstance(), enableCookie && AppPrefs.accept_third_cookie.get())
        return web
    }

    override fun openInCurrentTab(url: String) {
        loadUrl(tabManagerIn.currentTabData!!, url, BrowserManager.LOAD_URL_TAB_CURRENT_FORCE)
    }

    private fun openInNewTab(webTransport: WebView.WebViewTransport) {
        webTransport.webView = openNewTab(TabType.WINDOW).mWebView.webView
    }

    override fun openInNewTab(tab: MainTabData) {
        val bundle = Bundle()
        tab.mWebView.saveState(bundle)
        openNewTab(webViewFactory.getMode(bundle), bundle.getInt(TAB_TYPE, tab.tabType)).run {
            mWebView.restoreState(bundle)
            mWebView.identityId = id
            url = tab.url
            title = tab.title
            parent = tab.parent
        }
    }

    override fun openInNewTab(url: String, type: Int, shouldOpenInNewTab: Boolean) {
        loadUrl(openNewTab(type), url, shouldOpenInNewTab)
    }

    private fun openInNewTab(state: Bundle) {
        openNewTab(webViewFactory.getMode(state), state.getInt(TAB_TYPE, 0)).mWebView.restoreState(state)
    }

    private fun openNewTab(@TabType type: Int): MainTabData {
        return openNewTab(webViewFactory.mode, type)
    }

    private fun openNewTab(@WebViewType cacheType: Int, @TabType type: Int): MainTabData {
        val tab = addNewTab(cacheType, type)
        setCurrentTab(tabManagerIn.lastTabNo)
        toolbar.scrollTabRight()
        return tab
    }

    override fun openInBackground(url: String, type: Int) {
        backgroundLoads.open(addNewTab(type), url)
    }

    private fun openInBackground(webTransport: WebView.WebViewTransport) {
        val data = addNewTab(TabType.WINDOW)
        webTransport.webView = data.mWebView.webView
    }

    private fun openRightNewTab(@TabType type: Int): MainTabData {
        val tab = addNewTab(type)
        val from = tabManagerIn.lastTabNo
        val to = tabManagerIn.currentTabNo + 1
        setCurrentTab(from)
        if (!moveTab(from, to))
            toolbar.scrollTabRight()
        return tab
    }

    override fun openInRightNewTab(url: String, type: Int) {
        loadUrl(openRightNewTab(type), url)
    }

    private fun openInRightNewTab(webTransport: WebView.WebViewTransport) {
        val webView = openRightNewTab(TabType.WINDOW).mWebView.webView
        webTransport.webView = webView
    }

    private fun openRightBgTab(@TabType type: Int): MainTabData {
        val tab = addNewTab(type)
        val from = tabManagerIn.lastTabNo
        val to = tabManagerIn.currentTabNo + 1
        moveTab(from, to)
        return tab
    }

    override fun openInRightBgTab(url: String, type: Int) {
        backgroundLoads.open(openRightBgTab(type), url)
    }

    private fun openInRightBgTab(webTransport: WebView.WebViewTransport) {
        webTransport.webView = openRightBgTab(TabType.WINDOW).mWebView.webView
    }

    override fun checkNewTabLink(perform: Int, transport: WebView.WebViewTransport): Boolean {
        when (perform) {
            BrowserManager.LOAD_URL_TAB_NEW -> {
                openInNewTab(transport)
                return true
            }
            BrowserManager.LOAD_URL_TAB_BG -> {
                openInBackground(transport)
                return true
            }
            BrowserManager.LOAD_URL_TAB_NEW_RIGHT -> {
                openInRightNewTab(transport)
                return true
            }
            BrowserManager.LOAD_URL_TAB_BG_RIGHT -> {
                openInRightBgTab(transport)
                return true
            }
            else -> throw IllegalArgumentException("Unknown perform:$perform")
        }
    }

    override fun performNewTabLink(perform: Int, tab: MainTabData, url: String, type: Int): Boolean {
        when (perform) {
            BrowserManager.LOAD_URL_TAB_CURRENT -> {
                loadUrl(tab, url)
                return true
            }
            BrowserManager.LOAD_URL_TAB_NEW -> {
                openInNewTab(url, type)
                return true
            }
            BrowserManager.LOAD_URL_TAB_BG -> {
                openInBackground(url, type)
                return true
            }
            BrowserManager.LOAD_URL_TAB_NEW_RIGHT -> {
                openInRightNewTab(url, type)
                return true
            }
            BrowserManager.LOAD_URL_TAB_BG_RIGHT -> {
                openInRightBgTab(url, type)
                return true
            }
            else -> throw IllegalArgumentException("Unknown perform:$perform")
        }
    }

    override fun addBookmark(tab: MainTabData) {
        showAddBookmarkDialog(this, supportFragmentManager, tab.title,
            tab.url ?: tab.mWebView.getUrl() ?: "")
    }

    override fun savePage(tab: MainTabData) {
        readItLater(this, contentResolver, tab.originalUrl, tab.mWebView)
    }

    override fun onSaveWebViewToFile(root: DocumentFile, file: DownloadFile, webViewNo: Int) {
        tabManagerIn[webViewNo]!!.mWebView.saveArchive(downloadsDao, root, file)
    }

    override fun startActivity(intent: Intent, @RequestCause cause: Int) {
        startActivityForResult(intent, cause)
    }

    override fun showActionName(text: String?) {
        if (text != null) {
            binding.actionNameTextView.also {
                it.visibility = View.VISIBLE
                it.text = text
            }
        }
    }

    override fun hideActionName() {
        binding.actionNameTextView.visibility = View.GONE
    }

    override val resourcesByInfo: Resources
        get() = resources

    override val themeByInfo: Resources.Theme
        get() = theme

    override val applicationContextInfo: Context
        get() = applicationContext

    override var isImeShown: Boolean = false

    override val tabManager: TabManager
        get() = tabManagerIn

    override val appBarLayout: AppBarLayout
        get() = binding.appbar

    override val superFrameLayoutInfo: CoordinatorLayout
        get() = binding.superFrameLayout

    override val activity: AppCompatActivity
        get() = this

    override val toolbarManager: ToolbarManager
        get() = toolbar

    override val actionNameArray by lazy { ActionNameMap(resources) }

    override var requestedOrientationByCtrl: Int
        get() = requestedOrientation
        set(value) {
            requestedOrientation = value
        }

    override var defaultRenderingMode: Int
        get() = webClient.defaultRenderingMode
        set(value) {
            webClient.defaultRenderingMode = value
        }

    override fun applyRenderingMode(tab: MainTabData, mode: Int) {
        webClient.applyRenderingMode(tab.mWebView, mode)
    }

    override val pagePaddingHeight: Int
        get() = binding.run {
            topAlwaysToolbar.height + bottomAlwaysToolbar.height +
                (if (toolbarPadding.visibility == View.VISIBLE) toolbarPadding.height else 0)
        }

    override var isFullscreenMode: Boolean = false
        set(enable) {
            if (field == enable) return

            field = enable

            toolbar.onFullscreenChanged(enable)

            uiController.barState = getScreenState()
            uiController.updateConfigureIfNeed()
        }

    /** プライベート中（設定・操作のどちらでも）は、画面写真・録画・最近使ったアプリの一覧の縮図に映さない。 */
    private fun applyPrivateScreenGuard() {
        if (isPrivateMode || AppPrefs.private_mode.get()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override var isPrivateMode: Boolean = false
        set(isPrivate) {
            if (isPrivate == field) return

            field = isPrivate
            val noPrivate = !isPrivate
            applyPrivateScreenGuard()
            if (noPrivate) {
                closedTabStore.clearMemoryOnly()
                HttpsFirst.clearSession() // シークレットの間に覚えた「http で開く」も忘れる
            }
            val enableCookie = if (isPrivate)
                AppPrefs.accept_cookie.get() && AppPrefs.accept_cookie_private.get()
            else
                AppPrefs.accept_cookie.get()

            webClient.isEnableHistory = noPrivate && AppPrefs.save_history.get()
            CookieManager.getInstance().setAcceptCookie(enableCookie)

            tabManagerIn.loadedData.forEach {
                val settings = it.mWebView.webSettings

                it.mWebView.setAcceptThirdPartyCookies(
                    CookieManager.getInstance(), enableCookie && AppPrefs.accept_third_cookie.get())

                settings.databaseEnabled = noPrivate && AppPrefs.web_db.get()
                settings.domStorageEnabled = noPrivate && AppPrefs.web_dom_db.get()
                settings.geolocationEnabled = noPrivate && AppPrefs.web_geolocation.get()
            }

            toolbar.notifyChangeWebState()
        }

    override val isEnableFastPageScroller: Boolean
        get() = webViewPageFastScroller != null

    override fun showFastPageScroller(target: Int) {
        if (webViewPageFastScroller == null) {
            webViewPageFastScroller = WebViewPageFastScroller(this).apply {
                toolbar.bottomToolbarAlwaysLayout.addView(this)
                show(tabManagerIn.currentTabData!!.mWebView)
                setOnEndListener {
                    toolbar.bottomToolbarAlwaysLayout.removeView(webViewPageFastScroller)
                    webViewPageFastScroller = null
                    true
                }
            }
        }
    }

    override fun closeFastPageScroller() {
        webViewPageFastScroller?.close()
    }

    override val isEnableAutoScroll: Boolean
        get() = webViewAutoScrollManager != null

    override fun startAutoScroll(target: Int, action: AutoPageScrollAction) {
        if (webViewAutoScrollManager == null) {
            webViewAutoScrollManager = WebViewAutoScrollManager().apply {
                setOnStopListener { webViewAutoScrollManager = null }
                start(tabManagerIn.currentTabData!!.mWebView, action.scrollSpeed)
            }
        }
    }

    override fun stopAutoScroll() {
        webViewAutoScrollManager?.stop()
    }

    override val isEnableMousePointer: Boolean
        get() = mouseCursorView != null

    override fun showMousePointer(isBackFinish: Boolean) {
        if (mouseCursorView == null) {
            mouseCursorView = PointerView(this).apply {
                backFinish = isBackFinish
                setView(tabManagerIn.currentTabData!!.mWebView.view)
                binding.webFrameLayout.addView(this, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
    }

    override fun closeMousePointer() {
        mouseCursorView?.run {
            setView(null)
            binding.webFrameLayout.removeView(this)
            mouseCursorView = null
        }
    }

    private val webRtcHandler by lazy { WebRtcPermissionHandler(applicationContext, asyncPermissions) }

    override suspend fun requestPermissions(permissions: List<String>): Boolean {
        return webRtcHandler.requestPermissions(permissions)
    }

    override fun requestPagePermission(host: String, resources: Array<String>, onGrant: (Boolean) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(R.string.permission_request)
            .setMessage(getRequestRtcList(host, resources))
            .setPositiveButton(R.string.allow) { _, _ -> onGrant(true) }
            .setNegativeButton(R.string.block) { _, _ -> onGrant(false) }
            .setOnCancelListener { onGrant(false) }
            .show()
    }

    private fun getRequestRtcList(host: String, resources: Array<String>): String {
        val builder = StringBuilder()
        resources.forEach {
            when (it) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> builder.append(getString(R.string.mic)).append('\n')
                PermissionRequest.RESOURCE_MIDI_SYSEX -> builder.append(getString(R.string.midi_device)).append('\n')
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> builder.append(getString(R.string.protected_media_id)).append('\n')
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> builder.append(getString(R.string.camera)).append('\n')
            }
        }
        return getString(R.string.permission_request_mes, host, builder.toString())
    }

    override val webRtcRequest: WebRtcRequest
        get() = this

    override var isEnableFindOnPage: Boolean
        get() = findOnPage?.isVisible == true
        set(enable) = setEnableFindOnPage(enable, true)

    override val isFindOnPageAutoClose: Boolean
        get() = findOnPage?.isAutoClose == true

    override fun setEnableFindOnPage(enable: Boolean, autoClose: Boolean) {
        if (enable == isEnableFindOnPage) return

        if (findOnPage == null) {
            findOnPage = WebViewFindDialogFactory.createInstance(this, toolbar.findOnPage)
        }

        if (enable) {
            findOnPage!!.show(tabManagerIn.currentTabData!!.mWebView, autoClose)
        } else {
            findOnPage!!.hide()
        }
    }

    override fun showFindOnPage(query: String) {
        val web = tabManagerIn.currentTabData?.mWebView ?: return
        val dialog = findOnPage ?: WebViewFindDialogFactory.createInstance(this, toolbar.findOnPage).also { findOnPage = it }
        dialog.show(web, true, query)
    }

    /** 文字を選んだときの浮くメニューに足す項目（検索・ページ内検索・AI）。 */
    override val selectionMenuExtender: SelectionMenuExtender by lazy { SelectionMenuItems(this) }

    override var isEnableFlick: Boolean
        get() = AppPrefs.flick_enable.get()
        set(value) {
            AppPrefs.flick_enable.set(value)
            AppPrefs.commit(applicationContext, AppPrefs.flick_enable)
        }

    override var isEnableUserScript: Boolean
        get() = webClient.isEnableUserScript
        set(value) {
            webClient.isEnableUserScript = value
        }

    override var isEnableQuickControl: Boolean
        get() = userActionManager.isPieEnabled
        set(value) {
            userActionManager.setPieEnable(value, binding.webFrameLayout)
        }

    override var isEnableMultiFingerGesture: Boolean
        get() = userActionManager.isEnableMultiFingerGesture
        set(value) {
            userActionManager.isEnableMultiFingerGesture = value
        }

    override var isEnableAdBlock: Boolean
        get() = webClient.isEnableAdBlock
        set(value) {
            webClient.isEnableAdBlock = value
        }

    override var isEnableGesture: Boolean
        get() = binding.webGestureOverlayView.isEnabled
        set(enable) {
            binding.webGestureOverlayView.isEnabled = enable
        }

    override val printManager: PrintManager
        get() = getSystemService(Context.PRINT_SERVICE) as PrintManager

    override val okHttpClient: OkHttpClient
        get() = okHttp

    //** Workaround for M */
    override fun getAssets(): AssetManager {
        return resources.assets
    }

    private fun onNotifyEvent(id: String) {
        when (id) {
            BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA -> webClient.updateAdBlockList()
            BROADCAST_ACTION_NOTIFY_CHANGE_WEB_STATE -> notifyChangeWebState()
        }
    }

    override suspend fun requestLocationPermission(): Boolean {
        return handleLocationPermissionResult(
            asyncPermissions.request(Manifest.permission.ACCESS_FINE_LOCATION)
        )
    }

    private suspend fun handleLocationPermissionResult(result: PermissionResult): Boolean {
        return when (result) {
            is PermissionResult.Granted -> true
            is PermissionResult.ShouldShowRationale -> {
                return handleLocationPermissionResult(result.proceed())
            }
            is PermissionResult.NeverAskAgain -> {
                openRequestPermissionSettings(getString(R.string.request_permission_location_setting))
                false
            }
            else -> false
        }
    }

    override suspend fun requestStoragePermission(): Boolean {
        return handleStoragePermissionResult(
            asyncPermissions.request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        )
    }

    private suspend fun handleStoragePermissionResult(result: PermissionResult): Boolean {
        return when (result) {
            is PermissionResult.Granted -> true
            is PermissionResult.ShouldShowRationale -> {
                return handleStoragePermissionResult(result.proceed())
            }
            is PermissionResult.NeverAskAgain -> {
                openRequestPermissionSettings(getString(R.string.request_permission_storage_setting))
                false
            }
            else -> false
        }
    }

    companion object {
        /** この時間の中で [RENDERER_CRASH_LIMIT] 回落ちたタブは、作り直した後にページを開かない */
        private const val RENDERER_CRASH_WINDOW_MS = 60_000L
        private const val RENDERER_CRASH_LIMIT = 2
        private const val SAVE_AFTER_TAB_SWITCH_DELAY_MS = 500L
        /** WebView の読み込みの知らせを待つ上限。過ぎたらその場でタブを作る（前と同じ、画面のスレッドで読み込む） */
        private const val WEB_READY_TIMEOUT_MS = 3_000L
        private const val TAG = "BrowserActivity"
        /** VIDEO_SIZE_SCRIPT の答え（[幅,高さ]）を読む */
        private val VIDEO_SIZE_RESULT = Regex("""\[\s*(\d+)\s*,\s*(\d+)\s*]""")
        /** 全画面の動画の大きさを聞き直す間隔と回数（合わせて約2秒） */
        private const val VIDEO_SIZE_RETRY_MS = 150L
        private const val VIDEO_SIZE_MAX_ATTEMPTS = 12

        /** 指を離してから、ページの大きさ（余白）を直すまでの待ち時間（ミリ秒） */
        private const val ADJUST_AFTER_TOUCH_DELAY = 500L
        private const val TAB_TYPE = "tabType"
        /** 閉じたタブ1つ分の状態の上限（メモリに置く）。 */
        private const val CLOSED_TAB_STATE_LIMIT = 256 * 1024
        private const val EXTRA_DATA_TARGET = "BrowserActivity.target"
        const val EXTRA_WINDOW_MODE = "window_mode"
        const val EXTRA_SHOULD_OPEN_IN_NEW_TAB = "shouldOpenInNewTab"

        private const val RELOAD_ICON_TIME_LIMIT = 2000L
    }
}
