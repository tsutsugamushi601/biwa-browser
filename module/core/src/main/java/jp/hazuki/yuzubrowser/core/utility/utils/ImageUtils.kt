/*
 * Copyright (C) 2017-2021 Hazuki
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

package jp.hazuki.yuzubrowser.core.utility.utils

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Bitmap.CompressFormat
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.res.ResourcesCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val DIRECTORY_NAME = "BiwaBrowser"

fun ContentResolver.savePictureAsPng(fileName: String, bitmap: Bitmap): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        savePictureAsPngQ(fileName, bitmap)
    } else {
        savePictureAsPngClassic(fileName, bitmap)
    }
}

private fun ContentResolver.savePictureAsPngQ(fileName: String, bitmap: Bitmap): Boolean {
    val values = createContentValues(fileName).apply {
        put(MediaStore.Images.Media.IS_PENDING, 1)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$DIRECTORY_NAME")
    }

    val uri = insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false

    return try {
        (openOutputStream(uri) ?: return false).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        values.apply {
            clear()
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        update(uri, values, null, null)
        true
    } catch (e: IOException) {
        false
    }
}

@Suppress("DEPRECATION")
private fun ContentResolver.savePictureAsPngClassic(fileName: String, bitmap: Bitmap): Boolean {
    val picturesDirectory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    val directory = File(picturesDirectory, DIRECTORY_NAME)

    if (!directory.exists()) directory.mkdirs()

    val file = File(directory, fileName)

    return try {
        file.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        val values = createContentValues(fileName).apply {
            put(MediaStore.Images.Media.DATA, file.absolutePath)
        }

        insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) != null
    } catch (e: IOException) {
        false
    }

}

private fun createContentValues(fileName: String) = ContentValues().apply {
    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
}

object ImageUtils {

    @JvmStatic
    fun convertToByteArray(bitmap: Bitmap?): ByteArray? {
        if (bitmap == null) return null
        val os = ByteArrayOutputStream()
        bitmap.compress(CompressFormat.PNG, 100, os)
        return os.toByteArray()
    }

    @JvmStatic
    fun convertToBitmap(bin: ByteArray?): Bitmap? {
        if (bin == null) return null
        val options = BitmapFactory.Options()
        return BitmapFactory.decodeByteArray(bin, 0, bin.size, options)
    }

    @JvmStatic
    fun bmp2byteArray(bitmap: Bitmap?, format: CompressFormat, compressVal: Int): ByteArray? {
        if (bitmap == null) return null
        val baos = ByteArrayOutputStream()
        bitmap.compress(format, compressVal, baos)
        return baos.toByteArray()
    }

    @JvmStatic
    fun getBitmapFromVectorDrawable(context: Context?, drawableId: Int): Bitmap {
        val drawable = ResourcesCompat.getDrawable(context!!.resources, drawableId, context.theme)!!

        val bitmap = Bitmap.createBitmap(drawable.intrinsicWidth, drawable.intrinsicHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)

        return bitmap
    }

    @JvmStatic
    @Throws(IOException::class)
    fun saveBitmap(bitmap: Bitmap, file: File): Boolean {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false

        FileOutputStream(file).use { os ->
            bitmap.compress(CompressFormat.PNG, 100, os)
        }
        return true
    }

    private const val TRANSPARENT_COLOR = 0x00000000

    @JvmStatic
    fun makeNinePatchChunk(expandArea: Rect, paddingArea: Rect): ByteArray {
        val buffer = ByteBuffer.allocate(56).order(ByteOrder.nativeOrder())
        // was not serialized
        buffer.put(0x01.toByte())
        // divX array length
        buffer.put(0x02.toByte())
        // divY array length
        buffer.put(0x02.toByte())
        // color array length
        buffer.put(0x02.toByte())

        // skip 8 bytes
        buffer.putInt(0)
        buffer.putInt(0)

        // padding
        buffer.putInt(paddingArea.left)
        buffer.putInt(paddingArea.right)
        buffer.putInt(paddingArea.top)
        buffer.putInt(paddingArea.bottom)

        // skip 4 bytes
        buffer.putInt(0)

        // divX array
        buffer.putInt(expandArea.left)
        buffer.putInt(expandArea.right)
        // divY array
        buffer.putInt(expandArea.top)
        buffer.putInt(expandArea.bottom)

        // color array
        buffer.putInt(TRANSPARENT_COLOR)
        buffer.putInt(TRANSPARENT_COLOR)

        return buffer.array()
    }

    @JvmStatic
    fun getDrawable(context: Context, bitmap: Bitmap?): Drawable? {
        if (bitmap == null) return null

        val drawable = BitmapDrawable(context.resources, bitmap)
        drawable.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)

        return drawable
    }

    /** 正方形に切り抜き、maxSize に収まるよう縮める。null を渡したときだけ null を返す。 */
    @JvmStatic
    fun <B : Bitmap?> trimSquare(icon: B, maxSize: Int): B {
        if (icon == null) return icon

        val x = icon.width
        val y = icon.height

        if (x == y && x <= maxSize) {
            return icon
        }

        val scale = if (maxOf(x, y) <= maxSize) 1f else maxOf(maxSize.toFloat() / x, maxSize.toFloat() / y)
        val size = minOf(x, y)
        val matrix = Matrix()
        matrix.postScale(scale, scale)
        @Suppress("UNCHECKED_CAST")
        return Bitmap.createBitmap(icon, (x - size) / 2, (y - size) / 2, size, size, matrix, true) as B
    }
}
