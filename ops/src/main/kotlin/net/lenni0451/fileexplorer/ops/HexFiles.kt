package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.DiscardableStream
import net.lenni0451.fileexplorer.vfs.Capability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.SortedMap
import kotlin.coroutines.coroutineContext

/** Random access to the bytes of a file of [size] bytes. */
interface ByteSource {
    val size: Long

    /** Up to [length] bytes from [offset] (fewer only at the end of the file). */
    suspend fun read(offset: Long, length: Int): ByteArray
}

/**
 * Reads a file of any size in pages, keeping the most recently used ones. Any file system works; on the ones
 * without fast offset reads (archives) jumping around is slower, but still correct.
 */
class PagedBytes(
    private val fs: FileSystem,
    private val path: VfsPath,
    override val size: Long,
    val pageSize: Int = 64 * 1024,
    private val maxPages: Int = 48,
) : ByteSource {
    private val pages = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > maxPages
    }
    private val mutex = Mutex()

    /** The byte at [offset] if its page is loaded, without waiting. */
    fun cached(offset: Long): Byte? {
        val page = synchronized(pages) { pages[offset / pageSize] } ?: return null
        val index = (offset % pageSize).toInt()
        return if (index < page.size) page[index] else null
    }

    fun isLoaded(offset: Long): Boolean = synchronized(pages) { pages.containsKey(offset / pageSize) }

    suspend fun page(index: Long): ByteArray {
        synchronized(pages) { pages[index] }?.let { return it }
        return mutex.withLock {
            synchronized(pages) { pages[index] }?.let { return@withLock it }
            val start = index * pageSize
            val length = minOf(pageSize.toLong(), size - start).coerceAtLeast(0).toInt()
            val bytes = withContext(Dispatchers.IO) { fs.openRead(path, start).use { it.readUpTo(length) } }
            synchronized(pages) { pages[index] = bytes }
            bytes
        }
    }

    override suspend fun read(offset: Long, length: Int): ByteArray {
        val end = minOf(size, offset + length)
        if (end <= offset) return ByteArray(0)
        val out = ByteArray((end - offset).toInt())
        var position = offset
        while (position < end) {
            val page = page(position / pageSize)
            val inPage = (position % pageSize).toInt()
            val count = minOf((end - position).toInt(), page.size - inPage)
            if (count <= 0) break
            page.copyInto(out, (position - offset).toInt(), inPage, inPage + count)
            position += count
        }
        return out
    }

    /** Forgets all pages (after the file was saved). */
    fun clear() = synchronized(pages) { pages.clear() }
}

/** [base] with [edits] (offset to new value) applied on top. */
class PatchedBytes(private val base: ByteSource, private val edits: () -> SortedMap<Long, Byte>) : ByteSource {
    override val size: Long get() = base.size

    override suspend fun read(offset: Long, length: Int): ByteArray {
        val bytes = base.read(offset, length)
        val changes = edits()
        if (changes.isNotEmpty()) {
            for ((at, value) in changes.subMap(offset, offset + bytes.size)) bytes[(at - offset).toInt()] = value
        }
        return bytes
    }
}

object HexFiles {
    private const val CHUNK = 256 * 1024

    /**
     * The first offset of [pattern] in [source] at or after [from] ([forward]) or at or before it, or -1.
     * Reads in chunks that overlap by the pattern's length, so matches across chunk borders are found.
     */
    suspend fun find(source: ByteSource, pattern: ByteArray, from: Long, forward: Boolean): Long {
        if (pattern.isEmpty() || pattern.size > source.size) return -1
        val last = source.size - pattern.size // last possible start
        if (forward) {
            var start = from.coerceAtLeast(0)
            while (start <= last) {
                coroutineContext.ensureActive()
                val chunk = source.read(start, CHUNK + pattern.size - 1)
                val hit = indexOf(chunk, pattern, 0, chunk.size - pattern.size)
                if (hit >= 0) return start + hit
                start += CHUNK
            }
        } else {
            var end = minOf(from, last) // last start to look at
            while (end >= 0) {
                coroutineContext.ensureActive()
                val start = (end - CHUNK + 1).coerceAtLeast(0)
                val chunk = source.read(start, (end - start).toInt() + pattern.size)
                val hit = lastIndexOf(chunk, pattern, (end - start).toInt())
                if (hit >= 0) return start + hit
                end = start - 1
            }
        }
        return -1
    }

    private fun indexOf(data: ByteArray, pattern: ByteArray, from: Int, lastStart: Int): Int {
        outer@ for (i in from..lastStart) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }

    private fun lastIndexOf(data: ByteArray, pattern: ByteArray, lastStart: Int): Int {
        outer@ for (i in minOf(lastStart, data.size - pattern.size) downTo 0) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }

    /** "4F 6b" or "4f6B" to bytes; null if it isn't hex (or has an odd number of digits). */
    fun parseHex(text: String): ByteArray? {
        val digits = text.filterNot { it.isWhitespace() }
        if (digits.isEmpty() || digits.length % 2 != 0) return null
        return ByteArray(digits.length / 2) { i ->
            val hi = Character.digit(digits[i * 2], 16)
            val lo = Character.digit(digits[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            ((hi shl 4) or lo).toByte()
        }
    }

    /**
     * Writes [edits] into the file at [path]. A local file ([localFile]) is changed in place; anything else is
     * written to a temporary file next to it that then replaces the original.
     */
    suspend fun save(fs: FileSystem, path: VfsPath, edits: SortedMap<Long, Byte>, localFile: File?) {
        if (edits.isEmpty()) return
        if (localFile != null && localFile.canWrite()) {
            withContext(Dispatchers.IO) {
                RandomAccessFile(localFile, "rw").use { raf ->
                    for ((offset, value) in edits) {
                        raf.seek(offset)
                        raf.write(value.toInt())
                    }
                }
            }
            return
        }
        // In a zip the new content only replaces the old once complete: written in place (renaming is the slow part).
        val temp = if (Capability.WRITE_ON_CLOSE in fs.capabilities) path else FileReplacement.temporarySibling(path, ".fe-hex")
        try {
            fs.openRead(path).use { input ->
                fs.openWrite(temp).use { output ->
                    try {
                        val buffer = ByteArray(CHUNK)
                        var position = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            for ((at, value) in edits.subMap(position, position + read)) buffer[(at - position).toInt()] = value
                            output.write(buffer, 0, read)
                            position += read
                        }
                    } catch (e: Throwable) {
                        // Written in place (zip): dropped instead of replacing the file with half of it.
                        (output as? DiscardableStream)?.discard()
                        throw e
                    }
                }
            }
        } catch (e: Exception) {
            if (temp != path) runCatching { fs.delete(temp) }
            throw e
        }
        if (temp == path) return
        FileReplacement.commit(fs, temp, path, overwrite = true)
    }
}

/** Reads [length] bytes, or fewer at the end of the stream. */
private fun InputStream.readUpTo(length: Int): ByteArray {
    val out = ByteArray(length)
    var done = 0
    while (done < length) {
        val read = try {
            read(out, done, length - done)
        } catch (e: IOException) {
            throw VfsException.Io(e.message ?: "read failed", e)
        }
        if (read < 0) break
        done += read
    }
    return if (done == length) out else out.copyOf(done)
}
