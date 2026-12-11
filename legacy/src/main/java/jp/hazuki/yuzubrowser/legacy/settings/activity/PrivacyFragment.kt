/*
 * Copyright (C) 2017-2020 Hazuki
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

import android.os.Bundle
import android.webkit.WebSettings
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.SwitchPreference
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.webrtc.ui.WebPermissionActivity
import jp.hazuki.yuzubrowser.ui.extensions.startActivity
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

class PrivacyFragment : YuzuPreferenceFragment() {

    /** 今の標準に合わせた安全な値にまとめて変える（新しく入れたときの既定と同じ）。 */
    private fun applyRecommendedSecurity() {
        val ctx = requireContext()
        AppPrefs.accept_third_cookie.set(false)
        AppPrefs.web_popup.set(false)
        AppPrefs.mixed_content.set(WebSettings.MIXED_CONTENT_NEVER_ALLOW)
        AppPrefs.ssl_error_alert.set(true)
        AppPrefs.safe_browsing.set(true)
        AppPrefs.strip_tracking_params.set(true)
        AppPrefs.https_first.set(true)
        AppPrefs.commit(
            ctx, AppPrefs.accept_third_cookie, AppPrefs.web_popup, AppPrefs.mixed_content, AppPrefs.ssl_error_alert,
            AppPrefs.safe_browsing, AppPrefs.strip_tracking_params, AppPrefs.https_first,
        )
        Toast.makeText(ctx, R.string.security_recommended_done, Toast.LENGTH_SHORT).show()
        // 画面のスイッチを新しい値で描き直す
        requireActivity().recreate()
    }

    override fun onCreateYuzuPreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_privacy)

        val privateMode: SwitchPreference = findPreference("private_mode")!!
        val webDB = findPreference<Preference>("web_db")!!
        val webDom = findPreference<Preference>("web_dom_db")!!
        val geo = findPreference<Preference>("web_geolocation")!!

        val enableSettings = !privateMode.isChecked

        webDB.isEnabled = enableSettings
        webDom.isEnabled = enableSettings
        geo.isEnabled = enableSettings

        privateMode.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
            val newSettings = !(newValue as Boolean)

            webDB.isEnabled = newSettings
            webDom.isEnabled = newSettings
            geo.isEnabled = newSettings
            true
        }

        findPreference<Preference>("security_recommended")!!.setOnPreferenceClickListener {
            androidx.appcompat.app.AlertDialog.Builder(requireActivity())
                .setTitle(R.string.pref_security_recommended)
                .setMessage(R.string.pref_security_recommended_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> applyRecommendedSecurity() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }

        findPreference<Preference>("contentSettings")!!.setOnPreferenceClickListener {
            startActivity<WebPermissionActivity>()
            return@setOnPreferenceClickListener true
        }
    }
}
