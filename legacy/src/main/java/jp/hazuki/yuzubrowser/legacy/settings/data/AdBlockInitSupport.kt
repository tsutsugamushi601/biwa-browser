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

package jp.hazuki.yuzubrowser.legacy.settings.data

import android.content.Context
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpEntity
import kotlinx.coroutines.runBlocking

fun initAbpFilter(context: Context, abpDatabase: AbpDatabase) = runBlocking {
    val sites = context.assets.open("adblock/default_filter_list.txt").bufferedReader().readLines()
    abpDatabase
            .abpDao()
            .inset(sites
                    .map { it.split(',') }
                    .map { AbpEntity(url = it[2], title = it[1], enabled = it[0] == "1") })
}

fun disableYuzuList(abpDatabase: AbpDatabase) = runBlocking {
    val dao = abpDatabase.abpDao()
    val entity = dao.getAll()[0]
    entity.enabled = false
    dao.update(entity)
}

private const val ADGUARD_JAPANESE_URL = "https://filters.adtidy.org/extension/ublock/filters/7.txt"

/** 今までの端末の一覧にも「AdGuard Japanese filter」を足す（切った状態で。もう有れば何もしない）。 */
fun addAdGuardJapaneseList(abpDatabase: AbpDatabase) = runBlocking {
    val dao = abpDatabase.abpDao()
    if (dao.getAll().none { it.url == ADGUARD_JAPANESE_URL }) {
        dao.inset(AbpEntity(url = ADGUARD_JAPANESE_URL, title = "AdGuard Japanese filter", enabled = false))
    }
}

/** 内蔵の一覧の名前を、Yuzu のころの「Yuzu filter」から「Biwa filter」に直す（利用者が付け直した名前は変えない）。 */
fun renameBuiltinFilterList(abpDatabase: AbpDatabase) = runBlocking {
    val dao = abpDatabase.abpDao()
    dao.getAll()
        .filter { it.url == "biwa://adblock/filter" && it.title == "Yuzu filter" }
        .forEach {
            it.title = "Biwa filter"
            dao.update(it)
        }
}
