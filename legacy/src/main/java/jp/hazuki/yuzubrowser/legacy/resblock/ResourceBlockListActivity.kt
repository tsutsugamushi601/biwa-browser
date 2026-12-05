/*
 * Copyright (C) 2017-2019 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.resblock

import android.content.Intent
import android.os.Bundle
import jp.hazuki.yuzubrowser.legacy.Constants
import jp.hazuki.yuzubrowser.legacy.R
import jp.hazuki.yuzubrowser.legacy.resblock.checker.NormalChecker
import jp.hazuki.yuzubrowser.legacy.resblock.data.EmptyImageData
import jp.hazuki.yuzubrowser.ui.app.ThemeActivity

class ResourceBlockListActivity : ThemeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.fragment_base)

        val fragment = ResourceBlockListFragment()
        val bundle = Bundle()
        if (Constants.intent.ACTION_BLOCK_IMAGE == intent.action) {
            val url = intent.getStringExtra(Intent.EXTRA_TEXT)
            val checker = NormalChecker(EmptyImageData(), url!!, false)
            bundle.putSerializable(ResourceBlockListFragment.CHECKER, checker)
        }
        fragment.arguments = bundle

        supportFragmentManager.beginTransaction()
            .replace(R.id.container, fragment)
            .commit()
    }
}
