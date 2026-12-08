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

package jp.hazuki.yuzubrowser.history.repository

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.text.TextUtils
import jp.hazuki.yuzubrowser.ui.settings.AppPrefs

class BrowserHistoryManager private constructor(context: Context?) {

    private val mOpenHelper = MyOpenHelper(context)

    /** Deletes history past the limits in the settings. BrowserHistoryAsyncManager runs it off the UI thread. */
    fun trimBySettings() {
        trim(AppPrefs.history_max_day.get(), AppPrefs.history_max_count.get())
    }

    fun add(url: String?) {
        if (!checkUrl(url)) return

        val db = mOpenHelper.writableDatabase
        val c = db.query(TABLE_NAME, arrayOf(COLUMN_ID), "$COLUMN_URL = ?", arrayOf(url), null, null, null, "1")
        if (c.moveToFirst()) {
            val values = ContentValues()
            values.put(COLUMN_TIME, System.currentTimeMillis())
            db.update(TABLE_NAME, values, COLUMN_ID + " = " + c.getLong(0), null)
        } else {
            val values = ContentValues()
            values.put(COLUMN_URL, url)
            values.put(COLUMN_TIME, System.currentTimeMillis())
            db.insert(TABLE_NAME, null, values)
        }
        c.close()
    }

    fun update(url: String?, title: String?) {
        if (!checkUrl(url)) return

        val db = mOpenHelper.writableDatabase
        val values = ContentValues()
        values.put(COLUMN_TITLE, title)
        db.update(TABLE_NAME, values, "$COLUMN_URL = ?", arrayOf(url))
    }

    fun delete(url: String?) {
        val db = mOpenHelper.writableDatabase
        db.delete(TABLE_NAME, "$COLUMN_URL = ?", arrayOf(url))
    }

    fun deleteWithSearch(query: String) {
        val escaped = escapeLike(query)
        val db = mOpenHelper.writableDatabase
        db.delete(TABLE_NAME, LIKE_TITLE_OR_URL, arrayOf(escaped, escaped))
    }

    fun deleteAll() {
        val db = mOpenHelper.writableDatabase
        db.delete(TABLE_NAME, null, null)
    }

    /** 時刻 [fromMillis] 以降に見たページを消す。消した件数を返す */
    fun deleteSince(fromMillis: Long): Int {
        val db = mOpenHelper.writableDatabase
        return db.delete(TABLE_NAME, "$COLUMN_TIME >= ?", arrayOf(fromMillis.toString()))
    }

    fun getHistoryArray(limit: Int): Array<String> {
        val db = mOpenHelper.readableDatabase
        val histories = ArrayList<String>()
        val c = db.query(TABLE_NAME, arrayOf(COLUMN_URL), null, null, null, null, "$COLUMN_TIME DESC", limit.toString())
        if (c.moveToFirst()) {
            val urlIndex = c.getColumnIndex(COLUMN_URL)
            do {
                histories.add(c.getString(urlIndex))
            } while (c.moveToNext())
        }
        c.close()
        return histories.toTypedArray()
    }

    fun getList(offset: Int, limit: Int): ArrayList<BrowserHistoryModel> {
        val db = mOpenHelper.readableDatabase
        val histories = ArrayList<BrowserHistoryModel>()
        val c = db.query(TABLE_NAME, null, null, null, null, null, "$COLUMN_TIME DESC", "$offset, $limit")
        if (c.count > 0) {
            while (c.moveToNext()) {
                histories.add(BrowserHistoryModel(
                    c.getLong(COLUMN_ID_INDEX),
                    c.getString(COLUMN_TITLE_INDEX),
                    c.getString(COLUMN_URL_INDEX),
                    c.getLong(COLUMN_TIME_INDEX)))
            }
        }
        c.close()
        return histories
    }

    fun search(query: String?, offset: Int, limit: Int): ArrayList<BrowserHistoryModel> {
        val escaped = escapeLike(query!!)
        val db = mOpenHelper.readableDatabase
        val histories = ArrayList<BrowserHistoryModel>()
        val c = db.query(TABLE_NAME, null,
            LIKE_TITLE_OR_URL,
            arrayOf(escaped, escaped), null, null, "$COLUMN_TIME DESC", "$offset, $limit")
        while (c.moveToNext()) {
            histories.add(BrowserHistoryModel(
                c.getLong(COLUMN_ID_INDEX),
                c.getString(COLUMN_TITLE_INDEX),
                c.getString(COLUMN_URL_INDEX),
                c.getLong(COLUMN_TIME_INDEX)))
        }
        c.close()
        return histories
    }

