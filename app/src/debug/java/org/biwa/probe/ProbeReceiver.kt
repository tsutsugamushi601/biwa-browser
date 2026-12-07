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

package org.biwa.probe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import jp.hazuki.yuzubrowser.core.probe.BiwaProbe
import java.io.File

/**
 * デバッグ版だけにある、記録係（BiwaProbe）の受け口。PC から次のように使う:
 *
 *     adb shell am broadcast -a org.biwa.probe.START -p org.biwa.browser.debug
 *     （ふつうに使う）
 *     adb shell am broadcast -a org.biwa.probe.DUMP -p org.biwa.browser.debug
 *     adb pull /sdcard/Android/data/org.biwa.browser.debug/files/biwa-test/probe.json
 *
 * SCENARIO は --es name 場面の名前 で、描画と長い処理を数える場面を切り替える。
 */
class ProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "org.biwa.probe.START" -> BiwaProbe.start()
            "org.biwa.probe.STOP" -> BiwaProbe.stop()
            "org.biwa.probe.RESET" -> BiwaProbe.reset()
            "org.biwa.probe.SCENARIO" -> BiwaProbe.scenario = intent.getStringExtra("name") ?: "-"
            "org.biwa.probe.DUMP" -> {
                val dir = context.getExternalFilesDir("biwa-test") ?: File(context.filesDir, "biwa-test")
                val name = intent.getStringExtra("file") ?: "probe.json"
                val file = File(dir, name)
                BiwaProbe.dumpTo(file)
                Log.i("BiwaProbe", "dumped ${file.absolutePath}")
                resultData = file.absolutePath
            }
        }
    }
}
