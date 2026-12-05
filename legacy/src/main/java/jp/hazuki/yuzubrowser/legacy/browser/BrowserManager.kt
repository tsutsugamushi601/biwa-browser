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

import android.content.Context
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import jp.hazuki.yuzubrowser.core.utility.utils.FileUtils

object BrowserManager {
    //same as pref_newtab_values
    const val LOAD_URL_TAB_CURRENT = 0
    const val LOAD_URL_TAB_NEW = 1
    const val LOAD_URL_TAB_BG = 2
    const val LOAD_URL_TAB_NEW_RIGHT = 3
    const val LOAD_URL_TAB_BG_RIGHT = 4
    const val LOAD_URL_TAB_CURRENT_FORCE = 5

    @JvmStatic
    fun clearAppCacheFile(context: Context) {
        FileUtils.deleteFile(context.getDir("appcache", Context.MODE_PRIVATE))
    }

    @JvmStatic
    fun clearWebDatabase() {
        WebStorage.getInstance().deleteAllData()
    }

    @JvmStatic
    fun clearCache(context: Context) {
        FileUtils.deleteDirectoryContents(context.cacheDir)
    }

    @JvmStatic
    fun clearGeolocation() {
        GeolocationPermissions.getInstance().clearAll()
    }
}
