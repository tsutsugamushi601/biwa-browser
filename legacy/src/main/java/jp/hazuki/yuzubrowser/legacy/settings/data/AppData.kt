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

package jp.hazuki.yuzubrowser.legacy.settings.data

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.os.Environment
import com.squareup.moshi.Moshi
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.adblock.service.AbpUpdateService
import jp.hazuki.yuzubrowser.core.utility.extensions.getVersionCode
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import jp.hazuki.yuzubrowser.core.utility.storage.DEFAULT_DOWNLOAD_PATH
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.item.CustomMenuSingleAction
import jp.hazuki.yuzubrowser.legacy.action.item.FinishSingleAction
import jp.hazuki.yuzubrowser.legacy.action.manager.HardButtonActionManager
import jp.hazuki.yuzubrowser.legacy.action.manager.LongPressActionManager
import jp.hazuki.yuzubrowser.legacy.action.manager.MenuActionManager
import jp.hazuki.yuzubrowser.legacy.action.manager.SoftButtonActionArrayManager
import jp.hazuki.yuzubrowser.legacy.action.manager.SoftButtonActionManager
import jp.hazuki.yuzubrowser.legacy.action.manager.TabActionManager
import jp.hazuki.yuzubrowser.legacy.action.manager.ToolbarActionManager
import jp.hazuki.yuzubrowser.legacy.toolbar.ToolbarManager
import jp.hazuki.yuzubrowser.legacy.useragent.UserAgentList
import jp.hazuki.yuzubrowser.legacy.useragent.init
import jp.hazuki.yuzubrowser.legacy.useragent.upgrade
import jp.hazuki.yuzubrowser.legacy.webencode.WebTextEncode
import jp.hazuki.yuzubrowser.legacy.webencode.WebTextEncodeList
import jp.hazuki.yuzubrowser.legacy.webkit.WebCustomViewHandler
import jp.hazuki.yuzubrowser.search.model.provider.SearchSuggestProviders
import jp.hazuki.yuzubrowser.search.model.provider.SearchUrl
import jp.hazuki.yuzubrowser.search.repository.SearchUrlManager
import jp.hazuki.yuzubrowser.ui.BrowserApplication
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.utils.PackageUtils

object AppData {
    private const val PREF_VERSION = 10
    private const val TAG = "AppData"

