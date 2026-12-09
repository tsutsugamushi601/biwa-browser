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
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Log
import androidx.core.content.edit
import jp.hazuki.yuzubrowser.legacy.action.SingleAction
import jp.hazuki.yuzubrowser.legacy.action.item.AiSingleAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.biwa.core.SecretVault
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

    /** 設定のアクション ID を Yuzu の操作にする（AI のアクションは AiSingleAction）。 */
    fun toSingleAction(id: String): SingleAction {
        val builtin = map[id]
        return if (builtin != null) SingleAction.makeInstance(builtin) else AiSingleAction(id)
    }
}

/** Rust のエラーを画面用に。取り消しは null。 */
internal data class AiProblem(val message: String, val action: String)

internal fun CoreException.toProblem(): AiProblem? = when (this) {
    is CoreException.UserFacing -> AiProblem(userMessage, suggestedAction)
    is CoreException.Cancelled -> null
}

/**
 * AI の返す Markdown を、画面でそのまま読める形にする（見出し・太字・箇条書きだけ）。
 * リンクや画像は開かない・読み込まない（外の画像を勝手に取りに行かないため）。
 */
internal fun markdownToSpanned(md: String): Spanned {
    val out = SpannableStringBuilder()
    for ((i, raw) in md.lines().withIndex()) {
        if (i > 0) out.append('\n')
        var line = raw
        val heading = Regex("^(#{1,6})\\s+(.*)$").find(line)
        val start = out.length
        when {
            heading != null -> {
                appendInline(out, heading.groupValues[2])
                out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (heading.groupValues[1].length <= 2) {
                    out.setSpan(RelativeSizeSpan(1.15f), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            Regex("^\\s*[-*+]\\s+").containsMatchIn(line) -> {
                val indent = line.takeWhile { it == ' ' }.length / 2
                line = line.replaceFirst(Regex("^\\s*[-*+]\\s+"), "")
                out.append("  ".repeat(indent)).append("・")
                appendInline(out, line)
            }
            else -> appendInline(out, line)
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
private fun appendInline(out: SpannableStringBuilder, text: String) {
    val t = text.replace(MD_LINK) { m ->
        val label = m.groupValues[1]
        val url = m.groupValues[2]
        if (label.isBlank()) url else "$label（$url）"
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
