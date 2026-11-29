package net.lenni0451.fileexplorer.vfs.archive

import com.github.junrar.Archive
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.UnsupportedRarVersionException
import com.github.junrar.exception.WrongPasswordException
import com.github.junrar.rarfile.FileHeader
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.FileHeader as ZipHeader
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One entry as stored in the archive. [path] is normalized: `dir/sub/file`, no leading or trailing slash. */
internal class ArcEntry(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val encrypted: Boolean,
    /** Position in the archive, for formats that can only be read front to back. */
    val ordinal: Int,
    val ref: Any?,
)

/** Thrown by readers; the file system turns it into a VfsException with the archive's path. */
internal class NeedsPassword(val wrong: Boolean) : IOException()

internal class UnsupportedArchive(message: String) : IOException(message)

internal interface ArchiveReader : Closeable {
    val entries: List<ArcEntry>

    /**
     * Opens a file entry. Safe to call from several threads. [check] throws once the caller gave up; it is called
     * while formats that can't seek read their way to the entry.
     */
    fun open(entry: ArcEntry, check: () -> Unit = {}): InputStream

    /**
     * Opens a file entry at [offset] without reading what comes before it, or returns null if this entry can't
     * be read that way (compressed or encrypted). Lets media players seek in uncompressed entries.
     */
    fun openAt(entry: ArcEntry, offset: Long): InputStream? = null
}

/** [length] bytes of [file] from [start] on, read straight from the file. */
private class RangeInputStream(file: File, start: Long, private var remaining: Long) : InputStream() {
    private val raf = RandomAccessFile(file, "r").apply { seek(start) }

    override fun read(): Int {
        if (remaining <= 0) return -1
        return raf.read().also { if (it >= 0) remaining-- }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remaining <= 0) return -1
        val read = raf.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (read > 0) remaining -= read
        return read
    }

    override fun skip(n: Long): Long {
        val skip = n.coerceIn(0, remaining)
        raf.seek(raf.filePointer + skip)
        remaining -= skip
        return skip
    }

    override fun available(): Int = remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    override fun close() = raf.close()
}

/** [check] throws once the caller gave up; it is called regularly while the archive is indexed. */
internal fun openReader(format: ArchiveFormat, file: File, password: String?, tempDir: File, check: () -> Unit = {}): ArchiveReader =
    when (format) {
        ArchiveFormat.ZIP -> ZipReader(file, password)
        ArchiveFormat.SEVEN_Z -> SevenZReader(file, password, tempDir)
        ArchiveFormat.RAR -> RarReader(file, password, tempDir)
        ArchiveFormat.TAR -> PlainTarReader(file)
        ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_XZ -> TarReader(file, format, tempDir, check)
        ArchiveFormat.GZ, ArchiveFormat.BZ2, ArchiveFormat.XZ -> SingleFileReader(file, format)
    }

/** Calls [check] before every read, so long sequential reads stop soon after their caller gave up. */
private class CheckedInputStream(input: InputStream, private val check: () -> Unit) : FilterInputStream(input) {
    override fun read(): Int {
        check()
        return super.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        check()
        return super.read(b, off, len)
    }

    override fun skip(n: Long): Long {
        check()
        return super.skip(n)
    }
}

/**
 * Normalizes an entry name. Returns null for names that would escape the archive ("..") or are empty,
 * so a malicious archive can never point outside of its own tree.
 */
internal fun normalizeEntryName(raw: String): String? {
    val segments = raw.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
    if (segments.isEmpty() || segments.any { it == ".." || '\u0000' in it }) return null
    return segments.joinToString("/")
}

private fun decompress(format: ArchiveFormat, input: InputStream): InputStream {
    val buffered = BufferedInputStream(input, 1 shl 16)
    return when (format) {
        ArchiveFormat.TAR_GZ, ArchiveFormat.GZ -> GzipCompressorInputStream(buffered, true)
        ArchiveFormat.TAR_BZ2, ArchiveFormat.BZ2 -> BZip2CompressorInputStream(buffered, true)
        ArchiveFormat.TAR_XZ, ArchiveFormat.XZ -> XZInputStream(buffered)
        else -> buffered
    }
}

/** The temporary file couldn't be written (e.g. no space left), which says nothing about the archive or its password. */
private class SpoolFailed(cause: IOException) : IOException("Could not write a temporary file: ${cause.message}", cause)

private inline fun <T> spooling(block: () -> T): T = try {
    block()
} catch (e: IOException) {
    throw SpoolFailed(e)
}

/** Copies [input] into a temporary file that is deleted when the returned stream is closed. */
private fun spool(input: InputStream, tempDir: File, check: () -> Unit): InputStream {
    tempDir.mkdirs()
    val temp = spooling { File.createTempFile("entry", ".tmp", tempDir) }
    try {
        spooling { temp.outputStream() }.use { file ->
            val output = object : OutputStream() {
                override fun write(b: Int) = spooling { file.write(b) }
                override fun write(b: ByteArray, off: Int, len: Int) = spooling { file.write(b, off, len) }
            }
            CheckedInputStream(input, check).copyTo(output, 1 shl 16)
        }
    } catch (e: Throwable) {
        temp.delete()
        throw e
    }
    return object : FileInputStream(temp) {
        override fun close() {
            super.close()
            temp.delete()
        }
    }
}

