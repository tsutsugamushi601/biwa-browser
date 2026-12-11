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
import android.icu.text.ListFormatter
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Log
import androidx.core.content.edit
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.item.AiSingleAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.biwa.core.SecretVault
import org.biwa.core.BiwaCore
import org.biwa.core.CoreException

internal const val AI_TAG = "BiwaAi"

/** 鍵の参照名 → 鍵（SecretVault から。読めない鍵は入れない）。 */
internal suspend fun loadSecrets(context: Context, refs: List<String>): Map<String, String> = withContext(Dispatchers.Default) {
    if (refs.isEmpty()) return@withContext emptyMap()
    val vault = SecretVault.get(context)
    val out = HashMap<String, String>()
    for (ref in refs) {
        try {
            vault.get(ref)?.let { if (it.isNotBlank()) out[ref] = it }
        } catch (e: Exception) {
            // 鍵の保管庫が読めなくても続ける（鍵の要る接続先なら Rust が「APIキーが入っていません」と返す）
            Log.w(AI_TAG, "secret not readable: $ref", e)
        }
    }
    out
}

/** 初回の軽いセットアップを済ませたか。 */
object AiPrefs {
    private const val PREFS = "biwa_ai"
    private const val KEY_ONBOARDED = "onboarded"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isOnboarded(context: Context): Boolean = prefs(context).getBoolean(KEY_ONBOARDED, false)

    fun setOnboarded(context: Context) = prefs(context).edit { putBoolean(KEY_ONBOARDED, true) }
}

/** 設定 JSON の組み込みアクション ID → Yuzu の操作。 */
object AiBuiltins {
    private val map = mapOf(
        "builtin_back" to SingleAction.GO_BACK,
        "builtin_forward" to SingleAction.GO_FORWARD,
        "builtin_reload" to SingleAction.WEB_RELOAD_STOP,
        "builtin_home" to SingleAction.GO_HOME,
        "builtin_new_tab" to SingleAction.NEW_TAB,
        "builtin_close_tab" to SingleAction.CLOSE_TAB,
        "builtin_restore_tab" to SingleAction.RESTORE_TAB,
        "builtin_tabs" to SingleAction.TAB_LIST,
        "builtin_tab_list" to SingleAction.TAB_LIST,
        "builtin_settings" to SingleAction.SHOW_SETTINGS,
        "builtin_scroll_top" to SingleAction.PAGE_TOP,
        "builtin_scroll_bottom" to SingleAction.PAGE_BOTTOM,
        "builtin_find" to SingleAction.FIND_ON_PAGE,
        "builtin_share" to SingleAction.SHARE_WEB,
        "builtin_bookmarks" to SingleAction.SHOW_BOOKMARK,
        "builtin_history" to SingleAction.SHOW_HISTORY,
        "builtin_reader_mode" to SingleAction.READER_MODE,
        "builtin_read_later" to SingleAction.READ_IT_LATER,
        "builtin_read_later_list" to SingleAction.READ_IT_LATER_LIST,
        "builtin_local_search" to SingleAction.LOCAL_SEARCH,
        "builtin_menu" to SingleAction.OPEN_OPTIONS_MENU,
        "builtin_ai_menu" to SingleAction.AI_MENU,
    )

    /** 組み込みの操作の ID（AI のアクションでない物）。 */
    val ids: Set<String> get() = map.keys

    /** 設定のアクション ID を Yuzu の操作にする（AI のアクションは AiSingleAction）。 */
    fun toSingleAction(id: String): SingleAction {
        val builtin = map[id]
        return if (builtin != null) SingleAction.makeInstance(builtin) else AiSingleAction(id)
    }
}

/**
 * AI のアクションのアイコン。設定の icon 名（Material の名前）から、機能ごとに少しずつ違う絵を選ぶ。
 * どれも右上に AI の星が付く。知らない名前は星だけの絵（auto_awesome）。
 */
object AiIcons {
    private val byName = mapOf(
        "summarize" to R.drawable.ic_ai_summarize_white_24dp,
        "lightbulb" to R.drawable.ic_ai_lightbulb_white_24dp,
        "translate" to R.drawable.ic_ai_translate_white_24dp,
        "compare" to R.drawable.ic_ai_compare_white_24dp,
        "manage_search" to R.drawable.ic_ai_manage_search_white_24dp,
        "send" to R.drawable.ic_ai_send_white_24dp,
        "bolt" to R.drawable.ic_ai_bolt_white_24dp,
        "edit" to R.drawable.ic_ai_edit_white_24dp,
        "search" to R.drawable.ic_ai_search_white_24dp,
    )

    /** 前の版の設定では要約も星（auto_awesome）だったので、組み込みのアクションは ID からも選ぶ。 */
    private val builtinById = mapOf(
        "ai_quick_summary" to "summarize",
        "ai_selection_explain" to "lightbulb",
        "ai_translate" to "translate",
        "ai_compare_tabs" to "compare",
        "ai_ask_notes" to "manage_search",
        "mcp_save_clip" to "send",
        "pipe_summarize_and_save" to "bolt",
    )

    fun drawableFor(actionId: String): Int {
        val icon = try {
            BiwaCore.peek()?.aiActionInfo(actionId)?.icon
        } catch (e: Exception) {
            null
        }
        val name = icon?.takeIf { it.isNotEmpty() && it != "auto_awesome" } ?: builtinById[actionId]
        return byName[name] ?: R.drawable.ic_ai_white_24dp
    }
}

