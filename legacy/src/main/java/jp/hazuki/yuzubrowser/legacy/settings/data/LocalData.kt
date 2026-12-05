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

import android.content.Context
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.ui.settings.container.Containable

open class LocalData protected constructor(private val mPreferenceName: String) {

    fun load(context: Context): Boolean {
        val sharedPreference = context.getSharedPreferences(mPreferenceName, Context.MODE_PRIVATE)
        for (pref in getPreferenceList()) {
            pref.read(sharedPreference)
        }
        return true
    }

    fun commit(context: Context): Boolean {
        val editor = context.getSharedPreferences(mPreferenceName, Context.MODE_PRIVATE).edit()
        for (pref in getPreferenceList()) {
            pref.write(editor)
        }
        return editor.commit()
    }

    protected open fun getPreferenceList(): ArrayList<Containable> {
        val list = ArrayList<Containable>()
        try {
            val fields = javaClass.declaredFields
            for (field in fields) {
                val obj = field.get(this)
                if (obj is Containable) {// null returns false
                    list.add(obj)
                }
            }
        } catch (e: IllegalArgumentException) {
            ErrorReport.printAndWriteLog(e)
        } catch (e: IllegalAccessException) {
            ErrorReport.printAndWriteLog(e)
        }
        return list
    }
}
