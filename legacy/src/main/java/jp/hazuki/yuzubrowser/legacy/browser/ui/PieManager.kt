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

package jp.hazuki.yuzubrowser.legacy.browser.ui

import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import android.content.Context
import android.view.ViewGroup
import jp.hazuki.yuzubrowser.core.utility.extensions.density
import jp.hazuki.yuzubrowser.core.utility.extensions.getResColor
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.manager.ActionController
import jp.hazuki.yuzubrowser.legacy.action.manager.ActionIconManager
import jp.hazuki.yuzubrowser.legacy.action.manager.QuickControlActionManager
import jp.hazuki.yuzubrowser.legacy.utils.view.pie.PieItem
import jp.hazuki.yuzubrowser.legacy.utils.view.pie.PieMenu
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import jp.hazuki.yuzubrowser.ui.theme.ThemeData

class PieManager(private val context: Context, private val actionController: ActionController, private val iconManager: ActionIconManager) : PieMenu.PieController {

    private val itemSize = context.resources.getDimension(R.dimen.qc_item_size).toInt()
    private val pie = PieMenu(context).apply {
        setController(this@PieManager)
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
    val isOpen: Boolean
        get() = pie.isOpen

    private var attached = false

    fun attachToLayout(layout: ViewGroup) {
        layout.addView(pie)
        makeItems()
        attached = true
    }

    fun detachFromLayout(layout: ViewGroup) {
        layout.removeView(pie)
        pie.clearItems()
        attached = false
    }

    private fun makeItems() {
        val manager = QuickControlActionManager.getInstance(context)

        for (action in manager.level1.list)
            addItem(action, 1)
        for (action in manager.level2.list)
            addItem(action, 2)
        for (action in manager.level3.list)
            addItem(action, 3)
    }

    private fun addItem(action: Action, l: Int): PieItem {
        val item = PieItem(context, itemSize, action, actionController, iconManager, l)
        pie.addItem(item)
        return item
    }

    /**
     * 最後に開いた時刻（SystemClock.uptimeMillis）。開いたまま指を遠くへ動かすと閉じて、
     * その位置から触れ直した形でページへ指を渡す（元の触れた時刻はそのまま）。
     * その続きをフリックにしないよう、フリックの判定がこれと触れた時刻を比べる。
     */
    var lastOpenedAt = 0L
        private set

    override fun onOpen(): Boolean {
        lastOpenedAt = android.os.SystemClock.uptimeMillis()
        BiwaProbe.event("gesture", "quick_control_open")
        pie.notifyChangeState()
        return true
    }

    private var slop = 0
    private var position = 0

    /** 左端で、クイックコントロールが指を先に取る幅（px）。左側で開かない設定なら 0。 */
    val leftEdgeSlop: Int
        get() = if (position != 2) slop else 0

    /** 右端で、クイックコントロールが指を先に取る幅（px）。右側で開かない設定なら 0。 */
    val rightEdgeSlop: Int
        get() = if (position != 1) slop else 0

    fun onPreferenceReset() {
        // 構成を選び直した・AI でカスタマイズした などで中身が変わっていることがあるので、並べ直す
        if (attached) {
            pie.clearItems()
            makeItems()
        }
        val density = context.density
        slop = (AppPrefs.qc_slop.get() * density + 0.5f).toInt()
        position = AppPrefs.qc_position.get()
        pie.setRadiusStart((AppPrefs.qc_rad_start.get() * density + 0.5f).toInt())
        pie.setRadiusIncrement((AppPrefs.qc_rad_inc.get() * density + 0.5f).toInt())
        pie.setSlop(slop)
        pie.setPosition(position)
    }

    fun onThemeChanged(themeData: ThemeData?) {
        if (themeData != null && themeData.qcItemBackgroundColorNormal != 0)
            pie.setNormalColor(themeData.qcItemBackgroundColorNormal)
        else
            pie.setNormalColor(context.getResColor(R.color.qc_normal))

        if (themeData != null && themeData.qcItemBackgroundColorSelect != 0)
            pie.setSelectedColor(themeData.qcItemBackgroundColorSelect)
        else
            pie.setSelectedColor(context.getResColor(R.color.qc_selected))

        if (themeData != null && themeData.qcItemColor != 0)
            pie.setColorFilterToItems(themeData.qcItemColor)
        else
            pie.setColorFilterToItems(0)
    }
}
