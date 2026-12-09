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

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import jp.hazuki.yuzubrowser.legacy.R

/** 「使い方の案内と画面の構成」（メニューの操作 GUIDE と、設定の一番上から開く）。 */
object Guide {

    /** `reload` は構成を写したあとにブラウザの設定を読み直す処理（設定画面からなら戻ったときに読み直すので空でよい）。 */
    fun showMenu(activity: AppCompatActivity, reload: () -> Unit) {
        val rows = listOf(
            R.drawable.ic_help_outline_white_24dp to activity.getString(R.string.tutorial_simple),
            R.drawable.ic_list_white_24dp to activity.getString(R.string.tutorial_detailed),
            R.drawable.ic_settings_white_24dp to activity.getString(R.string.layout_choose_title),
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.guide_title)
            .setAdapter(IconListAdapter(activity, rows)) { _, which ->
                when (which) {
                    0 -> Tutorial.show(activity, Tutorial.Kind.SIMPLE)
                    1 -> Tutorial.show(activity, Tutorial.Kind.DETAILED)
                    else -> LayoutPresets.choose(activity) { l ->
                        reload()
                        if (l.ai) Tutorial.show(activity, Tutorial.Kind.AI)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
