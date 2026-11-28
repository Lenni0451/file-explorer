package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.FileSystem
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.io.SequenceInputStream
import java.nio.charset.CodingErrorAction

/** Where text was found in a file: its first matching line (1-based) and a piece of it around the match. */
data class ContentMatch(val line: Int, val snippet: String)

/**
 * Searches inside files for text. Only files that can be text are read (by type, then by their first bytes, so
 * binary files are left after a few KiB); UTF-16 files with a byte order mark are read as such, everything else
 * as UTF-8, which also finds ASCII text in Latin-1 files.
 */
object ContentSearch {
    const val MAX_FILE_SIZE = 32L * 1024 * 1024
    private const val PROBE = 8 * 1024
    private const val SNIPPET = 80
    private val textKinds = setOf(FileKind.TEXT, FileKind.CODE, FileKind.OTHER)

    /** Whether [entry] is worth reading: a text-like type and not too large. */
    fun candidate(entry: FileEntry): Boolean =
        !entry.isDirectory && entry.kind in textKinds && entry.size in 1..MAX_FILE_SIZE

    /** The first line of [entry] that contains [needle], or null. */
    suspend fun firstMatch(fs: FileSystem, entry: FileEntry, needle: String, matchCase: Boolean = false): ContentMatch? {
        if (needle.isEmpty()) return null
        fs.openRead(entry.path).use { input ->
            val head = input.readNBytes(PROBE)
            if (TextFiles.looksBinary(head)) return null
            val bom = TextFiles.bomOf(head)
            val charset = (bom ?: TextEncoding.UTF_8).charset
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            val start = ByteArrayInputStream(head, bom?.bom?.size ?: 0, head.size)
            val reader = BufferedReader(InputStreamReader(SequenceInputStream(start, input), decoder))
            var number = 0
            while (true) {
                if (number % 1024 == 0) currentCoroutineContext().ensureActive()
                val line = reader.readLine() ?: return null
                number++
                val at = line.indexOf(needle, ignoreCase = !matchCase)
                if (at >= 0) return ContentMatch(number, snippet(line, at, needle.length))
            }
        }
    }

    /** About [SNIPPET] characters of [line] with the match in it, cut with "…" where the line goes on. */
    private fun snippet(line: String, at: Int, length: Int): String {
        val trimmedStart = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        var from = maxOf(trimmedStart, at - (SNIPPET - length) / 3)
        val to = minOf(line.length, from + SNIPPET).also { if (it - from < SNIPPET) from = maxOf(trimmedStart, it - SNIPPET) }
        val text = line.substring(from, to).trimEnd()
        return (if (from > trimmedStart) "…" else "") + text + (if (to < line.length) "…" else "")
    }
}
