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

package jp.hazuki.yuzubrowser.legacy.action.manager

import android.content.Context
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.ActionFile
import java.io.File
import java.io.IOException

class SingleActionFile(private val FOLDER_NAME: String, private val id: Int) : ActionFile() {

    @JvmField
    var action = Action()

    override fun getFile(context: Context): File {
        return File(context.getDir(FOLDER_NAME, Context.MODE_PRIVATE), "$id.dat")
    }

    override fun reset() {
        action.clear()
    }

    @Throws(IOException::class)
    override fun load(reader: JsonReader): Boolean {
        return action.loadAction(reader)
    }

    @Throws(IOException::class)
    override fun write(writer: JsonWriter): Boolean {
        action.writeAction(writer)
        return true
    }

    companion object {
        private const val serialVersionUID = 3216383296384940721L
    }
}