// --- zip (zip4j: also reads ZipCrypto and AES encrypted entries) ---

private class ZipReader(private val file: File, private val password: String?) : ArchiveReader {
    private val zip = ZipFile(file, password?.toCharArray())

    override val entries: List<ArcEntry> = try {
        zip.fileHeaders.mapIndexedNotNull { i, h ->
            val name = normalizeEntryName(h.fileName) ?: return@mapIndexedNotNull null
            ArcEntry(name, h.isDirectory, h.uncompressedSize, h.lastModifiedTimeEpoch, h.isEncrypted, i, h)
        }
    } catch (e: ZipException) {
        throw IOException(e.message, e)
    }

    override fun open(entry: ArcEntry, check: () -> Unit): InputStream {
        if (entry.encrypted && password == null) throw NeedsPassword(wrong = false)
        return try {
            zip.getInputStream(entry.ref as ZipHeader)
        } catch (e: ZipException) {
            if (e.type == ZipException.Type.WRONG_PASSWORD) throw NeedsPassword(wrong = true)
            throw IOException(e.message, e)
        }
    }

    override fun openAt(entry: ArcEntry, offset: Long): InputStream? {
        val header = entry.ref as ZipHeader
        if (header.isEncrypted || header.compressionMethod != CompressionMethod.STORE || offset > entry.size) return null
        // The data follows the local header, whose name and extra field may differ from the central directory's.
        val dataStart = RandomAccessFile(file, "r").use { raf ->
            raf.seek(header.offsetLocalHeader)
            val local = ByteArray(LOCAL_HEADER_SIZE)
            raf.readFully(local)
            val le = ByteBuffer.wrap(local).order(ByteOrder.LITTLE_ENDIAN)
            if (le.getInt(0) != LOCAL_HEADER_SIGNATURE) return null
            header.offsetLocalHeader + LOCAL_HEADER_SIZE + (le.getShort(26).toInt() and 0xFFFF) + (le.getShort(28).toInt() and 0xFFFF)
        }
        return RangeInputStream(file, dataStart + offset, entry.size - offset)
    }

    override fun close() = zip.close()

    private companion object {
        const val LOCAL_HEADER_SIZE = 30
        const val LOCAL_HEADER_SIGNATURE = 0x04034b50
    }
}

// --- 7z: not thread-safe and solid, so entries are read one at a time into temp files ---

private class SevenZReader(file: File, password: String?, private val tempDir: File) : ArchiveReader {
    private val sevenZ: SevenZFile = try {
        SevenZFile.builder().setFile(file).apply { if (password != null) setPassword(password) }.get()
    } catch (_: PasswordRequiredException) {
        throw NeedsPassword(wrong = false)
    } catch (e: IOException) {
        // Encrypted headers with a wrong password decode to garbage.
        if (password != null) throw NeedsPassword(wrong = true) else throw e
    }
    private val hasPassword = password != null

    override val entries: List<ArcEntry> = sevenZ.entries.mapIndexedNotNull { i, e ->
        val name = normalizeEntryName(e.name ?: return@mapIndexedNotNull null) ?: return@mapIndexedNotNull null
        val modified = if (e.hasLastModifiedDate) e.lastModifiedTime.toMillis() else 0L
        ArcEntry(name, e.isDirectory, if (e.isDirectory) -1 else e.size, modified, encrypted = false, ordinal = i, ref = e)
    }

    override fun open(entry: ArcEntry, check: () -> Unit): InputStream = synchronized(this) {
        try {
            sevenZ.getInputStream(entry.ref as SevenZArchiveEntry).use { spool(it, tempDir, check) }
        } catch (_: PasswordRequiredException) {
            throw NeedsPassword(wrong = false)
        } catch (e: SpoolFailed) {
            throw e
        } catch (e: IOException) {
            // A wrong password decodes to garbage, which fails in all sorts of ways.
            if (hasPassword) throw NeedsPassword(wrong = true) else throw e
        }
    }

    override fun close() = sevenZ.close()
}

// --- rar (junrar, RAR 1.5 - 4; RAR5 is not supported by any Java library) ---

private class RarReader(file: File, private val password: String?, private val tempDir: File) : ArchiveReader {
    private val archive: Archive = try {
        Archive(file, password)
    } catch (_: UnsupportedRarVersionException) {
        throw UnsupportedArchive("RAR5")
    } catch (_: UnsupportedRarEncryptedException) {
        throw NeedsPassword(wrong = password != null)
    } catch (_: WrongPasswordException) {
        throw NeedsPassword(wrong = true)
    } catch (e: com.github.junrar.exception.RarException) {
        throw IOException(e.message, e)
    }