    /** Escapes LIKE wildcards with '$' (the escape character itself too). */
    private fun escapeLike(query: String): String =
        query.replace("$", "$$").replace("%", "$%").replace("_", "\$_")

    fun trim(maxDay: Int, maxCount: Int) {
        if (maxDay == 0 && maxCount == 0) return

        val db = mOpenHelper.writableDatabase
        if (maxDay != 0)
            db.delete(TABLE_NAME, COLUMN_TIME + " < " + (System.currentTimeMillis() - maxDay * 24L * 60 * 60 * 1000), null)
        if (maxCount != 0)
            db.execSQL("DELETE FROM " + TABLE_NAME +
                " WHERE " + COLUMN_ID + " IN" +
                " (SELECT " + COLUMN_ID + " FROM " + TABLE_NAME +
                " ORDER BY " + COLUMN_TIME + " DESC" +
                " LIMIT -1 OFFSET " + maxCount + ")")
    }

    private class MyOpenHelper(context: Context?) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

        override fun onCreate(db: SQLiteDatabase) {
            db.beginTransaction()
            try {
                db.execSQL("CREATE TABLE " + TABLE_NAME + " (" +
                    COLUMN_ID + " INTEGER PRIMARY KEY" +
                    ", " + COLUMN_URL + " TEXT NOT NULL" +
                    ", " + COLUMN_TITLE + " TEXT" +
                    ", " + COLUMN_TIME + " INTEGER DEFAULT (datetime('now','localtime'))" +
                    ")")
                db.execSQL("CREATE UNIQUE INDEX url_index_1 ON $TABLE_NAME($COLUMN_URL)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            when (oldVersion) {
                1 -> Unit
                2 -> {
                    db.beginTransaction()
                    try {
                        db.execSQL("ALTER TABLE " + TABLE_NAME + " RENAME TO " + TABLE_NAME + "_old;")
                        db.execSQL("CREATE TABLE " + TABLE_NAME + " (" +
                            COLUMN_ID + " INTEGER PRIMARY KEY" +
                            ", " + COLUMN_URL + " TEXT NOT NULL" +
                            ", " + COLUMN_TITLE + " TEXT" +
                            ", " + COLUMN_TIME + " INTEGER DEFAULT (datetime('now','localtime'))" +
                            ")")
                        db.execSQL("INSERT INTO " + TABLE_NAME + "(" +
                            COLUMN_ID + ", " + COLUMN_URL + ", " + COLUMN_TITLE + ", " + COLUMN_TIME + ") SELECT " +
                            COLUMN_ID + ", " + COLUMN_URL + ", " + COLUMN_TITLE + ", " + COLUMN_TIME + " FROM " + TABLE_NAME + "_old;")
                        db.execSQL("DROP TABLE " + TABLE_NAME + "_old;")
                        db.execSQL("CREATE UNIQUE INDEX url_index_1 ON $TABLE_NAME($COLUMN_URL)")
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                else -> {
                    db.execSQL("DROP TABLE IF EXISTS $TABLE_NAME")
                    onCreate(db)
                }
            }
        }
    }

    companion object {
        private const val DB_NAME = "webhistory1.db"
        private const val DB_VERSION = 3
        private const val TABLE_NAME = "main_table1"

        /** Both LIKE clauses need their own ESCAPE; it does not carry over across OR. */
        private const val LIKE_TITLE_OR_URL =
            "title LIKE '%' || ? || '%' ESCAPE '$' OR url LIKE '%' || ? || '%' ESCAPE '$'"

        const val COLUMN_ID = "_id"
        const val COLUMN_URL = "url"
        const val COLUMN_TITLE = "title"
        const val COLUMN_TIME = "time"

        const val COLUMN_ID_INDEX = 0
        const val COLUMN_URL_INDEX = 1
        const val COLUMN_TITLE_INDEX = 2
        const val COLUMN_TIME_INDEX = 3

        private var browserHistoryManager: BrowserHistoryManager? = null

        @JvmStatic
        fun getInstance(context: Context?): BrowserHistoryManager {
            return browserHistoryManager ?: BrowserHistoryManager(context).also { browserHistoryManager = it }
        }

        private fun checkUrl(url: String?): Boolean {
            return !TextUtils.isEmpty(url) && !url!!.regionMatches(0, "about:", 0, 6, ignoreCase = true) &&
                !url.regionMatches(0, "biwa:", 0, 5, ignoreCase = true) &&
                !url.regionMatches(0, "data:", 0, 5, ignoreCase = true)
        }
    }
}