/** 左にアイコンが付く一覧（ダイアログの setAdapter 用）。白いアイコンは文字の色に染める。 */
internal class IconListAdapter(
    context: Context,
    private val rows: List<Pair<Int, CharSequence>>,
) : ArrayAdapter<CharSequence>(context, 0, rows.map { it.second }) {

    private val tint: Int = run {
        val a = context.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary))
        val c = a.getColor(0, Color.GRAY)
        a.recycle()
        c
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val d = context.resources.displayMetrics.density
        val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (52 * d).toInt()
            setPadding((24 * d).toInt(), (6 * d).toInt(), (24 * d).toInt(), (6 * d).toInt())
            addView(ImageView(context), LinearLayout.LayoutParams((24 * d).toInt(), (24 * d).toInt()).apply { marginEnd = (20 * d).toInt() })
            addView(TextView(context).apply { textSize = 16f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val (icon, text) = rows[position]
        (row.getChildAt(0) as ImageView).apply {
            setImageResource(icon)
            setColorFilter(tint)
        }
        (row.getChildAt(1) as TextView).text = text
        return row
    }
}

/** Rust のエラーを画面用に。取り消しは null。 */
internal data class AiProblem(val message: String, val action: String)

internal fun CoreException.toProblem(): AiProblem? = when (this) {
    is CoreException.UserFacing -> AiProblem(userMessage, suggestedAction)
    is CoreException.Cancelled -> null
}

/** 箇条書きの1行（日本語「・文」、英語「• text」など。languages の strings_ai_format.xml）。 */
internal fun Context.bulletLine(text: String): String = getString(R.string.ai_fmt_bullet, text)

/** 「名前（補足）」の形（英語などは "name (note)"）。 */
internal fun Context.withNote(main: String, note: String): String = getString(R.string.ai_fmt_with_note, main, note)

/** 並びを画面の言語の書き方でつなぐ（日本語「A、B、C」、英語「A, B, and C」）。 */
internal fun Context.joinedList(items: List<String>): String =
    ListFormatter.getInstance(resources.configuration.locales[0]).format(items)

/**
 * AI の返す Markdown を、画面でそのまま読める形にする（見出し・太字・箇条書きだけ）。
 * リンクや画像は開かない・読み込まない（外の画像を勝手に取りに行かないため）。
 */
internal fun markdownToSpanned(md: String, context: Context? = null): Spanned {
    // 箇条書きの印・リンクの「文字（URL）」は、画面の言語の書き方で（context が無ければ日本語の書き方）
    val bullet = context?.bulletLine("") ?: "・"
    val withNote: (String, String) -> String = { a, b -> context?.withNote(a, b) ?: "$a（$b）" }
    val out = SpannableStringBuilder()
    for ((i, raw) in md.lines().withIndex()) {
        if (i > 0) out.append('\n')
        var line = raw
        val heading = Regex("^(#{1,6})\\s+(.*)$").find(line)
        val start = out.length
        when {
            heading != null -> {
                appendInline(out, heading.groupValues[2], withNote)
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (heading.groupValues[1].length <= 2) {
                    out.setSpan(RelativeSizeSpan(1.15f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            Regex("^\\s*[-*+]\\s+").containsMatchIn(line) -> {
                val indent = line.takeWhile { it == ' ' }.length / 2
                line = line.replaceFirst(Regex("^\\s*[-*+]\\s+"), "")
                out.append("  ".repeat(indent)).append(bullet)
                appendInline(out, line, withNote)
            }
            else -> appendInline(out, line, withNote)
        }
    }
    return out
}

/**
 * `[文字](URL "題")` を探す。URL の中の括弧（Lake_Biwa_(album) など）は1段まで、題は出さない。
 * 画像（`![…](…)`）は Rust 側で文字に直してから届く。
 */
private val MD_LINK = Regex("!?\\[([^\\]\\n]*)]\\(((?:[^()\\s]|\\([^()\\s]*\\))+)(?:\\s+\"[^\"\\n]*\")?\\)")

/** `**太字**` だけを太字にし、`[文字](URL)` は「文字（URL）」にする。 */
private fun appendInline(out: SpannableStringBuilder, text: String, withNote: (String, String) -> String) {
    val t = text.replace(MD_LINK) { m ->
        val label = m.groupValues[1]
        val url = m.groupValues[2]
        if (label.isBlank()) url else withNote(label, url)
    }
    var rest = t
    while (true) {
        val s = rest.indexOf("**")
        if (s < 0) break
        val e = rest.indexOf("**", s + 2)
        if (e < 0) break
        out.append(unescapeMd(rest.substring(0, s)))
        val b = out.length
        out.append(unescapeMd(rest.substring(s + 2, e)))
        out.setSpan(StyleSpan(Typeface.BOLD), b, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        rest = rest.substring(e + 2)
    }
    out.append(unescapeMd(rest))
}

/** Markdown の「\」で文字に戻した記号（`\[1\]`・`\*` など）から「\」を外す。 */
private val MD_ESCAPE = Regex("""\\([\\`*_{}\[\]()#+\-.!|<>~])""")

private fun unescapeMd(s: String): String = if ('\\' in s) s.replace(MD_ESCAPE, "$1") else s
