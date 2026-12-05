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

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import jp.hazuki.yuzubrowser.legacy.utils.graphics.DividerDrawable
import jp.hazuki.yuzubrowser.legacy.utils.view.tab.TabLayout.OnTabClickListener
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.theme.ThemeData
import java.util.Collections

abstract class TabController {
    private var mCurrentId = 0
    private var mListener: OnTabClickListener? = null
    private val mViewList: MutableList<View> = ArrayList()
    private var mSense = 0

    fun setOnTabClickListener(l: OnTabClickListener?) {
        mListener = l
    }

    fun addTabView(view: View) {
        settingTab(view, mViewList.size)
        mViewList.add(view)
    }

    fun addTabView(id: Int, view: View) {
        mViewList.add(id, view)
        if (mCurrentId >= id) {
            mCurrentId++
        }
        val count = mViewList.size
        for (i in 0 until count) {
            settingTab(mViewList[i], i)
        }
    }

    abstract fun requestAddView(view: View, index: Int)

    fun setCurrentTab(id: Int) {
        mListener!!.onChangeCurrentTab(if (mCurrentId < mViewList.size) mCurrentId else -1, id)
        mCurrentId = id
    }

    fun removeTabAt(id: Int) {
        val view = mViewList[id]
        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        view.setOnTouchListener(null)
        mViewList.removeAt(id)
        val count = mViewList.size
        for (i in 0 until count) {
            settingTab(mViewList[i], i)
        }
        requestRemoveViewAt(id)
        if (mCurrentId > id) {
            mCurrentId--
        }
    }

    abstract fun requestRemoveViewAt(id: Int)

    @SuppressLint("ClickableViewAccessibility")
    fun settingTab(viewholder: View, tabId: Int) {
        viewholder.setOnClickListener {
            if (mCurrentId == tabId) {
                mListener!!.onTabDoubleClick(tabId)
            } else {
                mListener!!.onTabChangeClick(mCurrentId, tabId)
            }
        }
        viewholder.setOnLongClickListener {
            mListener!!.onTabLongClick(tabId)
            true
        }
        viewholder.setOnTouchListener(object : View.OnTouchListener {
            private var isActionAccepted = false
            private val detector = GestureDetector(viewholder.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    if (!isActionAccepted) {
                        if (e1 == null)
                            return true
                        val rangeY = (e2.rawY - e1.rawY).toInt()
                        if (rangeY > mSense) {
                            isActionAccepted = true
                            mListener!!.onTabSwipeDown(tabId)
                        }
                        if (rangeY < -mSense) {
                            isActionAccepted = true
                            mListener!!.onTabSwipeUp(tabId)
                        }
                    }
                    return false
                }
            })

            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE, MotionEvent.ACTION_UP -> isActionAccepted = false
                }
                detector.onTouchEvent(ev)
                return mListener!!.onTabTouch(viewholder, ev, tabId, tabId == mCurrentId)
            }
        })
    }

    fun setSense(sense: Int) {
        mSense = sense
    }

    fun swapTab(a: Int, b: Int) {
        var first = a
        var second = b
        if (first > second) {
            val temp = first
            first = second
            second = temp
        }

        mCurrentId = if (first == mCurrentId) second else if (second == mCurrentId) first else mCurrentId

        val va = mViewList[first]
        va.setOnClickListener(null)
        va.setOnLongClickListener(null)
        va.setOnTouchListener(null)
        val vb = mViewList[second]
        vb.setOnClickListener(null)
        vb.setOnLongClickListener(null)
        vb.setOnTouchListener(null)

        Collections.swap(mViewList, first, second)
        requestRemoveViewAt(second)
        requestRemoveViewAt(first)
        requestAddView(vb, first)
        requestAddView(va, second)
        settingTab(va, second)
        settingTab(vb, first)
    }

    fun moveTab(from: Int, to: Int, new_curernt: Int) {
        val view = mViewList.removeAt(from)
        mViewList.add(to, view)
        requestRemoveViewAt(from)
        requestAddView(view, to)
        mCurrentId = new_curernt

        val count = mViewList.size
        for (i in 0 until count) {
            settingTab(mViewList[i], i)
        }
    }

    abstract fun newDividerInstance(): DividerDrawable

    fun applyTheme(layout: LinearLayout, themedata: ThemeData?) {
        var divider = layout.dividerDrawable as DividerDrawable?
        if (isShowDivider(AppPrefs.show_tab_divider.get(), themedata == null || themedata.showTabDivider)) {
            if (divider == null) {
                divider = newDividerInstance()
                layout.dividerDrawable = divider
            }
        } else {
            layout.dividerDrawable = null
            return
        }

        if (themedata != null && themedata.tabDividerColor != 0) {
            divider.setColor(themedata.tabDividerColor)
        } else if (themedata != null && themedata.toolbarTextColor != 0) {
            divider.setWithTextColor(themedata.toolbarTextColor)
        } else {
            divider.setWithTextColor(Color.WHITE)
        }
    }

    private fun isShowDivider(mode: Int, show: Boolean): Boolean {
        return mode == 1 || mode == 0 && show
    }
}
