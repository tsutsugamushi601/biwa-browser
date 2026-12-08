/*
 * Copyright (C) 2017 Hazuki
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
package jp.hazuki.yuzubrowser.legacy.settings.activity

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.fragment.app.commit
import androidx.fragment.app.setFragmentResultListener
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.core.utility.utils.ui
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.settings.preference.ThemePreference
import jp.hazuki.yuzubrowser.ui.RestartActivity
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import java.util.Locale
import kotlinx.coroutines.delay

class UiSettingFragment : YuzuPreferenceFragment() {

    override fun onCreateYuzuPreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_ui_settings)
        findPreference<Preference>("theme_setting")!!.setOnPreferenceChangeListener { _, _ ->
            ui {
                delay(100L)
                startActivity(RestartActivity.createIntent(requireContext()))
            }
            true
        }

        findPreference<Preference>("theme_management")!!.setOnPreferenceClickListener {
            openFragment(ThemeManagementFragment())
            true
        }

        findPreference<Preference>("app_language")!!.run {
            summary = currentLanguageName()
            setOnPreferenceClickListener {
                openLanguageSettings()
                true
            }
        }

        findPreference<Preference>("restart")!!.setOnPreferenceClickListener {
            startActivity(RestartActivity.createIntent(requireContext()))
            true
        }

        findPreference<Preference>("reader_settings")!!.setOnPreferenceClickListener {
            parentFragmentManager.commit {
                replace(R.id.container, ReaderSettingsFragment())
                addToBackStack("reader_settings")
            }
            true
        }

        setFragmentResultListener(ThemeManagementFragment.REQUEST_THEME_LIST_UPDATE) { _, bundle ->
            if (bundle.getBoolean(ThemeManagementFragment.REQUEST_THEME_LIST_UPDATE)) {
                findPreference<ThemePreference>("theme_setting")!!.load()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 端末の設定アプリで言語を変えて戻ってきたとき
        findPreference<Preference>("app_language")?.summary = currentLanguageName()
    }

    /**
     * Android 13 以降は端末の設定アプリの「アプリの言語」を開く（ほかのアプリと同じ所で選べる）。
     * それより前は、アプリの中で選んで再起動する
     */
    private fun openLanguageSettings() {
        val context = requireContext()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                return
            } catch (e: ActivityNotFoundException) {
                // 端末の設定アプリに画面がない: アプリの中で選ぶ
            }
        }
        val names = resources.getStringArray(R.array.language_list)
        val values = resources.getStringArray(R.array.language_value)
        AlertDialog.Builder(context)
            .setTitle(R.string.pref_app_language)
            .setSingleChoiceItems(names, values.indexOf(AppPrefs.language.get())) { dialog, which ->
                dialog.dismiss()
                if (values[which] == AppPrefs.language.get()) return@setSingleChoiceItems
                AppPrefs.language.set(values[which])
                AppPrefs.commit(context, AppPrefs.language)
                startActivity(RestartActivity.createIntent(context))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun currentLanguageName(): String {
        val tag = AppPrefs.language.get()
        val locale = if (tag.isNullOrEmpty()) resources.configuration.locales[0] else Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.uppercase(locale) }
    }
}
