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

package jp.hazuki.yuzubrowser.legacy.backup

import android.content.Context
import java.io.File

class BackupManager(context: Context) {
    val root: File = File(context.applicationInfo.dataDir)

    val backUpFiles: List<File>
        get() {
            val search = Search(root)
            return search.getBackupFiles()
        }

    fun cleanFiles() {
        clean(root)
    }

    private fun clean(file: File) {
        if (!file.exists()) return

        if (file.isDirectory) {
            for (child in file.listFiles()!!) {
                if (isBackUpFolder(child)) {
                    clean(child)
                }
            }
        } else {
            if (isBackupFile(file)) {
                file.delete()
            }
        }
    }

    private fun isBackUpFolder(folder: File): Boolean {
        return when (folder.name) {
            "cache", "code_cache", "no_backup", "lib", "app_webview", "app_textures", "app_public_html", "app_appcache", "app_tabs", "app_favicon", "instant-run" -> false
            else -> true
        }
    }

    private fun isBackupFile(file: File): Boolean {
        val name = file.name
        if (name.endsWith(".db-journal") || name.endsWith(".db-shm") || name.endsWith(".db-wal")) {
            return false
        }
        return when (file.name) {
            "WebViewChromiumPrefs.xml", "permission.xml", "last_url_2.dat", "webhistory1.db", "searchsuggest.db", "downloadinfolist1.db", "speeddial1.db", "download.db" -> false
            // 秘密の保管庫（SecretVault）。鍵は端末の Keystore にあり、写しても他の端末では開けない。復元で上書きさせない
            "biwa_vault_keyset.xml", "biwa_secrets.preferences_pb" -> false
            else -> true
        }
    }

    /**
     * 復元で書いてよい場所か。バックアップに入れない物（秘密の保管庫・WebView のデータ・キャッシュなど）は、
     * 細工したバックアップからも書かせない。[file] は root の中であること（呼ぶ側で確かめる）。
     */
    fun isRestorable(file: File): Boolean {
        // "biwa_vault_keyset.xml/." のような名前で除外をすり抜けないよう、正規の形にしてから見る
        val canonical = file.canonicalFile
        if (!isBackupFile(canonical)) return false
        val rootCanonical = root.canonicalFile
        var dir = canonical.parentFile
        while (dir != null && dir.canonicalFile != rootCanonical) {
            if (!isBackUpFolder(dir)) return false
            dir = dir.parentFile
        }
        return true
    }

    private inner class Search(root: File) {
        private val files: MutableList<File> = ArrayList()

        init {
            searchFile(root)
        }

        fun getBackupFiles(): List<File> {
            return files
        }

        private fun searchFile(file: File) {
            if (!file.exists()) return

            if (file.isDirectory) {
                for (child in file.listFiles()!!) {
                    if (isBackUpFolder(child))
                        searchFile(child)
                }
            } else {
                if (isBackupFile(file)) {
                    files.add(file)
                }
            }
        }
    }
}
