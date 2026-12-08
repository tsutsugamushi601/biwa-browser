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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import java.util.Date
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.AgentActionRisk
import org.biwa.core.ffi.AiApprovalDecision
import org.biwa.core.ffi.AiApprovalRequest
import org.biwa.core.ffi.CoreException
import org.biwa.core.ffi.CustomizePreview
import org.biwa.core.ffi.SiteRuleInfo
import org.biwa.core.ffi.StreamEventSink
import org.biwa.core.ffi.UserFriendlyErrorCode

/**
 * AI によるカスタマイズ。言葉で頼むと AI が「案」を作り、ブラウザ（Rust）が中身を調べて
 * 危なさ（低・中・高）を決める。人が中身を見て「反映する」を押すまで何も変わらない。
 *
 * - 案の検査・反映・元に戻すは Rust（`customizePropose` / `customizeApply` / `customizeUndo`）。
 * - API を使わない人向けに、指示文をコピーしてほかの AI のチャットで作り、返事を貼る道もある。
 * - サイト別の見た目・スクリプトの一覧（止める・消す）もここ。消した物も「元に戻す」で戻せる。
 */
class AiCustomizeActivity : ThemeActivity() {

    private val core get() = BiwaCore.get(this)

    private lateinit var input: EditText
    private lateinit var proposeButton: Button
    private lateinit var otherAiButton: Button
    private lateinit var statusView: TextView
    private lateinit var previewBox: LinearLayout
    private lateinit var undoBox: LinearLayout
    private lateinit var rulesBox: LinearLayout