    @JvmStatic
    fun settingInitialValue(context: Context, shared_preference: SharedPreferences, moshi: Moshi, abpDatabase: AbpDatabase) {
        var modified = false

        val lastLaunch = AppPrefs.lastLaunchVersion.get()
        if (lastLaunch < 0) {
            Logger.d(TAG, "is first launch")

            if (!PackageUtils.isPermissionDerivedFromMyPackage(context,
                    (context.applicationContext as BrowserApplication).permissionAppSignature)) {
                throw SecurityException("permission.myapp.signature is not derived from my package.")
            }

            val softBtnManager = SoftButtonActionManager.getInstance(context)
            softBtnManager.btn_url_center.press.add(SingleAction.makeInstance(SingleAction.SHOW_SEARCHBOX))
            softBtnManager.save(context)

            val softBtnAryManager = SoftButtonActionArrayManager.getInstance(context)
            softBtnAryManager.btn_tab_right.add(SingleAction.makeInstance(SingleAction.NEW_TAB))
            softBtnAryManager.btn_url_left.add(SingleAction.makeInstance(SingleAction.ADD_BOOKMARK))
            softBtnAryManager.btn_url_right.add(SingleAction.makeInstance(SingleAction.WEB_RELOAD_STOP))
            softBtnAryManager.save(context)

            val hardBtnManager = HardButtonActionManager.getInstance(context)
            hardBtnManager.back_press.action.add(SingleAction.makeInstance(SingleAction.GO_BACK))
            hardBtnManager.search_press.action.add(SingleAction.makeInstance(SingleAction.FIND_ON_PAGE))
            hardBtnManager.save(context)

            val toolbarManager = ToolbarActionManager.getInstance(context)
            toolbarManager.custombar1.add(SingleAction.makeInstance(SingleAction.GO_BACK))
            toolbarManager.custombar1.add(SingleAction.makeInstance(SingleAction.GO_FORWARD))
            toolbarManager.custombar1.add(SingleAction.makeInstance(SingleAction.SHOW_BOOKMARK), SingleAction.makeInstance(SingleAction.SHOW_HISTORY))
            toolbarManager.custombar1.add(SingleAction.makeInstance(SingleAction.TAB_LIST))
            toolbarManager.custombar1.add(SingleAction.makeInstance(SingleAction.OPEN_OPTIONS_MENU))
            toolbarManager.save(context)

            val tabManager = TabActionManager.getInstance(context)
            tabManager.tab_press.action.add(SingleAction.makeInstance(SingleAction.CLOSE_TAB))
            tabManager.save(context)

            val menuManager = MenuActionManager.getInstance(context)
            run {
                val list = menuManager.browser_activity.list
                list.add(SingleAction.makeInstance(SingleAction.GO_HOME))
                list.add(SingleAction.makeInstance(SingleAction.SHOW_BOOKMARK))
                list.add(SingleAction.makeInstance(SingleAction.SHOW_HISTORY))
                list.add(SingleAction.makeInstance(SingleAction.CLOSED_TAB_LIST))
                list.add(SingleAction.makeInstance(SingleAction.SHOW_DOWNLOADS))
                list.add(SingleAction.makeInstance(SingleAction.SHARE_WEB))
                list.add(SingleAction.makeInstance(SingleAction.FIND_ON_PAGE))
                list.add(SingleAction.makeInstance(SingleAction.READ_IT_LATER))
                list.add(SingleAction.makeInstance(SingleAction.READ_IT_LATER_LIST))
                list.add(SingleAction.makeInstance(SingleAction.READER_MODE))
                list.add(SingleAction.makeInstance(SingleAction.ALL_ACTION))
                list.add(SingleAction.makeInstance(SingleAction.GUIDE))
                list.add(SingleAction.makeInstance(SingleAction.SHOW_SETTINGS))
                list.add(FinishSingleAction(SingleAction.FINISH, true, false))
                menuManager.save(context)
            }

            val manager = LongPressActionManager.getInstance(context)
            run {
                val action = SingleAction.makeInstance(SingleAction.CUSTOM_MENU) as CustomMenuSingleAction
                val list = action.actionList
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_NEW))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_BG))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SHARE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_OTHERS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_COPY_URL))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_COPY_LINK_TEXT))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_PAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_PAGE_AS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_PATTERN_MATCH))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_BLACK_LIST))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_WHITE_LIST))
                manager.link.action.add(action)
            }
            run {
                val action = SingleAction.makeInstance(SingleAction.CUSTOM_MENU) as CustomMenuSingleAction
                val list = action.actionList
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_NEW))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_BG))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SHARE_IMAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SHARE_IMAGE_URL))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_OTHERS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_COPY_IMAGE_URL))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_IMAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_IMAGE_AS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_GOOGLE_IMAGE_SEARCH))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_PATTERN_MATCH))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_IMAGE_BLACK_LIST))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_IMAGE_WHITE_LIST))
                manager.image.action.add(action)
            }
            run {
                val action = SingleAction.makeInstance(SingleAction.CUSTOM_MENU) as CustomMenuSingleAction
                val list = action.actionList
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_NEW))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_BG))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SHARE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_OTHERS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_COPY_URL))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_PAGE_AS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_BLACK_LIST))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_WHITE_LIST))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_NEW))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_BG))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SHARE_IMAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SHARE_IMAGE_URL))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_OPEN_IMAGE_OTHERS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_COPY_IMAGE_URL))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_IMAGE))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_SAVE_IMAGE_AS))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_GOOGLE_IMAGE_SEARCH))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_PATTERN_MATCH))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_IMAGE_BLACK_LIST))
                list.add(SingleAction.makeInstance(SingleAction.LPRESS_ADD_IMAGE_WHITE_LIST))
                manager.image_link.action.add(action)
            }
            manager.save(context)

            AppPrefs.toolbar_progress.size.set(4)
            AppPrefs.toolbar_progress.visibility.isHideWhenEndLoading = true
            AppPrefs.toolbar_custom1.size.set(42)
            AppPrefs.toolbar_custom1.location.set(ToolbarManager.LOCATION_BOTTOM)
            AppPrefs.toolbar_tab.visibility.isVisible = false

            val uaList = UserAgentList()
            uaList.init()
            uaList.write(context, moshi)

            val encodes = WebTextEncodeList()
            encodes.add(WebTextEncode("ISO-8859-1"))
            encodes.add(WebTextEncode("UTF-8"))
            encodes.add(WebTextEncode("UTF-16"))
            encodes.add(WebTextEncode("Shift_JIS"))
            encodes.add(WebTextEncode("EUC-JP"))
            encodes.add(WebTextEncode("ISO-2022-JP"))
            encodes.write(context, moshi)

            run {
                val urlManager = SearchUrlManager(context, moshi)
                val urls = context.resources.getStringArray(R.array.default_search_url)
                val titles = context.resources.getStringArray(R.array.default_search_url_name)
                val colors = context.resources.getIntArray(R.array.default_search_url_color)
                val providers = SearchSuggestProviders(0, 0, ArrayList())

                for (i in urls.indices) {
                    providers.add(SearchUrl(titles[i], urls[i], colors[i]))
                }

                urlManager.save(providers.toSettings())
                AppPrefs.search_url.set(providers.get(0).url)
                AppPrefs.commit(context, AppPrefs.search_url)
            }

            initAbpFilter(context, abpDatabase)
        }

        val prefVersionCode = AppPrefs.lastLaunchPrefVersion.get()
        if (lastLaunch >= 0 && (lastLaunch < 410010 || prefVersionCode < PREF_VERSION)) {
            //version up code
            if (lastLaunch < 410010) {
                initAbpFilter(context, abpDatabase)
                disableYuzuList(abpDatabase)
            }

            if (lastLaunch <= 410013) {
                AbpUpdateService.updateAll(context, true, null)
            }

            if (lastLaunch <= 410015) {
                @Suppress("DEPRECATION")
                val classicDownloadUri = "file://" + Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
                if (AppPrefs.download_folder.get() == classicDownloadUri) {
                    AppPrefs.download_folder.set(DEFAULT_DOWNLOAD_PATH)
                }
            }

            if (prefVersionCode < 3) {
                fixGoogleSearchUrls(context, moshi)
            }

            if (prefVersionCode < 4) {
                renameBuiltinFilterList(abpDatabase)
            }

            if (prefVersionCode < 5) {
                // 全画面の動画の向き: 昔の初期値「横」のままなら、新しい初期値「動画に合わせる」へ
                // （昔の作りは初期値も書き込んでいたので、初期値を変えるだけでは今までの端末に効かない）
                if (AppPrefs.web_customview_oritentation.get() == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                    AppPrefs.web_customview_oritentation.set(WebCustomViewHandler.ORIENTATION_MATCH_VIDEO)
                }
            }

            if (prefVersionCode < 6) {
                // アプリの中で選んだ言語は、Android 13 以降なら端末の「アプリの言語」へ移す
                // （アプリの中の設定が残っていると、端末の設定アプリで選び直しても効かない）
                val language = AppPrefs.language.get()
                if (!language.isNullOrEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.getSystemService(LocaleManager::class.java)?.applicationLocales = LocaleList.forLanguageTags(language)
                    AppPrefs.language.set("")
                }
            }

            if (prefVersionCode < 7) {
                addClosedTabListToMenu(context)
            }

            if (prefVersionCode < 8) {
                addAdGuardJapaneseList(abpDatabase)
            }

            if (prefVersionCode < 9) {
                addMaliciousUrlList(abpDatabase)
            }

            if (prefVersionCode < 10) {
                addGuideToMenu(context)
            }

            AppPrefs.lastLaunchPrefVersion.set(PREF_VERSION)
            modified = true
        }

        val versionCode = context.getVersionCode().toInt()
        if (versionCode > lastLaunch) {
            if (lastLaunch > -1) {
                val list = UserAgentList()
                list.read(context, moshi)
                list.upgrade()
                list.write(context, moshi)
            }
            AppPrefs.lastLaunchVersion.set(versionCode)
            modified = true
        }

        if (modified) AppPrefs.commit(context)
    }

    /** Google の古い携帯向けの入口（`/m?q=`）。今は 403 の「We're sorry」画面になる。 */
    private val OLD_GOOGLE_SEARCH = Regex("""^(?:https?://)?(www\.google\.[a-z.]+)/m\?q=%s$""")

    private fun String.toCurrentGoogleSearchUrl(): String =
        OLD_GOOGLE_SEARCH.matchEntire(this)?.let { "https://${it.groupValues[1]}/search?q=%s" } ?: this

    /** 今までの端末のメニューにも「閉じたタブの一覧」を足す（「履歴」の次。無ければ末尾の手前） */
    private fun addClosedTabListToMenu(context: Context) {
        val manager = MenuActionManager.getInstance(context)
        val list = manager.browser_activity.list
        if (list.any { action -> action.any { it.id == SingleAction.CLOSED_TAB_LIST } }) return
        val history = list.indexOfFirst { action -> action.any { it.id == SingleAction.SHOW_HISTORY } }
        val item = jp.hazuki.yuzubrowser.legacy.action.Action(SingleAction.makeInstance(SingleAction.CLOSED_TAB_LIST))
        if (history >= 0) list.add(history + 1, item) else list.add(item)
        manager.save(context)
    }

    /** 今までの端末のメニューにも「使い方の案内」を足す（「設定」の手前。無ければ末尾） */
    private fun addGuideToMenu(context: Context) {
        val manager = MenuActionManager.getInstance(context)
        val list = manager.browser_activity.list
        if (list.any { action -> action.any { it.id == SingleAction.GUIDE } }) return
        val settings = list.indexOfFirst { action -> action.any { it.id == SingleAction.SHOW_SETTINGS } }
        val item = jp.hazuki.yuzubrowser.legacy.action.Action(SingleAction.makeInstance(SingleAction.GUIDE))
        if (settings >= 0) list.add(settings, item) else list.add(item)
        manager.save(context)
    }

    /** 保存済みの検索 URL のうち、Google の古い入口を今の `/search?q=` に直す。 */
    private fun fixGoogleSearchUrls(context: Context, moshi: Moshi) {
        val current = AppPrefs.search_url.get()
        val fixed = current.toCurrentGoogleSearchUrl()
        if (fixed != current) AppPrefs.search_url.set(fixed)

        val manager = SearchUrlManager(context, moshi)
        val settings = manager.load()
        var changed = false
        for (item in settings.items) {
            val url = item.url.toCurrentGoogleSearchUrl()
            if (url != item.url) {
                item.url = url
                changed = true
            }
        }
        if (changed) manager.save(settings)
    }

    @JvmStatic
    fun init(context: Context, moshi: Moshi, abpDatabase: AbpDatabase): Boolean {
        AppPrefs.load(context)
        settingInitialValue(context, AppPrefs.getPreference(context), moshi, abpDatabase)
        return true
    }
}
