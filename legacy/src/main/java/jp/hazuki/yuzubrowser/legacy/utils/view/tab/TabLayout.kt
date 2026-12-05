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

package jp.hazuki.yuzubrowser.legacy.utils.view.tab

import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import jp.hazuki.yuzubrowser.ui.theme.ThemeData

interface TabLayout {
    interface OnTabClickListener {
        fun onTabDoubleClick(id: Int)

        fun onTabChangeClick(from: Int, to: Int)

        fun onTabLongClick(id: Int)

        fun onTabTouch(v: View?, ev: MotionEvent?, id: Int, selected: Boolean): Boolean

        fun onChangeCurrentTab(from: Int, to: Int)

        fun onTabSwipeUp(id: Int)

        fun onTabSwipeDown(id: Int)
    }

    fun setOnTabClickListener(l: OnTabClickListener?)

    fun addTabView(view: View, params: LinearLayout.LayoutParams)

    fun addTabView(id: Int, view: View, params: LinearLayout.LayoutParams)

    fun setCurrentTab(id: Int)

    fun removeTabAt(id: Int)

    fun setSense(sense: Int)

    fun fullScrollRight()

    fun fullScrollLeft()

    fun scrollToPosition(position: Int)

    fun swapTab(a: Int, b: Int)

    fun moveTab(from: Int, to: Int, new_curernt: Int)

    fun onPreferenceReset()

    fun applyTheme(themedata: ThemeData?)
}