    private var pageUrl = ""
    private var pageTitle = ""
    private var job: Job? = null
    @Volatile private var taskId: String? = null
    private var shown: CustomizePreview? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setTitle(R.string.customize_title)
        pageUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        pageTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        buildUi()
        // 戻ったらブラウザ画面で設定（ボタンの割り当て）を読み直してもらう
        setResult(RESULT_OK)
        renderUndo()
        renderRules()
    }

    override fun onDestroy() {
        taskId?.let { core.cancelTask(it) }
        shown?.let { core.customizeDiscard(it.proposalId) }
        super.onDestroy()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    // ---- 画面 ----

    private fun buildUi() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        column.addView(note(getString(R.string.customize_intro)))
        if (pageUrl.startsWith("http://") || pageUrl.startsWith("https://")) {
            column.addView(note(getString(R.string.customize_page, pageUrl)).apply { alpha = 0.6f })
        }
        input = EditText(this).apply {
            id = R.id.customize_input
            setHint(R.string.customize_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 6
        }
        column.addView(input, matchWrap())
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        proposeButton = Button(this).apply {
            setText(R.string.customize_propose)
            setOnClickListener { if (job == null) propose() else stop() }
        }
        otherAiButton = Button(this).apply {
            setText(R.string.customize_other_ai)
            setOnClickListener { otherAiMenu() }
        }
        row.addView(proposeButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(otherAiButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(row, matchWrap())
        statusView = note("").apply { visibility = View.GONE }
        column.addView(statusView)

        previewBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        column.addView(previewBox, matchWrap())
        undoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(undoBox, matchWrap())
        rulesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(rulesBox, matchWrap())

        val scroll = ScrollView(this).apply { addView(column) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, 0, b.right, maxOf(b.bottom, ime.bottom))
            insets
        }
        setContentView(scroll)
    }

    private fun setBusy(busy: Boolean) {
        proposeButton.setText(if (busy) R.string.customize_stop else R.string.customize_propose)
        otherAiButton.isEnabled = !busy
        input.isEnabled = !busy
    }

    private fun status(text: String?) {
        statusView.text = text.orEmpty()
        statusView.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    // ---- 案を作る ----

    private fun instruction(): String? {
        val text = input.text.toString().trim()
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.customize_need_instruction, Toast.LENGTH_SHORT).show()
            return null
        }
        return text
    }

    private fun propose() {
        val text = instruction() ?: return
        hideKeyboard()
        clearPreview()
        val id = "customize-${SystemClock.elapsedRealtime()}"
        taskId = id
        setBusy(true)
        status(getString(R.string.customize_working))
        job = lifecycleScope.launch {
            try {
                val secrets = loadSecrets(this@AiCustomizeActivity, core.customizeSecretRefs())
                val p = core.customizePropose(id, text, pageUrl, pageTitle, secrets, Sink(id))
                status(null)
                showPreview(p)
            } catch (e: CoreException) {
                status(null)
                e.toProblem()?.let { showError(it.message) }
            } finally {
                taskId = null
                job = null
                setBusy(false)
            }
        }
    }

    private fun stop() {
        taskId?.let { core.cancelTask(it) }
        job?.cancel()
        status(null)
    }

    /** API を使わない人向け: 指示文をコピーしてほかの AI で作り、返事を貼る。 */
    private fun otherAiMenu() {
        val items = arrayOf(getString(R.string.customize_copy_prompt), getString(R.string.customize_paste_reply))
        AlertDialog.Builder(this)
            .setTitle(R.string.customize_other_ai)
            .setMessage(R.string.customize_other_ai_note)
            .setItems(items) { _, which -> if (which == 0) copyPrompt() else pasteReply() }
            .show()
    }

    private fun copyPrompt() {
        val text = instruction() ?: return
        val p = core.customizePrompt(text, pageUrl, pageTitle)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("prompt", p.system + "\n\n" + p.user))
        AlertDialog.Builder(this)
            .setTitle(R.string.customize_copied)
            .setMessage(R.string.customize_copied_note)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun pasteReply() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrBlank()) {
            Toast.makeText(this, R.string.ai_clipboard_empty, Toast.LENGTH_SHORT).show()
            return
        }
        clearPreview()
        lifecycleScope.launch {
            try {
                showPreview(withContext(Dispatchers.Default) { core.customizePreviewText(text) })
            } catch (e: CoreException) {
                e.toProblem()?.let { showError(it.message) }
            }
        }
    }

    // ---- 承認画面 ----

    private fun clearPreview() {
        shown?.let { core.customizeDiscard(it.proposalId) }
        shown = null
        previewBox.removeAllViews()
        previewBox.visibility = View.GONE
    }

    private fun showPreview(p: CustomizePreview) {
        clearPreview()
        shown = p
        val box = previewBox
        box.addView(header(getString(R.string.customize_preview_title)))
        box.addView(TextView(this).apply {
            text = getString(R.string.customize_risk, p.riskLabel) + "\n" + getString(riskNote(p.risk))
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setBackgroundColor(riskColor(p.risk))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }, matchWrap())

        // ブラウザが調べた内容を先に、AI の説明（AI が書いた文なので鵜呑みにしない）は後に
        box.addView(label(getString(R.string.customize_changes)))
        box.addView(note(bullets(p.changes)))
        box.addView(label(getString(R.string.customize_reasons)))
        box.addView(note(bullets(p.reasons)))
        if (p.warnings.isNotEmpty()) {
            box.addView(label(getString(R.string.customize_warnings)))
            box.addView(note(bullets(p.warnings)))
        }
        // 低リスク以外は中身を最初から開いておく
        for (c in p.code) box.addView(codeBlock(c.title, c.code, expanded = p.risk != "low"))
        box.addView(label(getString(R.string.customize_ai_summary)))
        box.addView(note(p.summaryJa).apply { alpha = 0.8f })

        val apply = Button(this).apply {
            setText(R.string.customize_apply)
            isEnabled = !p.needsDoubleCheck
            setOnClickListener {
                isEnabled = false
                apply(p) { isEnabled = true }
            }
        }
        if (p.needsDoubleCheck) {
            box.addView(CheckBox(this).apply {
                setText(R.string.customize_double_check)
                setOnCheckedChangeListener { _, checked -> apply.isEnabled = checked }
            })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(apply, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(this).apply {
            setText(R.string.customize_discard)
            setOnClickListener { clearPreview() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row, matchWrap())
        box.visibility = View.VISIBLE
        box.post { (box.parent?.parent as? ScrollView)?.smoothScrollTo(0, box.top) }
    }

    /** 反映する。失敗したら [onFailed]（ボタンを押せるように戻す）。 */
    private fun apply(p: CustomizePreview, onFailed: () -> Unit) {
        lifecycleScope.launch {
            val summary = try {
                withContext(Dispatchers.Default) { core.customizeApply(p.proposalId) }
            } catch (e: CoreException) {
                e.toProblem()?.let { showError(it.message) }
                // 案は使い切ったので、もう一度作ってもらう
                shown = null
                clearPreview()
                onFailed()
                return@launch
            }
            shown = null
            clearPreview()
            input.setText("")
            afterChange()
            AlertDialog.Builder(this@AiCustomizeActivity)
                .setTitle(R.string.customize_applied)
                .setMessage(getString(R.string.customize_applied_note, summary))
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    /** 設定が変わったら、Yuzu のボタンへ写して一覧を描き直す。 */
    private fun afterChange() {
        try {
            AiPresetApplier.applyTriggers(this, core.aiSummary())
        } catch (e: Exception) {
            Log.e(AI_TAG, "applyTriggers", e)
        }
        renderUndo()
        renderRules()
    }

    // ---- 元に戻す ----

    private fun renderUndo() {
        undoBox.removeAllViews()
        undoBox.addView(header(getString(R.string.customize_undo_title)))
        val history = core.customizeHistory()
        undoBox.addView(Button(this).apply {
            setText(R.string.customize_undo)
            isEnabled = history.isNotEmpty()
            setOnClickListener { confirmUndo(history.firstOrNull()?.summaryJa.orEmpty()) }
        }, matchWrap())
        if (history.isEmpty()) {
            undoBox.addView(note(getString(R.string.customize_no_history)).apply { alpha = 0.6f })
            return
        }
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val lines = history.take(5).map { h ->
            "${fmt.format(Date(h.appliedAt.toLong() * 1000))}  ${h.summaryJa}"
        }
        undoBox.addView(note(bullets(lines)).apply { alpha = 0.8f })
    }

    private fun confirmUndo(summary: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.customize_undo)
            .setMessage(getString(R.string.customize_undo_confirm, summary))
            .setPositiveButton(R.string.customize_undo_ok) { _, _ ->
                try {
                    val undone = core.customizeUndo()
                    if (undone != null) {
                        Toast.makeText(this, getString(R.string.customize_undone, undone), Toast.LENGTH_LONG).show()
                    }
                } catch (e: CoreException) {
                    e.toProblem()?.let { showError(it.message) }
                }
                afterChange()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- サイト別の見た目・スクリプト ----

    private fun renderRules() {
        rulesBox.removeAllViews()
        rulesBox.addView(header(getString(R.string.customize_rules_title)))
        val rules = core.siteRules()
        if (rules.isEmpty()) {
            rulesBox.addView(note(getString(R.string.customize_no_rules)).apply { alpha = 0.6f })
            return
        }
        for (r in rules) rulesBox.addView(ruleRow(r), matchWrap())
    }

    private fun ruleRow(r: SiteRuleInfo): View {
        val kind = getString(if (r.kind == "style") R.string.customize_kind_style else R.string.customize_kind_script)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(TextView(this).apply {
            text = "${r.label}（$kind）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(SwitchCompat(this).apply {
            isChecked = r.enabled
            contentDescription = getString(R.string.customize_rule_enabled, r.label)
            setOnCheckedChangeListener { _, on ->
                try {
                    core.siteRuleSetEnabled(r.id, on)
                } catch (e: CoreException) {
                    e.toProblem()?.let { showError(it.message) }
                }
            }
        })
        box.addView(top, matchWrap())
        box.addView(note(getString(R.string.customize_rule_sites, r.matches.joinToString("、"))).apply { alpha = 0.7f })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            setText(R.string.customize_rule_show)
            setOnClickListener {
                AlertDialog.Builder(this@AiCustomizeActivity)
                    .setTitle(r.label)
                    .setView(codeView(r.code))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        })
        buttons.addView(Button(this).apply {
            setText(R.string.customize_rule_remove)
            setOnClickListener {
                AlertDialog.Builder(this@AiCustomizeActivity)
                    .setTitle(R.string.customize_rule_remove)
                    .setMessage(getString(R.string.customize_rule_remove_confirm, r.label))
                    .setPositiveButton(R.string.customize_rule_remove) { _, _ ->
                        try {
                            core.siteRuleRemove(r.id)
                        } catch (e: CoreException) {
                            e.toProblem()?.let { showError(it.message) }
                        }
                        renderUndo()
                        renderRules()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        })
        box.addView(buttons)
        return box
    }

    // ---- 部品 ----

    private fun riskColor(risk: String) = when (risk) {
        "high" -> 0xFFC62828.toInt()
        "medium" -> 0xFFB45309.toInt()
        else -> 0xFF2E7D32.toInt()
    }

    private fun riskNote(risk: String) = when (risk) {
        "high" -> R.string.customize_risk_high
        "medium" -> R.string.customize_risk_medium
        else -> R.string.customize_risk_low
    }

    private fun codeBlock(title: String, code: String, expanded: Boolean): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val body = codeView(code).apply { visibility = if (expanded) View.VISIBLE else View.GONE }
        val head = TextView(this).apply {
            fun label() = (if (body.visibility == View.VISIBLE) "▼ " else "▶ ") + title
            text = label()
            setPadding(0, dp(10), 0, dp(6))
            minHeight = dp(48)
            val tv = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            setOnClickListener {
                body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                text = label()
            }
        }
        box.addView(head, matchWrap())
        box.addView(body, matchWrap())
        return box
    }

    private fun codeView(code: String): View = HorizontalScrollView(this).apply {
        addView(TextView(context).apply {
            text = code
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextIsSelectable(true)
            setBackgroundColor(0x22888888)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        })
    }

    private fun header(text: String) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, Typeface.BOLD)
        val tv = TypedValue()
        if (theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, tv, true)) setTextColor(tv.data)
        setPadding(0, dp(20), 0, dp(4))
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(2))
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextIsSelectable(true)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun bullets(lines: List<String>) = lines.joinToString("\n") { "・$it" }

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showError(message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.customize_failed)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
    }

    /** 進み具合だけ画面へ。確認は来ない（来たら取り消す）。 */
    private inner class Sink(private val id: String) : StreamEventSink {
        override fun onToken(taskId: String, delta: String) = Unit
        override fun onToolCall(taskId: String, toolName: String, risk: AgentActionRisk) = Unit
        override fun onComplete(taskId: String, finalText: String) = Unit
        override fun onStatus(taskId: String, text: String) {
            runOnUiThread { if (this@AiCustomizeActivity.taskId == id) status(text) }
        }
        override fun onApprovalRequest(taskId: String, request: AiApprovalRequest) {
            core.resolveApproval(request.requestId, AiApprovalDecision.CANCEL)
        }
        override fun onError(taskId: String, code: UserFriendlyErrorCode, message: String, suggestedAction: String) = Unit
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, url: String?, title: String?): Intent =
            Intent(context, AiCustomizeActivity::class.java)
                .putExtra(EXTRA_URL, url.orEmpty())
                .putExtra(EXTRA_TITLE, title.orEmpty())
    }
}
