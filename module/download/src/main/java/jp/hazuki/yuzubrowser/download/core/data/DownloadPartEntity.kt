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

package jp.hazuki.yuzubrowser.download.core.data

import androidx.room.Entity
import jp.hazuki.yuzubrowser.download.core.engine.Part

/**
 * 途中まで落としたファイルの区間ごとの進み具合（続きから落とすため）。
 * [validator] はサーバーのファイルが変わっていないかを確かめる印で、どの行も同じ値を持つ。
 */
@Entity(tableName = "download_parts", primaryKeys = ["downloadId", "idx"])
data class DownloadPartEntity(
    val downloadId: Long,
    val idx: Int,
    val startByte: Long,
    val endByte: Long,
    val downloaded: Long,
    val validator: String?,
) {
    fun toPart() = Part(idx, startByte, endByte, downloaded)

    companion object {
        fun of(downloadId: Long, part: Part, validator: String?) =
            DownloadPartEntity(downloadId, part.index, part.start, part.end, part.downloaded, validator)
    }
}
