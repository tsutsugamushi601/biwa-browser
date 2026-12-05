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

package jp.hazuki.yuzubrowser.legacy.utils.matcher

import android.content.Context
import android.widget.Toast
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import jp.hazuki.yuzubrowser.core.utility.log.ErrorReport
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.IOException
import java.util.regex.PatternSyntaxException

abstract class AbstractPatternManager<T : AbstractPatternChecker<*>>(context: Context, private val mFile: File) {
    private val mList = ArrayList<T>()

    init {
        @Suppress("LeakingThis")
        load(context)
    }

    val list: ArrayList<T>
        get() = mList

    fun remove(index: Int): T {
        return mList.removeAt(index)
    }

    operator fun get(index: Int): T {
        return mList[index]
    }

    fun getIndex(`object`: T?): Int {
        return mList.indexOf(uncheckedNullable(`object`))
    }

    fun add(`object`: T) {
        mList.add(`object`)
    }

    fun add(index: Int, `object`: T) {
        mList.add(index, `object`)
    }

    operator fun set(from: T, to: T) {
        mList[mList.indexOf(from)] = to
    }

    operator fun set(id: Int, to: T) {
        mList[id] = to
    }

    @Throws(IOException::class)
    protected abstract fun newInstance(reader: JsonReader): T

    open fun load(context: Context): Boolean {
        mList.clear()

        if (!mFile.exists() || !mFile.isFile)
            return true

        try {
            JsonReader.of(mFile.source().buffer()).use { reader ->
                if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) return false
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) return false
                    reader.beginArray()
                    mList.add(newInstance(reader))
                    if (reader.peek() != JsonReader.Token.END_ARRAY) return false
                    reader.endArray()
                }
                reader.endArray()
            }
        } catch (e: PatternSyntaxException) {
            ErrorReport.printAndWriteLog(e)
            Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
            Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
        }
        // As in the original, a successful read also ends here and returns false.
        return false
    }

    fun save(context: Context): Boolean {
        try {
            JsonWriter.of(mFile.sink().buffer()).use { writer ->
                writer.beginArray()
                for (item in mList) {
                    @Suppress("SENSELESS_COMPARISON")
                    if (item != null) {
                        writer.beginArray()
                        item.write(writer)
                        writer.endArray()
                    }
                }
                writer.endArray()
            }
        } catch (e: IOException) {
            ErrorReport.printAndWriteLog(e)
            Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
        }
        // As in the original, this always returns false.
        return false
    }
}
