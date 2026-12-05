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

package jp.hazuki.yuzubrowser.adblock.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * 広告ブロックのフィルタ更新時刻の保存先。
 * 以前は kvs-schema（配布終了）が AdBlockPrefSchema から生成していたクラスを手書きにしたもの。
 * 保存先の名前（"abp"）とキーは生成版と同じなので、既存の設定はそのまま読める。
 */
class AdBlockPref private constructor(private val prefs: SharedPreferences) {

    var abpNextUpdateTime: Long
        get() = prefs.getLong(KEY_NEXT_UPDATE_TIME, -1L)
        set(value) = prefs.edit { putLong(KEY_NEXT_UPDATE_TIME, value) }

    var abpLastUpdateTime: Long
        get() = prefs.getLong(KEY_LAST_UPDATE_TIME, -1L)
        set(value) = prefs.edit { putLong(KEY_LAST_UPDATE_TIME, value) }

    companion object {
        private const val TABLE_NAME = "abp"
        private const val KEY_NEXT_UPDATE_TIME = "abpNextUpdateTime"
        private const val KEY_LAST_UPDATE_TIME = "abpLastUpdateTime"

        @Volatile
        private var instance: AdBlockPref? = null

        @JvmStatic
        fun get(context: Context): AdBlockPref = instance ?: synchronized(this) {
            instance ?: AdBlockPref(
                context.applicationContext.getSharedPreferences(TABLE_NAME, Context.MODE_PRIVATE)
            ).also { instance = it }
        }
    }
}
