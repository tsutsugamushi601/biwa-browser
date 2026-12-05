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
import android.os.Handler
import android.util.AttributeSet
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import jp.hazuki.yuzubrowser.legacy.utils.graphics.DividerDrawable
import jp.hazuki.yuzubrowser.ui.theme.ThemeData

class ScrollableTabLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : HorizontalScrollView(context, attrs), TabLayout {
    private val mController: TabController = object : TabController() {
        override fun requestAddView(view: View, index: Int) {
            mLayout.addView(view, index)
        }

        override fun requestRemoveViewAt(id: Int) {
            mLayout.removeViewAt(id)
        }

        override fun newDividerInstance(): DividerDrawable {
            return DividerDrawable(getContext())
        }
    }
    private val mLayout: LinearLayout
    @Suppress("DEPRECATION")
    private val handler = Handler()

    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        mLayout = LinearLayout(context)
        mLayout.orientation = LinearLayout.HORIZONTAL
        mLayout.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        addView(mLayout)
    }

    override fun setOnTabClickListener(l: TabLayout.OnTabClickListener?) {
        mController.setOnTabClickListener(l)
    }

    override fun addTabView(view: View, params: LinearLayout.LayoutParams) {
        mController.addTabView(view)
        mLayout.addView(view, params)
    }

    override fun addTabView(id: Int, view: View, params: LinearLayout.LayoutParams) {
        mController.addTabView(id, view)
        mLayout.addView(view, id, params)
    }

    override fun setCurrentTab(id: Int) {
        mController.setCurrentTab(id)
    }

    override fun removeTabAt(id: Int) {
        val x = scrollX
        mController.removeTabAt(id)
        scrollTo(x, 0)
    }

    override fun setSense(sense: Int) {
        mController.setSense(sense)
    }

    private val mFullScrollRightRunnable = Runnable { fullScroll(FOCUS_RIGHT) }

    private val mFullScrollLeftRunnable = Runnable { fullScroll(FOCUS_LEFT) }

    override fun fullScrollRight() {
        handler.post(mFullScrollRightRunnable)
    }

    override fun fullScrollLeft() {
        handler.post(mFullScrollLeftRunnable)
    }

    override fun scrollToPosition(position: Int) {
        post(Runnable {
            val scrollX = scrollX
            var view: View? = mLayout.getChildAt(position)
            if (view == null) {
                if (mLayout.childCount > 1)
                    view = mLayout.getChildAt(mLayout.childCount - 1)
                else
                    return@Runnable
            }
            val left = view!!.left
            val right = view.right
            if (right <= scrollX || left >= width + scrollX)
                smoothScrollTo(left, 0)
        })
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
        mController.applyTheme(mLayout, themedata)
    }
}
