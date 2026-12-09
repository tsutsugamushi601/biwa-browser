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

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.manager.DoubleTapFlickActionManager
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.AiConfigSummary
import org.json.JSONArray
import org.json.JSONObject

/**
 * 画面の「構成」。初回の案内のあとと、設定の「使い方の案内と画面の構成」から選ぶ。
 *
 * 1つの構成 = AI の設定のプリセット1つ（使う AI・クイックコントロールの入り切り・下のバー・AI ボタンの動き）
 * ＋ ここで決める Yuzu 側の細かい設定（ページめくり・ダブルタップしてはじく・クイックコントロールの輪の大きさ）。
 * 選び直すと、その構成の形に戻す（クイックコントロールの中身もおすすめに戻す）。
 */
object LayoutPresets {

    class Layout(
        /** AI の設定のプリセット ID（default_config.json）。 */
        val presetId: String,
        val nameRes: Int,
        val descriptionRes: Int,
        /** クイックコントロールの輪（内側から）。null なら今の設定のまま。 */
        val quickControl: List<List<String>>? = null,
        /** ページを本のようにめくって戻る・進む。null なら触らない。 */
        val pageTurn: Boolean? = null,
        /** ダブルタップしてはじく。null なら触らない。 */
        val doubleTapFlick: Boolean? = null,
        /** AI を使う構成。選んだら AI の案内を出す（初回なら AI のつなぐ先も選ぶ）。 */
        val ai: Boolean = false,
    )

    /** 2026-12-09 の開発版の並び（2列）をもとにしたおすすめ。内側はよく使う操作、外側はタブと AI。 */
    val RECOMMENDED_QC = listOf(
        listOf("builtin_scroll_top", "builtin_back", "builtin_reload", "builtin_close_tab", "builtin_scroll_bottom"),
        listOf("builtin_tab_list", "ai_quick_summary", "ai_translate", "ai_selection_explain", "builtin_new_tab"),
    )

    val ALL = listOf(
        Layout("qc_standard", R.string.layout_qc_name, R.string.layout_qc_desc, quickControl = RECOMMENDED_QC, pageTurn = true, doubleTapFlick = false),
        Layout("super_simple", R.string.layout_simple_name, R.string.layout_simple_desc, pageTurn = false, doubleTapFlick = false),
        Layout("gesture_focus", R.string.layout_gesture_name, R.string.layout_gesture_desc, pageTurn = true, doubleTapFlick = true),
        Layout("one_hand_browse", R.string.layout_one_hand_name, R.string.layout_one_hand_desc, pageTurn = true),
        Layout("yuzu_full_custom", R.string.layout_full_name, R.string.layout_full_desc),
        Layout("ai_power", R.string.layout_ai_name, R.string.layout_ai_desc, quickControl = RECOMMENDED_QC, pageTurn = true, ai = true),
    )

    /** クイックコントロールの輪の大きさ（dp）。開発版で使い心地を確かめた値。 */
    private const val QC_RADIUS_START = 89
    private const val QC_RADIUS_INC = 52

    /**
     * 構成を選ぶ一覧。選ぶとすぐ写して `onApplied` を呼ぶ（ブラウザ側で設定を読み直すこと）。
     * `onSkip` を渡すと「あとで」ボタンが出る（初回の流れ用）。写せなかったときも `onSkip`。
     */
    fun choose(activity: AppCompatActivity, onSkip: (() -> Unit)? = null, onApplied: (Layout) -> Unit) {
        val active = try {
            BiwaCore.get(activity).aiSummary().activePresetId
        } catch (e: Exception) {
            Log.w(AI_TAG, "aiSummary", e)
            null
        }
        val rows = ALL.map { row(activity, it, it.presetId == active) }.toTypedArray()
        val b = AlertDialog.Builder(activity)
            .setTitle(R.string.layout_choose_title)
            .setItems(rows) { _, which ->
                val l = ALL[which]
                if (apply(activity, l) != null) onApplied(l) else onSkip?.invoke()
            }
        if (onSkip != null) {
            b.setNegativeButton(R.string.ai_skip) { _, _ -> onSkip() }
            b.setCancelable(false)
        } else {
            b.setNegativeButton(android.R.string.cancel, null)
        }
        b.show()
    }

