/*
 * Copyright (C) 2026 Biwa Browser contributors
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

package jp.hazuki.yuzubrowser.legacy.ai

import android.content.Context
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.item.AiSingleAction
import jp.hazuki.yuzubrowser.legacy.action.manager.QuickControlActionManager
import jp.hazuki.yuzubrowser.legacy.action.manager.SoftButtonActionFile
import jp.hazuki.yuzubrowser.legacy.action.manager.ToolbarActionManager
import jp.hazuki.yuzubrowser.legacy.toolbar.ToolbarManager
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import org.biwa.core.ffi.AiConfigSummary
import org.biwa.core.ffi.AiPresetInfo
import kotlin.math.roundToInt

/**
 * 選んだプリセットを Yuzu の設定へ写す。
 * - 入り切り: クイックコントロール・ボタンのフリック・複数指ジェスチャー（書いていなければ ui_mode で決める）
 * - フルカスタマイズ・クイックコントロールありなら、クイックコントロールの3段を設定の triggers で置き換える
 * - AI を使うプリセットなら、下のバーに「AI ボタン」を1つ置く（シンプル: 押すと AI メニュー / フル: 押す・長押し・上下左右のフリック）。
 *   AI を使わないプリセット（使うアクションが組み込みの操作だけ）なら、AI ボタンは外す
 * - ジェスチャーの感度（小さいほど誤爆しにくい）
 *
 * 写したあとはブラウザ画面で設定を読み直すこと（AppData.init → onPreferenceReset）。
 */
object AiPresetApplier {

