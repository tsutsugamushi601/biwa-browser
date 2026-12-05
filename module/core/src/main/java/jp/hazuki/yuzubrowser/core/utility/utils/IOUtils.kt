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

package jp.hazuki.yuzubrowser.core.utility.utils

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader

object IOUtils {
    private const val BUFFER_SIZE = 1024 * 8

    @JvmStatic
    @Throws(IOException::class)
    fun readByte(stream: InputStream): ByteArray {
        val buffer = ByteArray(BUFFER_SIZE)
        val bout = ByteArrayOutputStream()
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            bout.write(buffer, 0, n)
        }
        return bout.toByteArray()
    }

    @JvmStatic
    fun readString(stream: InputStream): String = readString(stream, "UTF-8")

    @JvmStatic
    fun readString(stream: InputStream, encode: String): String {
        val chars = CharArray(BUFFER_SIZE)
        val builder = StringBuilder()

        try {
            BufferedReader(InputStreamReader(stream, encode), BUFFER_SIZE).use { reader ->
                while (true) {
                    val len = reader.read(chars, 0, BUFFER_SIZE)
                    if (len <= 0) break
                    builder.appendRange(chars, 0, len)
                }
                return builder.toString()
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
        return ""
    }

    @JvmStatic
    @Throws(IOException::class)
    fun readFile(file: File, encode: String): String? {
        if (!file.exists() || !file.isFile) return null

        return readString(FileInputStream(file), encode)
    }
}
