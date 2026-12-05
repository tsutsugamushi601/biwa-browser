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

package jp.hazuki.yuzubrowser.legacy.utils.appinfo

import java.text.Collator

class AppInfoCollator : Comparator<AppInfo> {
    override fun compare(a1: AppInfo, a2: AppInfo): Int {
        return collator.compare(a1.appName, a2.appName)
    }

    companion object {
        private val collator = Collator.getInstance()
    }
}
