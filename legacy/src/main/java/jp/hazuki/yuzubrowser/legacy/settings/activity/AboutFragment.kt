/*
 * Copyright (C) 2017-2021 Hazuki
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
import android.app.Dialog
import android.os.Bundle
import android.webkit.WebView
import androidx.fragment.app.DialogFragment
import androidx.preference.Preference
import jp.hazuki.yuzubrowser.core.utility.extensions.getVersionName
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.licenses.LicensesActivity
import jp.hazuki.yuzubrowser.legacy.utils.AppUtils
import jp.hazuki.yuzubrowser.legacy.utils.extensions.setClipboardWithToast
import jp.hazuki.yuzubrowser.ui.extensions.intentFor

class AboutFragment : YuzuPreferenceFragment() {

    override fun onCreateYuzuPreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val activity = activity ?: throw IllegalStateException()
        addPreferencesFromResource(R.xml.pref_about)
        findPreference<Preference>("version")!!.run {
            setOnPreferenceClickListener {
                activity.setClipboardWithToast(AppUtils.getVersionDeviceInfo(activity))
                true
            }
            summary = activity.getVersionName()
        }

        findPreference<Preference>("build")!!.summary = activity.getString(R.string.package_build)
        findPreference<Preference>("build_time")!!.summary = activity.getString(R.string.package_build_time)

        findPreference<Preference>("osl")!!.setOnPreferenceClickListener {
            startActivity(intentFor<LicensesActivity>())
            true
        }
        findPreference<Preference>("translation")!!.setOnPreferenceClickListener {
            TranslationDialog().show(childFragmentManager, "translation")
            true
        }

        // 元の作者のページではなく、Biwa のデータの扱いをアプリの中で示す
        findPreference<Preference>("privacy_policy")!!.setOnPreferenceClickListener {
            AlertDialog.Builder(requireActivity())
                .setTitle(R.string.pref_privacy_policy)
                .setMessage(R.string.privacy_policy_text)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            true
        }
    }

    class TranslationDialog : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val activity = requireActivity()
            return AlertDialog.Builder(activity)
                .setTitle(R.string.pref_translation)
                .setView(WebView(activity).apply { loadUrl("file:///android_asset/translators.html") })
                .create()
        }
    }
}
