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

package jp.hazuki.yuzubrowser.core


const val MIME_TYPE_UNKNOWN = "application/octet-stream"
const val MIME_TYPE_MHTML = "multipart/related"
const val MIME_TYPE_HTML = "text/html"

const val READER_FONT_NAME = "reader_font.bin"

const val THEME_DIR = "theme"
const val USER_AGENT_PC = "biwa://useragent/type/pc"

/** アプリの中だけで使う内部アドレスの頭（例: biwa:speeddial）。元の Yuzu Browser では yuzu: だった。 */
const val INTERNAL_URL_PREFIX = "biwa:"
const val LEGACY_INTERNAL_URL_PREFIX = "yuzu:"

/**
 * 古い yuzu: の内部アドレスを biwa: に直す（それ以外はそのまま返す）。
 * 古いバックアップや、更新前に作られたリンクから yuzu: が入ってきたときのため。
 */
fun String.toCurrentInternalUrl(): String =
    if (regionMatches(0, LEGACY_INTERNAL_URL_PREFIX, 0, LEGACY_INTERNAL_URL_PREFIX.length, ignoreCase = true)) {
        INTERNAL_URL_PREFIX + substring(LEGACY_INTERNAL_URL_PREFIX.length)
    } else {
        this
    }
