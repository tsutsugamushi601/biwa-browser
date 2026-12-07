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

package jp.hazuki.yuzubrowser.download.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.AndroidEntryPoint
import jp.hazuki.yuzubrowser.core.utility.extensions.resolvePath
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import jp.hazuki.yuzubrowser.core.utility.storage.toDocumentFile
import jp.hazuki.yuzubrowser.download.INTENT_ACTION_CANCEL_DOWNLOAD
import jp.hazuki.yuzubrowser.download.INTENT_ACTION_PAUSE_DOWNLOAD
import jp.hazuki.yuzubrowser.download.INTENT_ACTION_RESTART_DOWNLOAD
import jp.hazuki.yuzubrowser.download.INTENT_ACTION_START_DOWNLOAD
import jp.hazuki.yuzubrowser.download.INTENT_EXTRA_DOWNLOAD_ID
import jp.hazuki.yuzubrowser.download.INTENT_EXTRA_DOWNLOAD_METADATA
import jp.hazuki.yuzubrowser.download.INTENT_EXTRA_DOWNLOAD_REQUEST
import jp.hazuki.yuzubrowser.download.INTENT_EXTRA_DOWNLOAD_ROOT_URI
import jp.hazuki.yuzubrowser.download.NOTIFICATION_CHANNEL_DOWNLOAD_NOTIFY
import jp.hazuki.yuzubrowser.download.NOTIFICATION_CHANNEL_DOWNLOAD_SERVICE
import jp.hazuki.yuzubrowser.download.R
import jp.hazuki.yuzubrowser.download.checkValidRootDir
import jp.hazuki.yuzubrowser.download.core.data.DownloadFile
import jp.hazuki.yuzubrowser.download.core.data.DownloadFileInfo
import jp.hazuki.yuzubrowser.download.core.data.DownloadRequest
import jp.hazuki.yuzubrowser.download.core.data.MetaData
import jp.hazuki.yuzubrowser.download.core.downloader.Downloader
import jp.hazuki.yuzubrowser.download.core.utils.checkFlag
import jp.hazuki.yuzubrowser.download.core.utils.getNotificationString
import jp.hazuki.yuzubrowser.download.core.utils.registerMediaScanner
import jp.hazuki.yuzubrowser.download.createFileOpenIntent
import jp.hazuki.yuzubrowser.download.repository.DownloadsDao
import jp.hazuki.yuzubrowser.download.repository.RoomPartStore
import jp.hazuki.yuzubrowser.download.ui.DownloadListActivity
import jp.hazuki.yuzubrowser.ui.extensions.intentFor
import jp.hazuki.yuzubrowser.ui.widget.longToast
import jp.hazuki.yuzubrowser.ui.widget.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import javax.inject.Inject

/**
 * ダウンロードを受け持つ前面サービス（Android 14 以降は種類 dataSync）。
 *
 * ダウンロード1件が1つの [DownloadTask]（コルーチン）。どれもこのサービスの [scope] の中で動き、
 * サービスが止まるときは一時停止扱いで止めて記録を残す。進み具合は [DownloadTracker] で画面へ伝える。
 */
@AndroidEntryPoint
class DownloadService : Service(), DownloadTracker.Controller {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var handler: Handler
    private lateinit var powerManager: PowerManager
    private lateinit var notificationManager: NotificationManager

    private val tasks = mutableListOf<DownloadTask>()
    private var lastStartId = 0
    private lateinit var serviceNotification: android.app.Notification
    private lateinit var cleanUpJob: Job

    @Volatile
    private var timedOut = false

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var downloadsDao: DownloadsDao

    @Inject
    lateinit var tracker: DownloadTracker

    override fun onCreate() {
        super.onCreate()
        handler = Handler(Looper.getMainLooper())
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        serviceNotification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_DOWNLOAD_SERVICE)
            .setContentTitle(getText(R.string.download_service))
            .setSmallIcon(R.drawable.ic_yuzubrowser_white)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        // 前に動いていたままアプリが止まったダウンロードを「一時停止」に直してから、新しいダウンロードを始める
        cleanUpJob = scope.launch {
            downloadsDao.cleanUp()
            downloadsDao.deleteOrphanParts()
        }

