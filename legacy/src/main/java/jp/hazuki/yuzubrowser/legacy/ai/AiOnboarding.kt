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

import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import jp.hazuki.yuzubrowser.legacy.R
import org.biwa.core.BiwaCore

/**
 * 初回の軽いセットアップ（どこでも飛ばせる）。
 * 1. 使い方のプリセットを選ぶ
 * 2. AI の接続先を選ぶ（あとで / 見本で試す / 家の LAN のサーバー / クラウド）
 * 飛ばしても既定のプリセット（シンプル）のまま使える。あとから設定の「AI とツール」でやり直せる。
 */
object AiOnboarding {

    /** まだなら始める。`reload` はブラウザ側の設定を読み直す処理。 */
    fun startIfNeeded(activity: AppCompatActivity, reload: () -> Unit) {
        // 測る版（.bench）は初回の案内を出さない（ダイアログがページの上に乗ると測れない）
        if (AiPrefs.isOnboarded(activity) || activity.packageName.endsWith(".bench")) {
            showNotices(activity)
            return
        }
        start(activity, reload)
    }

    fun start(activity: AppCompatActivity, reload: () -> Unit) {
        val finish = {
            AiPrefs.setOnboarded(activity)
            showNotices(activity)
        }
        try {
            AlertDialog.Builder(activity)
                .setTitle(R.string.ai_onboarding_title)
                .setMessage(R.string.ai_onboarding_message)
                .setPositiveButton(R.string.ai_onboarding_start) { _, _ ->
                    // 途中で閉じても次の起動でまた出さない（やり直しは設定から）
                    AiPrefs.setOnboarded(activity)
                    AiSetup.choosePreset(activity, onSkip = { chooseConnection(activity, finish) }) {
                        reload()
                        chooseConnection(activity, finish)
                    }
                }
                .setNegativeButton(R.string.ai_skip) { _, _ -> finish() }
                .setCancelable(false)
                .show()
        } catch (e: Exception) {
            // セットアップが出せなくてもブラウザは使えるようにする
            Log.e(AI_TAG, "onboarding", e)
            finish()
        }
    }

    private fun chooseConnection(activity: AppCompatActivity, finish: () -> Unit) {
        val items = arrayOf(
            activity.getString(R.string.ai_conn_later),
            activity.getString(R.string.ai_conn_sample),
            activity.getString(R.string.ai_conn_lan),
            activity.getString(R.string.ai_conn_cloud),
        )
        showOrFinish(activity, finish) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.ai_conn_title)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> finish()
                        1 -> {
                            try {
                                BiwaCore.get(activity).aiSetDefaultLlmProfile("sample")
                            } catch (e: Exception) {
                                AiSetup.toast(activity, e)
                            }
                            finish()
                        }
                        2 -> chooseProvider(activity, listOf("ollama", "openai_compatible"), finish)
                        else -> chooseProvider(activity, listOf("openai", "anthropic", "gemini", "openai_compatible"), finish)
                    }
                }
                .setCancelable(false)
                .show()
        }
    }

    private fun chooseProvider(activity: AppCompatActivity, providers: List<String>, finish: () -> Unit) {
        val labels = providers.map { AiSetup.providerLabel(activity, it) }.toTypedArray()
        showOrFinish(activity, finish) {
            AlertDialog.Builder(activity)
                .setTitle(R.string.ai_field_provider)
                .setItems(labels) { _, which ->
                    AiSetup.editLlmProfile(activity, "main", presetProvider = providers[which]) {
                        try {
                            BiwaCore.get(activity).aiSetDefaultLlmProfile("main")
                        } catch (e: Exception) {
                            AiSetup.toast(activity, e)
                        }
                        finish()
                    }
                }
                .setNegativeButton(R.string.ai_skip) { _, _ -> finish() }
                .setCancelable(false)
                .show()
        }
    }

    /** ダイアログを出す。出せなければセットアップを終わりにする（ブラウザは使えるように）。 */
    private fun showOrFinish(activity: AppCompatActivity, finish: () -> Unit, show: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return finish()
        try {
            show()
        } catch (e: RuntimeException) {
            Log.e(AI_TAG, "onboarding dialog", e)
            finish()
        }
    }

    /** 設定が壊れていて初めに戻した、などのお知らせ。 */
    private fun showNotices(activity: AppCompatActivity) {
        val notices = try {
            BiwaCore.get(activity).aiTakeNotices()
        } catch (e: Exception) {
            Log.w(AI_TAG, "notices", e)
            return
        }
        if (notices.isEmpty()) return
        AlertDialog.Builder(activity)
            .setTitle(R.string.ai_notice_title)
            .setMessage(notices.joinToString("\n\n"))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
