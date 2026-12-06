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

package jp.hazuki.yuzubrowser.adblock.service

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.ResultReceiver
import android.util.Log
import androidx.core.app.JobIntentService
import androidx.core.content.getSystemService
import dagger.hilt.android.AndroidEntryPoint
import jp.hazuki.yuzubrowser.adblock.BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA
import jp.hazuki.yuzubrowser.adblock.adblockKey
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpBlackListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpElementListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpWhiteListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpWhitePageListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.BUILTIN_FILTER_URL
import jp.hazuki.yuzubrowser.adblock.filter.abp.isNeedUpdate
import jp.hazuki.yuzubrowser.adblock.filter.abp.getFilterDir
import jp.hazuki.yuzubrowser.adblock.repository.AdBlockPref
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpEntity
import jp.hazuki.yuzubrowser.core.eventbus.LocalEventBus
import jp.hazuki.yuzubrowser.core.utility.extensions.isConnectedWifi
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import kotlinx.coroutines.runBlocking
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.CoreException
import java.io.File
import java.io.IOException
import javax.inject.Inject

@AndroidEntryPoint
class AbpUpdateService : JobIntentService() {

    @Inject
    internal lateinit var abpDatabase: AbpDatabase

    override fun onHandleWork(intent: Intent) {
        when (intent.action) {
            ACTION_UPDATE_ABP -> {
                val param1 = intent.getParcelableExtra<AbpEntity>(EXTRA_ABP_ENTRY)!!
                val result = intent.getParcelableExtra<ResultReceiver?>(EXTRA_RESULT)
                updateAbpEntity(param1, result)
            }
            ACTION_UPDATE_ALL -> {
                val forceUpdate = intent.getBooleanExtra(EXTRA_FORCE_UPDATE, false)
                val result = intent.getParcelableExtra<ResultReceiver?>(EXTRA_RESULT)
                updateAll(forceUpdate, result)
            }
        }
    }

    private fun updateAll(forceUpdate: Boolean, resultReceiver: ResultReceiver?) = runBlocking {
        var result = false
        var nextUpdateTime = Long.MAX_VALUE
        val now = System.currentTimeMillis()
        // 使っていない一覧は取りに行かない（使い始めたときに AdBlockController が取りに行く）
        abpDatabase.abpDao().getAll().filter { it.enabled }.forEach {
            if (forceUpdate || it.isNeedUpdate()) {
                val localResult = updateInternal(it, forceUpdate)
                if (localResult && it.expires > 0) {
                    val nextTime = it.expires * AN_HOUR + now
                    if (nextTime < nextUpdateTime) nextUpdateTime = nextTime
                }
                result = result or localResult
            }
        }

        AdBlockPref.get(applicationContext).abpNextUpdateTime = if (nextUpdateTime != Long.MAX_VALUE) {
            nextUpdateTime
        } else {
            System.currentTimeMillis() + A_DAY
        }
        if (result) {
            LocalEventBus.getDefault().notify(BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA)
        }
        resultReceiver?.send(RESULT_CODE_UPDATE_ALL, null)
    }

    private fun updateAbpEntity(entity: AbpEntity, result: ResultReceiver?) = runBlocking {
        if (updateInternal(entity)) {
            result?.send(RESULT_CODE_UPDATED, Bundle().apply { putParcelable(EXTRA_ABP_ENTRY, entity) })
            LocalEventBus.getDefault().notify(BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA)
        } else {
            result?.send(RESULT_CODE_FAILED, Bundle().apply { putParcelable(EXTRA_ABP_ENTRY, entity) })
        }
    }

    /**
     * 一覧を取得して Rust コアへ保存する（照合用の組み立ては AdBlockController.update で行う）。
     * @return 中身が変わったら true
     */
    private suspend fun updateInternal(entity: AbpEntity, forceUpdate: Boolean = false): Boolean {
        val core = BiwaCore.get(applicationContext)
        val key = entity.adblockKey
        val info = try {
            when {
                entity.url == BUILTIN_FILTER_URL ->
                    core.adblockPutList(key, assets.open("adblock/biwa_filter.txt").bufferedReader().use { it.readText() })
                entity.url.startsWith("http") -> core.adblockFetchList(key, entity.url, forceUpdate)
                entity.url.startsWith("file") -> {
                    val path = Uri.parse(entity.url).path ?: return false
                    core.adblockPutList(key, File(path).readText())
                }
                else -> return false
            }
        } catch (e: CoreException.UserFacing) {
            Log.w(TAG, "filter list update failed: ${entity.url}: ${e.userMessage}")
            return false
        } catch (e: CoreException) {
            Log.w(TAG, "filter list update failed: ${entity.url}", e)
            return false
        } catch (e: IOException) {
            Log.w(TAG, "filter list read failed: ${entity.url}", e)
            return false
        }

        info.title?.let { entity.title = it }
        entity.expires = info.expiresHours?.toInt() ?: -1
        entity.homePage = info.homepage
        entity.lastModified = info.lastModified
        entity.lastLocalUpdate = System.currentTimeMillis()
        abpDatabase.abpDao().update(entity)
        deleteLegacyFiles(entity)
        return info.changed
    }

