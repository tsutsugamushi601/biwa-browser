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

import android.os.Bundle
import androidx.preference.PreferenceFragmentCompat

class PreferenceScreenFragment : YuzuPreferenceFragment() {

    override fun onCreateYuzuPreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(arguments!!.getInt(ARG_ID), rootKey)
    }

    companion object {
        private const val ARG_ID = "id"

        @JvmStatic
        fun newInstance(resId: Int, key: String?): PreferenceScreenFragment {
            val fragment = PreferenceScreenFragment()
            val bundle = Bundle()
            bundle.putInt(ARG_ID, resId)
            bundle.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, key)
            fragment.arguments = bundle
            return fragment
        }
    }
}
