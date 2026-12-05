/*
 * Copyright (C) 2017 Hazuki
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

package jp.hazuki.yuzubrowser.legacy.utils.image

import android.graphics.Bitmap
import android.text.TextUtils
import android.util.LruCache

class ImageCache(cacheSize: Int) {
    private val imageCache: LruCache<Int, Bitmap> = ImageLruCache(cacheSize)

    fun getBitmap(url: String?): Bitmap? {
        if (TextUtils.isEmpty(url)) return null
        return imageCache.get(getKey(url!!))
    }

    fun putBitmap(url: String?, image: Bitmap) {
        if (!TextUtils.isEmpty(url)) {
            imageCache.put(getKey(url!!), image)
        }
    }

    fun remove(url: String?) {
        if (!TextUtils.isEmpty(url))
            imageCache.remove(getKey(url!!))
    }

    fun dispose() {
        imageCache.evictAll()
    }

    private fun getKey(url: String): Int {
        return url.hashCode()
    }

    private class ImageLruCache(maxSize: Int) : LruCache<Int, Bitmap>(maxSize) {
        override fun sizeOf(key: Int, value: Bitmap): Int {
            return value.byteCount
        }
    }
}
