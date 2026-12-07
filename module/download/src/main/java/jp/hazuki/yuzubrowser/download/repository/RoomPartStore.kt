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

package jp.hazuki.yuzubrowser.download.repository

import jp.hazuki.yuzubrowser.download.core.data.DownloadPartEntity
import jp.hazuki.yuzubrowser.download.core.engine.PartStore
import jp.hazuki.yuzubrowser.download.core.engine.SavedProgress

/** 途中の記録をダウンロードの記録 DB に置く */
class RoomPartStore(private val dao: DownloadsDao, private val downloadId: Long) : PartStore {
    override fun load(): SavedProgress? {
        val rows = dao.getParts(downloadId)
        if (rows.isEmpty()) return null
        return SavedProgress(rows.map { it.toPart() }, rows.first().validator)
    }

    override fun save(progress: SavedProgress) {
        dao.replaceParts(downloadId, progress.parts.map { DownloadPartEntity.of(downloadId, it, progress.validator) })
    }

    override fun clear() {
        dao.deleteParts(downloadId)
    }
}
