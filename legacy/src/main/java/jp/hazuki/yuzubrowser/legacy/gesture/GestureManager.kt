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
        val libFile = File(dir, "$id.lib.dat")
        val fresh = !libFile.exists()
        mLibrary = GestureLibraries.fromFile(libFile)
        mDatabase = ActionDatabase(context, File(dir, "$id.list.dat"))
        if (fresh) {
            // 初めて使うとき: Web ジェスチャーにはおすすめの形を入れておく（全部消したあとは入れ直さない）
            if (id == GESTURE_TYPE_WEB) DefaultWebGestures.seed(this)
        } else if (!load()) {
            Logger.e(TAG, "init error at constructor")
        }
    }

    fun load(): Boolean {
        return mLibrary.load()
    }

    protected fun save(): Boolean {
        return mLibrary.save()
    }

    fun add(gesture: Gesture, action: Action): Boolean = add(listOf(gesture), action)

    /** 見本をいくつも持つ形を1つの操作として足す（どの見本に近くても同じ操作になる） */
    fun add(gestures: List<Gesture>, action: Action): Boolean {
        val id = mDatabase.add(action)
        if (id < 0) {
            Logger.e(TAG, "Database add error")
            return false
        }
        gestures.forEach { mLibrary.addGesture(id.toString(), it) }
        if (!save()) {
            Logger.e(TAG, "save error at add")
            return false
        }
        return true
    }

    fun remove(id: Long, @Suppress("UNUSED_PARAMETER") gesture: Gesture): Boolean {
        mDatabase.remove(id)
        // 見本をいくつも持つ形（はじめから入っている形）もあるので、見本ごとまとめて消す
        mLibrary.removeEntry(id.toString())
        if (!save()) {
            Logger.e(TAG, "save error at remove")
            return false
        }
        return true
    }

    fun remove(gesture: GestureItem): Boolean {
        return remove(gesture.id, gesture.gesture)
    }

    /** [gesture] と見分けがつかない（判定の点数が基準を超える）登録を消す */
    fun removeSimilar(gesture: Gesture): Boolean {
        val similar = GestureMatcher.recognize(mLibrary, gesture).filter { it.score > gestureScore }
        if (similar.isEmpty()) return true
        for (prediction in similar) {
            mLibrary.removeEntry(prediction.name)
            mDatabase.remove(prediction.name.toLong(10))
        }
        if (!save()) {
            Logger.e(TAG, "save error at removeSimilar")
            return false
        }
        return true
    }

    fun updateAction(gesture: GestureItem, action: Action?): Boolean {
        return mDatabase.update(gesture.id, action!!)
    }

    fun updateAction(id: Long, action: Action?): Boolean {
        return mDatabase.update(id, action!!)
    }

    fun recognize(gesture: Gesture?): Action? {
        val list = GestureMatcher.recognize(mLibrary, gesture)
        if (list.isNotEmpty()) {
            val prediction = list[0]
            if (prediction.score > gestureScore) {
                return mDatabase[prediction.name.toLong(10)]
            }
        }
        return null
    }

    fun exists(gesture: Gesture?): Boolean {
        val list = GestureMatcher.recognize(mLibrary, gesture)
        if (list.isNotEmpty()) {
            val prediction = list[0]
            return prediction.score > gestureScore
        }
        return false
    }

    fun getScore(gesture: Gesture?): GestureScore? {
        val list = GestureMatcher.recognize(mLibrary, gesture)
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