    /** 以前の版（Kotlin の照合）が作っていた変換済みファイルを消す。 */
    private fun deleteLegacyFiles(entity: AbpEntity) {
        val dir = getFilterDir()
        dir.getAbpBlackListFile(entity).delete()
        dir.getAbpWhiteListFile(entity).delete()
        dir.getAbpWhitePageListFile(entity).delete()
        dir.getAbpElementListFile(entity).delete()
    }

    companion object {
        private const val ACTION_UPDATE_ALL = "jp.hazuki.yuzubrowser.adblock.service.action.UpdateAll"
        private const val ACTION_UPDATE_ABP = "jp.hazuki.yuzubrowser.adblock.service.action.UpdateAbp"

        private const val EXTRA_ABP_ENTRY = "jp.hazuki.yuzubrowser.adblock.service.extra.entry"
        private const val EXTRA_RESULT = "jp.hazuki.yuzubrowser.adblock.service.extra.result"
        private const val EXTRA_FORCE_UPDATE = "jp.hazuki.yuzubrowser.adblock.service.extra.update.force"

        private const val RESULT_CODE_UPDATED = 1
        private const val RESULT_CODE_FAILED = 2
        private const val RESULT_CODE_UPDATE_ALL = 3

        private const val AN_HOUR = 60 * 60 * 1000
        private const val A_DAY = 24 * AN_HOUR

        private const val JOB_ID = 10
        private const val TAG = "AbpUpdateService"

        fun updateAll(context: Context, forceUpdate: Boolean = false, result: UpdateResult? = null) {
            if (!forceUpdate) {
                val prefs = AdBlockPref.get(context.applicationContext)
                // 次の更新時刻がまだ先なら何もしない（以前は不等号が逆で、期限を過ぎると更新しなかった）
                if (prefs.abpNextUpdateTime > System.currentTimeMillis()) return

                if (AppPrefs.abpUpdateWifiOnly.get()) {
                    val cm = context.getSystemService<ConnectivityManager>()!!
                    if (!cm.isConnectedWifi()) return
                }
            }

            val intent = Intent(context, AbpUpdateService::class.java).apply {
                action = ACTION_UPDATE_ALL
                putExtra(EXTRA_FORCE_UPDATE, forceUpdate)
                putExtra(EXTRA_RESULT, result)
            }

            enqueueWork(context, AbpUpdateService::class.java, JOB_ID, intent)
        }

        private var builtinRefreshed = false

        /**
         * 内蔵の一覧（Biwa filter）をアセットから読み直す。起動ごとに1回、次の更新時刻や Wi-Fi に関係なく行う。
         * 中身はアプリと一緒に届くので、アプリを更新した直後から新しい中身を使うため（同じ中身なら何も変わらない）。
         * メインスレッドから呼ぶ。
         */
        fun refreshBuiltinOnce(context: Context, entities: List<AbpEntity>) {
            if (builtinRefreshed) return
            val builtin = entities.firstOrNull { it.enabled && it.url == BUILTIN_FILTER_URL } ?: return
            builtinRefreshed = true
            update(context, builtin)
        }

        fun update(context: Context, abpEntity: AbpEntity, result: UpdateResult? = null) {
            val intent = Intent(context, AbpUpdateService::class.java).apply {
                action = ACTION_UPDATE_ABP
                putExtra(EXTRA_ABP_ENTRY, abpEntity)
                putExtra(EXTRA_RESULT, result)
            }

            enqueueWork(context, AbpUpdateService::class.java, JOB_ID, intent)
        }
    }

    abstract class UpdateResult(handler: Handler?) : ResultReceiver(handler) {

        final override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            when (resultCode) {
                RESULT_CODE_UPDATED -> onUpdated(resultData!!.getParcelable(EXTRA_ABP_ENTRY)!!)
                RESULT_CODE_FAILED -> onFailedUpdate(resultData!!.getParcelable(EXTRA_ABP_ENTRY)!!)
                RESULT_CODE_UPDATE_ALL -> onUpdateAll()
            }
        }

        abstract fun onFailedUpdate(entity: AbpEntity)

        abstract fun onUpdated(entity: AbpEntity)

        abstract fun onUpdateAll()
    }
}
