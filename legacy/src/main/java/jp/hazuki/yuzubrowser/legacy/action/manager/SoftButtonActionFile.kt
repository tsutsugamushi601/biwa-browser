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

class SoftButtonActionFile : ActionFile {

    private val FOLDER_NAME: String?
    private val id: Int

    @JvmField
    val press = Action()
    @JvmField
    val lpress = Action()
    @JvmField
    val up = Action()
    @JvmField
    val down = Action()
    @JvmField
    val left = Action()
    @JvmField
    val right = Action()

    constructor() {
        this.id = 0
        FOLDER_NAME = null
    }

    constructor(folder_name: String, id: Int) {
        this.id = id
        FOLDER_NAME = folder_name
    }

    fun getAction(search_id: Int): Action {
        //if((search_id & FIELD_BUTTON_TYPE) != id) return null;
        return when (search_id and FIELD_SWIPE_TYPE) {
            BUTTON_SWIPE_PRESS -> press
            BUTTON_SWIPE_LPRESS -> lpress
            BUTTON_SWIPE_UP -> up
            BUTTON_SWIPE_DOWN -> down
            BUTTON_SWIPE_LEFT -> left
            BUTTON_SWIPE_RIGHT -> right
            else -> throw IllegalArgumentException("Unknown id:$search_id")
        }
    }

    override fun getFile(context: Context): File {
        return File(context.getDir(FOLDER_NAME, Context.MODE_PRIVATE), "$id.dat")
    }

    override fun reset() {
        press.clear()
        lpress.clear()
        up.clear()
        down.clear()
        left.clear()
        right.clear()
    }

    @Throws(IOException::class)
    override fun load(reader: JsonReader): Boolean {
        if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) return false
        reader.beginArray()
        if (!press.loadAction(reader)) return false
        if (!lpress.loadAction(reader)) return false
        if (!up.loadAction(reader)) return false
        if (!down.loadAction(reader)) return false
        if (!left.loadAction(reader)) return false
        if (!right.loadAction(reader)) return false
        return if (reader.peek() == JsonReader.Token.END_ARRAY) {
            reader.endArray()
            true
        } else {
            false
        }
    }

    @Throws(IOException::class)
    override fun write(writer: JsonWriter): Boolean {
        writer.beginArray()
        press.writeAction(writer)
        lpress.writeAction(writer)
        up.writeAction(writer)
        down.writeAction(writer)
        left.writeAction(writer)
        right.writeAction(writer)
        writer.endArray()
        return true
    }

    companion object {
        //private const val TAG = "ButtonActionList"
        private const val serialVersionUID = 2904009975751614292L

        //the same in attrs.xml
        const val FIELD_SWIPE_TYPE = 0x000F
        const val BUTTON_SWIPE_PRESS = 0x0001
        const val BUTTON_SWIPE_LPRESS = 0x0002
        const val BUTTON_SWIPE_UP = 0x0003
        const val BUTTON_SWIPE_DOWN = 0x0004
        const val BUTTON_SWIPE_LEFT = 0x0005
        const val BUTTON_SWIPE_RIGHT = 0x0006
    }
}
