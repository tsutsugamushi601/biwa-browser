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

package jp.hazuki.yuzubrowser.download.core.engine

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class DownloadConfig(
    /** 1ファイルに使う接続の最大数 */
    val maxParts: Int = 4,
    /** これより小さいファイルは1本で落とす */
    val parallelThreshold: Long = 8L * 1024 * 1024,
    /** 1本あたりの最小の大きさ */
    val minPartSize: Long = 2L * 1024 * 1024,
    /** 手の空いた接続が、他の区間の残りを半分もらうときの最小の大きさ（残りがこの2倍以上のときだけ分ける） */
    val minSplitSize: Long = 1024L * 1024,
    /** 通信が切れたときに、区間ごとに自動でやり直す回数 */
    val maxRetries: Int = 3,
    val retryDelayMillis: Long = 1000,
    /** 1回に書き込む大きさ。まとめて書くほど保存先（とくに共有の保存場所）の手間が減る */
    val bufferSize: Int = 128 * 1024,
    val progressIntervalMillis: Long = 1000,
    /** 途中の記録を DB に残す間隔 */
    val persistIntervalMillis: Long = 5000,
    val dispatcher: CoroutineDispatcher = Dispatchers.IO,
)

sealed interface DownloadOutcome {
    data object Completed : DownloadOutcome

    /** 利用者が一時停止した。途中の記録は残っている。 */
    data object Paused : DownloadOutcome

    /** 利用者が取り消した。途中の記録は消してある（書き先のファイルは呼び出し側が消す）。 */
    data object Canceled : DownloadOutcome

    /** サービスが止められた（時間の上限など）。途中の記録は残っている。 */
    data object Aborted : DownloadOutcome

    /** [resumable] なら途中の記録が残っていて、後で続きから落とせる。 */
    data class Failed(val message: String?, val resumable: Boolean) : DownloadOutcome
}

/**
 * HTTP(S) のファイルを落とす中心部分。Android の部品に頼らないので、パソコンの上でも試せる。
 *
 * - 新しく落とすときは「Range: bytes=0-」で頼み、サーバーが途中からに対応しているか（206 が返るか）を見る。
 *   対応していて大きいファイルなら、最大 [DownloadConfig.maxParts] 本に分けて同時に落とす。
 * - 先に終わった接続は、いちばん残りの多い区間の後ろ半分をもらって手伝う（遅い1本を待たない）。
 * - 同時に落とす本数ぶん別々の接続を使うため、HTTP/1.1 で頼む（HTTP/2 だと1本の接続にまとめられてしまう）。
 * - どこまで落としたかは [PartStore] に区間ごとに残し、一時停止やアプリの再起動の後に続きから落とす。
 * - 続きを頼むときは If-Range を付け、サーバーのファイルが変わっていたら最初からやり直す。
 */
