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
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.ResultReceiver
import android.util.Log
import androidx.core.content.getSystemService
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import jp.hazuki.yuzubrowser.adblock.BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA
import jp.hazuki.yuzubrowser.adblock.adblockKey
import jp.hazuki.yuzubrowser.adblock.filter.abp.BUILTIN_FILTER_URL
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpBlackListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpElementListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpWhiteListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getAbpWhitePageListFile
import jp.hazuki.yuzubrowser.adblock.filter.abp.getFilterDir
import jp.hazuki.yuzubrowser.adblock.filter.abp.isNeedUpdate
import jp.hazuki.yuzubrowser.adblock.repository.AdBlockPref
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpDatabase
import jp.hazuki.yuzubrowser.adblock.repository.abp.AbpEntity
import jp.hazuki.yuzubrowser.core.eventbus.LocalEventBus
import jp.hazuki.yuzubrowser.core.utility.extensions.isConnectedWifi
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.biwa.core.BiwaCore
import org.biwa.core.ffi.CoreException
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 広告ブロックの購読リストを取りに行く。
 *
 * 前は JobIntentService（今は非推奨）で、アプリを開いたときにしか更新しなかった。
 * 今は、画面からの更新（手動・リストを足したとき）はアプリの中のコルーチンで1つずつ順に行い、
 * 定期の更新は WorkManager（[AbpUpdateWorker]）に任せて、アプリを開いていなくても期限が来たら更新する。
 */
object AbpUpdateService {

    private const val RESULT_CODE_UPDATED = 1
    private const val RESULT_CODE_FAILED = 2
    private const val RESULT_CODE_UPDATE_ALL = 3
    private const val EXTRA_ABP_ENTRY = "jp.hazuki.yuzubrowser.adblock.service.extra.entry"

    private const val AN_HOUR = 60 * 60 * 1000L
    private const val A_DAY = 24 * AN_HOUR
    private const val PERIODIC_WORK = "abp_update"
    private const val TAG = "AbpUpdateService"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 同じ一覧を2つ同時に書かないように、更新は1つずつ順に行う（前の JobIntentService と同じ） */
    private val lock = Mutex()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    internal interface Deps {
        fun abpDatabase(): AbpDatabase
    }

    private fun database(context: Context): AbpDatabase =
        EntryPointAccessors.fromApplication(context.applicationContext, Deps::class.java).abpDatabase()

    fun updateAll(context: Context, forceUpdate: Boolean = false, result: UpdateResult? = null) {
        val app = context.applicationContext
        if (!forceUpdate && !isDue(app)) return
        scope.launch { runUpdateAll(app, forceUpdate, result) }
    }

    fun update(context: Context, abpEntity: AbpEntity, result: UpdateResult? = null) {
        val app = context.applicationContext
        scope.launch {
            lock.withLock {
                if (updateInternal(app, abpEntity)) {
                    result?.send(RESULT_CODE_UPDATED, Bundle().apply { putParcelable(EXTRA_ABP_ENTRY, abpEntity) })
                    LocalEventBus.getDefault().notify(BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA)
                } else {
                    result?.send(RESULT_CODE_FAILED, Bundle().apply { putParcelable(EXTRA_ABP_ENTRY, abpEntity) })
                }
            }
        }
    }

    private var builtinRefreshed = false

    /** 最後に頼んだ定期更新の条件（-1: まだ / 0: 取り消し / 1: どの回線でも / 2: Wi-Fi だけ） */
    private var scheduledState = -1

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

