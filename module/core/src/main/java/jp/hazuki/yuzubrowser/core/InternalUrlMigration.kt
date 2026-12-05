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

package jp.hazuki.yuzubrowser.core

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * 元の Yuzu Browser の内部アドレス「yuzu:」を「biwa:」に移す。
 * 設定・データベース・JSON などの文字のファイルに残った yuzu: を、起動時に1回だけ書き換える。
 * WebView のタブ状態（バイナリ）は書き換えず、開いたときに WebClient が biwa: で読み直す。
 * バックアップから戻したときは [requestRerun] でもう1回走らせる。
 */
object InternalUrlMigration {

    private const val TAG = "InternalUrlMigration"
    private const val STATE_PREF = "biwa_internal_url_migration"
    private const val KEY_DONE = "done_version"
    private const val VERSION = 1
    private const val SPEED_DIAL_CACHE_DIR = "speeddial"

    /** これより大きいファイルは設定やタブの一覧ではないので見ない */
    private const val MAX_TEXT_FILE_SIZE = 4L * 1024 * 1024

    /** WebView・キャッシュ画像・広告フィルタ（大きなバイナリ）など、yuzu: の入った文字のファイルが無い場所 */
    private val SKIP_DIRS = setOf("app_webview", "app_appcache", "app_textures", "app_favicon", "app_adblock_filter")

    private val SKIP_TABLES = setOf("android_metadata", "room_master_table")

    private val JSON_STRING_PREFIX = Regex("\"(?i:yuzu):")

    fun runIfNeeded(context: Context) {
        val state = context.getSharedPreferences(STATE_PREF, Context.MODE_PRIVATE)
        if (state.getInt(KEY_DONE, 0) >= VERSION) return
        val start = System.currentTimeMillis()

        runStep("preferences") { migratePreferences(context) }
        runStep("databases") { migrateDatabases(context) }
        runStep("files") { migrateTextFiles(context) }
        // スピードダイヤルの HTML の作り置き（yuzu: のリンク入り）は消せば次に開くとき作り直される
        runStep("cache") { File(context.cacheDir, SPEED_DIAL_CACHE_DIR).deleteRecursively() }

        state.edit().putInt(KEY_DONE, VERSION).commit()
        Log.i(TAG, "migrated in ${System.currentTimeMillis() - start} ms")
    }

    /** 次の起動でもう1回書き換える（古いバックアップを戻したとき用） */
    fun requestRerun(context: Context) {
        context.getSharedPreferences(STATE_PREF, Context.MODE_PRIVATE).edit().remove(KEY_DONE).commit()
    }

    private inline fun runStep(name: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // 1か所失敗しても起動は止めない。残った yuzu: は読み込み時に biwa: へ直る
            Log.w(TAG, "migration step failed: $name", e)
        }
    }

    private fun migratePreferences(context: Context) {
        val dir = File(context.applicationInfo.dataDir, "shared_prefs")
        val names = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.map { it.name.removeSuffix(".xml") }
            ?.filter { it != STATE_PREF }
            ?: return

        for (name in names) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            var changed = false
            for ((key, value) in prefs.all) {
                when (value) {
                    is String -> {
                        val newValue = value.toCurrentInternalUrl()
                        if (newValue != value) {
                            editor.putString(key, newValue)
                            changed = true
                        }
                    }
                    is Set<*> -> {
                        val strings = value.filterIsInstance<String>()
                        if (strings.size == value.size) {
                            val newSet = strings.mapTo(LinkedHashSet()) { it.toCurrentInternalUrl() }
                            if (newSet != value) {
                                editor.putStringSet(key, newSet)
                                changed = true
                            }
                        }
                    }
                }
            }
            if (changed) editor.commit()
        }
    }

    private fun migrateDatabases(context: Context) {
        for (name in context.databaseList()) {
            if (name.endsWith("-journal") || name.endsWith("-wal") || name.endsWith("-shm")) continue
            val path = context.getDatabasePath(name)
            if (!path.isFile) continue
            try {
                SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    migrateDatabase(db)
                }
            } catch (e: Exception) {
                Log.w(TAG, "database migration failed: $name", e)
            }
        }
    }

    private fun migrateDatabase(db: SQLiteDatabase) {
        val tables = mutableListOf<String>()
        val virtualTables = mutableListOf<String>()
        db.rawQuery("SELECT name, sql FROM sqlite_master WHERE type = 'table'", null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val sql = c.getString(1) ?: ""
                if (sql.trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true)) {
                    virtualTables += name
                } else {
                    tables += name
                }
            }
        }
        val targets = tables.filter { table ->
            !table.startsWith("sqlite_") &&
                table !in SKIP_TABLES &&
                // 全文検索の表が持つ影の表（xxx_content など）は直接書き換えない
                virtualTables.none { table.startsWith(it + "_") }
        }
        if (targets.isEmpty()) return

        db.beginTransaction()
        try {
            for (table in targets) {
                for (column in textColumns(db, table)) {
                    // 同じアドレスが biwa: で既にあり、重複を禁じた列のときは古い方をそのまま残す
                    db.execSQL(
                        "UPDATE OR IGNORE ${quote(table)} SET ${quote(column)} = 'biwa:' || substr(${quote(column)}, 6) " +
                            "WHERE ${quote(column)} LIKE 'yuzu:%'"
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun textColumns(db: SQLiteDatabase, table: String): List<String> {
        val columns = mutableListOf<String>()
        db.rawQuery("PRAGMA table_info(${quote(table)})", null).use { c ->
            val nameIndex = c.getColumnIndexOrThrow("name")
            val typeIndex = c.getColumnIndexOrThrow("type")
            while (c.moveToNext()) {
                val type = (c.getString(typeIndex) ?: "").uppercase()
                if (type.isEmpty() || "TEXT" in type || "CHAR" in type || "CLOB" in type) {
                    columns += c.getString(nameIndex)
                }
            }
        }
        return columns
    }

    private fun quote(identifier: String) = "\"" + identifier.replace("\"", "\"\"") + "\""

    private fun migrateTextFiles(context: Context) {
        val roots = mutableListOf(context.filesDir)
        File(context.applicationInfo.dataDir).listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("app_") && it.name !in SKIP_DIRS }
            ?.let { roots += it }

        for (root in roots) {
            root.walkTopDown()
                .filter { it.isFile && it.length() in 1..MAX_TEXT_FILE_SIZE }
                .forEach { file ->
                    try {
                        migrateTextFile(file)
                    } catch (e: Exception) {
                        Log.w(TAG, "file migration failed: ${file.name}", e)
                    }
                }
        }
    }

    private fun migrateTextFile(file: File) {
        val bytes = file.readBytes()
        // 0 のバイトがあるのは文字のファイルではない（タブの WebView 状態など）
        if (bytes.any { it == 0.toByte() }) return
        val text = decodeUtf8(bytes) ?: return
        if (!JSON_STRING_PREFIX.containsMatchIn(text)) return

        val newText = JSON_STRING_PREFIX.replace(text, "\"biwa:")
        val tmp = File(file.parentFile, file.name + ".biwa-migration")
        tmp.writeText(newText, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            Log.w(TAG, "could not replace ${file.name}")
        }
    }

    private fun decodeUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
}
