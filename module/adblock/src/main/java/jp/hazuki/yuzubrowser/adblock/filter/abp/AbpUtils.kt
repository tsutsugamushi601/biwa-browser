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

package jp.hazuki.yuzubrowser.adblock.filter.abp

import android.content.Context
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpEntity
import java.io.File

/** 以前の版（Kotlin の照合）が変換済みの一覧とキャッシュを置いていた場所（今は片付けだけに使う）。 */
internal fun Context.getFilterDir(): File = getDir("adblock_filter", Context.MODE_PRIVATE)

/** 以前の版の「広告ブロックしないページ」などのキャッシュ（`cache_<表の名前>`）を消す。 */
internal fun Context.deleteLegacyFilterCaches() {
    getFilterDir().listFiles { f -> f.name.startsWith("cache_") }?.forEach { it.delete() }
}

internal const val ABP_PREFIX_DENY = "b_"
internal const val ABP_PREFIX_ALLOW = "w_"
internal const val ABP_PREFIX_DISABLE_ELEMENT_PAGE = "wp_"
internal const val ABP_PREFIX_ELEMENT = "e_"

internal fun File.getAbpBlackListFile(entity: AbpEntity): File {
    return File(this, ABP_PREFIX_DENY + entity.entityId)
}

internal fun File.getAbpWhiteListFile(entity: AbpEntity): File {
    return File(this, ABP_PREFIX_ALLOW + entity.entityId)
}

internal fun File.getAbpWhitePageListFile(entity: AbpEntity): File {
    return File(this, ABP_PREFIX_DISABLE_ELEMENT_PAGE + entity.entityId)
}

internal fun File.getAbpElementListFile(entity: AbpEntity): File {
    return File(this, ABP_PREFIX_ELEMENT + entity.entityId)
}

fun List<AbpEntity>.checkNeedUpdate(): Boolean {
    val now = System.currentTimeMillis()
    forEach {
        if (it.isNeedUpdate()) return true
        if (now - it.lastLocalUpdate >= (if (it.expires > 0) it.expires * AN_HOUR else A_DAY)) {
            return true
        }
    }
    return false
}

/** 内蔵の一覧（Biwa filter）の URL。中身はアプリのアセット `adblock/biwa_filter.txt`。 */
const val BUILTIN_FILTER_URL = "biwa://adblock/filter"

fun AbpEntity.isNeedUpdate(): Boolean {
    val now = System.currentTimeMillis()
    if (now - lastLocalUpdate >= (if (expires > 0) expires * AN_HOUR else A_DAY)) {
        return true
    }
    return false
}

private const val AN_HOUR = 60 * 60 * 1000

private const val A_DAY = 24 * AN_HOUR
