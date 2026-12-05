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

package jp.hazuki.yuzubrowser.adblock.filter.fastmatch

import java.nio.CharBuffer

class FastMatcherFactory {

    private var mainBuffer: CharBuffer? = null

    private fun getBuffer(length: Int): CharBuffer {
        var buffer = mainBuffer
        if (buffer == null || buffer.capacity() < length * 2) {
            buffer = CharBuffer.allocate(length * 2)
            mainBuffer = buffer
        }
        buffer!!.clear()
        return buffer
    }

    fun release() {
        mainBuffer = null
    }

    fun fastCompile(item: String): String {
        return fastCompile(getBuffer(item.length), item)
    }

    private fun fastCompile(cb: CharBuffer, item: String): String {
        var escape = false
        for (c in item) {
            when (c) {
                '#' -> if (escape) {
                    cb.reset()
                    cb.put('#')
                } else {
                    cb.put('\\').put('d')
                }
                '?' -> if (escape) {
                    cb.reset()
                    cb.put('?')
                } else {
                    cb.put('.')
                }
                '*' -> if (escape) {
                    cb.reset()
                    cb.put('*')
                } else {
                    cb.put('.').put('*')
                }
                '+' -> if (escape) {
                    cb.reset()
                    cb.put('+')
                } else {
                    cb.put('.').put('+')
                }
                '.' -> cb.put('\\').put('.')
                '\\' -> {
                    escape = true
                    cb.put('\\')
                    cb.mark()
                    cb.put('\\')
                    continue
                }
                '^' -> cb.put('\\').put('^')
                '$' -> cb.put('\\').put('$')
                '|' -> cb.put('\\').put('|')
                '(' -> cb.put('\\').put('(')
                ')' -> cb.put('\\').put(')')
                '{' -> cb.put('\\').put('{')
                '}' -> cb.put('\\').put('}')
                '[' -> cb.put('\\').put('[')
                ']' -> cb.put('\\').put(']')
                else -> cb.put(c)
            }
            escape = false
        }
        cb.flip()
        return cb.toString()
    }
}
