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

package org.biwa.core.ffi

import com.google.flatbuffers.FlatBufferBuilder
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.biwa.core.UserFriendlyErrorCode
import org.biwa.core.fb.FloatList
import org.biwa.core.fb.StringGrid
import org.biwa.core.fb.StringList
import org.biwa.core.fb.TextMap
import org.biwa.core.fb.TextPair
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// BiwaRustCore の手書きの部分（決まった形の部分は CoreGen.kt）。Rust 側は bridge/core_rt.rs。

/** エージェントの操作の危険度（StreamEventSink.onToolCall で、安全ゲートの判定を知らせる）。 */
sealed class AgentActionRisk {
    object SafeAuto : AgentActionRisk()

    data class RequiresHumanApproval(val reason: String, val targetOrigin: String) : AgentActionRisk()

    data class BlockedPolicyViolation(val reason: String) : AgentActionRisk()
}

/** 少しずつ届く結果（AI の文章など）の受け口。Rust の作業用のスレッドから呼ばれる。 */
interface StreamEventSink {
    fun onToken(taskId: String, delta: String)

    fun onToolCall(taskId: String, toolName: String, risk: AgentActionRisk)

    fun onComplete(taskId: String, finalText: String)

    /** 進み具合（「1/2：要点まとめ」「予備の接続先に切り替えます」など）。 */
    fun onStatus(taskId: String, text: String)

    /** 送る前の確認。画面で聞いて `resolveApproval(request.requestId, 答え)` を呼ぶこと。 */
    fun onApprovalRequest(taskId: String, request: AiApprovalRequest)

    fun onError(taskId: String, code: UserFriendlyErrorCode, message: String, suggestedAction: String)
}

/**
 * Rust から呼ばれる入口（名前と引数を変えるときは Rust の core_rt.rs の SinkBridge 呼び出しも合わせる）。
 * 1つの static メソッドにまとめて、Rust 側で覚える JNI の参照を1つにする。
 */
internal object SinkBridge {
    @JvmStatic
    fun dispatch(sink: Any, kind: Int, taskId: String, a: String?, b: String?, n: Int, data: ByteArray?) {
        val s = sink as StreamEventSink
        when (kind) {
            0 -> s.onToken(taskId, a.orEmpty())
            1 -> s.onToolCall(taskId, a.orEmpty(), decodeRisk(data))
            2 -> s.onComplete(taskId, a.orEmpty())
            3 -> s.onStatus(taskId, a.orEmpty())
            4 -> s.onApprovalRequest(taskId, decRootAiApprovalRequest(requireNotNull(data)))
            5 -> s.onError(
                taskId,
                UserFriendlyErrorCode.entries.getOrElse(n) { UserFriendlyErrorCode.INTERNAL_ERROR },
                a.orEmpty(),
                b.orEmpty(),
            )
        }
    }

    private fun decodeRisk(data: ByteArray?): AgentActionRisk {
        if (data == null) return AgentActionRisk.SafeAuto
        val t = org.biwa.core.fb.AgentActionRisk.getRootAsAgentActionRisk(ByteBuffer.wrap(data))
        return when (t.kind().toInt()) {
            1 -> AgentActionRisk.RequiresHumanApproval(t.reason().orEmpty(), t.targetOrigin().orEmpty())
            2 -> AgentActionRisk.BlockedPolicyViolation(t.reason().orEmpty())
            else -> AgentActionRisk.SafeAuto
        }
    }
}

private val nextCallId = AtomicLong(1)

/**
 * Rust の待ち合わせの呼び出し。裏のスレッド（Dispatchers.IO）で [block] を呼び、
 * このコルーチンが取り消されたら Rust にも取り消しを伝える（呼び出しの番号で）。
 */
internal suspend fun <T> coreCall(block: (Long) -> T): T = coroutineScope {
    val id = nextCallId.getAndIncrement()
    val started = AtomicBoolean(false)
    val finished = AtomicBoolean(false)
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            // 始まる前に取り消されたなら Rust には何も届いていない（印を置くと残り続ける）
            if (started.get() && !finished.get()) CoreNative.cancelCall(id)
        }
    }
    try {
        withContext(Dispatchers.IO) {
            started.set(true)
            block(id)
        }
    } finally {
        finished.set(true)
        watcher.cancel()
    }
}

// ---- FlatBuffers の小物 ----

internal inline fun finish(capacity: Int = 256, build: (FlatBufferBuilder) -> Int): ByteArray {
    val b = FlatBufferBuilder(capacity)
    b.finish(build(b))
    return b.sizedByteArray()
}

internal fun bytesOf(bb: ByteBuffer?): ByteArray? = bb?.let { ByteArray(it.remaining()).also { out -> it.get(out) } }

internal fun encPairs(b: FlatBufferBuilder, m: Map<String, String>): IntArray =
    m.entries.map { (k, v) ->
        val name = b.createString(k)
        val value = b.createString(v)
        TextPair.createTextPair(b, name, value)
    }.toIntArray()

internal fun encStringListTable(b: FlatBufferBuilder, items: List<String>): Int {
    val offsets = IntArray(items.size) { b.createString(items[it]) }
    return StringList.createStringList(b, StringList.createItemsVector(b, offsets))
}

internal fun decStringListTable(t: StringList): List<String> = List(t.itemsLength()) { t.items(it) ?: "" }

internal fun encStringList(items: List<String>): ByteArray =
    finish(64 + items.sumOf { it.length * 3 + 8 }) { encStringListTable(it, items) }

internal fun decStringList(data: ByteArray): List<String> =
    decStringListTable(StringList.getRootAsStringList(ByteBuffer.wrap(data)))

internal fun encStringGrid(rows: List<List<String>>): ByteArray = finish { b ->
    val offsets = IntArray(rows.size) { encStringListTable(b, rows[it]) }
    StringGrid.createStringGrid(b, StringGrid.createRowsVector(b, offsets))
}

internal fun decStringGrid(data: ByteArray): List<List<String>> {
    val t = StringGrid.getRootAsStringGrid(ByteBuffer.wrap(data))
    return List(t.rowsLength()) { decStringListTable(t.rows(it)) }
}

internal fun encTextMap(m: Map<String, String>): ByteArray = finish { b ->
    TextMap.createTextMap(b, TextMap.createItemsVector(b, encPairs(b, m)))
}

internal fun encFloatList(items: List<Float>): ByteArray = finish(64 + items.size * 4) { b ->
    FloatList.createFloatList(b, FloatList.createItemsVector(b, items.toFloatArray()))
}