class SegmentedDownloader(
    client: OkHttpClient,
    private val baseRequest: Request,
    private val target: DownloadTarget,
    private val store: PartStore,
    private val listener: Listener,
    private val config: DownloadConfig = DownloadConfig(),
) {
    interface Listener {
        fun onStart(total: Long, downloaded: Long, resumable: Boolean)

        fun onProgress(downloaded: Long, total: Long, bytesPerSecond: Long)
    }

    /** 後ろほど強い。一時停止の後に取り消されたら取り消しにする */
    private enum class StopReason { ABORT, PAUSE, CANCEL }

    private val client = client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()

    private val stopReason = AtomicReference<StopReason?>(null)
    private val failure = AtomicReference<Throwable?>(null)
    private val calls = ConcurrentLinkedQueue<Call>()

    @Volatile
    var total = -1L
        private set

    @Volatile
    var resumable = false
        private set

    private var validator: String? = null

    /** 手の空いた接続が他の区間を分けてもらえるか */
    private var splittable = false

    /** 区間の一覧。分けると増える。分ける操作と記録の写しは [splitLock] の中で行う。 */
    private val states = CopyOnWriteArrayList<PartState>()
    private val splitLock = Any()
    private var nextIndex = 0

    private val stopped: Boolean get() = stopReason.get() != null || failure.get() != null

    fun pause() = stop(StopReason.PAUSE)

    fun cancel() = stop(StopReason.CANCEL)

    fun abort() = stop(StopReason.ABORT)

    private fun stop(reason: StopReason) {
        stopReason.updateAndGet { current -> if (current == null || reason > current) reason else current }
        cancelCalls()
    }

    private fun fail(e: Throwable) {
        failure.compareAndSet(null, e)
        cancelCalls()
    }

    private fun cancelCalls() {
        calls.forEach { it.cancel() }
    }

    suspend fun run(): DownloadOutcome {
        var restarted = false
        while (true) {
            try {
                return runOnce()
            } catch (e: RestartRequired) {
                stopOutcome()?.let { return it }
                if (restarted) return DownloadOutcome.Failed(e.message, false)
                restarted = true
                // サーバーのファイルが変わった・途中からに応じなかった：記録を捨てて最初から
                failure.set(null)
                store.clear()
                try {
                    target.truncate(0)
                } catch (io: IOException) {
                    return DownloadOutcome.Failed(io.message, false)
                }
            } catch (e: IOException) {
                // 書き先が開けない・読めないなど
                return stopOutcome() ?: DownloadOutcome.Failed(e.message, resumable)
            } finally {
                calls.clear()
            }
        }
    }

    private suspend fun runOnce(): DownloadOutcome {
        val saved = store.load()?.takeIf { it.parts.isNotEmpty() }
        val parts: List<Part>
        var firstResponse: Response? = null

        if (saved == null) {
            val start = try {
                startFresh()
            } catch (e: IOException) {
                return stopOutcome() ?: DownloadOutcome.Failed(e.message, false)
            }
            parts = start.first
            firstResponse = start.second
        } else {
            parts = prepareResume(saved)
        }

        try {
            states.clear()
            parts.mapTo(states) { PartState(it) }
            nextIndex = (parts.maxOfOrNull { it.index } ?: -1) + 1
            if (resumable) persist()
            listener.onStart(total, downloadedBytes(), resumable)

            coroutineScope {
                val ticker = launch(config.dispatcher) {
                    var last = downloadedBytes()
                    var lastTime = System.nanoTime()
                    var lastPersist = lastTime
                    var persisted = last
                    while (isActive) {
                        delay(config.progressIntervalMillis)
                        val now = System.nanoTime()
                        val downloaded = downloadedBytes()
                        val elapsed = (now - lastTime).coerceAtLeast(1)
                        listener.onProgress(downloaded, total, (downloaded - last) * 1_000_000_000L / elapsed)
                        if (resumable && downloaded != persisted && now - lastPersist >= config.persistIntervalMillis * 1_000_000L) {
                            persist()
                            persisted = downloaded
                            lastPersist = now
                        }
                        last = downloaded
                        lastTime = now
                    }
                }
                val first = firstResponse
                firstResponse = null
                val unfinished = states.filter { !it.done }
                val spare = if (splittable) (config.maxParts - unfinished.size).coerceAtLeast(0) else 0
                val workers = unfinished.map { state ->
                    val initial = if (state.index == 0) first else null
                    // 最初の返事を渡す接続は、始まる前に止められても必ず動き出して返事を閉じる
                    launch(config.dispatcher, if (initial != null) CoroutineStart.ATOMIC else CoroutineStart.DEFAULT) {
                        work(state, initial)
                    }
                } + List(spare) { launch(config.dispatcher) { work(null, null) } }
                if (states.firstOrNull()?.done != false) first?.close()
                workers.joinAll()
                ticker.cancel()
            }
        } finally {
            firstResponse?.close()
        }

        if (resumable) persist()

        failure.get()?.let { if (it is RestartRequired) throw it }
        stopOutcome()?.let { return it }
        failure.get()?.let { return DownloadOutcome.Failed(it.message, resumable) }

        if (!states.all { it.done }) {
            return DownloadOutcome.Failed("Download ended before the file was complete", resumable)
        }

        return try {
            val size = if (total >= 0) total else states.maxOf { it.position }
            target.truncate(size)
            target.sync()
            store.clear()
            listener.onProgress(size, size, 0)
            DownloadOutcome.Completed
        } catch (e: IOException) {
            DownloadOutcome.Failed(e.message, resumable)
        }
    }

    private fun stopOutcome(): DownloadOutcome? = when (stopReason.get()) {
        StopReason.PAUSE -> DownloadOutcome.Paused
        StopReason.ABORT -> DownloadOutcome.Aborted
        StopReason.CANCEL -> {
            store.clear()
            DownloadOutcome.Canceled
        }
        null -> null
    }

    /** 新しく落とし始める。最初の返事は区間0の読み込みにそのまま使う。 */
    private fun startFresh(): Pair<List<Part>, Response> {
        target.truncate(0)

        var response = execute(request("bytes=0-", null))
        if (response.code == HTTP_RANGE_NOT_SATISFIABLE) {
            // 中身が空のファイルなどは 0- の頼み方に応じないことがある
            response.close()
            response = execute(request(null, null))
        }

        when (response.code) {
            HTTP_PARTIAL -> {
                val range = parseContentRange(response.header("Content-Range"))
                if (range != null && range.start != 0L) {
                    response.close()
                    throw IOException("Unexpected Content-Range: ${response.header("Content-Range")}")
                }
                total = range?.total ?: -1
                resumable = true
            }
            HTTP_OK -> {
                total = response.body?.contentLength() ?: -1
                resumable = response.header("Accept-Ranges").equals("bytes", ignoreCase = true)
            }
            else -> {
                response.close()
                throw IOException("failed connect response:${response.code}\nat:${baseRequest.url}")
            }
        }
        validator = if (resumable) chooseValidator(response.header("ETag"), response.header("Last-Modified")) else null

        val parallel = response.code == HTTP_PARTIAL &&
            total >= config.parallelThreshold &&
            target.supportsRandomAccess
        splittable = parallel
        val parts = when {
            parallel -> planParts(total, config.maxParts, config.minPartSize)
            total > 0 -> listOf(Part(0, 0, total - 1, 0))
            else -> listOf(Part(0, 0, -1, 0))
        }
        return parts to response
    }

    private fun prepareResume(saved: SavedProgress): List<Part> {
        validator = saved.validator
        resumable = true
        val length = target.length()
        var parts = clampToLength(saved.parts, length)
        if (!target.supportsRandomAccess) {
            // 前から順にしか書けない書き先は、1本で、末尾がちょうど続きの位置のときだけ再開できる
            if (parts.size != 1 || length != parts[0].position) throw RestartRequired("Cannot resume on this storage")
        }
        total = if (parts.all { !it.isOpenEnded }) parts.maxOf { it.end } + 1 else -1
        // 印が無い（以前の版の途中ファイル）ときは、サーバーのファイルが変わっていても気づけないので分けない
        splittable = target.supportsRandomAccess && validator != null && total >= config.parallelThreshold
        parts = parts.sortedBy { it.index }
        return parts
    }

    /**
     * 1本の接続の仕事。自分の区間が終わったら、いちばん残りの多い区間の後ろ半分をもらって続ける。
     * [initialState] が null の接続は、最初から分けてもらった区間で始める。
     */
    private suspend fun work(initialState: PartState?, initial: Response?) {
        var state = initialState
        var response = initial
        try {
            while (true) {
                val current = state ?: (if (splittable && !stopped) steal() else null) ?: break
                val first = response
                response = null
                runPart(current, first)
                state = null
                if (!current.done || !splittable) break
            }
        } finally {
            response?.close()
        }
    }

    /** いちばん残りの多い区間の後ろ半分を新しい区間として切り出す。分けるほど残っていなければ null。 */
    private fun steal(): PartState? = synchronized(splitLock) {
        if (stopped) return null
        val victim = states.filter { !it.done }.maxByOrNull { it.remaining } ?: return null
        val tail = victim.splitOff(config.minSplitSize) ?: return null
        PartState(Part(nextIndex++, tail.first, tail.second, 0)).also { states.add(it) }
    }

    private fun downloadedBytes(): Long = states.sumOf { it.downloaded.get() }

    private suspend fun runPart(state: PartState, initial: Response?) {
        var response = initial
        var failures = 0
        try {
            while (!state.done && !stopped) {
                val before = state.downloaded.get()
                try {
                    val current = response ?: openRange(state) ?: break
                    response = null
                    current.use { read(state, it) }
                    if (stopped) break
                    if (state.isOpenEnded) {
                        state.finished = true
                    } else if (!state.done) {
                        throw IOException("Connection closed before the part was complete")
                    }
                } catch (e: RestartRequired) {
                    fail(e)
                    return
                } catch (e: IOException) {
                    if (stopped) return
                    if (state.downloaded.get() > before) failures = 0
                    failures++
                    if (!resumable || failures > config.maxRetries) {
                        fail(e)
                        return
                    }
                    delay(config.retryDelayMillis shl (failures - 1))
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            fail(e)
        } finally {
            response?.close()
        }
    }

    /** 区間の続きを頼む。返す物が無い（もう終わっている）ときは null。 */
    private fun openRange(state: PartState): Response? {
        val from = state.position
        val range = if (state.isOpenEnded) "bytes=$from-" else "bytes=$from-${state.end}"
        val response = execute(request(range, validator))
        when (response.code) {
            HTTP_PARTIAL -> {
                val contentRange = parseContentRange(response.header("Content-Range"))
                val mismatch = contentRange == null || contentRange.start != from ||
                    (total >= 0 && contentRange.total >= 0 && contentRange.total != total)
                if (mismatch) {
                    response.close()
                    throw RestartRequired("Server returned a different range: ${response.header("Content-Range")}")
                }
                return response
            }
            HTTP_OK -> {
                response.close()
                throw RestartRequired("Server sent the whole file (it may have changed)")
            }
            HTTP_RANGE_NOT_SATISFIABLE -> {
                response.close()
                if (state.isOpenEnded) {
                    // 大きさが分からないまま落としていて、もう最後まで落とし終えていた
                    state.finished = true
                    return null
                }
                throw RestartRequired("Server rejected the range $range")
            }
            else -> {
                response.close()
                throw IOException("HTTP ${response.code} for range $range")
            }
        }
    }

    private fun read(state: PartState, response: Response) {
        val source = response.body?.source() ?: throw IOException("Empty response body")
        val buffer = ByteArray(config.bufferSize)
        while (!stopped) {
            // これから書く範囲を区間に予約する（その間に区間が分けられても、ここまでは自分が書く）
            val limit = state.reserve(buffer.size)
            if (limit <= 0) break
            var filled = 0
            var ended = false
            var error: IOException? = null
            var written = 0L
            try {
                // 小さく何度も書くと保存先の手間が増えるので、まとめてから1回で書く
                try {
                    while (filled < limit) {
                        val read = source.read(buffer, filled, limit - filled)
                        if (read < 0) {
                            ended = true
                            break
                        }
                        filled += read
                    }
                } catch (e: IOException) {
                    // 途中で切れても、受け取った分は書いて残す
                    error = e
                }
                if (filled > 0) target.write(state.position, buffer, 0, filled)
                written = filled.toLong()
            } finally {
                // 書き終えてから数える（記録が実際のファイルより先に進まないように）
                state.release(written)
            }
            error?.let { throw it }
            if (ended) break
        }
    }

    private fun request(range: String?, ifRange: String?): Request {
        return baseRequest.newBuilder().apply {
            // 圧縮されると位置がずれるので、送られたままのバイトを受け取る
            header("Accept-Encoding", "identity")
            if (range != null) header("Range", range) else removeHeader("Range")
            if (ifRange != null) header("If-Range", ifRange) else removeHeader("If-Range")
        }.build()
    }

    private fun execute(request: Request): Response {
        val call = client.newCall(request)
        calls.add(call)
        if (stopped) call.cancel()
        return call.execute()
    }

    private fun persist() {
        val parts = synchronized(splitLock) { states.map { it.snapshot() } }
        store.save(SavedProgress(parts, validator))
    }

    private class PartState(part: Part) {
        val index = part.index
        val start = part.start
        val downloaded = AtomicLong(part.downloaded)

        /** 区間の最後の位置。後ろ半分を他の接続に渡すと短くなる。 */
        @Volatile
        var end = part.end
            private set

        /** 読み込み中で、まだ数えていない分 */
        private var reserved = 0

        /** 大きさが分からない区間を最後まで読んだ */
        @Volatile
        var finished = false

        val isOpenEnded: Boolean get() = end < 0
        val position: Long get() = start + downloaded.get()
        val remaining: Long get() = end - start + 1 - downloaded.get()
        val done: Boolean get() = if (isOpenEnded) finished else remaining <= 0

        @Synchronized
        fun reserve(max: Int): Int {
            val n = if (isOpenEnded) max else minOf(max.toLong(), remaining).toInt()
            reserved = n.coerceAtLeast(0)
            return n
        }

        @Synchronized
        fun release(count: Long) {
            downloaded.addAndGet(count)
            reserved = 0
        }

        /** 予約済みの先の残りを半分に分け、後ろ半分の (開始, 終了) を返す。短すぎれば null。 */
        @Synchronized
        fun splitOff(minSize: Long): Pair<Long, Long>? {
            if (isOpenEnded) return null
            val from = position + reserved
            val left = end - from + 1
            if (left < minSize * 2) return null
            val mid = from + left / 2
            val oldEnd = end
            end = mid - 1
            return mid to oldEnd
        }

        @Synchronized
        fun snapshot(): Part {
            val count = downloaded.get()
            val fixedEnd = if (isOpenEnded && finished) start + count - 1 else end
            return Part(index, start, fixedEnd, count)
        }
    }

    /** 途中からの続きが使えず、最初からやり直す必要がある */
    class RestartRequired(message: String) : IOException(message)

    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_PARTIAL = 206
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
    }
}
