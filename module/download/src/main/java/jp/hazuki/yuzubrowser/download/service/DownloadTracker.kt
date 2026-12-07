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

package jp.hazuki.yuzubrowser.download.service

import jp.hazuki.yuzubrowser.download.core.data.DownloadFileInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ダウンロードの進み具合を画面へ伝え、画面からの一時停止・取り消しをサービスへ渡す。
 * 同じアプリの中だけで使うので、以前の Messenger（別のアプリと話すための仕組み）の代わりにこれを使う。
 */
@Singleton
class DownloadTracker @Inject constructor() {
    private val _downloads = MutableStateFlow<Map<Long, DownloadFileInfo>>(emptyMap())

    /** このアプリが動いている間に動いた（動いている）ダウンロードの最新の状態。キーは記録の id。 */
    val downloads: StateFlow<Map<Long, DownloadFileInfo>> = _downloads.asStateFlow()

    @Volatile
    private var controller: Controller? = null

    fun pause(id: Long) {
        controller?.pause(id)
    }

    fun cancel(id: Long) {
        controller?.cancel(id)
    }

    internal fun attach(controller: Controller) {
        this.controller = controller
    }

    internal fun detach(controller: Controller) {
        if (this.controller === controller) this.controller = null
    }

    /** [info] は別のスレッドで書き換わり続けるので、写しを渡す */
    internal fun publish(info: DownloadFileInfo) {
        if (info.id <= 0) return
        val snapshot = info.copy().also {
            it.currentSize = info.currentSize
            it.transferSpeed = info.transferSpeed
        }
        _downloads.update { it + (snapshot.id to snapshot) }
    }

    internal interface Controller {
        fun pause(id: Long)

        fun cancel(id: Long)
    }
}
