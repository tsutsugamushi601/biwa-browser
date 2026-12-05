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

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import jp.hazuki.yuzubrowser.legacy.utils.graphics.DividerDrawable
import jp.hazuki.yuzubrowser.ui.theme.ThemeData

class FullTabLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs), TabLayout {
    private val mController: TabController = object : TabController() {
        override fun requestAddView(view: View, index: Int) {
            addView(view, index)
        }

        override fun requestRemoveViewAt(id: Int) {
            removeViewAt(id)
        }

        override fun newDividerInstance(): DividerDrawable {
            return DividerDrawable(context)
        }
    }

    init {
        orientation = HORIZONTAL
    }

    override fun setOnTabClickListener(l: TabLayout.OnTabClickListener?) {
        mController.setOnTabClickListener(l)
    }

    override fun addTabView(view: View, params: LayoutParams) {
        mController.addTabView(view)
        params.weight = 1.0f
        addView(view, params)
    }

    override fun addTabView(id: Int, view: View, params: LayoutParams) {
        mController.addTabView(id, view)
        addView(view, id, params)
    }

    override fun setCurrentTab(id: Int) {
        mController.setCurrentTab(id)
    }

    override fun removeTabAt(id: Int) {
        mController.removeTabAt(id)
    }

    override fun setSense(sense: Int) {
        mController.setSense(sense)
    }

    override fun fullScrollRight() {
        //do nothing
    }

    override fun fullScrollLeft() {
        //do nothing
    }

    override fun scrollToPosition(position: Int) {
        //do nothing
    }

    override fun swapTab(a: Int, b: Int) {
        mController.swapTab(a, b)
    }

    override fun moveTab(from: Int, to: Int, new_curernt: Int) {
        mController.moveTab(from, to, new_curernt)
    }

    override fun onPreferenceReset() {
        applyTheme(ThemeData.getInstance())
    }

    override fun applyTheme(themedata: ThemeData?) {
        mController.applyTheme(this, themedata)
    }
}
