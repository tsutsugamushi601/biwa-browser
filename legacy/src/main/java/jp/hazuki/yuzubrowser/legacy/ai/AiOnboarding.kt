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
import jp.hazuki.yuzubrowser.legacy.settings.AppLanguage
import org.biwa.core.BiwaCore

/**
 * 初回の軽いセットアップ（どこでも飛ばせる）。
 * 0. 画面の言語を選ぶ（AppLanguage。端末の言語に近い物が選ばれた状態で出る）
 * 1. ようこそ: 使い方の案内（簡単 / 詳しい。AI の話はしない）を見るか選ぶ
 * 2. 画面の構成を選ぶ（クイックコントロール・超シンプル・ジェスチャー重視・AI 活用 など。LayoutPresets）
 * 3. AI を使う構成を選んだときだけ: AI の案内 → AI の接続先（あとで / 見本で試す / 家の LAN のサーバー / クラウド）
 * 飛ばしても既定の構成（クイックコントロール）のまま使える。
 * あとから設定の「使い方の案内と画面の構成」・「AI とツール」でやり直せる。
 */
object AiOnboarding {

    /** 初回のセットアップが始まったか（ようこそまで進んだか）。言語選びの途中はまだ */
    fun isDone(activity: AppCompatActivity): Boolean = AiPrefs.isOnboarded(activity)

    /** まだなら始める。`reload` はブラウザ側の設定を読み直す処理。 */
    fun startIfNeeded(activity: AppCompatActivity, reload: () -> Unit) {
        // 測る版（.bench）は初回の案内を出さない（ダイアログがページの上に乗ると測れない）
        if (AiPrefs.isOnboarded(activity) || activity.packageName.endsWith(".bench")) {
            showNotices(activity)
            return
        }
        // いちばん最初に画面の言語を選ぶ。言語を変えたときは画面が作り直され、そこからまたここへ来る
        if (!AppLanguage.isChosen(activity)) {
            AppLanguage.chooseOnFirstRun(activity) { start(activity, reload) }
            return
        }
        start(activity, reload)
    }

    fun start(activity: AppCompatActivity, reload: () -> Unit) {
        val finish = {
            AiPrefs.setOnboarded(activity)
            showNotices(activity)
        }
        // 途中で閉じても次の起動でまた出さない（やり直しは設定から）
        AiPrefs.setOnboarded(activity)
        val toLayout = { chooseLayout(activity, reload, finish) }
        try {
            AlertDialog.Builder(activity)
                .setTitle(R.string.welcome_title)
                .setMessage(R.string.welcome_message)
                .setPositiveButton(R.string.tutorial_simple) { _, _ -> Tutorial.show(activity, Tutorial.Kind.SIMPLE, toLayout) }
                .setNeutralButton(R.string.tutorial_detailed) { _, _ -> Tutorial.show(activity, Tutorial.Kind.DETAILED, toLayout) }
                .setNegativeButton(R.string.welcome_skip_tutorial) { _, _ -> toLayout() }
                .setCancelable(false)
                .show()
        } catch (e: Exception) {
            // セットアップが出せなくてもブラウザは使えるようにする
            Log.e(AI_TAG, "onboarding", e)
            finish()
        }
    }

    private fun chooseLayout(activity: AppCompatActivity, reload: () -> Unit, finish: () -> Unit) {
        showOrFinish(activity, finish) {
            // AI を使う構成のときだけ、AI の案内とつなぐ先へ進む（それ以外では AI の話をしない）
            LayoutPresets.choose(activity, onSkip = finish) { l ->
                reload()
                if (l.ai) Tutorial.show(activity, Tutorial.Kind.AI) { chooseConnection(activity, finish) } else finish()
            }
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
