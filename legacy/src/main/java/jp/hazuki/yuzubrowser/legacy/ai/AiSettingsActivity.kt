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

import jp.hazuki.yuzubrowser.ui.extensions.asSensitive
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.MenuItem
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.AiConfigSummary
import org.biwa.core.ffi.AiImportReport

/**
 * 設定 → AI とツール。
 * 使い方のプリセット・AI の接続先・外部ツール（MCP）・使うアクション・設定の読み込み/書き出し・許可の記録。
 * ここで変えた内容はブラウザ画面に戻ったときに読み直される（REQUEST_SETTING）。
 */
class AiSettingsActivity : ThemeActivity() {

    private lateinit var column: LinearLayout
    private val core get() = BiwaCore.get(this)
    private var exportWithProfiles = false

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportTo(uri)
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFrom(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        setTitle(R.string.ai_settings_title)
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(column) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, 0, b.right, b.bottom)
            insets
        }
        setContentView(scroll)
        // 変えたらブラウザ画面で設定を読み直してもらう
        setResult(RESULT_OK)
        render()
    }

    override fun onRestart() {
        super.onRestart()
        // AI でカスタマイズから戻ったとき、ボタン・プリセットの表示を新しくする
        render()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun render(s: AiConfigSummary = core.aiSummary()) {
        column.removeAllViews()

        header(R.string.ai_section_preset)
        item(getString(R.string.ai_guide_item), getString(R.string.ai_guide_item_summary)) {
            Tutorial.show(this, Tutorial.Kind.AI)
        }
        val preset = s.presets.firstOrNull { it.id == s.activePresetId }
        item(getString(R.string.ai_preset_current), preset?.name ?: s.activePresetId) {
            AiSetup.choosePreset(this) { render(it) }
        }
        item(getString(R.string.ai_preset_actions), getString(R.string.ai_preset_actions_summary)) { chooseActions() }
        item(getString(R.string.customize_title), getString(R.string.customize_settings_summary)) {
            startActivity(AiCustomizeActivity.intent(this, null, null))
        }

        header(R.string.ai_section_llm)
        for (p in s.llmProfiles) {
            val isDefault = p.id == s.defaultLlmProfileId
            val title = (p.name ?: p.id) + if (isDefault) getString(R.string.ai_default_mark) else ""
            val detail = buildString {
                append(AiSetup.providerLabel(this@AiSettingsActivity, p.provider))
                if (p.model.isNotEmpty()) append(" / ").append(p.model)
                if (!p.configured) append("\n").append(getString(R.string.ai_not_configured))
            }
            item(title, detail) { llmMenu(p.id, isDefault) }
        }
        item(getString(R.string.ai_llm_add), null) {
            val n = generateSequence(2) { it + 1 }.first { i -> s.llmProfiles.none { it.id == "llm_$i" } }
            AiSetup.editLlmProfile(this, "llm_$n") { render(it) }
        }

        header(R.string.ai_section_mcp)
        for (m in s.mcpServers) {
            val detail = buildString {
                append(m.endpoint.ifEmpty { getString(R.string.ai_not_configured) })
                append("\n").append(getString(R.string.ai_mcp_allowed_count, m.allowedTools.size))
            }
            item(m.name ?: m.id, detail) { mcpMenu(m.id) }
        }
        item(getString(R.string.ai_mcp_add), null) {
            val n = generateSequence(2) { it + 1 }.first { i -> s.mcpServers.none { it.id == "mcp_$i" } }
            AiSetup.editMcpServer(this, "mcp_$n") { render(it) }
        }

        header(R.string.ai_section_file)
        item(getString(R.string.ai_export_file), getString(R.string.ai_export_summary)) { askExport { exportLauncher.launch("biwa-ai-actions.json") } }
        item(getString(R.string.ai_export_clipboard), null) { askExport { exportToClipboard() } }
        item(getString(R.string.ai_import_file), getString(R.string.ai_import_summary)) {
            importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        item(getString(R.string.ai_import_clipboard), null) { importFromClipboard() }

        header(R.string.ai_section_other)
        item(getString(R.string.ai_clear_grants), getString(R.string.ai_clear_grants_summary, s.grantCount.toInt())) {
            confirm(R.string.ai_clear_grants) {
                core.aiClearGrants()
                render()
            }
        }
        item(getString(R.string.ai_redo_onboarding), null) {
            AiOnboarding.start(this) { render() }
        }
        item(getString(R.string.ai_reset), getString(R.string.ai_reset_summary)) {
            confirm(R.string.ai_reset) {
                try {
                    val after = core.aiResetConfig()
                    AiPresetApplier.apply(this, after)
                    render(after)
                } catch (e: Exception) {
                    AiSetup.toast(this, e)
                }
            }
        }
    }

    // ---- 画面の部品 ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun header(textRes: Int) {
        column.addView(TextView(this).apply {
            setText(textRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            val tv = TypedValue()
            if (theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, tv, true)) setTextColor(tv.data)
            setPadding(dp(16), dp(20), dp(16), dp(4))
        })
    }

    private fun item(title: String, summary: String?, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            minimumHeight = dp(48)
            val tv = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            isClickable = true
            setOnClickListener { onClick() }
            addView(TextView(context).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            })
            if (!summary.isNullOrEmpty()) {
                addView(TextView(context).apply {
                    text = summary
                    alpha = 0.7f
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                })
            }
        }
        column.addView(row)
    }

    private fun confirm(titleRes: Int, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(R.string.ai_confirm_message)
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- 接続先・外部ツール ----

    private fun llmMenu(id: String, isDefault: Boolean) {
        val items = mutableListOf(getString(R.string.ai_edit), getString(R.string.ai_test))
        if (!isDefault) items += getString(R.string.ai_make_default)
        AlertDialog.Builder(this)
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> AiSetup.editLlmProfile(this, id) { render(it) }
                    1 -> AiSetup.testLlmProfile(this, id)
                    else -> try {
                        render(core.aiSetDefaultLlmProfile(id))
                    } catch (e: Exception) {
                        AiSetup.toast(this, e)
                    }
                }
            }
            .show()
    }

    private fun mcpMenu(id: String) {
        val items = arrayOf(getString(R.string.ai_edit), getString(R.string.ai_mcp_choose_tools))
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                if (which == 0) {
                    AiSetup.editMcpServer(this, id) { render(it) }
                } else {
                    AiSetup.chooseMcpTools(this, id) { render(it) }
                }
            }
            .show()
    }

    /** 今のプリセットで使うアクションを選ぶ（メニュー・ボタンに出る物）。 */
    private fun chooseActions() {
        val s = core.aiSummary()
        val preset = s.presets.firstOrNull { it.id == s.activePresetId } ?: return
        val actions = s.actions
        val labels = actions.map { it.label }.toTypedArray()
        val checked = actions.map { it.enabled }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_preset_actions)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.ai_save) { _, _ ->
                try {
                    val ids = actions.filterIndexed { i, _ -> checked[i] }.map { it.id }
                    val after = core.aiSetPresetActions(preset.id, ids)
                    AiPresetApplier.applyButtons(this, after)
                    render(after)
                } catch (e: Exception) {
                    AiSetup.toast(this, e)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- 読み込み・書き出し ----

    /** 接続先（アドレス・モデル名）も入れるか聞く。鍵はどちらでも入らない。 */
    private fun askExport(then: () -> Unit) {
        val items = arrayOf(getString(R.string.ai_export_actions_only), getString(R.string.ai_export_with_profiles))
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_export_what)
            .setItems(items) { _, which ->
                exportWithProfiles = which == 1
                then()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun exportTo(uri: Uri) {
        val json = core.aiExportConfig(exportWithProfiles)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                        ?: error("cannot open output")
                }
                Toast.makeText(this@AiSettingsActivity, R.string.ai_exported, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e(AI_TAG, "export", e)
                Toast.makeText(this@AiSettingsActivity, R.string.ai_file_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun exportToClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("biwa-ai-actions.json", core.aiExportConfig(exportWithProfiles)).asSensitive())
        Toast.makeText(this, R.string.ai_copied, Toast.LENGTH_SHORT).show()
    }

    private fun importFrom(uri: Uri) {
        lifecycleScope.launch {
            val bytes = try {
                withContext(Dispatchers.IO) {
                    // 1MB を超える物は Rust 側でも断るが、読み込みの段階で止める
                    contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(MAX_IMPORT_BYTES + 1) }
                }
            } catch (e: Exception) {
                Log.e(AI_TAG, "import read", e)
                null
            }
            when {
                bytes == null -> Toast.makeText(this@AiSettingsActivity, R.string.ai_file_error, Toast.LENGTH_LONG).show()
                bytes.size > MAX_IMPORT_BYTES -> Toast.makeText(this@AiSettingsActivity, R.string.ai_import_too_large, Toast.LENGTH_LONG).show()
                else -> importJson(String(bytes, Charsets.UTF_8))
            }
        }
    }

    private fun importFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        when {
            text.isNullOrBlank() -> Toast.makeText(this, R.string.ai_clipboard_empty, Toast.LENGTH_SHORT).show()
            text.toByteArray(Charsets.UTF_8).size > MAX_IMPORT_BYTES ->
                Toast.makeText(this, R.string.ai_import_too_large, Toast.LENGTH_LONG).show()
            else -> importJson(text)
        }
    }

    private fun importJson(text: String) {
        lifecycleScope.launch {
            // 1MB の検査と読み解きは画面のスレッドの外で
            val report = try {
                withContext(Dispatchers.Default) { core.aiImportConfig(text) }
            } catch (e: org.biwa.core.CoreException) {
                // 何が悪いか（行・項目・秘密が入っている など）を見せる。今の設定はそのまま
                val msg = e.toProblem()?.message ?: getString(R.string.ai_error_generic)
                AlertDialog.Builder(this@AiSettingsActivity)
                    .setTitle(R.string.ai_import_failed)
                    .setMessage(msg)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                return@launch
            }
            AiPresetApplier.applyTriggers(this@AiSettingsActivity, report.summary)
            render(report.summary)
            // 鍵がもう保存されている参照名は「必要」に出さない
            val have = loadSecrets(this@AiSettingsActivity, report.secretRefs).keys
            showImportReport(report, report.secretRefs.filter { it !in have })
        }
    }

    private fun showImportReport(r: AiImportReport, missingKeys: List<String>) {
        val msg = buildString {
            append(getString(R.string.ai_import_counts, r.added.toInt(), r.replaced.toInt(), r.skipped.toInt()))
            if (r.warnings.isNotEmpty()) {
                append("\n\n").append(getString(R.string.ai_import_warnings)).append("\n")
                r.warnings.forEach { append("・").append(it).append("\n") }
            }
            if (missingKeys.isNotEmpty()) {
                append("\n").append(getString(R.string.ai_import_need_keys)).append("\n")
                missingKeys.forEach { append("・").append(it).append("\n") }
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.ai_import_done)
            .setMessage(msg.trim())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    companion object {
        private const val MAX_IMPORT_BYTES = 1 shl 20
    }
}

/** 先頭から最大 `max` バイト読む（古い API でも動く形）。 */
private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
