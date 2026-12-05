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

package jp.hazuki.yuzubrowser.webview.utility

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.webkit.WebView
import android.webkit.WebViewDatabase
import jp.hazuki.yuzubrowser.core.utility.utils.ImageUtils
import jp.hazuki.yuzubrowser.webview.CustomWebView
import java.io.File
import java.io.IOException

object WebViewUtils {

    @JvmStatic
    fun capturePictureOverall(web: CustomWebView): Bitmap {
        val bitmap = Bitmap.createBitmap(
            maxOf(web.webView.width, web.computeHorizontalScrollRangeMethod()),
            maxOf(web.webView.contentHeight, web.computeVerticalScrollRangeMethod()),
            Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        web.webView.draw(canvas)
        return bitmap
    }

    @JvmStatic
    @Throws(IOException::class)
    fun savePictureOverall(web: CustomWebView, file: File): Boolean {
        var bitmap: Bitmap? = null
        try {
            bitmap = capturePictureOverall(web)
            return ImageUtils.saveBitmap(bitmap, file)
        } catch (e: OutOfMemoryError) {
            System.gc()
            return false
        } finally {
            bitmap?.recycle()
        }
    }

    @JvmStatic
    fun capturePicturePart(web: WebView): Bitmap? {
        val width = web.width
        val height = web.height
        if (width == 0 || height == 0)
            return null

        val scrollY = web.scrollY
        val scrollX = web.scrollX

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(-scrollX.toFloat(), -scrollY.toFloat())

        canvas.clipRect(scrollX, scrollY, width + scrollX, height + scrollY)
        web.draw(canvas)
        return bitmap
    }

    @JvmStatic
    @Throws(IOException::class)
    fun savePicturePart(web: WebView, file: File): Boolean {
        var bitmap: Bitmap? = null
        try {
            bitmap = capturePicturePart(web)
            return bitmap != null && ImageUtils.saveBitmap(bitmap, file)
        } finally {
            bitmap?.recycle()
        }
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun getHttpAuthUsernamePassword(context: Context, webView: CustomWebView, host: String?, realm: String?): Array<String>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WebViewDatabase.getInstance(context).getHttpAuthUsernamePassword(host, realm)
        } else {
            webView.getHttpAuthUsernamePassword(host!!, realm!!)
        }
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun setHttpAuthUsernamePassword(context: Context, webView: CustomWebView,
                                    host: String?, realm: String?, username: String?, password: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WebViewDatabase.getInstance(context).setHttpAuthUsernamePassword(host, realm, username, password)
        } else {
            webView.setHttpAuthUsernamePassword(host!!, realm!!, username!!, password!!)
        }
    }
}
