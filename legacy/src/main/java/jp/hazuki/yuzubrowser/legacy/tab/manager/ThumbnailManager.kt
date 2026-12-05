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
import android.graphics.Canvas
import jp.hazuki.yuzubrowser.core.utility.extensions.density
import jp.hazuki.yuzubrowser.legacy.utils.image.ImageCache
import jp.hazuki.yuzubrowser.webview.CustomWebView

class ThumbnailManager(context: Context) {
    private val height: Int
    private val width: Int
    private val cache: ImageCache

    init {
        val density = context.density
        height = (density * 82 + 0.5f).toInt()
        width = (density * 104 + 0.5f).toInt()
        cache = ImageCache(0x200000)
    }

    fun takeThumbnailIfNeeded(data: MainTabData?) {
        if (data != null && data.isFinished) {
            if (data.isNeedShotThumbnail) {
                createWithCache(data)
            } else if (data.needRetry()) {
                create(data)
                data.setCanRetry(false)
            } else {
                data.setCanRetry(false)
            }
        }
    }

    fun removeThumbnailCache(url: String?) {
        cache.remove(url)
    }

    private fun createWithCache(data: MainTabData) {
        val bitmap = cache.getBitmap(data.url)
        if (bitmap != null) {
            data.shotThumbnail(bitmap)
        } else {
            create(data)
        }
    }

    private fun create(data: MainTabData) {
        data.mWebView.view.postDelayed({
            val bitmap = createThumbnailImage(data.mWebView)
            if (bitmap != null) {
                cache.putBitmap(data.url, bitmap)
                data.shotThumbnail(bitmap)
            } else {
                data.setCanRetry(true)
            }
        }, 100)
    }

    fun forceTakeThumbnail(data: MainTabData) {
        createWithCache(data)
    }

    fun destroy() {
        cache.dispose()
    }

    private fun createThumbnailImage(webView: CustomWebView): Bitmap? {
        val x = webView.webView.measuredWidth
        val y = (x.toFloat() / width * height + 0.5f).toInt()
        if (x <= 0 || y <= 0) return null

        val scale = width.toFloat() / x
        val scrollY = (webView.webView.scrollY * scale + 0.5f).toInt()
        val scrollX = (webView.webView.scrollX * scale + 0.5f).toInt()

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        val localCanvas = Canvas(bitmap)
        localCanvas.translate(-scrollX.toFloat(), -scrollY.toFloat())
        localCanvas.clipRect(scrollX, scrollY, width + scrollX, height + scrollY)
        localCanvas.scale(scale, scale, 0.0f, 0.0f)
        webView.webView.draw(localCanvas)
        return bitmap
    }
}
