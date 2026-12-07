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

import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** 落としたデータの書き先 */
interface DownloadTarget : Closeable {
    /** 好きな位置に書けるか。書けないときは1本で前から順に落とす。 */
    val supportsRandomAccess: Boolean

    /** 複数の区間から同時に呼ばれる（位置が重ならない）。 */
    @Throws(IOException::class)
    fun write(position: Long, data: ByteArray, offset: Int, length: Int)

    @Throws(IOException::class)
    fun length(): Long

    @Throws(IOException::class)
    fun truncate(size: Long)

    /** 書いた内容を記憶装置まで送る */
    @Throws(IOException::class)
    fun sync()
}

/** 位置を指定して書けるファイル（ふつうのファイル、MediaStore、端末内のフォルダ） */
class FileChannelTarget(
    private val channel: FileChannel,
    private val onSync: () -> Unit = {},
    private val onClose: () -> Unit = {},
) : DownloadTarget {
    override val supportsRandomAccess: Boolean get() = true

    override fun write(position: Long, data: ByteArray, offset: Int, length: Int) {
        val buffer = ByteBuffer.wrap(data, offset, length)
        var pos = position
        while (buffer.hasRemaining()) {
            pos += channel.write(buffer, pos)
        }
    }

    override fun length(): Long = channel.size()

    override fun truncate(size: Long) {
        if (channel.size() > size) channel.truncate(size)
    }

    override fun sync() {
        channel.force(false)
        onSync()
    }

    override fun close() {
        try {
            channel.close()
        } finally {
            onClose()
        }
    }
}

/**
 * 前から順にしか書けない書き先（位置の指定に対応しない保存先）。
 * 書けるのは今の末尾だけで、短くできるのは 0（作り直し）だけ。
 */
class SequentialTarget(
    private var existingLength: Long,
    private val open: (append: Boolean) -> OutputStream,
) : DownloadTarget {
    private var stream: OutputStream? = null
    private var written = existingLength

    override val supportsRandomAccess: Boolean get() = false

    @Synchronized
    override fun write(position: Long, data: ByteArray, offset: Int, length: Int) {
        if (position != written) throw IOException("Sequential target: write at $position but end is $written")
        val out = stream ?: open(true).also { stream = it }
        out.write(data, offset, length)
        written += length
    }

    @Synchronized
    override fun length(): Long = written

    @Synchronized
    override fun truncate(size: Long) {
        if (size >= written) return
        if (size != 0L) throw IOException("Sequential target can only be truncated to 0")
        stream?.close()
        stream = open(false)
        written = 0
        existingLength = 0
    }

    @Synchronized
    override fun sync() {
        stream?.flush()
    }

    @Synchronized
    override fun close() {
        stream?.close()
        stream = null
    }
}
