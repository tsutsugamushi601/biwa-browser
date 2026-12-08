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

package jp.hazuki.yuzubrowser.legacy.tab.manager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.view.View
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import jp.hazuki.yuzubrowser.core.utility.utils.ArrayUtils
import jp.hazuki.yuzubrowser.core.utility.utils.FileUtils
import jp.hazuki.yuzubrowser.core.utility.utils.IOUtils
import jp.hazuki.yuzubrowser.core.utility.utils.ImageUtils
import okio.buffer
import okio.sink
import okio.source
import jp.hazuki.yuzubrowser.webview.WebViewFactory
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class TabStorage(context: Context, private val webViewFactory: WebViewFactory) {

    private val tabPath: File = context.getDir("tabs", Context.MODE_PRIVATE)
    private val mTabIndexDataList: MutableList<TabIndexData> = loadIndexJson(File(tabPath, FILE_TAB_INDEX))
    private var listener: OnWebViewCreatedListener? = null

    /**
     * 通信の判定（WebView の通信用のスレッド）から読むための写し。一覧を変えるのは UI スレッドだけなので、
     * 変えるたびに作り直す。元の一覧を別のスレッドから読むと、タブを閉じた瞬間に番号がずれて落ちる（実機テストで発見）。
     */
    @Volatile
    private var snapshot: List<TabIndexData> = ArrayList(mTabIndexDataList)

    private fun changed() {
        snapshot = ArrayList(mTabIndexDataList)
    }

    /** どのスレッドから呼んでもよい。id のタブが無ければ null */
    fun findIndexData(id: Long): TabIndexData? = snapshot.firstOrNull { it.id == id }

    fun addIndexData(data: TabIndexData) {
        mTabIndexDataList.add(data)
        changed()
    }

    fun addIndexData(index: Int, data: TabIndexData) {
        mTabIndexDataList.add(index, data)
        changed()
    }

    fun getIndexData(index: Int): TabIndexData {
        return mTabIndexDataList[index]
    }

    fun indexOf(id: Long): Int {
        for (i in mTabIndexDataList.indices)
            if (mTabIndexDataList[i].id == id)
                return i
        return -1
    }

    fun size(): Int {
        return mTabIndexDataList.size
    }

    fun removeAndDelete(index: Int): TabIndexData {
        val data = mTabIndexDataList.removeAt(index)
        changed()
        saveIndexData()
        deleteWebView(data)
        return data
    }

    fun clearExceptPinnedTab(listener: OnClearExceptPinnedTabListener) {
        var index = 0
        val itr = mTabIndexDataList.iterator()
        while (itr.hasNext()) {
            val data = itr.next()
            if (!data.isPinning) {
                itr.remove()
                deleteWebView(data)
                // 消した時点の番号を知らせる。消したら後ろのタブが詰まるので、番号は進めない
                listener.onRemove(index, data.id)
            } else {
                index++
            }
        }
        changed()
        saveIndexData()
    }

    fun interface OnClearExceptPinnedTabListener {
        fun onRemove(index: Int, id: Long)
    }

    fun move(from: Int, to: Int) {
        ArrayUtils.move(mTabIndexDataList, from, to)
        changed()
    }

    fun swap(i: Int, j: Int) {
        Collections.swap(mTabIndexDataList, i, j)
        changed()
    }

    internal fun remove(index: Int): TabIndexData {
        return mTabIndexDataList.removeAt(index).also { changed() }
    }

    internal fun add(index: Int, tabIndexData: TabIndexData) {
        mTabIndexDataList.add(index, tabIndexData)
        changed()
    }

    val tabIndexDataList: List<TabIndexData>
        get() = ArrayList(mTabIndexDataList)

    fun searchParentTabNo(id: Long): Int {
        for (i in mTabIndexDataList.indices) {
            if (mTabIndexDataList[i].id == id) {
                return i
            }
        }
        return -1
    }

    fun saveIndexData() {
        saveIndexJson(File(tabPath, FILE_TAB_INDEX), mTabIndexDataList)
        saveThumbnails()
    }

    fun loadWebView(provider: WebViewProvider, data: TabIndexData?, tabView: View): MainTabData? {
        if (data == null) return null
        val bundle = loadBundle(File(tabPath, data.id.toString()))
        val webView = provider.makeWebView(webViewFactory.getMode(bundle))
        webView.identityId = data.id
        val tab = data.getMainTabData(webView, tabView)
        listener?.onWebViewCreated(tab)
        val fallbackUrl = bundle.getString(KEY_FALLBACK_URL)
        if (bundle.isEmpty || fallbackUrl != null) {
            // 状態が無い・大きすぎて URL だけ残したとき: 開き直す
            val url = fallbackUrl ?: data.url
            if (!url.isNullOrEmpty()) webView.loadUrl(url)
        } else {
            webView.restoreState(bundle)
        }
        return tab
    }

    /** saveIndex = false when the caller writes the index once itself after saving several tabs. */
    fun saveWebView(tabData: MainTabData, saveIndex: Boolean = true): TabIndexData {
        val data = tabData.tabIndexData
        if (saveIndex) saveIndexData()
        val bundle = Bundle()
        tabData.mWebView.saveStateLimited(bundle, MAX_WEBVIEW_STATE_BYTES)
        saveBundle(File(tabPath, data.id.toString()), bundle, data.url)
        return data
    }

    /**
     * サムネイルはタブ一覧に出すときに、裏のスレッドで1枚ずつ読む（起動時に全タブ分を読むと、
     * タブが多いほど起動が重くなり、見ない分までメモリに置くことになる）。UI スレッドから呼ぶ。
     * 読めたら UI スレッドで onLoaded を呼ぶ。無い・読めないときは何も呼ばない。
     */
    fun loadThumbnail(data: TabIndexData, onLoaded: (Bitmap) -> Unit) {
        if (data.thumbnail != null) return
        // 読んでいる途中にまた頼まれたら（一覧の行が使い回されて戻ってきた）、読み終わりに一緒に知らせる
        thumbnailWaiters[data.id]?.let {
            it.add(onLoaded)
            return
        }
        if (data.isThumbnailRequested) return
        data.isThumbnailRequested = true
        val waiters = mutableListOf(onLoaded)
        thumbnailWaiters[data.id] = waiters
        thumbnailLoader.execute {
            val image = getThumbnail(data.id)
            val bitmap = if (image == null) null else try {
                BitmapFactory.decodeByteArray(image, 0, image.size)
            } catch (e: OutOfMemoryError) {
                null
            }
            mainHandler.post {
                thumbnailWaiters.remove(data.id)
                // 読んでいる間に新しく撮ったサムネイルがあれば、そちらを残す
                if (bitmap != null && data.thumbnail == null) {
                    data.thumbnail = bitmap
                    waiters.forEach { it(bitmap) }
                }
            }
        }
    }

    /** 読んでいる途中のサムネイルと、読み終わりを待っている先（メインスレッドだけで触る） */
    private val thumbnailWaiters = HashMap<Long, MutableList<(Bitmap) -> Unit>>()

    private fun saveThumbnails() {
        for (data in mTabIndexDataList) {
            if (data.isThumbnailUpdated) {
                val image = ImageUtils.bmp2byteArray(data.thumbnail, Bitmap.CompressFormat.JPEG, 75)
                if (image != null)
                    saveThumbnail(data.id, image)
                data.isThumbnailUpdated = false
            }
        }
    }

    private fun saveThumbnail(id: Long, image: ByteArray) {
        try {
            FileOutputStream(File(tabPath, id.toString() + FILE_TAB_THUMBNAIL_SUFFIX)).use { stream ->
                stream.write(image)
            }
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
        }
    }

    private fun getThumbnail(id: Long): ByteArray? {
        val file = File(tabPath, id.toString() + FILE_TAB_THUMBNAIL_SUFFIX)
        if (!file.exists()) return null
        try {
            FileInputStream(file).use { inputStream ->
                BufferedInputStream(inputStream).use { input ->
                    return IOUtils.readByte(input)
                }
            }
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
        }
        return null
    }

    private fun deleteWebView(data: TabIndexData) {
        val id = data.id.toString()
        File(tabPath, id).delete()
        File(tabPath, id + FILE_TAB_THUMBNAIL_SUFFIX).delete()
    }

    private fun loadBundle(file: File): Bundle {
        if (file.exists()) {
            try {
                BufferedInputStream(FileInputStream(file)).use { input ->
                    val b = IOUtils.readByte(input)
                    val parcel = Parcel.obtain()
                    try {
                        parcel.unmarshall(b, 0, b.size)
                        parcel.setDataPosition(0)
                        val bundle = parcel.readBundle(Bundle::class.java.classLoader)
                        return bundle ?: Bundle()
                    } finally {
                        parcel.recycle()
                    }
                }
            } catch (e: IOException) {
                // 壊れた・別の版のファイル（BadParcelableException なども）は無視して URL から開き直す
                ErrorReport.printAndWriteLog(e)
            } catch (e: RuntimeException) {
                ErrorReport.printAndWriteLog(e)
            }
        }
        return Bundle()
    }

    internal fun saveBundle(id: Long, bundle: Bundle?) {
        saveBundle(File(tabPath, id.toString()), bundle, null)
    }

    /**
     * 一時ファイルに書いてから名前を変える（途中で落ちても壊れたファイルを残さない）。
     * 大きすぎる状態（すばやく戻る機能で多くのページを持つときなど）は、URL だけにして保存する。
     */
    private fun saveBundle(file: File, bundle: Bundle?, url: String?) {
        var bytes = marshall(bundle)
        if (bytes.size > MAX_STATE_FILE_BYTES) {
            val fallback = Bundle()
            if (url != null) fallback.putString(KEY_FALLBACK_URL, url)
            bytes = marshall(fallback)
        }
        val tmp = File(file.path + ".tmp")
        try {
            BufferedOutputStream(FileOutputStream(tmp)).use { os ->
                os.write(bytes)
            }
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
            tmp.delete()
            return
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) tmp.delete()
        }
    }

    fun clear() {
        FileUtils.deleteDirectoryContents(tabPath)
    }

    fun setOnWebViewCreatedListener(listener: OnWebViewCreatedListener?) {
        this.listener = listener
    }

    private fun loadIndexJson(file: File): MutableList<TabIndexData> {
        val tabIndexDataList = ArrayList<TabIndexData>()

        try {
            JsonReader.of(file.source().buffer()).use { reader ->
                // 配列の処理
                if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        // 各オブジェクトの処理
                        if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                            reader.beginObject()
                            val tabIndexData = TabIndexData()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    JSON_NAME_ID -> tabIndexData.id = reader.nextLong()
                                    JSON_NAME_URL -> if (reader.peek() == JsonReader.Token.NULL) {
                                        reader.nextNull<Unit>()
                                    } else {
                                        tabIndexData.url = reader.nextString()
                                    }
                                    JSON_NAME_TITLE -> if (reader.peek() == JsonReader.Token.NULL) {
                                        reader.nextNull<Unit>()
                                    } else {
                                        tabIndexData.title = reader.nextString()
                                    }
                                    JSON_NAME_TAB_TYPE -> tabIndexData.tabType = reader.nextInt()
                                    JSON_NAME_PARENT -> tabIndexData.parent = reader.nextLong()
                                    JSON_NAME_NAV_LOCK -> tabIndexData.isNavLock = reader.nextBoolean()
                                    JSON_NAME_PINNING -> tabIndexData.isPinning = reader.nextBoolean()
                                    else -> reader.skipValue()
                                }
                            }
                            tabIndexDataList.add(tabIndexData)
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    reader.endArray()
                }
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }

        return tabIndexDataList
    }

    private fun saveIndexJson(file: File, tabIndexDataList: List<TabIndexData>) {
        try {
            JsonWriter.of(file.sink().buffer()).use { writer ->
                writer.beginArray()
                for (data in tabIndexDataList) {
                    writer.beginObject()
                    writer.name(JSON_NAME_ID)
                    writer.value(data.id)
                    writer.name(JSON_NAME_URL)
                    writer.value(data.url)
                    writer.name(JSON_NAME_TITLE)
                    writer.value(data.title)
                    writer.name(JSON_NAME_TAB_TYPE)
                    writer.value(data.tabType.toLong())
                    writer.name(JSON_NAME_PARENT)
                    writer.value(data.parent)
                    writer.name(JSON_NAME_NAV_LOCK)
                    writer.value(data.isNavLock)
                    writer.name(JSON_NAME_PINNING)
                    writer.value(data.isPinning)
                    writer.endObject()
                }
                writer.endArray()
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    fun loadCurrentTab(): Int {
        var tab = 0
        try {
            JsonReader.of(File(tabPath, FILE_TAB_CURRENT).source().buffer()).use { reader ->
                if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            JSON_NAME_CURRENT_TAB -> tab = reader.nextInt()
                        }
                    }
                    reader.endObject()
                }
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return tab
    }

    fun saveCurrentTab(currentTab: Int) {
        try {
            JsonWriter.of(File(tabPath, FILE_TAB_CURRENT).sink().buffer()).use { writer ->
                writer.beginObject()
                writer.name(JSON_NAME_CURRENT_TAB)
                writer.value(currentTab.toLong())
                writer.endObject()
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    companion object {
        /** サムネイルを読む裏のスレッド（画面を作り直しても増えないよう、アプリで1本） */
        private val thumbnailLoader: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "tab-thumbnail").apply { isDaemon = true }
        }
        private val mainHandler = Handler(Looper.getMainLooper())

        private const val FILE_TAB_INDEX = "index"
        private const val FILE_TAB_CURRENT = "current"
        private const val FILE_TAB_THUMBNAIL_SUFFIX = "_thumb"

        /** 1つのタブの WebView の状態の上限。超える分は古い履歴から捨てる（WebViewCompat.saveState）。 */
        private const val MAX_WEBVIEW_STATE_BYTES = 512 * 1024

        /** 保存ファイル1つの上限。超えたら URL だけ残す。 */
        private const val MAX_STATE_FILE_BYTES = 2 * 1024 * 1024
        private const val KEY_FALLBACK_URL = "biwa.tab.fallback_url"

        private const val JSON_NAME_ID = "id"
        private const val JSON_NAME_URL = "url"
        private const val JSON_NAME_TITLE = "title"
        private const val JSON_NAME_TAB_TYPE = "type"
        private const val JSON_NAME_PARENT = "parent"
        private const val JSON_NAME_NAV_LOCK = "nav"
        private const val JSON_NAME_PINNING = "pin"

        private const val JSON_NAME_CURRENT_TAB = "current"

        private fun marshall(bundle: Bundle?): ByteArray {
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(bundle)
                return parcel.marshall()
            } finally {
                parcel.recycle()
            }
        }
    }
}
