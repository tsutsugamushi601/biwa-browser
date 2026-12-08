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

package jp.hazuki.yuzubrowser.download.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

/** 保存した動画をアプリの中のプレーヤー（[VideoPlayerActivity]）で開くかどうかと、その開き方 */
object VideoPlayer {
    private val EXTENSIONS = setOf("mp4", "m4v", "webm", "mkv", "3gp", "mov", "ts", "ogv")

    fun isVideo(mimeType: String?, name: String): Boolean =
        mimeType?.startsWith("video/", ignoreCase = true) == true ||
            name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /** 設定が入っていて動画なら、アプリの中で開く Intent。そうでなければ null */
    fun intentFor(context: Context, uri: Uri, name: String, mimeType: String?): Intent? {
        if (!AppPrefs.video_player.get() || !isVideo(mimeType, name)) return null
        return Intent(context, VideoPlayerActivity::class.java)
            .setDataAndType(uri, mimeType)
            .putExtra(VideoPlayerActivity.EXTRA_NAME, name)
            .putExtra(VideoPlayerActivity.EXTRA_MIME, mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** ダウンロード済みのファイルを開く。動画でない・設定が切ってあるなら何もしない。開いたら true */
    fun openDownloaded(context: Context, uri: Uri, name: String, mimeType: String?): Boolean {
        val intent = intentFor(context, uri, name, mimeType) ?: return false
        context.startActivity(intent)
        return true
    }
}
