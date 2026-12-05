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

package jp.hazuki.yuzubrowser.core.cache

import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Reader
import java.io.StringWriter
import java.io.Writer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * *****************************************************************************
 * Taken from the JB source code, can be found in:
 * libcore/luni/src/main/java/libcore/io/DiskLruCache.java
 * or direct link:
 * https://android.googlesource.com/platform/libcore/+/android-4.1.1_r1/luni/src/main/java/libcore/io/DiskLruCache.java
 * *****************************************************************************
 *
 * A cache that uses a bounded amount of space on a filesystem. Each cache
 * entry has a string key and a fixed number of values. Values are byte
 * sequences, accessible as streams or files. Each value must be between `0`
 * and `Integer.MAX_VALUE` bytes in length.
 *
 * The cache stores its data in a directory on the filesystem. This
 * directory must be exclusive to the cache; the cache may delete or overwrite
 * files from its directory. It is an error for multiple processes to use the
 * same cache directory at the same time.
 *
 * This cache limits the number of bytes that it will store on the
 * filesystem. When the number of stored bytes exceeds the limit, the cache will
 * remove entries in the background until the limit is satisfied. The limit is
 * not strict: the cache may temporarily exceed it while waiting for files to be
 * deleted. The limit does not include filesystem overhead or the cache
 * journal so space-sensitive applications should set a conservative limit.
 *
 * Clients call [edit] to create or update the values of an entry. An
 * entry may have only one editor at one time; if a value is not available to be
 * edited then [edit] will return null.
 *  - When an entry is being **created** it is necessary to supply a full set of
 *    values; the empty value should be used as a placeholder if necessary.
 *  - When an entry is being **edited**, it is not necessary to supply data for
 *    every value; values default to their previous value.
 *
 * Every [edit] call must be matched by a call to [Editor.commit] or [Editor.abort].
 * Committing is atomic: a read observes the full set of values as they were before
 * or after the commit, but never a mix of values.
 *
 * Clients call [get] to read a snapshot of an entry. The read will observe the value
 * at the time that [get] was called. Updates and removals after the call do not
 * impact ongoing reads.
 *
 * This class is tolerant of some I/O errors. If files are missing from the
 * filesystem, the corresponding entries will be dropped from the cache. If
 * an error occurs while writing a cache value, the edit will fail silently.
 * Callers should handle other problems by catching `IOException` and
 * responding appropriately.
 */
