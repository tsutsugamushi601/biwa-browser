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

package jp.hazuki.yuzubrowser.legacy.settings

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.ui.RestartActivity
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import java.util.Locale

/**
 * アプリの画面の言語。
 * 最初の起動で、ほかの案内より先に言語を選んでもらう（[chooseOnFirstRun]）。
 * 端末の言語と同じ物を選んだときは何も変えない（端末の言語に合わせたまま）。
 */
object AppLanguage {
    private const val TAG = "AppLanguage"
    private const val PREFS = "biwa_language"
    private const val KEY_CHOSEN = "first_run_chosen"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 最初の起動の言語選びが済んだか */
    fun isChosen(context: Context): Boolean = prefs(context).getBoolean(KEY_CHOSEN, false)

    private fun setChosen(context: Context) = prefs(context).edit(commit = true) { putBoolean(KEY_CHOSEN, true) }

    /** インドネシア語は Android の中で "in" と "id" の両方の書き方がある。一覧（language_value）は "in" */
    private fun normLanguage(language: String) = if (language == "id") "in" else language

    /** 一覧（language_value）の中で、[locale] に一番近い値。近い物が無ければ英語 */
    fun closestValue(locale: Locale, values: Array<String>): String {
        val lang = normLanguage(locale.language)
        val tag = when (lang) {
            "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            "pt" -> "pt-BR"
            else -> lang
        }
        return values.firstOrNull { it == tag }
            ?: values.firstOrNull { it.isNotEmpty() && it.substringBefore('-') == lang }
            ?: "en"
    }

    /** [tag] の言語が、端末の言語 [device] のままで出るか（同じ言語で、地域の指定が無いか同じ） */
    fun sameAsDevice(tag: String, device: Locale): Boolean {
        val chosen = Locale.forLanguageTag(tag)
        if (normLanguage(chosen.language) != normLanguage(device.language)) return false
        return chosen.country.isEmpty() || chosen.country == device.country
    }

    /**
     * 言語を変える。Android 13 以降は端末の「アプリの言語」に入れる（画面は自動で作り直される）。
     * それより前は、アプリの設定に入れて再起動する。
     */
    fun apply(activity: Activity, tag: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = activity.getSystemService(LocaleManager::class.java)
            if (manager != null) {
                manager.applicationLocales = LocaleList.forLanguageTags(tag)
                return
            }
        }
        AppPrefs.language.set(tag)
        AppPrefs.commit(activity, AppPrefs.language)
        activity.startActivity(RestartActivity.createIntent(activity))
    }

    /**
     * 最初の起動の言語選び。今の画面の言語に近い物を選んだ状態で一覧を出す。
     * 言語を変えないときは [next] へ進む。変えるときは画面が作り直される（または再起動する）ので、
     * 続きの案内は作り直された画面から始まる。
     */
    fun chooseOnFirstRun(activity: AppCompatActivity, next: () -> Unit) {
        val res = activity.resources
        val names = res.getStringArray(R.array.language_list)
        val values = res.getStringArray(R.array.language_value)
        // 先頭の「端末に合わせる」（値が空）は除いて、言語の名前だけ並べる
        val shown = values.indices.filter { values[it].isNotEmpty() }
        val device = res.configuration.locales[0]
        val current = closestValue(device, values)
        var checked = shown.indexOfFirst { values[it] == current }.coerceAtLeast(0)
        try {
            AlertDialog.Builder(activity)
                .setTitle(R.string.first_run_language_title)
                .setSingleChoiceItems(shown.map { names[it] }.toTypedArray(), checked) { _, which -> checked = which }
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    setChosen(activity)
                    val tag = values[shown[checked]]
                    if (sameAsDevice(tag, device)) next() else apply(activity, tag)
                }
                .setCancelable(false)
                .show()
        } catch (e: RuntimeException) {
            // 出せなくてもブラウザは使えるようにする（言語は端末に合わせたまま）
            Log.e(TAG, "first run language", e)
            setChosen(activity)
            next()
        }
    }
}
