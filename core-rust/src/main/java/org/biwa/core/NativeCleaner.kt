/*
 * Copyright (C) 2026 Biwa Browser contributors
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

package org.biwa.core

import android.util.Log
import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.util.concurrent.ConcurrentHashMap

/**
 * Rust に預けた物（番号）を、持ち主の Kotlin の物が GC で片付けられたあとに Rust 側でも片付ける。
 * （java.lang.ref.Cleaner は API 33 からなので、PhantomReference で同じことをする）
 *
 * 番号を使う JNI の関数には持ち主も一緒に渡す決まり（JNI の引数は呼び終わるまで GC の根になるので、
 * 呼んでいる途中で片付けられることはない）。そのため close() は無く、片付けは GC に任せる。
 */
internal object NativeCleaner {
    private const val TAG = "NativeCleaner"

    private val queue = ReferenceQueue<Any>()

    /** PhantomReference 自体が先に消えないように持っておく。 */
    private val live: MutableSet<Ref> = ConcurrentHashMap.newKeySet()

    private class Ref(owner: Any, val handle: Long, val free: (Long) -> Unit) :
        PhantomReference<Any>(owner, queue)

    init {
        Thread({
            while (true) {
                val ref = try {
                    queue.remove() as Ref
                } catch (e: InterruptedException) {
                    return@Thread
                }
                live.remove(ref)
                try {
                    ref.free(ref.handle)
                } catch (t: Throwable) {
                    Log.e(TAG, "free failed", t)
                }
            }
        }, "biwa-native-cleaner").apply {
            isDaemon = true
            start()
        }
    }

    /** [owner] が片付けられたら [free] に [handle] を渡す（0 なら何もしない）。[free] は owner を掴まないこと。 */
    fun register(owner: Any, handle: Long, free: (Long) -> Unit) {
        if (handle != 0L) live.add(Ref(owner, handle, free))
    }
}
