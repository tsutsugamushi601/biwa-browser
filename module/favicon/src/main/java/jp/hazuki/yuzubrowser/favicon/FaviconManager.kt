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

package jp.hazuki.yuzubrowser.favicon

import android.content.Context
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import jp.hazuki.yuzubrowser.core.android.utils.calcImageHash
import jp.hazuki.yuzubrowser.core.cache.DiskLruCache
import jp.hazuki.yuzubrowser.core.utility.hash.formatHashString
import jp.hazuki.yuzubrowser.core.utility.hash.parseHashString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.*
import java.util.concurrent.Executors

class FaviconManager(context: Context) : FaviconCache.OnIconCacheOverFlowListener, DiskLruCache.OnTrimCacheListener {

    private val diskCache = DiskLruCache.open(context.getDir(CACHE_FOLDER, Context.MODE_PRIVATE), 1, 1, DISK_CACHE_SIZE.toLong())
    private val diskCacheIndex = FaviconCacheIndex(context.applicationContext, CACHE_FOLDER)
    private val ramCache = FaviconCache(RAM_CACHE_SIZE, this)
    private val ramCacheIndex: MutableMap<String, Long> = HashMap()
    private val diskReader = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        diskCache.setOnTrimCacheListener(this)
    }

    operator fun set(url: String, icon: Bitmap?) {
        if (icon == null || TextUtils.isEmpty(url)) return

        val normalizedUrl = getNormalUrl(url)

        val vec = icon.calcImageHash()
        val hash = formatHashString(vec)
        // ramCache is an access-ordered map (even get() changes it): touch it only under the lock.
        val isNew = synchronized(ramCacheIndex) {
            if (ramCache.containsKey(vec)) {
                false
            } else {
                ramCache[vec] = icon
                true
            }
        }
        if (isNew) addToDiskCache(hash, icon)

        diskCacheIndex.add(normalizedUrl, vec)

        synchronized(ramCacheIndex) {
            ramCacheIndex.put(normalizedUrl, vec)
        }
    }

    operator fun get(url: String): Bitmap? {
        if (TextUtils.isEmpty(url)) return null

        val normalizedUrl = getNormalUrl(url)

        synchronized(ramCacheIndex) {
            val icon = ramCacheIndex[normalizedUrl]
            if (icon != null) {
                return ramCache[icon]
            }
        }

        val result = diskCacheIndex[normalizedUrl]
        if (result.exists) {
            val icon = getFromDiskCache(formatHashString(result.hash))
            if (icon != null) {
                synchronized(ramCacheIndex) {
                    ramCache[result.hash] = icon
                    ramCacheIndex.put(normalizedUrl, result.hash)
                }
            } else {
                try {
                    diskCacheIndex.remove(result.hash)
                } catch (e: SQLiteException) {
                    e.printStackTrace()
                }

            }
            return icon
        }

        return null
    }

    /** Memory only: never reads the disk, so it is cheap enough for binding list rows. */
    fun getCached(url: String): Bitmap? {
        if (TextUtils.isEmpty(url)) return null
        val normalizedUrl = getNormalUrl(url)
        synchronized(ramCacheIndex) {
            val icon = ramCacheIndex[normalizedUrl] ?: return null
            return ramCache[icon]
        }
    }

    /**
     * Reads the icon from the disk cache on a background thread and calls [callback] on the
     * main thread (with null when there is none). Lists use this so scrolling never waits on
     * SQLite or PNG decoding.
     */
    fun loadAsync(url: String, callback: (Bitmap?) -> Unit) {
        if (TextUtils.isEmpty(url)) {
            callback(null)
            return
        }
        val normalizedUrl = getNormalUrl(url)
        diskReader.execute {
            var hash = 0L
            val icon = try {
                val result = diskCacheIndex[normalizedUrl]
                hash = result.hash
                if (result.exists) getFromDiskCache(formatHashString(result.hash)) else null
            } catch (e: SQLiteException) {
                null
            } catch (e: IllegalStateException) {
                null // the cache was closed meanwhile
            }
            mainHandler.post {
                if (icon != null) {
                    synchronized(ramCacheIndex) {
                        ramCache[hash] = icon
                        ramCacheIndex[normalizedUrl] = hash
                    }
                }
                callback(icon)
            }
        }
    }

    fun getFaviconBytes(url: String): ByteArray? {
        if (TextUtils.isEmpty(url)) return null

        val normalizedUrl = getNormalUrl(url)

        synchronized(ramCacheIndex) {
            val icon = ramCacheIndex[normalizedUrl]
            if (icon != null) {
                val os = ByteArrayOutputStream()
                ramCache[icon]!!.compress(Bitmap.CompressFormat.PNG, 100, os)
                return os.toByteArray()
            }
        }

        val result = diskCacheIndex[normalizedUrl]
        return if (result.exists) {
            getFromDiskCacheBytes(formatHashString(result.hash))
        } else null

    }

    fun save() {
        try {
            diskCache.flush()
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    fun clear() {
        diskCacheIndex.clear()
        diskCache.clear()
        synchronized(ramCacheIndex) {
            ramCacheIndex.clear()
            ramCache.clear()
        }
    }

    fun destroy() {
        synchronized(ramCacheIndex) {
            ramCache.clear()
            ramCacheIndex.clear()
        }
        try {
            diskCache.close()
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    private fun getNormalUrl(url: String): String {
        var resolveUrl = url
        var index = resolveUrl.indexOf('?')
        if (index > -1) {
            resolveUrl = resolveUrl.substring(0, index)
        }
        index = resolveUrl.indexOf('#')
        if (index > -1) {
            resolveUrl = resolveUrl.substring(0, index)
        }
        return resolveUrl
    }

    private fun addToDiskCache(key: String, bitmap: Bitmap) {
        synchronized(diskCache) {
            var out: OutputStream? = null
            try {
                val snapshot = diskCache.get(key)
                if (snapshot == null) {
                    val editor = diskCache.edit(key)
                    if (editor != null) {
                        out = editor.newOutputStream(DISK_CACHE_INDEX)
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        editor.commit()
                        out!!.close()
                    }
                } else {
                    snapshot.getInputStream(DISK_CACHE_INDEX).close()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                try {
                    out?.close()
                } catch (e: IOException) {
                    e.printStackTrace()
                }

            }
        }
    }

    private fun getFromDiskCache(key: String): Bitmap? {
        synchronized(diskCache) {
            try {
                val snapshot = diskCache.get(key)
                if (snapshot != null) {
                    snapshot.getInputStream(DISK_CACHE_INDEX)?.use {
                        return BitmapFactory.decodeStream(it)
                    }
                }
            } catch (e: IOException) {
                e.printStackTrace()
            }
            return null
        }
    }

    private fun getFromDiskCacheBytes(key: String): ByteArray? {

        synchronized(diskCache) {
            try {
                val snapshot = diskCache.get(key)
                if (snapshot != null) {
                    snapshot.getInputStream(DISK_CACHE_INDEX)?.use {
                        return it.readBytes()
                    }
                }
            } catch (e: IOException) {
                e.printStackTrace()
            }
        }
        return null
    }

    override fun onCacheOverflow(hash: Long) {
        synchronized(ramCacheIndex) {
            val iterator = ramCacheIndex.entries.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                if (hash == item.value) {
                    iterator.remove()
                }
            }
        }
    }

    override fun onTrim(key: String) {
        diskCacheIndex.remove(parseHashString(key))
    }

    companion object {

        private const val DISK_CACHE_SIZE = 10 * 1024 * 1024
        private const val RAM_CACHE_SIZE = 1024 * 1024
        private const val CACHE_FOLDER = "favicon"
        private const val DISK_CACHE_INDEX = 0
    }
}