    /** 写した内容の短い説明（プレビュー用）。 */
    fun describe(context: Context, s: AiConfigSummary, preset: AiPresetInfo): String {
        val full = preset.uiMode == "full_custom"
        val qc = preset.quickControl ?: full
        val lines = mutableListOf<String>()
        lines += preset.description
        lines += context.getString(if (full) jp.hazuki.yuzubrowser.legacy.R.string.ai_preset_preview_full else jp.hazuki.yuzubrowser.legacy.R.string.ai_preset_preview_simple)
        if (qc) lines += context.getString(jp.hazuki.yuzubrowser.legacy.R.string.ai_preset_preview_qc)
        if (preset.toolbarBottom == true) lines += context.getString(jp.hazuki.yuzubrowser.legacy.R.string.ai_preset_preview_bottom)
        val names = enabledLabels(s, preset)
        if (names.isNotEmpty()) lines += context.getString(jp.hazuki.yuzubrowser.legacy.R.string.ai_preset_preview_actions, context.joinedList(names))
        return lines.filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /** AI のアクション（組み込みの操作でない物）を1つでも使うプリセットか。"*" は全部なので使う。 */
    fun usesAi(p: AiPresetInfo): Boolean = p.enabledActionIds.any { it == "*" || !it.startsWith("builtin_") }

    private fun enabledLabels(s: AiConfigSummary, p: AiPresetInfo): List<String> {
        val all = "*" in p.enabledActionIds
        return s.actions.filter { all || it.id in p.enabledActionIds }.map { it.label }
    }

    fun apply(context: Context, s: AiConfigSummary) {
        val preset = s.presets.firstOrNull { it.id == s.activePresetId } ?: return
        val full = preset.uiMode == "full_custom"
        val enabled: (String) -> Boolean = { id ->
            "*" in preset.enabledActionIds || id in preset.enabledActionIds || id == "builtin_ai_menu"
        }

        val qc = preset.quickControl ?: full
        AppPrefs.qc_enable.set(qc)
        AppPrefs.flick_enable.set(preset.flick ?: full)
        // フリックは画面のどこからでも始められるようにする（端はクイックコントロールが使う）
        AppPrefs.flick_edge.set(false)
        AppPrefs.multi_finger_gesture.set(preset.multiFingerGesture ?: false)

        // 感度: 既定の閾値を感度で割る（0.8 なら閾値が 1.25 倍 = 誤爆しにくい）
        val sens = preset.gestureSensitivity.coerceIn(0.25f, 4f)
        AppPrefs.qc_slop.set((10 / sens).roundToInt().coerceIn(3, 60))
        AppPrefs.swipebtn_sensitivity.set((150 / sens).roundToInt().coerceIn(40, 600))
        AppPrefs.flick_sensitivity_distance.set((15 / sens).roundToInt().coerceIn(4, 60))

        if (preset.toolbarBottom == true) {
            AppPrefs.toolbar_url.location.set(ToolbarManager.LOCATION_BOTTOM)
            AppPrefs.toolbar_custom1.location.set(ToolbarManager.LOCATION_BOTTOM)
        }
        AppPrefs.commit(
            context,
            AppPrefs.qc_enable, AppPrefs.flick_enable, AppPrefs.flick_edge, AppPrefs.multi_finger_gesture,
            AppPrefs.qc_slop, AppPrefs.swipebtn_sensitivity, AppPrefs.flick_sensitivity_distance,
            AppPrefs.toolbar_url.location, AppPrefs.toolbar_custom1.location,
        )

        if (qc) writeQuickControl(context, s, enabled)

        placeAiButton(context, s, preset, full, enabled)
    }

    /**
     * AI でカスタマイズしたあと・元に戻したあと。割り当て（AI ボタンと、プリセットで入れていればクイックコントロール）だけ写す。
     * ツールバーの位置・感度など利用者が自分で変えた所には触れない。
     */
    fun applyTriggers(context: Context, s: AiConfigSummary) {
        val preset = s.presets.firstOrNull { it.id == s.activePresetId } ?: return
        val full = preset.uiMode == "full_custom"
        val enabled: (String) -> Boolean = { id ->
            "*" in preset.enabledActionIds || id in preset.enabledActionIds || id == "builtin_ai_menu"
        }
        if (preset.quickControl ?: full) writeQuickControl(context, s, enabled)
        placeAiButton(context, s, preset, full, enabled)
    }

    /**
     * クイックコントロールの3段を設定の triggers で置き換える。列 i は段 i へ（空の列は空の段。詰めない）。
     * 設定にクイックコントロールが1つも書かれていなければ、利用者の段には触れない。
     */
    private fun writeQuickControl(context: Context, s: AiConfigSummary, enabled: (String) -> Boolean) {
        if (s.triggers.qcColumns.all { it.isEmpty() }) return
        val columns = s.triggers.qcColumns.map { col -> col.filter(enabled) }
        val m = QuickControlActionManager.getInstance(context)
        val levels = listOf(m.level1, m.level2, m.level3)
        for ((i, level) in levels.withIndex()) {
            val list = level.list
            list.clear()
            columns.getOrNull(i)?.forEach { id -> list.add(Action(AiBuiltins.toSingleAction(id))) }
        }
        m.save(context)
    }

    /**
     * AI ボタンの中身だけ合わせる（使うアクションを選び直した・設定を読み込んだとき）。
     * クイックコントロール・ツールバーの位置・感度など利用者が自分で変えた所には触れない。
     */
    fun applyButtons(context: Context, s: AiConfigSummary) {
        val preset = s.presets.firstOrNull { it.id == s.activePresetId } ?: return
        val full = preset.uiMode == "full_custom"
        val enabled: (String) -> Boolean = { id ->
            "*" in preset.enabledActionIds || id in preset.enabledActionIds || id == "builtin_ai_menu"
        }
        placeAiButton(context, s, preset, full, enabled)
    }

    /** 下のバーの AI ボタン（なければ足す。あれば中身を置き換える）。AI を使わないプリセットなら外す。 */
    private fun placeAiButton(context: Context, s: AiConfigSummary, preset: AiPresetInfo, full: Boolean, enabled: (String) -> Boolean) {
        val m = ToolbarActionManager.getInstance(context)
        val bar = m.custombar1
        if (!usesAi(preset)) {
            if (bar.list.removeAll { isAiButton(it) }) m.save(context)
            return
        }
        var button = bar.list.firstOrNull { isAiButton(it) }
        if (button == null) {
            button = SoftButtonActionFile()
            bar.list.add(button)
        }
        listOf(button.press, button.lpress, button.up, button.down, button.left, button.right).forEach { it.clear() }
        val t = s.triggers
        if (full) {
            button.press.add(AiBuiltins.toSingleAction(t.buttonTap?.takeIf(enabled) ?: "builtin_ai_menu"))
            (t.buttonLongPress?.takeIf(enabled) ?: "builtin_ai_menu").let { button.lpress.add(AiBuiltins.toSingleAction(it)) }
            mapOf(button.up to "up", button.down to "down", button.left to "left", button.right to "right").forEach { (slot, dir) ->
                t.buttonSwipes[dir]?.takeIf(enabled)?.let { slot.add(AiBuiltins.toSingleAction(it)) }
            }
        } else {
            button.press.add(SingleAction.makeInstance(SingleAction.AI_MENU))
            t.buttonTap?.takeIf(enabled)?.let { button.lpress.add(AiBuiltins.toSingleAction(it)) }
        }
        m.save(context)
    }

    private fun isAiButton(b: SoftButtonActionFile): Boolean {
        val first = b.press.firstOrNull() ?: return false
        return first.id == SingleAction.AI_MENU || first is AiSingleAction
    }
}
