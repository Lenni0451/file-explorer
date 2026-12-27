package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipParameters
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.tukaani.xz.LZMA2Options
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.util.Date

/** Writes the entries of a new archive, one after another. */
internal interface ArchiveWriter : Closeable {
    /** [name] uses '/' separators; folders end with '/'. [size] is only needed (and must be exact) for tar files. */
    fun putEntry(name: String, isDirectory: Boolean, size: Long, lastModified: Long)
    fun write(buffer: ByteArray, offset: Int, length: Int)
    fun closeEntry()

    /** Writes what is still buffered and finishes the archive; [close] alone may discard it (7z). */
    fun finish()

    /** Whether every file must have exactly the size given to [putEntry] (tar, stored zip entries). */
    val needsExactSizes: Boolean get() = false

    /** Where the finished archive was built if it couldn't be streamed to the output; the caller copies it over. */
    val spooled: File? get() = null

    companion object {
        /**
         * A writer for [format]. Formats that can be streamed write to [output]. 7z needs to seek back to its
         * header, so it is built in [scratch] instead (see [spooled]).
         */
        fun create(format: CompressFormat, level: CompressLevel, password: String?, output: OutputStream, scratch: () -> File): ArchiveWriter =
            when (format) {
                CompressFormat.ZIP -> ZipWriter(output, level, password)
                CompressFormat.SEVEN_Z -> SevenZWriter(scratch(), level)
                CompressFormat.TAR -> TarWriter(output)
                CompressFormat.TAR_GZ -> TarWriter(GzipCompressorOutputStream(output, GzipParameters().apply { compressionLevel = gzipLevel(level) }))
                CompressFormat.TAR_BZ2 -> TarWriter(BZip2CompressorOutputStream(output, bzip2BlockSize(level)))
                CompressFormat.TAR_XZ -> TarWriter(XZCompressorOutputStream(output, xzPreset(level)))
            }

        fun gzipLevel(level: CompressLevel) = when (level) {
            CompressLevel.STORE -> 0
            CompressLevel.FASTEST -> 1
            CompressLevel.FAST -> 3
            CompressLevel.NORMAL -> 6
            CompressLevel.MAXIMUM -> 9
        }

        /** bzip2 always compresses; its block size (100k units) is what the level changes. */
        fun bzip2BlockSize(level: CompressLevel) = when (level) {
            CompressLevel.STORE, CompressLevel.FASTEST -> 1
            CompressLevel.FAST -> 3
            CompressLevel.NORMAL -> 6
            CompressLevel.MAXIMUM -> 9
        }

        /**
         * LZMA2 presets. The strongest ones are left out on purpose: presets 7-9 need 186-674 MiB of memory to
         * compress, far more than an app gets on a phone.
         */
        fun xzPreset(level: CompressLevel) = when (level) {
            // xz has no uncompressed mode; formats that offer STORE (7z) don't get here with it.
            CompressLevel.STORE, CompressLevel.FASTEST -> 1
            CompressLevel.FAST -> 3
            CompressLevel.NORMAL -> 5
            CompressLevel.MAXIMUM -> 6
        }
    }
}

private class ZipWriter(output: OutputStream, private val level: CompressLevel, private val password: String?) : ArchiveWriter {
    private val zip = ZipOutputStream(output, password?.toCharArray())

    // Stored entries carry their size in the local header.
    override val needsExactSizes: Boolean get() = level == CompressLevel.STORE

    override fun putEntry(name: String, isDirectory: Boolean, size: Long, lastModified: Long) {
        zip.putNextEntry(
            ZipParameters().apply {
                fileNameInZip = name
                if (lastModified > 0) lastModifiedFileTime = lastModified
                if (level == CompressLevel.STORE || isDirectory) {
                    compressionMethod = CompressionMethod.STORE
                    entrySize = if (isDirectory) 0 else size
                } else {
                    compressionMethod = CompressionMethod.DEFLATE
                    compressionLevel = when (level) {
                        CompressLevel.FASTEST -> CompressionLevel.FASTEST
                        CompressLevel.FAST -> CompressionLevel.FAST
                        CompressLevel.MAXIMUM -> CompressionLevel.MAXIMUM
                        else -> CompressionLevel.NORMAL
                    }
                }
                if (password != null && !isDirectory) {
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                    aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                }
            },
        )
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) = zip.write(buffer, offset, length)
    override fun closeEntry() {
        zip.closeEntry()
    }

    private var closed = false

    override fun finish() = close()
    override fun close() {
        if (closed) return
        closed = true
        zip.close()
    }
}

private class TarWriter(output: OutputStream) : ArchiveWriter {
    override val needsExactSizes: Boolean get() = true

    private val tar = TarArchiveOutputStream(output).apply {
        setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
        setAddPaxHeadersForNonAsciiNames(true)
    }

    override fun putEntry(name: String, isDirectory: Boolean, size: Long, lastModified: Long) {
        val entry = TarArchiveEntry(name)
        if (!isDirectory) entry.size = size.coerceAtLeast(0)
        if (lastModified > 0) entry.modTime = Date(lastModified)
        tar.putArchiveEntry(entry)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) = tar.write(buffer, offset, length)
    override fun closeEntry() = tar.closeArchiveEntry()
    override fun finish() {
        tar.finish()
        tar.close()
    }

    override fun close() = tar.close()
}

private class SevenZWriter(private val scratch: File, level: CompressLevel) : ArchiveWriter {
    private val sevenZ = SevenZOutputFile(scratch).apply {
        setContentMethods(
            listOf(
                if (level == CompressLevel.STORE) SevenZMethodConfiguration(SevenZMethod.COPY)
                else SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(ArchiveWriter.xzPreset(level))),
            ),
        )
    }

    override fun putEntry(name: String, isDirectory: Boolean, size: Long, lastModified: Long) {
        val entry = SevenZArchiveEntry()
        entry.name = name.removeSuffix("/")
        entry.isDirectory = isDirectory
        entry.setHasStream(!isDirectory)
        if (lastModified > 0) entry.lastModifiedDate = Date(lastModified)
        sevenZ.putArchiveEntry(entry)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) = sevenZ.write(buffer, offset, length)
    override fun closeEntry() = sevenZ.closeArchiveEntry()
    override val spooled: File get() = scratch

    override fun finish() {
        sevenZ.finish()
        sevenZ.close()
    }

    override fun close() = sevenZ.close()
}