    /**
     * 定期の更新を WorkManager に頼む（何度呼んでもよい）。広告ブロックを切っているなら取り消す。
     * 「Wi-Fi のときだけ」の設定は、ここで条件に写す（設定を変えたあと次に呼ばれたときに反映される）。
     */
    fun schedulePeriodic(context: Context) {
        // 画面に戻るたびに呼ばれる。前と同じ条件なら頼み直さない
        val wanted = if (!AppPrefs.ad_block.get()) 0 else if (AppPrefs.abpUpdateWifiOnly.get()) 2 else 1
        if (wanted == scheduledState) return
        scheduledState = wanted
        val manager = WorkManager.getInstance(context.applicationContext)
        if (wanted == 0) {
            manager.cancelUniqueWork(PERIODIC_WORK)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (AppPrefs.abpUpdateWifiOnly.get()) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<AbpUpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        manager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** 次の更新時刻が来ていて、Wi-Fi だけの設定なら Wi-Fi につながっているとき true */
    private fun isDue(context: Context): Boolean {
        // 次の更新時刻がまだ先なら何もしない
        if (AdBlockPref.get(context).abpNextUpdateTime > System.currentTimeMillis()) return false
        if (AppPrefs.abpUpdateWifiOnly.get()) {
            val cm = context.getSystemService<ConnectivityManager>() ?: return false
            if (!cm.isConnectedWifi()) return false
        }
        return true
    }

    internal suspend fun runScheduled(context: Context) {
        if (!AppPrefs.ad_block.get() || !isDue(context)) return
        runUpdateAll(context, false, null)
    }

    private suspend fun runUpdateAll(context: Context, forceUpdate: Boolean, resultReceiver: ResultReceiver?) = lock.withLock {
        var result = false
        var nextUpdateTime = Long.MAX_VALUE
        val now = System.currentTimeMillis()
        // 使っていない一覧は取りに行かない（使い始めたときに AdBlockController が取りに行く）
        database(context).abpDao().getAll().filter { it.enabled }.forEach {
            if (forceUpdate || it.isNeedUpdate()) {
                val localResult = updateInternal(context, it, forceUpdate)
                if (localResult && it.expires > 0) {
                    val nextTime = it.expires * AN_HOUR + now
                    if (nextTime < nextUpdateTime) nextUpdateTime = nextTime
                }
                result = result or localResult
            }
        }

        AdBlockPref.get(context).abpNextUpdateTime = if (nextUpdateTime != Long.MAX_VALUE) {
            nextUpdateTime
        } else {
            System.currentTimeMillis() + A_DAY
        }
        if (result) {
            LocalEventBus.getDefault().notify(BROADCAST_ACTION_UPDATE_AD_BLOCK_DATA)
        }
        resultReceiver?.send(RESULT_CODE_UPDATE_ALL, null)
    }

    /**
     * 一覧を取得して Rust コアへ保存する（照合用の組み立ては AdBlockController.update で行う）。
     * @return 中身が変わったら true
     */
    private suspend fun updateInternal(context: Context, entity: AbpEntity, forceUpdate: Boolean = false): Boolean {
        val core = BiwaCore.get(context)
        val key = entity.adblockKey
        val info = try {
            when {
                entity.url == BUILTIN_FILTER_URL ->
                    core.adblockPutList(key, context.assets.open("adblock/biwa_filter.txt").bufferedReader().use { it.readText() })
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
        database(context).abpDao().update(entity)
        deleteLegacyFiles(context, entity)
        return info.changed
    }

    /** 以前の版（Kotlin の照合）が作っていた変換済みファイルを消す。 */
    private fun deleteLegacyFiles(context: Context, entity: AbpEntity) {
        val dir = context.getFilterDir()
        dir.getAbpBlackListFile(entity).delete()
        dir.getAbpWhiteListFile(entity).delete()
        dir.getAbpWhitePageListFile(entity).delete()
        dir.getAbpElementListFile(entity).delete()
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

/** 定期の更新。期限が来ている一覧だけを取りに行く（来ていなければすぐ終わる） */
class AbpUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            AbpUpdateService.runScheduled(applicationContext)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 思わぬ失敗（データベースなど）。少し置いてやり直す
            android.util.Log.w("AbpUpdateWorker", "scheduled update failed", e)
            Result.retry()
        }
    }
}