class DiskLruCache private constructor(
    /** the directory where this cache stores its data */
    val directory: File,
    private val appVersion: Int,
    private val valueCount: Int,
    private val maxSize: Long,
) : Closeable {

    /*
     * This cache uses a journal file named "journal". A typical journal file
     * looks like this:
     *     libcore.io.DiskLruCache
     *     1
     *     100
     *     2
     *
     *     CLEAN 3400330d1dfc7f3f7f4b8d4d803dfcf6 832 21054
     *     DIRTY 335c4c6028171cfddfbaae1a9c313c52
     *     CLEAN 335c4c6028171cfddfbaae1a9c313c52 3934 2342
     *     REMOVE 335c4c6028171cfddfbaae1a9c313c52
     *     DIRTY 1ab96a171faeeee38496d8b330771a7a
     *     CLEAN 1ab96a171faeeee38496d8b330771a7a 1600 234
     *     READ 335c4c6028171cfddfbaae1a9c313c52
     *     READ 3400330d1dfc7f3f7f4b8d4d803dfcf6
     *
     * The first five lines of the journal form its header. They are the
     * constant string "libcore.io.DiskLruCache", the disk cache's version,
     * the application's version, the value count, and a blank line.
     *
     * Each of the subsequent lines in the file is a record of the state of a
     * cache entry. Each line contains space-separated values: a state, a key,
     * and optional state-specific values.
     *   o DIRTY lines track that an entry is actively being created or updated.
     *     Every successful DIRTY action should be followed by a CLEAN or REMOVE
     *     action. DIRTY lines without a matching CLEAN or REMOVE indicate that
     *     temporary files may need to be deleted.
     *   o CLEAN lines track a cache entry that has been successfully published
     *     and may be read. A publish line is followed by the lengths of each of
     *     its values.
     *   o READ lines track accesses for LRU.
     *   o REMOVE lines track entries that have been deleted.
     *
     * The journal file is appended to as cache operations occur. The journal may
     * occasionally be compacted by dropping redundant lines. A temporary file named
     * "journal.tmp" will be used during compaction; that file should be deleted if
     * it exists when the cache is opened.
     */

    private val journalFile = File(directory, JOURNAL_FILE)
    private val journalFileTmp = File(directory, JOURNAL_FILE_TMP)
    private var size: Long = 0
    private var journalWriter: Writer? = null
    private val lruEntries = LinkedHashMap<String, Entry>(0, 0.75f, true)
    private var redundantOpCount = 0
    private var destroied = false
    private var listener: OnTrimCacheListener? = null

    /**
     * To differentiate between old and current snapshots, each entry is given
     * a sequence number each time an edit is committed. A snapshot is stale if
     * its sequence number is not equal to its entry's sequence number.
     */
    private var nextSequenceNumber: Long = 0

    /** This cache uses a single background thread to evict entries. */
    private val executorService: ExecutorService =
        ThreadPoolExecutor(0, 1, 60L, TimeUnit.SECONDS, LinkedBlockingQueue())

    private val cleanupCallable = Callable<Void?> {
        synchronized(this@DiskLruCache) {
            if (journalWriter == null) {
                return@Callable null // closed
            }
            trimToSize()
            if (journalRebuildRequired()) {
                rebuildJournal()
                redundantOpCount = 0
            }
        }
        null
    }

    fun clear() {
        try {
            delete()
            lruEntries.clear()
            redundantOpCount = 0
            size = 0
            nextSequenceNumber = 0
            rebuildJournal()
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    @Throws(IOException::class)
    private fun readJournal() {
        val input: InputStream = BufferedInputStream(FileInputStream(journalFile), IO_BUFFER_SIZE)
        try {
            val magic = readAsciiLine(input)
            val version = readAsciiLine(input)
            val appVersionString = readAsciiLine(input)
            val valueCountString = readAsciiLine(input)
            val blank = readAsciiLine(input)
            if (MAGIC != magic ||
                VERSION_1 != version ||
                appVersion.toString() != appVersionString ||
                valueCount.toString() != valueCountString ||
                "" != blank
            ) {
                throw IOException("unexpected journal header: [$magic, $version, $valueCountString, $blank]")
            }

            while (true) {
                try {
                    readJournalLine(readAsciiLine(input))
                } catch (endOfJournal: EOFException) {
                    break
                }
            }
        } finally {
            closeQuietly(input)
        }
    }

    @Throws(IOException::class)
    private fun readJournalLine(line: String) {
        // Java の String.split と同じく、末尾の空の項目は捨てる
        val parts = line.split(" ").dropLastWhile { it.isEmpty() }
        if (parts.size < 2) {
            throw IOException("unexpected journal line: $line")
        }

        val key = parts[1]
        if (parts[0] == REMOVE && parts.size == 2) {
            lruEntries.remove(key)
            return
        }

        val entry = lruEntries.getOrPut(key) { Entry(key) }

        if (parts[0] == CLEAN && parts.size == 2 + valueCount) {
            entry.readable = true
            entry.currentEditor = null
            entry.setLengths(parts.subList(2, parts.size))
        } else if (parts[0] == DIRTY && parts.size == 2) {
            entry.currentEditor = Editor(entry)
        } else if (parts[0] == READ && parts.size == 2) {
            // this work was already done by calling lruEntries.get()
        } else {
            throw IOException("unexpected journal line: $line")
        }
    }

    /**
     * Computes the initial size and collects garbage as a part of opening the
     * cache. Dirty entries are assumed to be inconsistent and will be deleted.
     */
    @Throws(IOException::class)
    private fun processJournal() {
        deleteIfExists(journalFileTmp)
        val i = lruEntries.values.iterator()
        while (i.hasNext()) {
            val entry = i.next()
            if (entry.currentEditor == null) {
                for (t in 0 until valueCount) {
                    size += entry.lengths[t]
                }
            } else {
                entry.currentEditor = null
                for (t in 0 until valueCount) {
                    deleteIfExists(entry.getCleanFile(t))
                    deleteIfExists(entry.getDirtyFile(t))
                }
                i.remove()
            }
        }
    }

    /**
     * Creates a new journal that omits redundant information. This replaces the
     * current journal if it exists.
     */
    @Synchronized
    @Throws(IOException::class)
    private fun rebuildJournal() {
        journalWriter?.close()

        val writer: Writer = BufferedWriter(FileWriter(journalFileTmp), IO_BUFFER_SIZE)
        writer.write(MAGIC)
        writer.write("\n")
        writer.write(VERSION_1)
        writer.write("\n")
        writer.write(appVersion.toString())
        writer.write("\n")
        writer.write(valueCount.toString())
        writer.write("\n")
        writer.write("\n")

        for (entry in lruEntries.values) {
            if (entry.currentEditor != null) {
                writer.write("$DIRTY ${entry.key}\n")
            } else {
                writer.write("$CLEAN ${entry.key}${entry.getLengths()}\n")
            }
        }

        writer.close()
        if (!journalFileTmp.renameTo(journalFile)) {
            throw IllegalStateException("journal file rename failed : " + journalFile.absolutePath +
                "; directory:" + journalFile.parentFile!!.exists() +
                "; from file:" + journalFileTmp.exists() + "; dest file:" + journalFile.exists())
        }
        journalWriter = BufferedWriter(FileWriter(journalFile, true), IO_BUFFER_SIZE)
    }

    /**
     * Returns a snapshot of the entry named `key`, or null if it doesn't
     * exist is not currently readable. If a value is returned, it is moved to
     * the head of the LRU queue.
     */
    @Synchronized
    @Throws(IOException::class)
    operator fun get(key: String): Snapshot? {
        checkNotClosed()
        validateKey(key)
        val entry = lruEntries[key] ?: return null

        if (!entry.readable) {
            return null
        }

        /*
         * Open all streams eagerly to guarantee that we see a single published
         * snapshot. If we opened streams lazily then the streams could come
         * from different edits.
         */
        val ins = arrayOfNulls<InputStream>(valueCount)
        try {
            for (i in 0 until valueCount) {
                ins[i] = FileInputStream(entry.getCleanFile(i))
            }
        } catch (e: FileNotFoundException) {
            // a file must have been deleted manually!
            return null
        }

        redundantOpCount++
        journalWriter!!.append("$READ ").append(key).append('\n')
        if (journalRebuildRequired()) {
            executorService.submit(cleanupCallable)
        }

        @Suppress("UNCHECKED_CAST")
        return Snapshot(key, entry.sequenceNumber, ins as Array<InputStream>)
    }

    /**
     * Returns an editor for the entry named `key`, or null if another
     * edit is in progress.
     */
    @Throws(IOException::class)
    fun edit(key: String): Editor? = edit(key, ANY_SEQUENCE_NUMBER)

    @Synchronized
    @Throws(IOException::class)
    private fun edit(key: String, expectedSequenceNumber: Long): Editor? {
        checkNotClosed()
        validateKey(key)
        var entry = lruEntries[key]
        if (expectedSequenceNumber != ANY_SEQUENCE_NUMBER &&
            (entry == null || entry.sequenceNumber != expectedSequenceNumber)
        ) {
            return null // snapshot is stale
        }
        if (entry == null) {
            entry = Entry(key)
            lruEntries[key] = entry
        } else if (entry.currentEditor != null) {
            return null // another edit is in progress
        }

        val editor = Editor(entry)
        entry.currentEditor = editor

        // flush the journal before creating files to prevent file leaks
        val writer = journalWriter!!
        writer.write("$DIRTY $key\n")
        writer.flush()
        return editor
    }

    /**
     * Returns the maximum number of bytes that this cache should use to store
     * its data.
     */
    fun maxSize(): Long = maxSize

    /**
     * Returns the number of bytes currently being used to store the values in
     * this cache. This may be greater than the max size if a background
     * deletion is pending.
     */
    @Synchronized
    fun size(): Long = size

    @Synchronized
    @Throws(IOException::class)
    private fun completeEdit(editor: Editor, success: Boolean) {
        val entry = editor.entry
        check(entry.currentEditor === editor)

        // if this edit is creating the entry for the first time, every index must have a value
        if (success && !entry.readable) {
            for (i in 0 until valueCount) {
                if (!entry.getDirtyFile(i).exists()) {
                    editor.abort()
                    throw IllegalStateException("edit didn't create file $i")
                }
            }
        }

        for (i in 0 until valueCount) {
            val dirty = entry.getDirtyFile(i)
            if (success) {
                if (dirty.exists()) {
                    val clean = entry.getCleanFile(i)
                    dirty.renameTo(clean)
                    val oldLength = entry.lengths[i]
                    val newLength = clean.length()
                    entry.lengths[i] = newLength
                    size = size - oldLength + newLength
                }
            } else {
                deleteIfExists(dirty)
            }
        }

        redundantOpCount++
        entry.currentEditor = null
        val writer = journalWriter!!
        if (entry.readable or success) {
            entry.readable = true
            writer.write("$CLEAN ${entry.key}${entry.getLengths()}\n")
            if (success) {
                entry.sequenceNumber = nextSequenceNumber++
            }
        } else {
            lruEntries.remove(entry.key)
            writer.write("$REMOVE ${entry.key}\n")
        }

        if (size > maxSize || journalRebuildRequired()) {
            executorService.submit(cleanupCallable)
        }
    }

    /**
     * We only rebuild the journal when it will halve the size of the journal
     * and eliminate at least 2000 ops.
     */
    private fun journalRebuildRequired(): Boolean {
        val redundantOpCompactThreshold = 2000
        return redundantOpCount >= redundantOpCompactThreshold && redundantOpCount >= lruEntries.size
    }

    /**
     * Drops the entry for `key` if it exists and can be removed. Entries
     * actively being edited cannot be removed.
     *
     * @return true if an entry was removed.
     */
    @Synchronized
    @Throws(IOException::class)
    fun remove(key: String): Boolean {
        checkNotClosed()
        validateKey(key)
        val entry = lruEntries[key]
        if (entry == null || entry.currentEditor != null) {
            return false
        }

        for (i in 0 until valueCount) {
            val file = entry.getCleanFile(i)
            if (!file.delete()) {
                throw IOException("failed to delete $file")
            }
            size -= entry.lengths[i]
            entry.lengths[i] = 0
        }

        redundantOpCount++
        journalWriter!!.append("$REMOVE ").append(key).append('\n')
        lruEntries.remove(key)

        if (journalRebuildRequired()) {
            executorService.submit(cleanupCallable)
        }

        return true
    }

    /**
     * Returns true if this cache has been closed.
     */
    fun isClosed(): Boolean = journalWriter == null

    private fun checkNotClosed() {
        if (journalWriter == null && !destroied) {
            try {
                rebuildJournal()
            } catch (e: IOException) {
                e.printStackTrace()
            }
        }
        checkNotNull(journalWriter) { "cache is closed" }
    }

    /**
     * Force buffered operations to the filesystem.
     */
    @Synchronized
    @Throws(IOException::class)
    fun flush() {
        checkNotClosed()
        trimToSize()
        journalWriter!!.flush()
    }

    /**
     * Closes this cache. Stored values will remain on the filesystem.
     */
    @Synchronized
    @Throws(IOException::class)
    override fun close() {
        val writer = journalWriter ?: return // already closed
        destroied = true
        for (entry in ArrayList(lruEntries.values)) {
            entry.currentEditor?.abort()
        }
        trimToSize()
        writer.close()
        journalWriter = null
    }

    @Throws(IOException::class)
    private fun trimToSize() {
        while (size > maxSize) {
            val toEvict = lruEntries.entries.iterator().next()
            remove(toEvict.key)
            listener?.onTrim(toEvict.key)
        }
    }

    /**
     * Closes the cache and deletes all of its stored values. This will delete
     * all files in the cache directory including files that weren't created by
     * the cache.
     */
    @Throws(IOException::class)
    fun delete() {
        close()
        deleteContents(directory)
    }

    private fun validateKey(key: String) {
        require(!(key.contains(" ") || key.contains("\n") || key.contains("\r"))) {
            "keys must not contain spaces or newlines: \"$key\""
        }
    }

    /**
     * A snapshot of the values for an entry.
     */
    inner class Snapshot internal constructor(
        private val key: String,
        private val sequenceNumber: Long,
        private val ins: Array<InputStream>,
    ) : Closeable {

        /**
         * Returns an editor for this snapshot's entry, or null if either the
         * entry has changed since this snapshot was created or if another edit
         * is in progress.
         */
        @Throws(IOException::class)
        fun edit(): Editor? = this@DiskLruCache.edit(key, sequenceNumber)

        /**
         * Returns the unbuffered stream with the value for `index`.
         */
        fun getInputStream(index: Int): InputStream = ins[index]

        /**
         * Returns the string value for `index`.
         */
        @Throws(IOException::class)
        fun getString(index: Int): String = inputStreamToString(getInputStream(index))

        override fun close() {
            for (input in ins) {
                closeQuietly(input)
            }
        }
    }

    fun setOnTrimCacheListener(listener: OnTrimCacheListener?) {
        this.listener = listener
    }

    /**
     * Edits the values for an entry.
     */
    inner class Editor internal constructor(internal val entry: Entry) {
        private var hasErrors = false

        /**
         * Returns an unbuffered input stream to read the last committed value,
         * or null if no value has been committed.
         */
        @Throws(IOException::class)
        fun newInputStream(index: Int): InputStream? {
            synchronized(this@DiskLruCache) {
                check(entry.currentEditor === this)
                if (!entry.readable) {
                    return null
                }
                return FileInputStream(entry.getCleanFile(index))
            }
        }

        /**
         * Returns the last committed value as a string, or null if no value
         * has been committed.
         */
        @Throws(IOException::class)
        fun getString(index: Int): String? = newInputStream(index)?.let { inputStreamToString(it) }

        /**
         * Returns a new unbuffered output stream to write the value at
         * `index`. If the underlying output stream encounters errors
         * when writing to the filesystem, this edit will be aborted when
         * [commit] is called. The returned output stream does not throw
         * IOExceptions.
         */
        @Throws(IOException::class)
        fun newOutputStream(index: Int): OutputStream {
            synchronized(this@DiskLruCache) {
                check(entry.currentEditor === this)
                return FaultHidingOutputStream(FileOutputStream(entry.getDirtyFile(index)))
            }
        }

        /**
         * Sets the value at `index` to `value`.
         */
        @Throws(IOException::class)
        fun set(index: Int, value: String) {
            var writer: Writer? = null
            try {
                writer = OutputStreamWriter(newOutputStream(index), Charsets.UTF_8)
                writer.write(value)
            } finally {
                closeQuietly(writer)
            }
        }

        /**
         * Commits this edit so it is visible to readers.  This releases the
         * edit lock so another edit may be started on the same key.
         */
        @Throws(IOException::class)
        fun commit() {
            if (hasErrors) {
                completeEdit(this, false)
                remove(entry.key) // the previous entry is stale
            } else {
                completeEdit(this, true)
            }
        }

        /**
         * Aborts this edit. This releases the edit lock so another edit may be
         * started on the same key.
         */
        @Throws(IOException::class)
        fun abort() {
            completeEdit(this, false)
        }

        private inner class FaultHidingOutputStream(out: OutputStream) : FilterOutputStream(out) {
            override fun write(oneByte: Int) {
                try {
                    out.write(oneByte)
                } catch (e: IOException) {
                    hasErrors = true
                }
            }

            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                try {
                    out.write(buffer, offset, length)
                } catch (e: IOException) {
                    hasErrors = true
                }
            }

            override fun close() {
                try {
                    out.close()
                } catch (e: IOException) {
                    hasErrors = true
                }
            }

            override fun flush() {
                try {
                    out.flush()
                } catch (e: IOException) {
                    hasErrors = true
                }
            }
        }
    }

    internal inner class Entry(val key: String) {

        /** Lengths of this entry's files. */
        val lengths = LongArray(valueCount)

        /** True if this entry has ever been published */
        var readable = false

        /** The ongoing edit or null if this entry is not being edited. */
        var currentEditor: Editor? = null

        /** The sequence number of the most recently committed edit to this entry. */
        var sequenceNumber: Long = 0

        fun getLengths(): String = buildString {
            for (size in lengths) {
                append(' ').append(size)
            }
        }

        /**
         * Set lengths using decimal numbers like "10123".
         */
        @Throws(IOException::class)
        fun setLengths(strings: List<String>) {
            if (strings.size != valueCount) {
                throw invalidLengths(strings)
            }

            try {
                for (i in strings.indices) {
                    lengths[i] = strings[i].toLong()
                }
            } catch (e: NumberFormatException) {
                throw invalidLengths(strings)
            }
        }

        private fun invalidLengths(strings: List<String>): IOException =
            IOException("unexpected journal line: " + strings.joinToString(", ", "[", "]"))

        fun getCleanFile(i: Int): File = File(directory, "$key.$i")

        fun getDirtyFile(i: Int): File = File(directory, "$key.$i.tmp")
    }

    fun interface OnTrimCacheListener {
        fun onTrim(key: String)
    }

    companion object {
        private const val JOURNAL_FILE = "journal"
        private const val JOURNAL_FILE_TMP = "journal.tmp"
        private const val MAGIC = "libcore.io.DiskLruCache"
        private const val VERSION_1 = "1"
        private const val ANY_SEQUENCE_NUMBER: Long = -1
        private const val CLEAN = "CLEAN"
        private const val DIRTY = "DIRTY"
        private const val REMOVE = "REMOVE"
        private const val READ = "READ"
        private const val IO_BUFFER_SIZE = 8 * 1024

        /**
         * Returns the remainder of 'reader' as a string, closing it when done.
         */
        @JvmStatic
        @Throws(IOException::class)
        fun readFully(reader: Reader): String {
            reader.use {
                val writer = StringWriter()
                val buffer = CharArray(1024)
                while (true) {
                    val count = it.read(buffer)
                    if (count == -1) break
                    writer.write(buffer, 0, count)
                }
                return writer.toString()
            }
        }

        /**
         * Returns the ASCII characters up to but not including the next "\r\n", or
         * "\n".
         *
         * @throws EOFException if the stream is exhausted before the next newline
         * character.
         */
        @JvmStatic
        @Throws(IOException::class)
        fun readAsciiLine(input: InputStream): String {
            // TODO: support UTF-8 here instead
            val result = StringBuilder(80)
            while (true) {
                val c = input.read()
                if (c == -1) {
                    throw EOFException()
                } else if (c == '\n'.code) {
                    break
                }
                result.append(c.toChar())
            }
            val length = result.length
            if (length > 0 && result[length - 1] == '\r') {
                result.setLength(length - 1)
            }
            return result.toString()
        }

        /**
         * Closes 'closeable', ignoring any checked exceptions. Does nothing if 'closeable' is null.
         */
        @JvmStatic
        fun closeQuietly(closeable: Closeable?) {
            if (closeable != null) {
                try {
                    closeable.close()
                } catch (rethrown: RuntimeException) {
                    throw rethrown
                } catch (ignored: Exception) {
                }
            }
        }

        @Throws(IOException::class)
        private fun deleteIfExists(file: File) {
            if (file.exists() && !file.delete()) {
                throw IOException()
            }
        }

        /**
         * Recursively delete everything in `dir`.
         */
        // TODO: this should specify paths as Strings rather than as Files
        @JvmStatic
        @Throws(IOException::class)
        fun deleteContents(dir: File) {
            val files = dir.listFiles() ?: throw IllegalArgumentException("not a directory: $dir")
            for (file in files) {
                if (file.isDirectory) {
                    deleteContents(file)
                }
                val name = file.name
                if (name == "indexTable" || name == "indexTable-journal") {
                    continue
                }
                if (!file.delete()) {
                    throw IOException("failed to delete file: $file")
                }
            }
        }

        /**
         * Opens the cache in `directory`, creating a cache if none exists
         * there.
         *
         * @param directory  a writable directory
         * @param appVersion the application version
         * @param valueCount the number of values per cache entry. Must be positive.
         * @param maxSize    the maximum number of bytes this cache should use to store
         * @throws IOException if reading or writing the cache directory fails
         */
        @JvmStatic
        @Throws(IOException::class)
        fun open(directory: File, appVersion: Int, valueCount: Int, maxSize: Long): DiskLruCache {
            require(maxSize > 0) { "maxSize <= 0" }
            require(valueCount > 0) { "valueCount <= 0" }

            // prefer to pick up where we left off
            var cache = DiskLruCache(directory, appVersion, valueCount, maxSize)
            if (cache.journalFile.exists()) {
                try {
                    cache.readJournal()
                    cache.processJournal()
                    cache.journalWriter = BufferedWriter(FileWriter(cache.journalFile, true), IO_BUFFER_SIZE)
                    return cache
                } catch (journalIsCorrupt: IOException) {
                    cache.delete()
                }
            }

            // create a new empty cache
            directory.mkdirs()
            cache = DiskLruCache(directory, appVersion, valueCount, maxSize)
            cache.rebuildJournal()
            return cache
        }

        @Throws(IOException::class)
        private fun inputStreamToString(input: InputStream): String =
            readFully(InputStreamReader(input, Charsets.UTF_8))
    }
}