        val filter = IntentFilter(INTENT_ACTION_CANCEL_DOWNLOAD)
        filter.addAction(INTENT_ACTION_PAUSE_DOWNLOAD)

        // Android 14 以降は受け口を外に公開するか明示が必要。通知のボタン（自分のアプリ）からだけ受ける
        ContextCompat.registerReceiver(this, notificationControl, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        tracker.attach(this)
    }

    /**
     * ダウンロードを始めるときだけ前面サービスにする（Android 14 以降は種類の明示が必要）。
     * 枠を使い切った後などで断られたら false。
     */
    private fun startForegroundForDownload(): Boolean {
        if (timedOut) return false
        return try {
            ServiceCompat.startForeground(this, Int.MIN_VALUE, serviceNotification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
            true
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException など
            ErrorReport.printAndWriteLog(e)
            false
        }
    }

    // Android 15 以降、dataSync の前面サービスは1日6時間までで、超えると呼ばれる。
    // 止めないと異常終了になるので、続きから落とせる物は「一時停止」にして止める
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        timedOut = true
        abortAll()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        tracker.detach(this)
        val jobs = abortAll()
        unregisterReceiver(notificationControl)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // 止めたダウンロードが記録を書き終えるのを少しだけ待ってから片付ける
        CoroutineScope(Dispatchers.IO).launch {
            withTimeoutOrNull(SHUTDOWN_GRACE_MILLIS) { jobs.joinAll() }
            scope.cancel()
        }
        super.onDestroy()
    }

    private fun abortAll(): List<Job> = synchronized(tasks) {
        tasks.forEach { it.abort() }
        tasks.mapNotNull { it.job }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || !startForegroundForDownload()) {
            synchronized(tasks) {
                lastStartId = startId
                stopIfIdle()
            }
            return START_NOT_STICKY
        }

        val source = when (intent.action) {
            INTENT_ACTION_START_DOWNLOAD -> {
                val root = IntentCompat.getParcelableExtra(intent, INTENT_EXTRA_DOWNLOAD_ROOT_URI, Uri::class.java)
                val file = IntentCompat.getParcelableExtra(intent, INTENT_EXTRA_DOWNLOAD_REQUEST, DownloadFile::class.java)
                val metadata = IntentCompat.getParcelableExtra(intent, INTENT_EXTRA_DOWNLOAD_METADATA, MetaData::class.java)
                if (root != null && file != null) TaskSource.New(root, file, metadata) else null
            }
            INTENT_ACTION_RESTART_DOWNLOAD -> {
                val id = intent.getLongExtra(INTENT_EXTRA_DOWNLOAD_ID, -1)
                if (id > 0 && !isRunning(id)) TaskSource.Resume(id) else null
            }
            else -> null
        }

