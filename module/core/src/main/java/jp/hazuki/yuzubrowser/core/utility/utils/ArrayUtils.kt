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

object ArrayUtils {

    @JvmStatic
    fun <T> findIndexOfValue(value: T?, array: Array<out T>): Int {
        if (value == null) return -1
        return array.indexOfFirst { value == it }
    }

    @JvmStatic
    fun findIndexOfValue(value: Int, array: IntArray): Int = array.indexOf(value)

    @JvmStatic
    fun getBits(num: Int, max: Int): BooleanArray = BooleanArray(max) { i -> num and (1 shl i) != 0 }

    @JvmStatic
    fun getBitsInt(array: BooleanArray?): Int {
        if (array == null) return 0

        var num = 0
        array.forEachIndexed { i, bit ->
            if (bit) num = num or (1 shl i)
        }
        return num
    }

    @JvmStatic
    fun <T> move(list: MutableList<T>, positionFrom: Int, positionTo: Int) {
        val item = list.removeAt(positionFrom)
        list.add(positionTo, item)
    }

    @JvmStatic
    fun <T> join(list: Collection<T>?, c: String): String {
        if (list.isNullOrEmpty()) return ""

        val builder = StringBuilder()
        for (obj in list) {
            builder.append(obj.toString()).append(c)
        }

        // 区切りが2文字以上でも末尾は1文字だけ落とす（元の Java 版のまま）
        return builder.substring(0, builder.length - 1)
    }

    @JvmStatic
    fun <T> copyIf(array: Array<T>, predicate: Predicate<T>): Array<T> {
        val list = array.filterTo(ArrayList()) { predicate.evaluate(it) }
        @Suppress("UNCHECKED_CAST")
        val empty = java.lang.reflect.Array.newInstance(array.javaClass.componentType!!, 0) as Array<T>
        return list.toArray(empty)
    }

    @JvmStatic
    fun copyOf(original: Array<out String?>, newLength: Int): Array<String?> {
        val result = arrayOfNulls<String>(newLength)
        System.arraycopy(original, 0, result, 0, newLength)
        return result
    }

    @JvmStatic
    fun copyOf(original: Array<out Any?>, newLength: Int): Array<Any?> {
        val result = arrayOfNulls<Any>(newLength)
        System.arraycopy(original, 0, result, 0, newLength)
        return result
    }
}
