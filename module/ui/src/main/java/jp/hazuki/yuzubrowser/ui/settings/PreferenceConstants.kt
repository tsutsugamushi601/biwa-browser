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

package jp.hazuki.yuzubrowser.ui.settings

object PreferenceConstants {
    const val DOWNLOAD_DO_NOTHING = 0
    const val DOWNLOAD_AUTO = 1
    const val DOWNLOAD_DOWNLOAD = 2
    const val DOWNLOAD_OPEN = 3
    const val DOWNLOAD_SELECT = 4
    const val DOWNLOAD_SHARE = 5

    const val FILE_ACCESS_DISABLE = 0
    const val FILE_ACCESS_SAFER = 1
    const val FILE_ACCESS_ENABLE = 2

    const val TOOLBAR_LOCATION_UNDEFINED = -1
    const val TOOLBAR_LOCATION_TOP = 0
}
