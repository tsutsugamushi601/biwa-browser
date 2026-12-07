/*
 * Copyright (C) 2017-2021 Hazuki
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

import android.net.Uri
import androidx.room.*
import jp.hazuki.yuzubrowser.download.core.data.DownloadFileInfo
import jp.hazuki.yuzubrowser.download.core.data.DownloadPartEntity

@Dao
interface DownloadsDao {

    @Insert
    fun insert(info: DownloadFileInfo): Long

    @Insert
    suspend fun insertAsync(info: DownloadFileInfo): Long

    @Update
    fun update(info: DownloadFileInfo)

    fun updateWithEmptyRoot(info: DownloadFileInfo) {
        update(info.copy(root = Uri.parse("")))
    }

    @Query("select * from downloads where id = :id")
    operator fun get(id: Long): DownloadFileInfo?

    @Query("select * from downloads order by startTime desc limit :count offset :offset")
    suspend fun getList(offset: Int, count: Int): List<DownloadFileInfo>

    @Delete
    suspend fun deleteInfo(info: DownloadFileInfo)

    @Delete
    suspend fun deleteInfo(list: List<DownloadFileInfo>)

    /** 一覧から消すときは、途中の記録も一緒に消す */
    @Transaction
    suspend fun delete(info: DownloadFileInfo) {
        deleteInfo(info)
        deleteParts(info.id)
    }

    @Transaction
    suspend fun delete(list: List<DownloadFileInfo>) {
        deleteInfo(list)
        list.forEach { deleteParts(it.id) }
    }

    @Query("select * from download_parts where downloadId = :downloadId order by idx")
    fun getParts(downloadId: Long): List<DownloadPartEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertParts(parts: List<DownloadPartEntity>)

    @Query("delete from download_parts where downloadId = :downloadId")
    fun deleteParts(downloadId: Long)

    @Transaction
    fun replaceParts(downloadId: Long, parts: List<DownloadPartEntity>) {
        deleteParts(downloadId)
        insertParts(parts)
    }

    /** 記録が消えたダウンロードの途中の記録を片付ける */
    @Query("delete from download_parts where downloadId not in (select id from downloads)")
    fun deleteOrphanParts()

    @Query("update downloads set state = ${(DownloadFileInfo.STATE_UNKNOWN_ERROR or DownloadFileInfo.STATE_PAUSED)} where state = ${DownloadFileInfo.STATE_DOWNLOADING}")
    fun cleanUp()
}