        // 開始の番号を記録してから一覧に足すまでを1回のロックで行う。
        // 間に別のダウンロードが終わると、空の一覧を見てサービスを止めてしまうため
        synchronized(tasks) {
            lastStartId = startId
            if (source == null) {
                stopIfIdle()
            } else {
                val task = DownloadTask(source)
                tasks += task
                task.job = scope.launch { task.run() }
            }
        }
        return START_NOT_STICKY
    }

    private fun isRunning(id: Long) = synchronized(tasks) { tasks.any { it.id == id } }

    private fun finishTask(task: DownloadTask) {
        synchronized(tasks) {
            tasks.remove(task)
        }
        stopIfIdle()
    }

    private fun stopIfIdle() {
        synchronized(tasks) {
            if (tasks.isEmpty()) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                // 後から届いた開始の頼みがあれば、そちらを優先して止めない
                stopSelf(lastStartId)
            }
        }
    }

    override fun cancel(id: Long) {
        synchronized(tasks) { tasks.firstOrNull { it.id == id } }?.cancel()
    }

    override fun pause(id: Long) {
        synchronized(tasks) { tasks.firstOrNull { it.id == id } }?.pause()
    }

    private val notificationControl = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent == null) return

            val id = intent.getLongExtra(INTENT_EXTRA_DOWNLOAD_ID, -1)
            if (id >= 0) {
                when (intent.action) {
                    INTENT_ACTION_CANCEL_DOWNLOAD -> cancel(id)
                    INTENT_ACTION_PAUSE_DOWNLOAD -> pause(id)
                }
            }
        }
    }

    private sealed interface TaskSource {
        class New(val root: Uri, val file: DownloadFile, val metadata: MetaData?) : TaskSource
        class Resume(val id: Long) : TaskSource
    }

    private inner class DownloadTask(private val source: TaskSource) : Downloader.DownloadListener {
        var job: Job? = null

        @Volatile
        private var info: DownloadFileInfo? = null

        @Volatile
        private var downloader: Downloader? = null

        /** 準備中に押された一時停止・取り消し */
        private var pendingStop: Downloader.StopRequest? = null

        private var scopedStorage = false

        /** このダウンロードのために作った MediaStore の作りかけのファイル（途中で失敗したら消す） */
        private var createdItem: Uri? = null

        private val notification = NotificationCompat.Builder(this@DownloadService, NOTIFICATION_CHANNEL_DOWNLOAD_NOTIFY)
            // 進み具合は毎秒書き換えるので、音や振動は最初の1回だけにする
            .setOnlyAlertOnce(true)
        private val bigTextStyle = NotificationCompat.BigTextStyle()
        private var isActionAdded = false

        val id: Long
            get() = when (source) {
                is TaskSource.Resume -> source.id
                is TaskSource.New -> info?.id ?: 0
            }

        fun cancel() = stop(Downloader.StopRequest.CANCEL)

        fun pause() = stop(Downloader.StopRequest.PAUSE)

        fun abort() = stop(Downloader.StopRequest.ABORT)

        @Synchronized
        private fun stop(request: Downloader.StopRequest) {
            pendingStop = request.stronger(pendingStop)
            downloader?.let { request.applyTo(it) }
        }

        @Synchronized
        private fun attachDownloader(downloader: Downloader) {
            this.downloader = downloader
            pendingStop?.applyTo(downloader)
        }

        suspend fun run() {
            val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Biwa:download").apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MILLIS)
            }
            try {
                cleanUpJob.join()
                execute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ErrorReport.printAndWriteLog(e)
                createdItem?.let { deleteMediaStoreItem(it) }
                info?.let {
                    it.state = DownloadFileInfo.STATE_UNKNOWN_ERROR
                    if (it.id > 0) downloadsDao.update(it)
                    tracker.publish(it)
                }
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                finishTask(this)
            }
        }

        private suspend fun execute() {
            val request: DownloadRequest
            val info = when (source) {
                is TaskSource.New -> {
                    request = source.file.request
                    val root = source.root.toDocumentFile(this@DownloadService)
                    DownloadFileInfo(source.root, source.file, source.metadata
                        ?: MetaData(this@DownloadService, okHttpClient, root, source.file.url, source.file.request, source.file.name))
                }
                is TaskSource.Resume -> {
                    request = DownloadRequest(null, null, null)
                    // 一覧から消した後に、古い通知の「再開」が押された
                    downloadsDao[source.id] ?: return notificationManager.cancel(source.id.toInt())
                }
            }
            this.info = info

            var discardProgress = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaStoreItem(info.root)) {
                // 既定の「ダウンロード」フォルダで一時停止した物：作りかけのファイルの続きに書く
                scopedStorage = true
                if (!reuseMediaStoreItem(info.root)) {
                    // Android が作りかけのファイルを消していた（1週間ほうっておいたなど）：最初から
                    info.root = insertMediaStoreItem(info) ?: return failedCheckFolder(info, R.string.failed)
                    createdItem = info.root
                    discardProgress = true
                }
            } else if (checkValidRootDir(info.root)) {
                val root = info.root.toDocumentFile(this@DownloadService)
                if (!root.exists()) return failedCheckFolder(info, R.string.download_failed_root_not_exists)
                if (!root.canWrite()) return failedCheckFolder(info, R.string.download_failed_root_not_writable)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                scopedStorage = true
                info.root = insertMediaStoreItem(info) ?: return failedCheckFolder(info, R.string.failed)
                createdItem = info.root
            }
            request.isScopedStorageMode = scopedStorage

            if (info.id == 0L) {
                info.id = downloadsDao.insert(info)
            } else {
                info.state = DownloadFileInfo.STATE_DOWNLOADING
                downloadsDao.update(info)
            }
            tracker.publish(info)

            val store = RoomPartStore(downloadsDao, info.id)
            if (discardProgress) store.clear()

            val downloader = Downloader.getDownloader(this@DownloadService, okHttpClient, info, request, store)
            downloader.downloadListener = this
            attachDownloader(downloader)

            downloader.download()
            // ここから先の後始末（消す・残す）はダウンロードの側で済んでいる
            createdItem = null
        }

        override fun onStartDownload(info: DownloadFileInfo) {
            downloadsDao.update(info)
            notification.run {
                setSmallIcon(android.R.drawable.stat_sys_download)
                setOngoing(false)
                setContentTitle(info.name)
                setWhen(info.startTime)
                setProgress(0, 0, true)
                setContentIntent(listIntent())
                notificationManager.notify(info.id.toInt(), build())
            }
            tracker.publish(info)
        }

        override fun onFileDownloaded(info: DownloadFileInfo, downloadedFile: DocumentFile) {
            if (info.size < 0) {
                info.size = info.currentSize
            }
            downloadsDao.update(info)

            if (scopedStorage) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                // Workaround for samsung device in Android 11
                try {
                    contentResolver.update(info.root, values, null, null)
                } catch (e: IllegalStateException) {
                    if (Build.MANUFACTURER != "samsung") throw e
                }
            } else {
                info.root.toDocumentFile(this@DownloadService).findFile(info.name)?.uri?.resolvePath(this@DownloadService)
                    ?.let { registerMediaScanner(it) }
            }

            NotificationCompat.Builder(this@DownloadService, NOTIFICATION_CHANNEL_DOWNLOAD_NOTIFY).run {
                setOngoing(false)
                setContentTitle(info.name)
                setWhen(System.currentTimeMillis())
                setProgress(0, 0, false)
                setAutoCancel(true)
                setContentText(getText(R.string.download_success))
                setSmallIcon(android.R.drawable.stat_sys_download_done)
                setContentIntent(PendingIntent.getActivity(applicationContext, 0, info.createFileOpenIntent(this@DownloadService, downloadedFile), PendingIntent.FLAG_IMMUTABLE))
                notificationManager.notify(info.id.toInt(), build())
            }
            tracker.publish(info)
        }

        override fun onFileDownloadFailed(info: DownloadFileInfo, cause: String?) {
            val resumable = info.checkFlag(DownloadFileInfo.STATE_PAUSED)
            if (scopedStorage && !resumable) deleteMediaStoreItem(info.root)

            downloadsDao.update(info)
            if (cause != null) {
                handler.post { longToast(cause) }
                Logger.d("download error", cause)
            }
            if (resumable) {
                notifyPaused(info, R.string.download_fail)
            } else {
                notifyResult(info, getText(R.string.download_fail), android.R.drawable.stat_sys_warning)
            }
            tracker.publish(info)
        }

        override fun onFileDownloadAbort(info: DownloadFileInfo) {
            downloadsDao.update(info)
            if (info.checkFlag(DownloadFileInfo.STATE_PAUSED)) {
                notifyPaused(info, R.string.download_paused)
            } else {
                notificationManager.cancel(info.id.toInt())
            }
            tracker.publish(info)
        }

        override fun onFileDownloading(info: DownloadFileInfo, progress: Long) {
            notification.run {
                setAction(info)
                if (info.size <= 0) {
                    setProgress(0, 0, true)
                } else {
                    setProgress(1000, (progress * 1000 / info.size).toInt(), false)
                }
                setStyle(bigTextStyle.bigText(info.getNotificationString(applicationContext)))
                notificationManager.notify(info.id.toInt(), build())
            }
            tracker.publish(info)
        }

        /** 一時停止中の通知（「再開」ボタン付き） */
        private fun notifyPaused(info: DownloadFileInfo, @StringRes text: Int) {
            NotificationCompat.Builder(this@DownloadService, NOTIFICATION_CHANNEL_DOWNLOAD_NOTIFY).run {
                setOngoing(false)
                setContentTitle(info.name)
                setWhen(System.currentTimeMillis())
                setAutoCancel(true)
                setContentText(getText(text))
                setSmallIcon(R.drawable.ic_pause_white_24dp)
                setContentIntent(listIntent())

                val resume = Intent(this@DownloadService, DownloadService::class.java).apply {
                    action = INTENT_ACTION_RESTART_DOWNLOAD
                    putExtra(INTENT_EXTRA_DOWNLOAD_ID, info.id)
                }
                addAction(R.drawable.ic_start_white_24dp, getText(R.string.resume_download),
                    PendingIntent.getService(this@DownloadService, info.id.toInt(), resume, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                notificationManager.notify(info.id.toInt(), build())
            }
        }

        private fun notifyResult(info: DownloadFileInfo, text: CharSequence, icon: Int) {
            NotificationCompat.Builder(this@DownloadService, NOTIFICATION_CHANNEL_DOWNLOAD_NOTIFY).run {
                setOngoing(false)
                setContentTitle(info.name)
                setWhen(System.currentTimeMillis())
                setProgress(0, 0, false)
                setAutoCancel(true)
                setContentText(text)
                setSmallIcon(icon)
                setContentIntent(listIntent())
                notificationManager.notify(info.id.toInt(), build())
            }
        }

        private fun listIntent() =
            PendingIntent.getActivity(applicationContext, 0, intentFor<DownloadListActivity>(), PendingIntent.FLAG_IMMUTABLE)

        private fun setAction(info: DownloadFileInfo) {
            if (!isActionAdded) {
                isActionAdded = true
                notification.run {
                    if (info.resumable) {
                        val pause = Intent(INTENT_ACTION_PAUSE_DOWNLOAD).setPackage(packageName).apply { putExtra(INTENT_EXTRA_DOWNLOAD_ID, info.id) }
                        addAction(R.drawable.ic_pause_white_24dp, getText(R.string.pause_download),
                            PendingIntent.getBroadcast(this@DownloadService, info.id.toInt(), pause, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    }

                    val cancel = Intent(INTENT_ACTION_CANCEL_DOWNLOAD).setPackage(packageName).apply { putExtra(INTENT_EXTRA_DOWNLOAD_ID, info.id) }
                    addAction(R.drawable.ic_cancel_white_24dp, getText(android.R.string.cancel),
                        PendingIntent.getBroadcast(this@DownloadService, info.id.toInt(), cancel, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                }
            }
        }

        private fun failedCheckFolder(info: DownloadFileInfo, @StringRes message: Int) {
            info.state = DownloadFileInfo.STATE_UNKNOWN_ERROR
            downloadsDao.updateWithEmptyRoot(info)
            handler.post { toast(message) }
            notifyResult(info, getText(message), android.R.drawable.stat_sys_warning)
            tracker.publish(info)
        }
    }

    /** 既定の「ダウンロード」フォルダに作った作りかけのファイルか */
    private fun isMediaStoreItem(uri: Uri) = uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY

    /** 作りかけのファイルがまだあるか確かめ、あれば「作りかけ」の印を付け直す（Android が消すまでの期限を延ばす） */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun reuseMediaStoreItem(uri: Uri): Boolean {
        val exists = try {
            contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        } catch (e: RuntimeException) {
            false
        }
        if (!exists) return false
        try {
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }, null, null)
        } catch (e: RuntimeException) {
            ErrorReport.printAndWriteLog(e)
        }
        return true
    }

    private fun deleteMediaStoreItem(uri: Uri) {
        try {
            contentResolver.delete(uri, null, null)
        } catch (e: RuntimeException) {
            ErrorReport.printAndWriteLog(e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insertMediaStoreItem(info: DownloadFileInfo): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, info.name)
            put(MediaStore.Downloads.MIME_TYPE, info.mimeType)
            put(MediaStore.Downloads.IS_PENDING, 1)
            put(MediaStore.Downloads.IS_DOWNLOAD, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return try {
            contentResolver.insert(collection, values)
        } catch (e: RuntimeException) {
            ErrorReport.printAndWriteLog(e)
            null
        }
    }

    companion object {
        /** 前面サービス dataSync の1日の上限と同じ */
        private const val WAKELOCK_TIMEOUT_MILLIS = 6L * 60 * 60 * 1000
        private const val SHUTDOWN_GRACE_MILLIS = 5_000L
    }
}
