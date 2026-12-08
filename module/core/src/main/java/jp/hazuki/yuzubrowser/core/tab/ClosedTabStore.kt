/*
 * Copyright (C) 2026 Biwa Browser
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

package jp.hazuki.yuzubrowser.core.tab

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * 閉じたタブの控え。新しい順に [MAX_ENTRIES] 個まで持ち、アプリを閉じても残す。
 *
 * 一覧（URL・題名・閉じた時刻）は `closed_tabs/index.json`、戻る履歴つきの状態は `closed_tabs/<id>` に置く。
 * プライベートモード中に閉じたタブはファイルに書かず、このアプリを閉じるまでの間だけ持つ。
 * 一覧はすべて UI スレッドで触る。ファイルへの書き込みだけを裏の1本のスレッドで順に行う。
 */
class ClosedTabStore private constructor(context: Context) {

    class Entry(
        val id: Long,
        val url: String,
        val title: String?,
        val tabType: Int,
        val closedAt: Long,
        /** ファイルに書かない（プライベートモード中に閉じた）物 */
        val memoryOnly: Boolean,
    )

    private val dir = context.getDir("closed_tabs", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "closed-tabs").apply { isDaemon = true } }
    private var loaded = false
    private val entries = ArrayList<Entry>()

    /** このアプリを開いている間に閉じたタブの状態（ファイルから読み直さずに済むように） */
    private val states = HashMap<Long, Bundle>()

    val list: List<Entry>
        get() {
            ensureLoaded()
            return ArrayList(entries)
        }

    val isEmpty: Boolean
        get() {
            ensureLoaded()
            return entries.isEmpty()
        }

    fun push(state: Bundle, url: String?, title: String?, tabType: Int, privateMode: Boolean) {
        ensureLoaded()
        val id = nextId()
        val entry = Entry(id, url.orEmpty(), title, tabType, System.currentTimeMillis(), privateMode)
        entries.add(0, entry)
        states[id] = state
        trimMemory()
        val dropped = if (entries.size > MAX_ENTRIES) entries.subList(MAX_ENTRIES, entries.size).toList() else emptyList()
        dropped.forEach { remove(it) }
        if (!privateMode) {
            val bytes = marshall(state)
            val snapshot = persistedSnapshot()
            io.execute {
                if (bytes.size <= MAX_STATE_BYTES) writeAtomically(File(dir, id.toString()), bytes)
                writeIndex(snapshot)
            }
        } else if (dropped.any { !it.memoryOnly }) {
            saveIndexLater()
        }
    }

    /** 新しい方から1つ取り出す。無ければ null */
    fun pollNewest(): Pair<Entry, Bundle?>? {
        ensureLoaded()
        val entry = entries.firstOrNull() ?: return null
        return entry to take(entry)
    }

    /** id のタブを取り出す（一覧から消える）。状態が読めないときは Bundle が null で、URL から開き直す */
    fun take(id: Long): Pair<Entry, Bundle?>? {
        ensureLoaded()
        val entry = entries.firstOrNull { it.id == id } ?: return null
        return entry to take(entry)
    }

    /** いちばん新しい1件を、開かずに捨てる（タブ一覧で閉じたのを「元に戻す」で取り消したとき） */
    fun dropNewest() {
        ensureLoaded()
        entries.firstOrNull()?.let {
            remove(it)
            if (!it.memoryOnly) saveIndexLater()
        }
    }

    /** 時刻 [fromMillis] 以降に閉じた物を消す（履歴を期間で消したとき） */
    fun removeSince(fromMillis: Long) {
        ensureLoaded()
        val targets = entries.filter { it.closedAt >= fromMillis }
        if (targets.isEmpty()) return
        targets.forEach { remove(it) }
        if (targets.any { !it.memoryOnly }) saveIndexLater()
    }

    /** プライベートモードを抜けたとき。その間に閉じたタブは、ふつうのモードの一覧に出さない */
    fun clearMemoryOnly() {
        ensureLoaded()
        entries.filter { it.memoryOnly }.forEach { remove(it) }
    }

    fun clear() {
        ensureLoaded()
        entries.clear()
        states.clear()
        io.execute {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun take(entry: Entry): Bundle? {
        val state = states[entry.id] ?: if (entry.memoryOnly) null else readState(File(dir, entry.id.toString()))
        remove(entry)
        if (!entry.memoryOnly) saveIndexLater()
        return state
    }

    private fun remove(entry: Entry) {
        entries.remove(entry)
        states.remove(entry.id)
        if (!entry.memoryOnly) {
            val file = File(dir, entry.id.toString())
            io.execute { file.delete() }
        }
    }

    /** 状態は大きいので、メモリには新しい方の [MAX_STATES_IN_MEMORY] 個だけ置く（残りはファイルから読む） */
    private fun trimMemory() {
        if (states.size <= MAX_STATES_IN_MEMORY) return
        entries.drop(MAX_STATES_IN_MEMORY).forEach { if (!it.memoryOnly) states.remove(it.id) }
    }

    private fun nextId(): Long {
        var id = System.currentTimeMillis()
        while (entries.any { it.id == id }) id++
        return id
    }

    private fun persistedSnapshot(): List<Entry> = entries.filter { !it.memoryOnly }

    private fun saveIndexLater() {
        val snapshot = persistedSnapshot()
        io.execute { writeIndex(snapshot) }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val file = File(dir, FILE_INDEX)
        if (!file.exists()) return
        try {
            val array = JSONArray(file.readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                entries.add(Entry(
                    o.getLong(KEY_ID),
                    o.optString(KEY_URL),
                    if (o.has(KEY_TITLE)) o.getString(KEY_TITLE) else null,
                    o.optInt(KEY_TYPE),
                    o.optLong(KEY_TIME),
                    false,
                ))
            }
        } catch (e: Exception) {
            // 壊れた一覧は捨てる（閉じたタブの控えが無くなるだけ）
            ErrorReport.printAndWriteLog(e)
            entries.clear()
        }
    }

    private fun writeIndex(snapshot: List<Entry>) {
        val array = JSONArray()
        snapshot.forEach {
            array.put(JSONObject().apply {
                put(KEY_ID, it.id)
                put(KEY_URL, it.url)
                if (it.title != null) put(KEY_TITLE, it.title)
                put(KEY_TYPE, it.tabType)
                put(KEY_TIME, it.closedAt)
            })
        }
        writeAtomically(File(dir, FILE_INDEX), array.toString().toByteArray())
        // 一覧に無い状態ファイル（書きかけで落ちた物など）を片付ける
        val ids = snapshot.mapTo(HashSet()) { it.id.toString() }
        dir.listFiles()?.forEach {
            if (it.name != FILE_INDEX && it.name !in ids) it.delete()
        }
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val tmp = File(file.path + ".tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) tmp.delete()
            }
        } catch (e: Exception) {
            ErrorReport.printAndWriteLog(e)
            tmp.delete()
        }
    }

    private fun readState(file: File): Bundle? {
        if (!file.exists()) return null
        return try {
            val bytes = file.readBytes()
            val parcel = Parcel.obtain()
            try {
                parcel.unmarshall(bytes, 0, bytes.size)
                parcel.setDataPosition(0)
                parcel.readBundle(Bundle::class.java.classLoader)
            } finally {
                parcel.recycle()
            }
        } catch (e: Exception) {
            // 別の版の WebView が書いた物などは読めないことがある。そのときは URL から開き直す
            ErrorReport.printAndWriteLog(e)
            null
        }
    }

    private fun marshall(bundle: Bundle): ByteArray {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(bundle)
            return parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    companion object {
        const val MAX_ENTRIES = 25
        private const val MAX_STATES_IN_MEMORY = 10
        private const val MAX_STATE_BYTES = 512 * 1024
        private const val FILE_INDEX = "index.json"
        private const val KEY_ID = "id"
        private const val KEY_URL = "url"
        private const val KEY_TITLE = "title"
        private const val KEY_TYPE = "type"
        private const val KEY_TIME = "time"

        @Volatile
        private var instance: ClosedTabStore? = null

        @JvmStatic
        fun get(context: Context): ClosedTabStore =
            instance ?: synchronized(this) {
                instance ?: ClosedTabStore(context.applicationContext).also { instance = it }
            }
    }
}
