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

package jp.hazuki.yuzubrowser.adblock.repository.original

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.IOException

class AdBlockManager internal constructor(private val context: Context) {

    private val mOpenHelper = MyOpenHelper(context)
    private val appContext = context.applicationContext

    init {
        if (!context.getDatabasePath(DB_NAME).exists()) {
            initList(appContext)
        }
    }

    private fun update(table: String, adBlock: AdBlock): Boolean {
        val result = if (adBlock.id > -1) {
            updateInternal(table, adBlock)
        } else {
            insert(table, adBlock)
        }
        updateListTime(table)
        return result
    }

    private fun insert(table: String, adBlock: AdBlock): Boolean {
        val db = mOpenHelper.writableDatabase
        val values = ContentValues()
        values.put(COLUMN_MATCH, adBlock.match)
        values.put(COLUMN_ENABLE, if (adBlock.isEnable) 1 else 0)
        return try {
            val id = db.insert(table, null, values)
            adBlock.id = id.toInt()
            true
        } catch (e: SQLiteConstraintException) {
            false
        }

    }

    private fun updateInternal(table: String, adBlock: AdBlock): Boolean {
        val db = mOpenHelper.writableDatabase
        val values = ContentValues()
        values.put(COLUMN_MATCH, adBlock.match)
        values.put(COLUMN_ENABLE, if (adBlock.isEnable) 1 else 0)
        return try {
            db.update(table, values, "$COLUMN_ID = ?", arrayOf(Integer.toString(adBlock.id)))
            true
        } catch (e: SQLiteConstraintException) {
            false
        }

    }

    private fun delete(table: String, id: Int) {
        val db = mOpenHelper.writableDatabase
        db.delete(table, "$COLUMN_ID = ?", arrayOf(Integer.toString(id)))
        updateListTime(table)
    }

