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

package jp.hazuki.yuzubrowser.legacy.gesture

import android.content.Context
import android.gesture.Gesture
import android.gesture.GestureLibraries
import android.gesture.GestureLibrary
import jp.hazuki.yuzubrowser.core.utility.log.Logger
import jp.hazuki.yuzubrowser.legacy.action.Action
import jp.hazuki.yuzubrowser.legacy.action.ActionDatabase
import java.io.File

abstract class GestureManager protected constructor(context: Context, id: Int) {

    private val mLibrary: GestureLibrary
    private val mDatabase: ActionDatabase

    init {
        val dir = context.getDir("gestures1", Context.MODE_PRIVATE)
        mLibrary = GestureLibraries.fromFile(File(dir, "$id.lib.dat"))
        mDatabase = ActionDatabase(context, File(dir, "$id.list.dat"))
        if (!load()) {
            Logger.e(TAG, "init error at constructor")
        }
    }

    fun load(): Boolean {
        return mLibrary.load()
    }

    protected fun save(): Boolean {
        return mLibrary.save()
    }

    fun add(gesture: Gesture, action: Action): Boolean {
        val id = mDatabase.add(action)
        if (id < 0) {
            Logger.e(TAG, "Database add error")
            return false
        }
        mLibrary.addGesture(id.toString(), gesture)
        if (!save()) {
            Logger.e(TAG, "save error at add")
            return false
        }
        return true
    }

    fun remove(id: Long, gesture: Gesture): Boolean {
        mDatabase.remove(id)
        mLibrary.removeGesture(id.toString(), gesture)
        if (!save()) {
            Logger.e(TAG, "save error at remove")
            return false
        }
        return true
    }

    fun remove(gesture: GestureItem): Boolean {
        return remove(gesture.id, gesture.gesture)
    }

    fun updateAction(gesture: GestureItem, action: Action?): Boolean {
        return mDatabase.update(gesture.id, action!!)
    }

    fun updateAction(id: Long, action: Action?): Boolean {
        return mDatabase.update(id, action!!)
    }

    fun recognize(gesture: Gesture?): Action? {
        val list = mLibrary.recognize(gesture)
        if (list.isNotEmpty()) {
            val prediction = list[0]
            if (prediction.score > gestureScore) {
                return mDatabase[prediction.name.toLong(10)]
            }
        }
        return null
    }

    fun exists(gesture: Gesture?): Boolean {
        val list = mLibrary.recognize(gesture)
        if (list.isNotEmpty()) {
            val prediction = list[0]
            return prediction.score > gestureScore
        }
        return false
    }

    fun getScore(gesture: Gesture?): GestureScore? {
        val list = mLibrary.recognize(gesture)
        if (list.isNotEmpty()) {
            val prediction = list[0]
            return GestureScore(prediction.score, mDatabase[prediction.name.toLong(10)])
        }
        return null
    }

    val list: MutableList<GestureItem>
        get() {
            val list = ArrayList<GestureItem>()
            for (entryName in mLibrary.gestureEntries) {
                val id = entryName.toLong(10)
                list.add(GestureItem(entryName.toLong(10), mLibrary.getGestures(entryName)[0], mDatabase[id]))
            }
            return list
        }

    abstract val gestureStrokeType: Int

    abstract val gestureScore: Double

    companion object {
        const val INTENT_EXTRA_GESTURE_ID = "GestureManager.extra.GESTURE_ID"
        private const val TAG = "GestureManager"

        const val GESTURE_TYPE_WEB = 0
        const val GESTURE_TYPE_SUB = 1

        @JvmStatic
        fun getInstance(context: Context, id: Int): GestureManager {
            return when (id) {
                GESTURE_TYPE_WEB -> WebGestureManager(context)
                GESTURE_TYPE_SUB -> SubGestureManager(context)
                else -> throw IllegalArgumentException("Unknown id:$id")
            }
        }
    }
}
