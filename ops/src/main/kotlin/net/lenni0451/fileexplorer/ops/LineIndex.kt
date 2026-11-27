package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsPath
import kotlin.coroutines.coroutineContext

/**
 * Where the lines of a (large) text file start, for showing any line without reading the whole file. Only the
 * start of every [STEP]th line is kept, so even files with hundreds of millions of lines need little memory;
 * the lines in between are found by reading forward from the closest kept one.
 *
 * Works on the bytes, so it fits encodings in which a line break is the single byte `\n` (UTF-8, Latin-1, ...).
 */
class LineIndex private constructor(
    val bytes: PagedBytes,
    private val checkpoints: LongArray,
    val lineCount: Int,
) {
    /** Byte offset at which line [line] (0-based) starts. */
    suspend fun lineStart(line: Int): Long {
        require(line in 0 until lineCount) { "No line $line" }
        var offset = checkpoints[line / STEP]
        var remaining = line % STEP
        while (remaining > 0) {
            offset = nextLineStart(offset)
            remaining--
        }
        return offset
    }

    /**
     * The bytes of line [line] without its line break (`\n` or `\r\n`), at most [maxBytes] of them. The second
     * value is true if the line was longer and got cut.
     */
    suspend fun line(line: Int, maxBytes: Int = MAX_LINE): Pair<ByteArray, Boolean> {
        val start = lineStart(line)
        val end = if (line + 1 < lineCount) lineStart(line + 1) else bytes.size
        var length = end - start
        if (length > 0 && byteAt(start + length - 1) == NL) length--
        if (length > 0 && byteAt(start + length - 1) == CR) length--
        val cut = length > maxBytes
        return bytes.read(start, minOf(length, maxBytes.toLong()).toInt()) to cut
    }

    /** The line that contains byte [offset]. */
    suspend fun lineAt(offset: Long): Int {
        // The last checkpoint at or before the offset, then forward line by line.
        var low = 0
        var high = checkpoints.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (checkpoints[mid] <= offset) low = mid else high = mid - 1
        }
        var line = low * STEP
        var start = checkpoints[low]
        while (line + 1 < lineCount) {
            val next = nextLineStart(start)
            if (next > offset) break
            start = next
            line++
        }
        return line
    }

    private suspend fun byteAt(offset: Long): Byte = bytes.read(offset, 1)[0]

    /** The start of the line after the one starting at [offset] (the end of the file for the last one). */
    private suspend fun nextLineStart(offset: Long): Long {
        var position = offset
        while (position < bytes.size) {
            val chunk = bytes.read(position, SCAN)
            for (i in chunk.indices) if (chunk[i] == NL) return position + i + 1
            position += chunk.size
            if (chunk.isEmpty()) break
        }
        return bytes.size
    }

    companion object {
        const val STEP = 64
        const val MAX_LINE = 16 * 1024
        private const val SCAN = 4096
        private const val NL = '\n'.code.toByte()
        private const val CR = '\r'.code.toByte()

        /** Reads the file once from start to end. [progress] gets the bytes read so far. */
        suspend fun build(fs: FileSystem, path: VfsPath, bytes: PagedBytes, progress: (Long) -> Unit = {}): LineIndex =
            withContext(Dispatchers.IO) {
                var checkpoints = LongArray(1024)
                var kept = 1 // line 0 starts at 0
                var lines = 1
                var position = 0L
                val buffer = ByteArray(256 * 1024)
                fs.openRead(path).use { input ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        for (i in 0 until read) {
                            if (buffer[i] != NL) continue
                            val next = position + i + 1
                            if (next >= bytes.size) continue // a final line break doesn't start another line
                            if (lines % STEP == 0) {
                                if (kept == checkpoints.size) checkpoints = checkpoints.copyOf(kept * 2)
                                checkpoints[kept++] = next
                            }
                            lines++
                        }
                        position += read
                        progress(position)
                    }
                }
                LineIndex(bytes, checkpoints.copyOf(kept), if (bytes.size == 0L) 0 else lines)
            }
    }
}