    private fun addAll(table: String, adBlocks: List<AdBlock>) {
        val db = mOpenHelper.writableDatabase
        db.beginTransaction()
        try {
            for (adBlock in adBlocks) {
                val values = ContentValues()
                values.put(COLUMN_MATCH, adBlock.match)
                values.put(COLUMN_ENABLE, if (adBlock.isEnable) 1 else 0)
                try {
                    db.insert(table, null, values)
                } catch (e: SQLiteConstraintException) {
                    e.printStackTrace()
                }

            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        updateListTime(table)
    }

    private fun getAllItems(table: String): ArrayList<AdBlock> {
        val db = mOpenHelper.readableDatabase
        db.query(table, null, null, null, null, null, null).use { c ->
            val id = c.getColumnIndex(COLUMN_ID)
            val match = c.getColumnIndex(COLUMN_MATCH)
            val enable = c.getColumnIndex(COLUMN_ENABLE)
            val adBlocks = ArrayList<AdBlock>()
            while (c.moveToNext()) {
                adBlocks.add(AdBlock(c.getInt(id), c.getString(match), c.getInt(enable) != 0))
            }
            return adBlocks
        }
    }

    private fun getEnableItems(table: String): ArrayList<AdBlock> {
        val db = mOpenHelper.readableDatabase
        db.query(table, null, "$COLUMN_ENABLE = 1", null, null, null, null).use { c ->
            val id = c.getColumnIndex(COLUMN_ID)
            val match = c.getColumnIndex(COLUMN_MATCH)
            val enable = c.getColumnIndex(COLUMN_ENABLE)
            val adBlocks = ArrayList<AdBlock>()
            while (c.moveToNext()) {
                adBlocks.add(AdBlock(c.getInt(id), c.getString(match), c.getInt(enable) != 0))
            }
            return adBlocks
        }
    }

    private fun deleteAll(table: String) {
        val db = mOpenHelper.writableDatabase
        db.delete(table, null, null)
    }

    private fun updateListTime(table: String) {
        val db = mOpenHelper.writableDatabase
        val values = ContentValues()
        values.put(INFO_COLUMN_LAST_TIME, System.currentTimeMillis())
        db.update(INFO_TABLE_NAME, values, "$INFO_COLUMN_NAME = ?", arrayOf(table))
    }

    private fun initList(context: Context) {
        for ((asset, table) in listOf("adblock/whitelist.txt" to ALLOW_TABLE_NAME, "adblock/whitepagelist.txt" to ALLOW_PAGE_TABLE_NAME)) {
            try {
                val text = context.assets.open(asset).use { it.reader().readText() }
                addAll(table, AdBlock.decode(text, false))
            } catch (e: IOException) {
                e.printStackTrace()
            }
        }
    }

    class AdBlockItemProvider constructor(context: Context, private val table: String) {

        private val manager: AdBlockManager = AdBlockManager(context)

        val allItems: ArrayList<AdBlock>
            get() = manager.getAllItems(table)

        val enableItems: ArrayList<AdBlock>
            get() = manager.getEnableItems(table)

        fun update(adBlock: AdBlock): Boolean = manager.update(table, adBlock)

        fun delete(id: Int) {
            manager.delete(table, id)
        }

        fun addAll(adBlocks: List<AdBlock>) {
            manager.addAll(table, adBlocks)
        }

        fun deleteAll() {
            manager.deleteAll(table)
        }
    }

    private class MyOpenHelper private constructor(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

        override fun onCreate(db: SQLiteDatabase) {
            db.beginTransaction()
            try {
                db.execSQL("CREATE TABLE " + INFO_TABLE_NAME + " (" +
                    COLUMN_ID + " INTEGER PRIMARY KEY" +
                    ", " + INFO_COLUMN_NAME + " TEXT NOT NULL" +
                    ", " + INFO_COLUMN_LAST_TIME + " INTEGER DEFAULT 0" +
                    ")")
                db.execSQL("CREATE TABLE " + DENY_TABLE_NAME + " (" +
                    COLUMN_ID + " INTEGER PRIMARY KEY" +
                    ", " + COLUMN_MATCH + " TEXT NOT NULL UNIQUE" +
                    ", " + COLUMN_ENABLE + " INTEGER DEFAULT 0" +
                    ")")
                db.execSQL("CREATE TABLE " + ALLOW_TABLE_NAME + " (" +
                    COLUMN_ID + " INTEGER PRIMARY KEY" +
                    ", " + COLUMN_MATCH + " TEXT NOT NULL UNIQUE" +
                    ", " + COLUMN_ENABLE + " INTEGER DEFAULT 0" +
                    ")")
                db.execSQL("CREATE TABLE " + ALLOW_PAGE_TABLE_NAME + " (" +
                    COLUMN_ID + " INTEGER PRIMARY KEY" +
                    ", " + COLUMN_MATCH + " TEXT NOT NULL UNIQUE" +
                    ", " + COLUMN_ENABLE + " INTEGER DEFAULT 0" +
                    ")")

                // init info table
                val values = ContentValues()
                values.put(INFO_COLUMN_LAST_TIME, System.currentTimeMillis())

                values.put(INFO_COLUMN_NAME, DENY_TABLE_NAME)
                db.insert(INFO_TABLE_NAME, null, values)

                values.put(INFO_COLUMN_NAME, ALLOW_TABLE_NAME)
                db.insert(INFO_TABLE_NAME, null, values)

                values.put(INFO_COLUMN_NAME, ALLOW_PAGE_TABLE_NAME)
                db.insert(INFO_TABLE_NAME, null, values)

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // 利用者が足した許可・拒否の一覧は消さずに、変えたい所だけ直す
            if (oldVersion < 2) {
                // 最初から入っていた許可リストの google-analytics.com を外し、計測の送信を止める（2026-12-07 決定）
                db.delete(ALLOW_TABLE_NAME, "$COLUMN_MATCH = ?", arrayOf("google-analytics.com"))
            }
            if (oldVersion < 4) {
                // 「facebook を含む通信はすべて通す」を外し、Facebook ピクセル（追跡）を内蔵フィルタで止める（2026-12-09 決定）。
                // ログイン（facebook.com のページ）と SDK（sdk.js）は内蔵フィルタが止めないので、これまでどおり使える
                db.delete(ALLOW_TABLE_NAME, "$COLUMN_MATCH = ?", arrayOf("c facebook"))  // 一覧の1行のまま入っている
            }
            if (oldVersion < 5) {
                // 同じく「twitter を含む通信はすべて通す」を外し、X の広告・追跡（ads-twitter.com など）を止める（2026-12-09 決定）。
                // 埋め込みのポスト（platform.twitter.com）と動画（video.twimg.com）は内蔵フィルタが止めない
                db.delete(ALLOW_TABLE_NAME, "$COLUMN_MATCH = ?", arrayOf("c twitter"))
            }
        }

        companion object {
            private var instance: MyOpenHelper? = null

            operator fun invoke(context: Context): MyOpenHelper {
                if (instance == null)
                    instance = MyOpenHelper(context)
                return instance!!
            }
        }
    }

    companion object {
        private const val DB_NAME = "adblock.db"
        private const val DB_VERSION = 5

        internal const val DENY_TABLE_NAME = "black"
        internal const val ALLOW_TABLE_NAME = "white"
        internal const val ALLOW_PAGE_TABLE_NAME = "white_page"

        const val TYPE_DENY_TABLE = 1
        const val TYPE_ALLOW_TABLE = 2
        const val TYPE_ALLOW_PAGE_TABLE = 3

        private const val INFO_TABLE_NAME = "info"

        private const val COLUMN_ID = "_id"
        private const val COLUMN_MATCH = "match"
        private const val COLUMN_ENABLE = "enable"

        private const val INFO_COLUMN_NAME = "name"
        private const val INFO_COLUMN_LAST_TIME = "time"

        @JvmStatic
        fun getProvider(context: Context, type: Int): AdBlockItemProvider = when (type) {
            TYPE_DENY_TABLE -> AdBlockItemProvider(context, DENY_TABLE_NAME)
            TYPE_ALLOW_TABLE -> AdBlockItemProvider(context, ALLOW_TABLE_NAME)
            TYPE_ALLOW_PAGE_TABLE -> AdBlockItemProvider(context, ALLOW_PAGE_TABLE_NAME)
            else -> throw IllegalArgumentException("unknown type")
        }
    }
}
