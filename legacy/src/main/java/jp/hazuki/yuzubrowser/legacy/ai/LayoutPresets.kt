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
import jp.hazuki.yuzubrowser.legacy.action.manager.ToolbarActionManager
import jp.hazuki.yuzubrowser.legacy.gesture.DefaultWebGestures
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.AiConfigSummary
import org.json.JSONArray
import org.json.JSONObject

/**
 * 画面の「構成」。初回の案内のあとと、設定の「使い方の案内と画面の構成」から選ぶ。
 *
 * 1つの構成 = AI の設定のプリセット1つ（使うアクション・クイックコントロールの入り切り・下のバー・AI ボタンの動き）
 * ＋ ここで決める Yuzu 側の細かい設定（ページめくり・Web ジェスチャー・ダブルタップしてはじく・タブボタンのはじく操作・輪の大きさ）。
 * 選び直すと、その構成の形に戻す（クイックコントロール・ダブルタップしてはじく・Web ジェスチャーの中身もおすすめに戻す）。
 *
 * ページめくりと Web ジェスチャー（一筆書き）は、どちらも横になぞる動きを使うので取り合う。両方を入れる構成は作らない。
 *
 * AI を使うのは「AI 活用（実験的）」だけ。ほかの構成は組み込みの操作だけで組み、AI ボタンも置かない。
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
        /** Web ジェスチャー（画面に一筆書き）。true ならおすすめの形も入れ直す。null なら触らない。 */
        val webGesture: Boolean? = null,
        /** ダブルタップしてはじく。null なら触らない。 */
        val doubleTapFlick: Boolean? = null,
        /** 下のバーのタブボタンを上下左右にはじく操作。true で入れる、false で外す、null なら触らない。 */
        val tabButtonGestures: Boolean? = null,
        /** AI を使う構成。選んだら AI の案内を出す（初回なら AI のつなぐ先も選ぶ）。false なら AI のアクションを外す。 */
        val ai: Boolean = false,
    )

    /*
     * クイックコントロールの輪（内側から。各輪は上から順）。輪の真ん中ほど指が届きやすい。
     * クイックコントロールはページめくりとセットで使う前提なので、戻る・進むは輪に入れない（めくりで済む）。
     */

    /**
     * おすすめ（AI なし）。内側は上下の端へ・ページ内検索・再読み込み・タブを閉じる。
     * 外側は両端にタブ一覧・新しいタブ、真ん中に本文だけ表示・共有、「タブを閉じる」のすぐ外に「閉じたタブを戻す」。
     */
    val RECOMMENDED_QC = listOf(
        listOf("builtin_scroll_top", "builtin_find", "builtin_reload", "builtin_close_tab", "builtin_scroll_bottom"),
        listOf("builtin_tab_list", "builtin_reader_mode", "builtin_share", "builtin_restore_tab", "builtin_new_tab"),
    )

    /** 片手で閲覧。上下の端・ページ内検索・タブ一覧を内側に、タブを開く・閉じる・戻すを外側にまとめる。 */
    val ONE_HAND_QC = listOf(
        listOf("builtin_scroll_top", "builtin_find", "builtin_tab_list", "builtin_reload", "builtin_scroll_bottom"),
        listOf("builtin_new_tab", "builtin_close_tab", "builtin_restore_tab"),
    )

    /** AI 活用（実験的）。内側はおすすめと同じ、外側の真ん中3つを AI の要約・翻訳・解説にする。 */
    val AI_QC = listOf(
        RECOMMENDED_QC[0],
        listOf("builtin_tab_list", "ai_quick_summary", "ai_translate", "ai_selection_explain", "builtin_new_tab"),
    )

    val ALL = listOf(
        Layout("qc_standard", R.string.layout_qc_name, R.string.layout_qc_desc, quickControl = RECOMMENDED_QC, pageTurn = true, webGesture = false, doubleTapFlick = false, tabButtonGestures = false),
        Layout("super_simple", R.string.layout_simple_name, R.string.layout_simple_desc, pageTurn = false, webGesture = false, doubleTapFlick = false, tabButtonGestures = false),
        // 戻る・進むはめくりの代わりに一筆書き（← →）で。めくりは一筆書きと取り合うので切る
        Layout("gesture_focus", R.string.layout_gesture_name, R.string.layout_gesture_desc, pageTurn = false, webGesture = true, doubleTapFlick = true, tabButtonGestures = true),
        Layout("one_hand_browse", R.string.layout_one_hand_name, R.string.layout_one_hand_desc, quickControl = ONE_HAND_QC, pageTurn = true, webGesture = false, doubleTapFlick = false, tabButtonGestures = false),
        Layout("ai_power", R.string.layout_ai_name, R.string.layout_ai_desc, quickControl = AI_QC, pageTurn = true, webGesture = false, ai = true),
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
            s = fitActions(activity, s, l) ?: s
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

    /**
     * プリセットの「使うアクション」をこの構成に合わせる。
     * - AI を使わない構成: AI のアクションを外す（前の版の設定は AI 入りのため）。"*" は組み込みの操作全部にする
     * - 輪に置く操作は必ず入れる（入っていないと輪から消える。前の版の設定には無い操作もあるため）
     * 変わらなければ何もしない。
     */
    private fun fitActions(activity: AppCompatActivity, s: AiConfigSummary, l: Layout): AiConfigSummary? {
        val preset = s.presets.firstOrNull { it.id == l.presetId } ?: return null
        val now = preset.enabledActionIds
        if (l.ai && "*" in now) return null
        val ids = LinkedHashSet<String>()
        for (id in now) {
            when {
                l.ai -> ids += id
                id == "*" -> ids += AiBuiltins.ids.filter { it != "builtin_ai_menu" }
                id.startsWith("builtin_") && id != "builtin_ai_menu" -> ids += id
            }
        }
        l.quickControl?.forEach { ids += it }
        if (ids.toList() == now) return null
        return BiwaCore.get(activity).aiSetPresetActions(l.presetId, ids.toList())
    }

    private fun applyExtras(activity: AppCompatActivity, l: Layout) {
        if (l.quickControl != null) {
            AppPrefs.qc_rad_start.set(QC_RADIUS_START)
            AppPrefs.qc_rad_inc.set(QC_RADIUS_INC)
        }
        l.pageTurn?.let { AppPrefs.page_turn_enable.set(it) }
        l.webGesture?.let { AppPrefs.gesture_enable_web.set(it) }
        l.doubleTapFlick?.let { AppPrefs.double_tap_flick_enable.set(it) }
        AppPrefs.commit(
            activity,
            AppPrefs.qc_rad_start, AppPrefs.qc_rad_inc, AppPrefs.page_turn_enable, AppPrefs.gesture_enable_web,
            AppPrefs.double_tap_flick_enable,
        )
        if (l.webGesture == true) DefaultWebGestures.install(activity)
        if (l.doubleTapFlick == true) setDoubleTapFlick(activity)
        l.tabButtonGestures?.let { setTabButtonGestures(activity, it) }
    }

    /**
     * ダブルタップしてはじく動き: 上下はページの端へ、左右は隣のタブへ（左へはじくと左のタブ）。
     * 読みながら片手で一番よく使う「端へ飛ぶ」と「タブを渡り歩く」を割り当てる。
     */
    private fun setDoubleTapFlick(activity: AppCompatActivity) {
        val m = DoubleTapFlickActionManager.getInstance(activity)
        listOf(
            m.flick_up to SingleAction.PAGE_TOP,
            m.flick_down to SingleAction.PAGE_BOTTOM,
            m.flick_left to SingleAction.LEFT_TAB,
            m.flick_right to SingleAction.RIGHT_TAB,
        ).forEach { (slot, id) ->
            slot.action.clear()
            slot.action.add(SingleAction.makeInstance(id))
        }
        m.save(activity)
    }

    /**
     * 下のバーのタブボタン（押すとタブ一覧）に、はじく操作を入れる・外す。
     * 上へ: 新しいタブ / 下へ: タブを閉じる / 左右: 隣のタブへ / 長押し: 閉じたタブの一覧。
     * 外すときは、はじく操作と長押しだけ空にする（押したときのタブ一覧は残す）。
     */
    private fun setTabButtonGestures(activity: AppCompatActivity, on: Boolean) {
        val m = ToolbarActionManager.getInstance(activity)
        val button = m.custombar1.list.firstOrNull { it.press.firstOrNull()?.id == SingleAction.TAB_LIST } ?: return
        listOf(button.lpress, button.up, button.down, button.left, button.right).forEach { it.clear() }
        if (on) {
            button.lpress.add(SingleAction.makeInstance(SingleAction.CLOSED_TAB_LIST))
            button.up.add(SingleAction.makeInstance(SingleAction.NEW_TAB))
            button.down.add(SingleAction.makeInstance(SingleAction.CLOSE_TAB))
            button.left.add(SingleAction.makeInstance(SingleAction.LEFT_TAB))
            button.right.add(SingleAction.makeInstance(SingleAction.RIGHT_TAB))
        }
        m.save(activity)
    }
}
