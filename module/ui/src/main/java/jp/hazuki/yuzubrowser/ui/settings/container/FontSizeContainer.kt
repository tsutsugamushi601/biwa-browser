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

import android.content.SharedPreferences
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport

class FontSizeContainer : Containable {
    @JvmField
    val mPreferenceList = ArrayList<Containable>()

    @JvmField
    val menu = IntContainer("font_size_menu", -1)

    @JvmField
    val speeddial_item = IntContainer("font_size_speeddial_item", -1)

    @JvmField
    val readItLater = IntContainer("font_size_read_it_later", -1)

    init {
        checkPreferenceList()
    }

    override fun read(shared_preference: SharedPreferences) {
        for (pref in mPreferenceList) {
            pref.read(shared_preference)
        }
    }

    override fun write(editor: SharedPreferences.Editor) {
        for (pref in mPreferenceList) {
            pref.write(editor)
        }
    }

    /** このクラスの項目（公開フィールド）のうち、設定の入れ物を全部 [mPreferenceList] に集める。 */
    private fun checkPreferenceList() {
        try {
            for (field in FontSizeContainer::class.java.declaredFields) {
                val obj = field.get(this)
                if (obj is Containable) {
                    mPreferenceList.add(obj)
                }
            }
        } catch (e: IllegalArgumentException) {
            ErrorReport.printAndWriteLog(e)
        } catch (e: IllegalAccessException) {
            ErrorReport.printAndWriteLog(e)
        }
    }
}
