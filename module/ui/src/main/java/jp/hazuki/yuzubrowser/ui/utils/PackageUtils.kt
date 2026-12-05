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

package jp.hazuki.yuzubrowser.ui.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.NameNotFoundException
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Parcelable
import android.text.TextUtils
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import jp.hazuki.yuzubrowser.core.utility.utils.ImageUtils
import jp.hazuki.yuzubrowser.ui.ACTIVITY_MAIN_BROWSER
import jp.hazuki.yuzubrowser.ui.R

object PackageUtils {

    @JvmStatic
    fun isPermissionDerivedFromMyPackage(context: Context, permssion_name: String): Boolean {
        val pm = context.packageManager
        try {
            return context.applicationInfo.packageName == pm.getPermissionInfo(permssion_name, 0).packageName
        } catch (e: NameNotFoundException) {
            e.printStackTrace()
        }
        return false
    }

    @JvmStatic
    fun createChooser(context: Context, url: String?, title: CharSequence?): Intent {
        val query = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        return createChooser(context, query, title)
    }

    @JvmStatic
    fun createChooser(context: Context, query: Intent, title: CharSequence?): Intent {
        val manager = context.packageManager

        val infoList = manager.queryIntentActivities(query, PackageManager.MATCH_ALL)
        val intents = ArrayList<Intent>()
        val appId = context.packageName

        infoList.sortWith(ResolveInfo.DisplayNameComparator(manager))

        for (info in infoList) {
            if (appId == info.activityInfo.packageName) {
                continue
            }
            val activityInfo = info.activityInfo
            val appIntent = Intent(query)
            appIntent.setPackage(activityInfo.packageName)
            appIntent.component = ComponentName(activityInfo.packageName, activityInfo.name)

            intents.add(LabeledIntent(appIntent, activityInfo.packageName, info.labelRes, info.icon))
        }

        val chooser = Intent.createChooser(Intent(), title)
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, intents.toTypedArray<Parcelable>())
        return chooser
    }

    @JvmStatic
    fun createShortcut(context: Context, title: String?, url: String?, favicon: Bitmap?) {
        if (url != null && !TextUtils.isEmpty(title) && ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            val target = Intent()
            target.setClassName(context, ACTIVITY_MAIN_BROWSER)
            target.action = Intent.ACTION_VIEW
            target.data = Uri.parse(url)

            val icon = if (favicon != null) {
                IconCompat.createWithBitmap(ImageUtils.trimSquare(favicon, 192))
            } else {
                IconCompat.createWithResource(context, R.mipmap.ic_link_shortcut)
            }

            val shortcutInfo = ShortcutInfoCompat.Builder(context, System.currentTimeMillis().toString())
                .setShortLabel(title!!)
                .setIcon(icon)
                .setIntent(target)
                .build()

            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
        } else {
            Toast.makeText(context, R.string.failed, Toast.LENGTH_SHORT).show()
        }
    }
}
