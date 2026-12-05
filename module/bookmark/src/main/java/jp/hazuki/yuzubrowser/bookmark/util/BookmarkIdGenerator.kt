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

package jp.hazuki.yuzubrowser.bookmark.util

class BookmarkIdGenerator private constructor() {

    private var lastId = getNow()

    @Synchronized
    private fun createId(): Long {
        while (true) {
            val newId = getNow()

            if (newId / 1000 == lastId / 1000) {
                if (lastId % 1000 < 999) {
                    return ++lastId
                }

                try {
                    Thread.sleep(1)
                } catch (e: InterruptedException) {
                    e.printStackTrace()
                }
                continue
            } else if (newId < lastId) {
                try {
                    Thread.sleep(100)
                } catch (e: InterruptedException) {
                    e.printStackTrace()
                }
                continue
            }

            lastId = newId
            return lastId
        }
    }

    private object InstanceHolder {
        val INSTANCE = BookmarkIdGenerator()
    }

    companion object {
        private fun getNow(): Long {
            val time = System.currentTimeMillis() / 1000
            return time * 1000
        }

        @JvmStatic
        fun getNewId(): Long = InstanceHolder.INSTANCE.createId()
    }
}
