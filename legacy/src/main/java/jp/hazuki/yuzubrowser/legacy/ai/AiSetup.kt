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
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import jp.hazuki.yuzubrowser.legacy.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.biwa.core.BiwaCore
import org.biwa.core.SecretVault
import org.biwa.core.ffi.AiConfigSummary
import org.biwa.core.ffi.AiLlmProfile
import org.biwa.core.ffi.AiMcpServer
import org.biwa.core.ffi.CoreException

/**
 * 初回セットアップと AI 設定画面で共通のダイアログ。
 * 鍵（API キー・トークン）は SecretVault にだけ置く。設定 JSON には参照名（secret_ref）しか入らない。
 */
internal object AiSetup {

    val PROVIDERS = listOf("openai_compatible", "openai", "anthropic", "ollama", "gemini", "sample")

    /** 種類を選んだときに入れておくアドレス（空なら利用者が入れる）。 */
    private fun defaultEndpoint(provider: String): String = when (provider) {
        "openai" -> "https://api.openai.com/v1"
        "anthropic" -> "https://api.anthropic.com/v1"
        "gemini" -> "https://generativelanguage.googleapis.com/v1beta"
        else -> ""
    }

    private fun defaultModel(provider: String): String = when (provider) {
        "ollama" -> "llama3.2"
        else -> ""
    }

    fun providerLabel(context: Context, provider: String): String {
        val i = PROVIDERS.indexOf(provider)
        val labels = context.resources.getStringArray(R.array.ai_provider_labels)
        return if (i in labels.indices) labels[i] else provider
    }

    /** 失敗をわかる言葉で（Rust の文があればそれを出す）。 */
    fun toast(context: Context, e: Throwable) {
        val msg = (e as? CoreException)?.toProblem()?.message ?: context.getString(R.string.ai_error_generic)
        Log.w(AI_TAG, "ai setup", e)
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    // ---- プリセット ----

    /** プリセットを選ぶ → 中身を見せる → 写す。`onApplied` は写したあと（ブラウザ設定の読み直しに使う）。 */
    fun choosePreset(activity: AppCompatActivity, onSkip: (() -> Unit)? = null, onApplied: (AiConfigSummary) -> Unit) {
        val core = BiwaCore.get(activity)
        val s = core.aiSummary()
        val presets = s.presets
        val labels = presets.map { it.name }.toTypedArray()
        val current = presets.indexOfFirst { it.id == s.activePresetId }
        val b = AlertDialog.Builder(activity)
            .setTitle(R.string.ai_preset_choose)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                dialog.dismiss()
                val p = presets[which]
                AlertDialog.Builder(activity)
                    .setTitle(p.name)
                    .setMessage(AiPresetApplier.describe(activity, s, p))
                    .setPositiveButton(R.string.ai_preset_apply) { _, _ ->
                        try {
                            val after = core.aiApplyPreset(p.id)
                            AiPresetApplier.apply(activity, after)
                            Toast.makeText(activity, activity.getString(R.string.ai_preset_applied, p.name), Toast.LENGTH_SHORT).show()
                            onApplied(after)
                        } catch (e: Exception) {
                            toast(activity, e)
                        }
                    }
                    .setNegativeButton(R.string.ai_back) { _, _ -> choosePreset(activity, onSkip, onApplied) }
                    .setCancelable(false)
                    .show()
            }
        if (onSkip != null) {
            b.setNegativeButton(R.string.ai_skip) { _, _ -> onSkip() }
            b.setCancelable(false)
        } else {
            b.setNegativeButton(android.R.string.cancel, null)
        }
        b.show()
    }

    // ---- AI の接続先 ----

