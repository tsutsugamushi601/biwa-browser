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

package jp.hazuki.yuzubrowser.ui.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.webkit.WebSettings
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.storage.DEFAULT_DOWNLOAD_PATH
import jp.hazuki.yuzubrowser.ui.BROWSER_LOAD_URL_TAB_CURRENT
import jp.hazuki.yuzubrowser.ui.BROWSER_LOAD_URL_TAB_NEW_RIGHT
import jp.hazuki.yuzubrowser.ui.settings.container.BooleanContainer
import jp.hazuki.yuzubrowser.ui.settings.container.Containable
import jp.hazuki.yuzubrowser.ui.settings.container.FloatContainer
import jp.hazuki.yuzubrowser.ui.settings.container.FontSizeContainer
import jp.hazuki.yuzubrowser.ui.settings.container.IntContainer
import jp.hazuki.yuzubrowser.ui.settings.container.LongContainer
import jp.hazuki.yuzubrowser.ui.settings.container.StringContainer
import jp.hazuki.yuzubrowser.ui.settings.container.ToolbarContainer
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import java.lang.ref.SoftReference

/**
 * アプリの設定（main_preference）。項目は公開フィールドとして並べ、[getPreferenceList] がリフレクションで集める。
 * 項目を足すときは @JvmField を付けること（付けないと非公開のフィールドになり、Java からも見えない）。
 */
object AppPrefs {
    const val PREFERENCE_NAME = "main_preference"
    private var sPreferenceList: SoftReference<ArrayList<Containable>>? = null

