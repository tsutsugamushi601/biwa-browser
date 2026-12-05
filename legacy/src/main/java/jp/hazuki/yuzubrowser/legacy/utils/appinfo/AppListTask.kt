/*
 * Copyright (C) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.utils.appinfo

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.loader.content.AsyncTaskLoader

class AppListTask(context: Context, private val mIntent: Intent?, private var allApp: Boolean) : AsyncTaskLoader<ArrayList<AppInfo>>(context) {
    private val pm: PackageManager = context.packageManager

    override fun loadInBackground(): ArrayList<AppInfo> {
        val appInfoList = ArrayList<AppInfo>()
        if (allApp) {
            val list = pm.getInstalledPackages(PackageManager.GET_META_DATA)
            for (packageInfo in list) {
                val appInfo = AppInfo()
                val applicationInfo = packageInfo.applicationInfo!!
                appInfo.appName = applicationInfo.loadLabel(pm).toString()
                appInfo.packageName = packageInfo.packageName
                appInfo.icon = applicationInfo.loadIcon(pm)
                appInfo.className = applicationInfo.className
                appInfoList.add(appInfo)
            }
        } else {
            val list = pm.queryIntentActivities(mIntent!!, PackageManager.MATCH_ALL)
            for (info in list) {
                val appInfo = AppInfo()
                //アプリ名取得
                appInfo.appName = info.loadLabel(pm).toString()
                appInfo.packageName = info.activityInfo.packageName
                appInfo.icon = info.loadIcon(pm)
                appInfo.className = info.activityInfo.name
                appInfoList.add(appInfo)
            }
        }
        appInfoList.sortWith(AppInfoCollator())
        return appInfoList
    }

    override fun onStartLoading() {
        if (mIntent == null) allApp = true
        forceLoad()
    }
}