    override val entries: List<ArcEntry> = archive.fileHeaders.mapIndexedNotNull { i, h ->
        val name = normalizeEntryName(h.fileName) ?: return@mapIndexedNotNull null
        ArcEntry(name, h.isDirectory, h.fullUnpackSize, h.mTime?.time ?: 0L, h.isEncrypted, i, h)
    }

    override fun open(entry: ArcEntry, check: () -> Unit): InputStream = synchronized(this) {
        if (entry.encrypted && password == null) throw NeedsPassword(wrong = false)
        tempDir.mkdirs()
        val temp = File.createTempFile("entry", ".tmp", tempDir)
        try {
            temp.outputStream().use { archive.extractFile(entry.ref as FileHeader, it) }
        } catch (e: WrongPasswordException) {
            temp.delete()
            throw NeedsPassword(wrong = true)
        } catch (e: com.github.junrar.exception.RarException) {
            temp.delete()
            throw IOException(e.message, e)
        }
        object : FileInputStream(temp) {
            override fun close() {
                super.close()
                temp.delete()
            }
        }
    }

    override fun close() = archive.close()
}

// --- plain tar: random access, so listing only reads the headers and entries open without extracting ---

private class PlainTarReader(private val file: File) : ArchiveReader {
    private val tar = TarFile(file)

    override val entries: List<ArcEntry> = tar.entries.mapIndexedNotNull { i, e ->
        val name = normalizeEntryName(e.name) ?: return@mapIndexedNotNull null
        if (!e.isFile && !e.isDirectory) return@mapIndexedNotNull null
        ArcEntry(name, e.isDirectory, if (e.isDirectory) -1 else e.size, e.modTime.time, false, i, e)
    }

    // TarFile's entry streams move one shared file position without locking.
    override fun open(entry: ArcEntry, check: () -> Unit): InputStream {
        val input = synchronized(this) { tar.getInputStream(entry.ref as TarArchiveEntry) }
        val lock = this
        return object : FilterInputStream(input) {
            override fun read(): Int = synchronized(lock) { super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = synchronized(lock) { super.read(b, off, len) }
            override fun skip(n: Long): Long = synchronized(lock) { super.skip(n) }
        }
    }

    override fun openAt(entry: ArcEntry, offset: Long): InputStream? {
        val tarEntry = entry.ref as TarArchiveEntry
        if (tarEntry.isSparse || offset > entry.size || tarEntry.dataOffset < 0) return null
        return RangeInputStream(file, tarEntry.dataOffset + offset, entry.size - offset)
    }

    override fun close() = tar.close()
}

// --- compressed tar: sequential only, so a cursor is kept for in-order reads ---

private class TarReader(
    private val file: File,
    private val format: ArchiveFormat,
    private val tempDir: File,
    indexCheck: () -> Unit,
) : ArchiveReader {
    private var cursor: TarArchiveInputStream? = null
    private var cursorOrdinal = -1

    /** The check of whoever reads right now; the cursor outlives single callers. */
    @Volatile private var activeCheck: () -> Unit = indexCheck

    override val entries: List<ArcEntry> = buildList {
        // Listing a compressed tar means decompressing all of it, which can take a while for big ones.
        newStream().use { tar ->
            var ordinal = 0
            while (true) {
                val e = tar.nextEntry ?: break
                val name = normalizeEntryName(e.name)
                if (name != null && (e.isFile || e.isDirectory)) {
                    add(ArcEntry(name, e.isDirectory, if (e.isDirectory) -1 else e.size, e.modTime.time, false, ordinal, null))
                }
                ordinal++
            }
        }
        activeCheck = {}
    }

    private fun newStream() = TarArchiveInputStream(decompress(format, CheckedInputStream(FileInputStream(file)) { activeCheck() }))

    /** Reading in archive order (as an extraction does) only ever moves forward through the file. */
    override fun open(entry: ArcEntry, check: () -> Unit): InputStream = synchronized(this) {
        activeCheck = check
        var tar = cursor
        if (tar == null || cursorOrdinal >= entry.ordinal) {
            tar?.close()
            tar = newStream()
            cursor = tar
            cursorOrdinal = -1
        }
        while (cursorOrdinal < entry.ordinal) {
            tar.nextEntry ?: throw IOException("Entry vanished: ${entry.path}")
            cursorOrdinal++
        }
        try {
            spool(tar, tempDir, check)
        } catch (e: Throwable) {
            // Stopped in the middle of an entry: start over next time.
            tar.close()
            cursor = null
            throw e
        }
    }

    override fun close() {
        synchronized(this) { cursor?.close() }
    }
}

// --- a single compressed file ---

private class SingleFileReader(private val file: File, private val format: ArchiveFormat) : ArchiveReader {
    override val entries: List<ArcEntry> = listOf(
        ArcEntry(
            path = normalizeEntryName(file.name.substringBeforeLast('.')) ?: "content",
            isDirectory = false,
            size = -1,
            lastModified = file.lastModified(),
            encrypted = false,
            ordinal = 0,
            ref = null,
        ),
    )

    override fun open(entry: ArcEntry, check: () -> Unit): InputStream = decompress(format, FileInputStream(file))

    override fun close() = Unit
}