    @JvmField
    val lastLaunchVersion = IntContainer("_lastLaunchVersion", -1)
    @JvmField
    val lastLaunchPrefVersion = IntContainer("_lastLaunchPrefVersion", -1)
    @JvmField
    val clear_data_default = IntContainer("_clear_data_default", 0)
    @JvmField
    val finish_alert_default = IntContainer("_finish_alert_default", 0)
    @JvmField
    val tab_type = IntContainer("tab_type", 0)
    @JvmField
    val tab_size_x = IntContainer("tab_size_x", 150)
    @JvmField
    val tab_font_size = IntContainer("tab_font_size", 14)
    @JvmField
    val toolbar_text_size_url = IntContainer("toolbar_text_size_url", 14)
    @JvmField
    val toolbar_tab = ToolbarContainer("tab", 1)
    @JvmField
    val toolbar_url = ToolbarContainer("url", 1)
    @JvmField
    val toolbar_url_box = BooleanContainer("toolbar_url_box", true)
    @JvmField
    val toolbar_progress = ToolbarContainer("progress", 1)
    @JvmField
    val toolbar_custom1 = ToolbarContainer("custom1", 1)
    @JvmField
    val toolbar_always_show_url = BooleanContainer("toolbar_always_show_url", true)
    @JvmField
    val toolbar_show_favicon = BooleanContainer("toolbar_show_favicon", true)
    @JvmField
    val toolbar_auto_open = BooleanContainer("toolbar_auto_open", true)
    @JvmField
    val toolbar_small_icon = BooleanContainer("toolbar_small_icon", true)
    @JvmField
    val default_encoding = StringContainer("default_encoding", "UTF-8")
    @JvmField
    val user_agent = StringContainer("user_agent", "")
    @JvmField
    val text_size = IntContainer("text_size", 100)
    @JvmField
    val private_mode = BooleanContainer("private_mode", false)
    @JvmField
    val javascript = BooleanContainer("javascript", true)
    @JvmField
    val web_db = BooleanContainer("web_db", true)
    @JvmField
    val web_dom_db = BooleanContainer("web_dom_db", true)
    @JvmField
    val home_page = StringContainer("home_page", "biwa:speeddial")
    @JvmField
    val load_overview = BooleanContainer("load_overview", true)
    @JvmField
    val web_wideview = BooleanContainer("web_wideview", true)
    /** 100 は「動画に合わせる」（WebCustomViewHandler.ORIENTATION_MATCH_VIDEO） */
    @JvmField
    val web_customview_oritentation = IntContainer("web_customview_oritentation", 100)
    /** 全画面の動画を見ているときにホームへ戻ると、小窓（ピクチャー・イン・ピクチャー）で続ける */
    @JvmField
    val web_video_pip = BooleanContainer("web_video_pip", true)
    /** 全画面の動画で、2回タップで送る・なぞって明るさと音量を変える */
    @JvmField
    val web_video_gesture = BooleanContainer("web_video_gesture", true)
    /** 今のタブで音が鳴っていれば、アプリを閉じても止めずに続ける（通知から操作） */
    @JvmField
    val web_media_background = BooleanContainer("web_media_background", true)
    @JvmField
    val tab_action_sensitivity = IntContainer("tab_action_sensitivity", 150)
    @JvmField
    val show_zoom_button = BooleanContainer("show_zoom_button", false)
    @JvmField
    val keep_screen_on = BooleanContainer("keep_screen_on", false)
    @JvmField
    val accept_cookie = BooleanContainer("accept_cookie", true)
    @JvmField
    val accept_third_cookie = BooleanContainer("accept_third_cookie", false)  // 別サイトの Cookie（追跡）は新しく入れた時から止める
    @JvmField
    val accept_cookie_private = BooleanContainer("accept_cookie_private", false)
    @JvmField
    val web_cache = IntContainer("web_cache", WebSettings.LOAD_DEFAULT)
    @JvmField
    val web_popup = BooleanContainer("web_popup", false)  // タップなしのポップアップは新しく入れた時から止める
    @JvmField
    val download_action = IntContainer("download_action", PreferenceConstants.DOWNLOAD_AUTO)
    @JvmField
    val download_folder = StringContainer("download_folder", DEFAULT_DOWNLOAD_PATH)
    @JvmField
    val pdf_viewer = BooleanContainer("pdf_viewer", true)
    /** 保存した動画をアプリの中のプレーヤー（Media3）で開く */
    @JvmField
    val video_player = BooleanContainer("video_player", true)
    /** 見ていないタブの WebView を止める（WebView.onPause。動画・アニメーション・位置情報など） */
    @JvmField
    val pause_web_tab_change = BooleanContainer("pause_web_tab_change", true)
    @JvmField
    val pause_web_background = BooleanContainer("pause_web_background", true)
    @JvmField
    val web_geolocation = BooleanContainer("web_geolocation", true)
    @JvmField
    val google_signin_handoff = BooleanContainer("google_signin_handoff", true)
    @JvmField
    val layout_algorithm = StringContainer("layout_algorithm", "NORMAL")
    @JvmField
    val save_history = BooleanContainer("save_history", true)
    @JvmField
    val newtab_link = IntContainer("newtab_link", BROWSER_LOAD_URL_TAB_CURRENT)
    @JvmField
    val newtab_speeddial = IntContainer("newtab_speeddial", BROWSER_LOAD_URL_TAB_CURRENT)
    @JvmField
    val newtab_blank = IntContainer("newtab_blank", BROWSER_LOAD_URL_TAB_NEW_RIGHT)
    @JvmField
    val proxy_address = StringContainer("proxy_address", "")
    @JvmField
    val proxy_set = BooleanContainer("proxy_set", false)
    @JvmField
    val proxy_https_set = BooleanContainer("proxy_https_set", false)
    @JvmField
    val proxy_https_address = StringContainer("proxy_https_address", "")
    @JvmField
    val ssl_error_alert = BooleanContainer("ssl_error_alert", true)
    @JvmField
    val gesture_enable_web = BooleanContainer("gesture_enable_web", false)
    @JvmField
    val gesture_line_web = BooleanContainer("gesture_line_web", true)
    @JvmField
    val gesture_score_web = FloatContainer("gesture_score_web", 4.0f)
    @JvmField
    val gesture_score_sub = FloatContainer("gesture_score_sub", 4.0f)
    @JvmField
    val file_access = IntContainer("file_access", PreferenceConstants.FILE_ACCESS_SAFER)
    @JvmField
    val flick_enable = BooleanContainer("flick_enable", false)
    @JvmField
    val flick_sensitivity_speed = IntContainer("flick_sensitivity_speed", 20)
    @JvmField
    val flick_sensitivity_distance = IntContainer("flick_sensitivity_distance", 15)
    @JvmField
    val flick_edge = BooleanContainer("flick_edge", false)
    /** めくり操作: ページの横の端を越えてなぞると、左右フリックの操作をする（オンの間は左右フリックを止める） */
    @JvmField
    val page_turn_enable = BooleanContainer("page_turn_enable", false)
    /** 操作の当たり判定（クイックコントロール・フリックの受付範囲と判定結果）を画面に重ねて表示する */
    @JvmField
    val gesture_debug_overlay = BooleanContainer("gesture_debug_overlay", false)
    @JvmField
    val flick_disable_scroll = BooleanContainer("flick_disable_scroll", true)
    @JvmField
    val qc_enable = BooleanContainer("qc_enable", false)
    @JvmField
    val qc_rad_start = IntContainer("qc_rad_start", 50)
    @JvmField
    val qc_rad_inc = IntContainer("qc_rad_inc", 70)
    @JvmField
    val qc_slop = IntContainer("qc_slop", 10)
    @JvmField
    val qc_position = IntContainer("qc_position", 0)
    @JvmField
    val overlay_bottom_alpha = IntContainer("overlay_bottom_alpha", 0xee)
    @JvmField
    val save_last_tabs = BooleanContainer("save_last_tabs", false)
    @JvmField
    val save_closed_tab = BooleanContainer("save_closed_tab", true)
    @JvmField
    val userjs_enable = BooleanContainer("userjs_enable", false)
    @JvmField
    val webswipe_enable = BooleanContainer("webswipe_enable", false)
    @JvmField
    val webswipe_sensitivity_speed = IntContainer("webswipe_sensitivity_speed", 5)
    @JvmField
    val webswipe_sensitivity_distance = IntContainer("webswipe_sensitivity_distance", 15)
    @JvmField
    val auto_tab_save_delay = IntContainer("auto_tab_save_delay", 0)
    @JvmField
    val minimum_font = IntContainer("minimum_font", 8)
    @JvmField
    val detailed_log = BooleanContainer("detailed_log", false)
    @JvmField
    val theme_setting = StringContainer("theme_setting", ThemeData.THEME_SYSTEM)
    @JvmField
    val resblock_enable = BooleanContainer("resblock_enable", false)
    @JvmField
    val allow_content_access = BooleanContainer("allow_content_access", true)
    @JvmField
    val pull_to_refresh = BooleanContainer("pull_to_refresh", true)
    @JvmField
    val share_unknown_scheme = BooleanContainer("share_unknown_scheme", true)
    @JvmField
    val double_tap_flick_enable = BooleanContainer("double_tap_flick_enable", false)
    @JvmField
    val double_tap_flick_sensitivity_speed = IntContainer("double_tap_flick_sensitivity_speed", 20)
    @JvmField
    val double_tap_flick_sensitivity_distance = IntContainer("double_tap_flick_sensitivity_distance", 15)
    @JvmField
    val mixed_content = IntContainer("mixed_content", WebSettings.MIXED_CONTENT_NEVER_ALLOW)  // https のページの中の http の部品は読まない（Chrome と同じ）
    @JvmField
    val search_suggest_engine = IntContainer("search_suggest_engine", 0)
    @JvmField
    val tabs_cache_number = IntContainer("tab_cache_number", 8) // 実際は端末のメモリで絞る（CacheTabManager.liveTabLimit）
    @JvmField
    val rendering = IntContainer("rendering", 0)
    @JvmField
    val move_to_parent = BooleanContainer("move_to_parent", true)
    @JvmField
    val move_to_left_tab = BooleanContainer("move_to_left_tab", false)
    @JvmField
    val multi_finger_gesture = BooleanContainer("multi_finger_gesture", false)
    @JvmField
    val multi_finger_gesture_show_name = BooleanContainer("multi_finger_gesture_show_name", false)
    @JvmField
    val multi_finger_gesture_sensitivity = IntContainer("multi_finger_gesture_sensitivity", 30)
    @JvmField
    val menu_btn_list_mode = IntContainer("menu_btn_list_mode", 1)
    @JvmField
    val block_web_images = BooleanContainer("block_web_images", false)
    @JvmField
    val save_pinned_tabs = BooleanContainer("save_pinned_tabs", true)
    @JvmField
    val ad_block = BooleanContainer("ad_block", true)  // 新しく入れた時から入（初回起動で全設定が保存されるので、今の利用者の値は変わらない）
    @JvmField
    val night_mode_color = IntContainer("night_mode_color", 5000)
    @JvmField
    val night_mode_bright = IntContainer("night_mode_bright", 100)
    @JvmField
    val show_tab_divider = IntContainer("show_tab_divider", 0)
    @JvmField
    val volume_default_playing = BooleanContainer("volume_default_playing", true)
    @JvmField
    val snap_toolbar = BooleanContainer("snap_toolbar", true)
    @JvmField
    val fullscreen_hide_mode = IntContainer("fullscreen_hide_mode", 0)
    @JvmField
    val speeddial_show_header = BooleanContainer("speeddial_show_header", true)
    @JvmField
    val speeddial_show_search = BooleanContainer("speeddial_show_search", true)
    @JvmField
    val speeddial_show_icon = BooleanContainer("speeddial_show_icon", true)
    @JvmField
    val speeddial_column = IntContainer("speeddial_column", 4)
    @JvmField
    val speeddial_column_landscape = IntContainer("speeddial_column_landscape", 5)
    @JvmField
    val speeddial_column_width = IntContainer("speeddial_column_width", 80)
    @JvmField
    val speeddial_dark_theme = BooleanContainer("speeddial_dark_theme", false)
    @JvmField
    val speeddial_layout = IntContainer("speeddial_layout", 0)
    @JvmField
    val safe_browsing = BooleanContainer("safe_browsing", true)
    /** リンクを開くとき、追跡用の引数（utm_source・fbclid など）を外す */
    val strip_tracking_params = BooleanContainer("strip_tracking_params", true)
    /** http のページを開くとき、先に https で試す（開けなければ http に戻す）。 */
    @JvmField
    val https_first = BooleanContainer("https_first", true)
    /** https で開けないときは黙って http に戻さず、人に確かめる（厳格）。 */
    @JvmField
    val https_only = BooleanContainer("https_only", false)
    @JvmField
    val save_tabs_for_crash = BooleanContainer("save_tabs_for_crash", false)
    @JvmField
    val touch_scrollbar = IntContainer("touch_scrollbar", -1)
    @JvmField
    val reader_theme = IntContainer("reader_theme", -1)
    @JvmField
    val reader_text_size = IntContainer("reader_text_size", 18)
    @JvmField
    val reader_text_font = StringContainer("reader_text_font", "")
    @JvmField
    val font_size = FontSizeContainer()
    @JvmField
    val webRtc = BooleanContainer("webRtc", true)
    @JvmField
    val mining_protect = BooleanContainer("mining_protect", true)
    @JvmField
    val fake_chrome = BooleanContainer("fake_chrome", false)
    @JvmField
    val menu_icon = BooleanContainer("menu_icon", true)
    @JvmField
    val language = StringContainer("language", "")
    /** 設定の右上に「デバッグ用の画面」を出す（「ビルド」を7回たたくと入る。デバッグ版はいつも出す） */
    @JvmField
    val debug_menu = BooleanContainer("debug_menu", false)
    @JvmField
    val whiteBackground = BooleanContainer("white_background", true)
    //UI
    @JvmField
    val fullscreen = BooleanContainer("fullscreen", false)
    @JvmField
    val oritentation = IntContainer("oritentation", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    @JvmField
    val swipebtn_sensitivity = IntContainer("swipebtn_sensitivity", 150)
    @JvmField
    val touch_scrollbar_fixed_toolbar = BooleanContainer("touch_scrollbar_fixed_toolbar", false)
    @JvmField
    val navigationBarColorType = IntContainer("navigation_bar_color_type", 0)
    //Bookmark
    @JvmField
    val bookmarkSimpleDisplay = BooleanContainer("bookmark_simpleDisplay", false)
    @JvmField
    val openBookmarkNewTab = BooleanContainer("open_bookmark_new_tab", true)
    @JvmField
    val newtabBookmark = IntContainer("newtab_bookmark", BROWSER_LOAD_URL_TAB_CURRENT)
    @JvmField
    val openBookmarkIconAction = IntContainer("open_bookmark_icon_action", 1)
    @JvmField
    val bookmarkBreadcrumbs = BooleanContainer("bookmark_breadcrumbs", true)
    @JvmField
    val saveBookmarkFolder = BooleanContainer("save_bookmark_folder", false)
    @JvmField
    val saveBookmarkFolderId = LongContainer("save_bookmark_folder_id", -1L)
    @JvmField
    val fontSizeBookmark = IntContainer("font_size_bookmark", -1)
    //History
    @JvmField
    val fontSizeHistory = IntContainer("font_size_history", -1)
    @JvmField
    val newtabHistory = IntContainer("newtab_history", BROWSER_LOAD_URL_TAB_CURRENT)
    @JvmField
    val history_max_day = IntContainer("history_max_day", 0)
    @JvmField
    val history_max_count = IntContainer("history_max_count", 0)
    //Search
    @JvmField
    val searchSuggestType = IntContainer("search_suggest", 0)
    @JvmField
    val searchSuggestHistories = BooleanContainer("search_suggest_histories", true)
    @JvmField
    val searchSuggestBookmarks = BooleanContainer("search_suggest_bookmarks", true)
    @JvmField
    val search_url = StringContainer("search_url", "https://www.google.com/search?q=%s")
    @JvmField
    val searchUrlShowIcon = BooleanContainer("search_url_show_icon", true)
    @JvmField
    val searchUrlSaveSwitching = BooleanContainer("search_url_save_switching", false)
    //WebView
    @JvmField
    val fast_back_cache_size = IntContainer("fast_back_cache_size", 5)
    @JvmField
    val fast_back = BooleanContainer("fast_back", false)
    @JvmField
    val webTheme = IntContainer("web_theme", 0)
    //AdBlock
    @JvmField
    val isAbpIgnoreGenericElement = BooleanContainer("abpIgnoreGenericElement", false)
    @JvmField
    val isAbpUseElementHide = BooleanContainer("abpUseElementHide", true)
    @JvmField
    val abpUpdateWifiOnly = BooleanContainer("abpUpdateWifiOnly", false)

    @JvmStatic
    fun load(context: Context): Boolean {
        val sharedPreference = getPreference(context)
        for (pref in getPreferenceList()) {
            pref.read(sharedPreference)
        }
        return true
    }

    @JvmStatic
    fun commit(context: Context?): Boolean {
        val editor = context!!.getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE).edit()
        for (pref in getPreferenceList()) {
            pref.write(editor)
        }
        return editor.commit()
    }

    /**
     * Saves a few settings without waiting for the disk (these calls come from the UI thread;
     * no caller uses the result). Saving all settings above stays synchronous because it runs
     * before restores and restarts, where the write must be finished.
     */
    @JvmStatic
    fun commit(context: Context?, vararg prefs: Containable): Boolean {
        val editor = getPreference(context!!).edit()
        for (pref in prefs) {
            pref.write(editor)
        }
        editor.apply()
        return true
    }

    @JvmStatic
    fun getPreference(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)

    private fun getPreferenceList(): ArrayList<Containable> {
        sPreferenceList?.get()?.let { return it }

        val list = ArrayList<Containable>()
        try {
            for (field in AppPrefs::class.java.declaredFields) {
                val obj = field.get(null)
                if (obj is Containable) { // null returns false
                    list.add(obj)
                }
            }
        } catch (e: IllegalArgumentException) {
            ErrorReport.printAndWriteLog(e)
        } catch (e: IllegalAccessException) {
            ErrorReport.printAndWriteLog(e)
        }

        sPreferenceList = SoftReference(list)

        return list
    }
}