    /** 一覧の1行: 太字の名前（今の構成には印）と、小さめの灰色の説明。 */
    private fun row(activity: AppCompatActivity, l: Layout, current: Boolean): CharSequence {
        val out = SpannableStringBuilder()
        out.append(activity.getString(l.nameRes))
        if (current) out.append(activity.getString(R.string.layout_current_mark))
        out.setSpan(StyleSpan(Typeface.BOLD), 0, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.append('\n')
        val start = out.length
        out.append(activity.getString(l.descriptionRes))
        out.setSpan(RelativeSizeSpan(0.85f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(ForegroundColorSpan(0xFF8A8A8E.toInt()), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return out
    }

    /** 構成を写す。失敗したら知らせて null（ブラウザはそのまま使える）。 */
    fun apply(activity: AppCompatActivity, l: Layout): AiConfigSummary? {
        val core = BiwaCore.get(activity)
        return try {
            var s = core.aiApplyPreset(l.presetId)
            l.quickControl?.let { s = setQuickControl(activity, it) ?: s }
            AiPresetApplier.apply(activity, s)
            applyExtras(activity, l)
            Toast.makeText(activity, activity.getString(R.string.layout_applied, activity.getString(l.nameRes)), Toast.LENGTH_SHORT).show()
            s
        } catch (e: Exception) {
            AiSetup.toast(activity, e)
            null
        }
    }

    /**
     * AI の設定のクイックコントロール（triggers.quick_controls）を書き換える。
     * AI でカスタマイズするときも、画面と同じ並びを見せるため。ほかの割り当てには触れない。
     */
    private fun setQuickControl(activity: AppCompatActivity, columns: List<List<String>>): AiConfigSummary? {
        val core = BiwaCore.get(activity)
        val triggers = JSONObject(core.aiConfigJson()).optJSONObject("triggers") ?: JSONObject()
        val cols = JSONArray()
        columns.forEach { col -> cols.put(JSONArray(col)) }
        triggers.put("quick_controls", JSONObject().put("right_edge", JSONObject().put("columns", cols)))
        core.aiImportConfig(JSONObject().put("triggers", triggers).toString())
        return core.aiSummary()
    }

    private fun applyExtras(activity: AppCompatActivity, l: Layout) {
        if (l.quickControl != null) {
            AppPrefs.qc_rad_start.set(QC_RADIUS_START)
            AppPrefs.qc_rad_inc.set(QC_RADIUS_INC)
        }
        l.pageTurn?.let { AppPrefs.page_turn_enable.set(it) }
        l.doubleTapFlick?.let { AppPrefs.double_tap_flick_enable.set(it) }
        AppPrefs.commit(
            activity,
            AppPrefs.qc_rad_start, AppPrefs.qc_rad_inc, AppPrefs.page_turn_enable, AppPrefs.double_tap_flick_enable,
        )
        if (l.doubleTapFlick == true) fillDoubleTapFlick(activity)
    }

    /** ダブルタップしてはじく動きの、まだ何も割り当てていない向きだけ埋める（自分で決めた所は残す）。 */
    private fun fillDoubleTapFlick(activity: AppCompatActivity) {
        val m = DoubleTapFlickActionManager.getInstance(activity)
        val wanted = listOf(
            m.flick_up to SingleAction.PAGE_TOP,
            m.flick_down to SingleAction.PAGE_BOTTOM,
            m.flick_left to SingleAction.TAB_LIST,
            m.flick_right to SingleAction.WEB_RELOAD_STOP,
        )
        var changed = false
        for ((slot, id) in wanted) {
            if (slot.action.isEmpty()) {
                slot.action.add(SingleAction.makeInstance(id))
                changed = true
            }
        }
        if (changed) m.save(activity)
    }
}