    /**
     * 接続先を直す（なければ作る）。保存すると既定にするか聞かずに `onSaved` を呼ぶ。
     * `presetProvider` を渡すと種類を選んだ状態で開く（初回セットアップ用）。
     */
    fun editLlmProfile(
        activity: AppCompatActivity,
        profileId: String,
        presetProvider: String? = null,
        onSaved: (AiConfigSummary) -> Unit,
    ) {
        val core = BiwaCore.get(activity)
        val s = core.aiSummary()
        val old = s.llmProfiles.firstOrNull { it.id == profileId }
        val secretRef = old?.secretRef?.takeIf { it.isNotEmpty() } ?: "ai.${profileId.replace('_', '.')}.api_key"

        val form = Form(activity)
        val providerSpinner = form.spinner(R.string.ai_field_provider, activity.resources.getStringArray(R.array.ai_provider_labels).toList())
        val nameEdit = form.edit(R.string.ai_field_name, old?.name ?: "", InputType.TYPE_CLASS_TEXT)
        val endpointEdit = form.edit(R.string.ai_field_endpoint, old?.endpoint ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val modelEdit = form.edit(R.string.ai_field_model, old?.model ?: "", InputType.TYPE_CLASS_TEXT)
        val keyEdit = form.edit(R.string.ai_field_api_key, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        keyEdit.hint = activity.getString(R.string.ai_field_api_key_hint)
        val others = s.llmProfiles.filter { it.id != profileId }
        val fallbackLabels = listOf(activity.getString(R.string.ai_fallback_none)) + others.map { it.name ?: it.id }
        val fallbackSpinner = form.spinner(R.string.ai_field_fallback, fallbackLabels)
        fallbackSpinner.setSelection((others.indexOfFirst { it.id == old?.fallbackProfileId } + 1).coerceAtLeast(0))
        form.note(R.string.ai_key_note)

        val startProvider = presetProvider ?: old?.provider ?: "openai_compatible"
        providerSpinner.setSelection(PROVIDERS.indexOf(startProvider).coerceAtLeast(0))
        if (presetProvider != null && presetProvider != old?.provider) {
            endpointEdit.setText(defaultEndpoint(presetProvider))
            modelEdit.setText(defaultModel(presetProvider))
        }
        fun refreshFields(provider: String) {
            val sample = provider == "sample"
            listOf(endpointEdit, modelEdit, keyEdit).forEach { form.setRowVisible(it, !sample) }
            endpointEdit.hint = when (provider) {
                "ollama" -> "http://192.168.0.10:11434"
                "openai_compatible" -> "http://192.168.0.10:1234/v1"
                else -> defaultEndpoint(provider)
            }
        }
        refreshFields(startProvider)
        var firstSelect = true
        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val p = PROVIDERS[position]
                refreshFields(p)
                if (firstSelect) {
                    firstSelect = false
                    return
                }
                endpointEdit.setText(defaultEndpoint(p))
                if (modelEdit.text.isBlank()) modelEdit.setText(defaultModel(p))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.ai_llm_edit_title)
            .setView(form.view)
            .setPositiveButton(R.string.ai_save, null)
            .setNeutralButton(R.string.ai_save_and_test, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            fun save(test: Boolean) {
                val provider = PROVIDERS[providerSpinner.selectedItemPosition]
                val endpoint = endpointEdit.text.toString().trim()
                if (provider != "sample") {
                    val problem = core.aiEndpointProblem(endpoint)
                    if (problem != null) {
                        endpointEdit.error = problem
                        return
                    }
                }
                val key = keyEdit.text.toString().trim()
                val profile = AiLlmProfile(
                    id = profileId,
                    name = nameEdit.text.toString().trim().ifEmpty { null },
                    provider = provider,
                    endpoint = if (provider == "sample") "" else endpoint,
                    model = if (provider == "sample") "" else modelEdit.text.toString().trim(),
                    secretRef = if (provider == "sample") null else secretRef,
                    fallbackProfileId = fallbackSpinner.selectedItemPosition.let { if (it <= 0) null else others[it - 1].id },
                    timeoutMs = old?.timeoutMs ?: 30_000u,
                    configured = false,
                )
                activity.lifecycleScope.launch {
                    try {
                        if (key.isNotEmpty() && provider != "sample") SecretVault.get(activity).put(secretRef, key)
                        val after = core.aiSetLlmProfile(profile)
                        dialog.dismiss()
                        onSaved(after)
                        if (test) testLlmProfile(activity, profileId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(activity, e)
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(test = false) }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { save(test = true) }
        }
        dialog.show()
    }

    /** 短い質問を1つ送って返事が来るか確かめる。 */
    fun testLlmProfile(activity: AppCompatActivity, profileId: String) {
        val core = BiwaCore.get(activity)
        val waiting = AlertDialog.Builder(activity)
            .setTitle(R.string.ai_testing)
            .setMessage(R.string.ai_testing_message)
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val result = try {
                val secrets = loadSecrets(activity, core.aiLlmSecretRefs(profileId))
                Result.success(core.aiTestLlmProfile(profileId, secrets))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                // 画面が閉じて取り消されたときも、待ちの表示は必ず消す
                runCatching { waiting.dismiss() }
            }
            val message = result.fold(
                onSuccess = { activity.getString(R.string.ai_test_ok, it.take(200)) },
                onFailure = { (it as? CoreException)?.toProblem()?.message ?: activity.getString(R.string.ai_error_generic) },
            )
            AlertDialog.Builder(activity)
                .setTitle(if (result.isSuccess) R.string.ai_test_ok_title else R.string.ai_test_ng_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    // ---- 外部ツール（MCP） ----

    fun editMcpServer(activity: AppCompatActivity, serverId: String, onSaved: (AiConfigSummary) -> Unit) {
        val core = BiwaCore.get(activity)
        val s = core.aiSummary()
        val old = s.mcpServers.firstOrNull { it.id == serverId }
        val secretRef = old?.secretRef?.takeIf { it.isNotEmpty() } ?: "mcp.${serverId.replace('_', '.')}.token"
        val form = Form(activity)
        val nameEdit = form.edit(R.string.ai_field_name, old?.name ?: "", InputType.TYPE_CLASS_TEXT)
        val endpointEdit = form.edit(R.string.ai_field_endpoint, old?.endpoint ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        endpointEdit.hint = "https://example.com/mcp"
        val tokenEdit = form.edit(R.string.ai_field_token, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        tokenEdit.hint = activity.getString(R.string.ai_field_api_key_hint)
        form.note(R.string.ai_mcp_note)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.ai_mcp_edit_title)
            .setView(form.view)
            .setPositiveButton(R.string.ai_save, null)
            .setNeutralButton(R.string.ai_mcp_choose_tools, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            fun save(chooseTools: Boolean) {
                val endpoint = endpointEdit.text.toString().trim()
                val problem = core.aiEndpointProblem(endpoint)
                if (problem != null) {
                    endpointEdit.error = problem
                    return
                }
                val token = tokenEdit.text.toString().trim()
                val server = AiMcpServer(
                    id = serverId,
                    name = nameEdit.text.toString().trim().ifEmpty { null },
                    endpoint = endpoint,
                    secretRef = secretRef,
                    allowedTools = old?.allowedTools ?: emptyList(),
                    timeoutMs = old?.timeoutMs ?: 30_000u,
                    configured = false,
                )
                activity.lifecycleScope.launch {
                    try {
                        if (token.isNotEmpty()) SecretVault.get(activity).put(secretRef, token)
                        val after = core.aiSetMcpServer(server)
                        dialog.dismiss()
                        onSaved(after)
                        if (chooseTools) chooseMcpTools(activity, serverId, onSaved)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(activity, e)
                    }
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(chooseTools = false) }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { save(chooseTools = true) }
        }
        dialog.show()
    }

    /** 外部ツールにつないで一覧を取り、使ってよい物に印を付ける（印のない物は呼べない）。 */
    fun chooseMcpTools(activity: AppCompatActivity, serverId: String, onSaved: (AiConfigSummary) -> Unit) {
        val core = BiwaCore.get(activity)
        val waiting = AlertDialog.Builder(activity)
            .setTitle(R.string.ai_mcp_connecting)
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val tools = try {
                val server = core.aiSummary().mcpServers.firstOrNull { it.id == serverId }
                val refs = listOfNotNull(server?.secretRef?.takeIf { it.isNotEmpty() })
                core.listMcpTools(serverId, loadSecrets(activity, refs))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(activity, e)
                return@launch
            } finally {
                runCatching { waiting.dismiss() }
            }
            if (tools.isEmpty()) {
                Toast.makeText(activity, R.string.ai_mcp_no_tools, Toast.LENGTH_LONG).show()
                return@launch
            }
            val labels = tools.map { t ->
                val head = t.title.ifEmpty { t.name }
                val ro = if (t.readOnly) activity.getString(R.string.ai_mcp_read_only) else ""
                "$head$ro\n${t.description.take(120)}"
            }.toTypedArray()
            val checked = tools.map { it.allowed }.toBooleanArray()
            AlertDialog.Builder(activity)
                .setTitle(R.string.ai_mcp_choose_tools)
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton(R.string.ai_save) { _, _ ->
                    try {
                        val server = core.aiSummary().mcpServers.first { it.id == serverId }
                        val allowed = tools.filterIndexed { i, _ -> checked[i] }.map { it.name }
                        onSaved(core.aiSetMcpServer(server.copy(allowedTools = allowed)))
                    } catch (e: Exception) {
                        toast(activity, e)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** ダイアログの中の入力欄を縦に並べる小さな道具。 */
    class Form(private val context: Context) {
        private val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * context.resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
        }
        val view: View = ScrollView(context).apply { addView(column) }
        private val rows = HashMap<View, View>()

        private fun row(labelRes: Int, field: View): View {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    setText(labelRes)
                    setPadding(0, (8 * context.resources.displayMetrics.density).toInt(), 0, 0)
                })
                addView(field)
            }
            column.addView(row)
            rows[field] = row
            return field
        }

        fun edit(labelRes: Int, value: String, type: Int): EditText {
            val e = EditText(context).apply {
                // setSingleLine は文字の見せ方を置き換えるので先に呼ぶ（後だと鍵が伏せ字にならない）
                setSingleLine()
                inputType = type
                if ((type and InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
                    typeface = android.graphics.Typeface.DEFAULT
                }
                setText(value)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            row(labelRes, e)
            return e
        }

        fun spinner(labelRes: Int, items: List<String>): Spinner {
            val sp = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items)
            }
            row(labelRes, sp)
            return sp
        }

        fun note(textRes: Int) {
            column.addView(TextView(context).apply {
                setText(textRes)
                alpha = 0.7f
                setPadding(0, (12 * context.resources.displayMetrics.density).toInt(), 0, 0)
            })
        }

        fun setRowVisible(field: View, visible: Boolean) {
            rows[field]?.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }
}
