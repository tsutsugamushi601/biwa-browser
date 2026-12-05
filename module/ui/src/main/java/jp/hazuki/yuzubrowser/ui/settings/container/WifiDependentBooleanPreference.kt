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

package jp.hazuki.yuzubrowser.ui.settings.container

import android.content.Context
import android.net.ConnectivityManager

class WifiDependentBooleanPreference(name: String, def_value: Int) : IntContainer(name, def_value) {

    @Suppress("DEPRECATION")
    fun getBoolean(context: Context): Boolean {
        return when (get()) {
            ENABLE -> true
            DISABLE -> false
            ENABLE_WIFI -> {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                when (cm.activeNetworkInfo?.type) {
                    ConnectivityManager.TYPE_WIFI,
                    ConnectivityManager.TYPE_ETHERNET,
                    ConnectivityManager.TYPE_BLUETOOTH -> true
                    else -> false
                }
            }
            else -> throw RuntimeException("Unknown int:" + get())
        }
    }

    companion object {
        const val ENABLE = 0
        const val DISABLE = 1
        const val ENABLE_WIFI = 2
    }
}
