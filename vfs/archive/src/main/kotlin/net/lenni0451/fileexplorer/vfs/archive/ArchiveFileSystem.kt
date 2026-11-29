package net.lenni0451.fileexplorer.vfs.archive

import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.ZipFile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.FilterInputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.io.FileOutputStream
import java.io.ByteArrayInputStream
import net.lenni0451.fileexplorer.vfs.DiscardableStream
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.cancellableIo
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Read-only view into zip, 7z, rar and (compressed) tar archives. See [ArchivePaths] for the addressing.
 *
 * @param localFile returns a local file for an archive path: the file itself for local archives, a cached
 *   copy for anything else (remote shares, archives inside archives).
 * @param tempDir scratch space for formats that can't stream single entries.
 */
class ArchiveFileSystem(
    private val localFile: suspend (VfsPath) -> File,
    private val tempDir: File,
) : FileSystem, FileSystemProvider {
    override val scheme: String = ArchivePaths.SCHEME
    override val capabilities: Set<Capability> = setOf(Capability.NO_SYMLINKS)

    /** One view per editable zip: callers compare file systems by identity (moves within one, locks). */
    private val zipViews = ConcurrentHashMap<VfsPath, ZipView>()

    /** Local, writable zip archives can be changed; everything else is shown read-only. */
    override fun fileSystemFor(path: VfsPath): FileSystem {
        val archive = ArchivePaths.archiveOf(path)
        if (!editable(archive)) return this
        return zipViews.computeIfAbsent(archive) { ZipView(it) }
    }

    private fun editable(archive: VfsPath): Boolean =
        archive.scheme == VfsPath.SCHEME_FILE && archive.name.endsWith(".zip", ignoreCase = true) &&
            File(archive.path).let { it.isFile && it.canWrite() }

    private class Opened(
        val file: File,
        val length: Long,
        val modified: Long,
        val password: String?,
        val reader: ArchiveReader,
        /** Directory path ("" for the root) to its direct children. */
        val children: Map<String, List<ArcEntry>>,
        val byPath: Map<String, ArcEntry>,
    ) {
        val anyEncrypted = byPath.values.any { it.encrypted }
        // Guarded by the cache monitor, including acquisition before an entry can be evicted.
        var users = 0
        var retired = false
    }

    private val passwords = ConcurrentHashMap<VfsPath, String>()
    private val open = object : LinkedHashMap<VfsPath, Opened>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<VfsPath, Opened>): Boolean =
            (size > MAX_OPEN).also { if (it) retire(eldest.value) }
    }

    /** Stops caching a reader, but streams that already own it remain valid until close. */
    private fun retire(opened: Opened) {
        opened.retired = true
        if (opened.users == 0) runCatching { opened.reader.close() }
    }

    private fun releaseReader(opened: Opened) = synchronized(open) {
        check(opened.users > 0)
        opened.users--
        if (opened.retired && opened.users == 0) runCatching { opened.reader.close() }
        Unit
    }

    /** Remembers [password] for [archive] (for this process only) and reopens it with it. */
    fun setPassword(archive: VfsPath, password: String) {
        passwords[archive] = password
        synchronized(open) { open.remove(archive)?.let { retire(it) } }
    }

    /** Drops the password of [archive] again (e.g. a wrong one). */
    fun forgetPassword(archive: VfsPath) {
        passwords.remove(archive)
        synchronized(open) { open.remove(archive)?.let { retire(it) } }
    }

    /**
     * Whether the password set for [archive] is right. Zip archives only notice a wrong one when content is read
     * (their file names aren't encrypted), so this reads the start of the smallest encrypted file. True if
     * nothing in the archive needs a password, or if the check failed for another reason.
     */
    suspend fun passwordWorks(archive: VfsPath): Boolean = cancellableIo(onAbandoned = {}) {
        val opened = try {
            index(archive, retainReader = true)
        } catch (_: VfsException.PasswordRequired) {
            return@cancellableIo false
        }
        try {
            val sample = opened.byPath.values.filter { it.encrypted && !it.isDirectory }.minByOrNull { it.size }
                ?: return@cancellableIo true
            val job = coroutineContext.job
            try {
                opened.reader.open(sample) { job.ensureActive() }.use { it.read() }
                true
            } catch (e: IOException) {
                e.toVfs(archive) !is VfsException.PasswordRequired
            }
        } finally {
            releaseReader(opened)
        }
    }

    /** True if [archive] can't be fully read without a password that isn't known yet. */
    suspend fun needsPassword(archive: VfsPath): Boolean = try {
        val opened = index(archive)
        opened.anyEncrypted && opened.password == null
    } catch (_: VfsException.PasswordRequired) {
        true
    }

    /**
     * True if media at [path] can be played straight from the archive: zip and plain tar entries open quickly at
     * any position (uncompressed ones without reading what comes before). Other formats unpack the whole entry
     * on every open, which is too slow for a player that seeks; their files are better copied out once.
     */
    suspend fun canStream(path: VfsPath): Boolean {
        val format = ArchiveFormat.of(ArchivePaths.archiveOf(path).name)
        if (format != ArchiveFormat.ZIP && format != ArchiveFormat.TAR) return false
        val opened = try {
            index(ArchivePaths.archiveOf(path))
        } catch (_: VfsException) {
            return false
        }
        val entry = opened.byPath[innerPath(path)] ?: return false
        return !entry.encrypted || opened.password != null
    }

    /** One lock per archive, so parallel callers (listing, password check, thumbnails) index it only once. */
    private val indexLocks = ConcurrentHashMap<VfsPath, Mutex>()

    // Indexing reads the whole archive (all of it for tar.gz): never on the caller's thread, which may be the UI.
    private suspend fun index(archive: VfsPath, retainReader: Boolean = false): Opened {
        val format = ArchiveFormat.of(archive.name) ?: throw VfsException.Unsupported("archive type of ${archive.name}")
        val file = localFile(archive)
        return cancellableIo(onAbandoned = { if (retainReader) releaseReader(it) }) {
            val job = coroutineContext.job
            indexLocks.computeIfAbsent(archive) { Mutex() }.withLock {
                indexBlocking(archive, format, file, retainReader) { job.ensureActive() }
            }
        }
    }

    private fun indexBlocking(archive: VfsPath, format: ArchiveFormat, file: File, retainReader: Boolean, check: () -> Unit): Opened {
        val password = passwords[archive]
        synchronized(open) {
            open[archive]?.let { cached ->
                if (cached.file == file && cached.length == file.length() && cached.modified == file.lastModified() && cached.password == password) {
                    if (retainReader) cached.users++
                    return cached
                }
                open.remove(archive)
                retire(cached)
            }
        }
        val reader = try {
            openReader(format, file, password, tempDir, check)
        } catch (e: IOException) {
            throw e.toVfs(archive)
        }
        val byPath = HashMap<String, ArcEntry>()
        for (entry in reader.entries) {
            // Later entries with the same name win, like when extracting.
            byPath[entry.path] = entry
            // Archives don't always contain entries for parent folders.
            var parent = entry.path.substringBeforeLast('/', "")
            while (parent.isNotEmpty() && parent !in byPath) {
                byPath[parent] = ArcEntry(parent, true, -1, 0, false, -1, null)
                parent = parent.substringBeforeLast('/', "")
            }
        }
        val children = byPath.values.groupBy { it.path.substringBeforeLast('/', "") }
        val opened = Opened(file, file.length(), file.lastModified(), password, reader, children, byPath)
        synchronized(open) {
            if (retainReader) opened.users++
            open[archive] = opened
        }
        return opened
    }

    private fun innerPath(path: VfsPath) = path.segments.joinToString("/")

    private fun VfsPath.root(): VfsPath = VfsPath.of(scheme, authority, "")

    private fun ArcEntry.toFileEntry(root: VfsPath): FileEntry {
        var p = root
        for (segment in path.split('/')) p = p.child(segment)
        return FileEntry(p, isDirectory, size = if (isDirectory) -1 else size, lastModified = lastModified, canWrite = false)
    }

    override suspend fun list(dir: VfsPath): List<FileEntry> {
        val opened = index(ArchivePaths.archiveOf(dir))
        val key = innerPath(dir)
        if (key.isNotEmpty() && opened.byPath[key]?.isDirectory != true) throw VfsException.NotFound(dir)
        val root = dir.root()
        return opened.children[key].orEmpty().map { it.toFileEntry(root) }
    }

    override suspend fun stat(path: VfsPath): FileEntry? {
        val archive = ArchivePaths.archiveOf(path)
        if (path.isRoot) {
            val opened = index(archive)
            return FileEntry(path, isDirectory = true, lastModified = opened.modified, canWrite = false)
        }
        return index(archive).byPath[innerPath(path)]?.toFileEntry(path.root())
    }

    override suspend fun openRead(path: VfsPath, offset: Long): InputStream = cancellableIo {
        val archive = ArchivePaths.archiveOf(path)
        val opened = index(archive, retainReader = true)
        var input: InputStream? = null
        try {
            val entry = opened.byPath[innerPath(path)] ?: throw VfsException.NotFound(path)
            if (entry.isDirectory) throw VfsException.Io("Is a directory: $path")
            val job = coroutineContext.job
            val direct = opened.reader.openAt(entry, offset)
            val stream = direct ?: opened.reader.open(entry) { job.ensureActive() }
            input = stream
            if (direct == null) {
                // skip() may return less than requested; skipNBytes needs Android 13.
                var remaining = offset
                while (remaining > 0) {
                    job.ensureActive()
                    val skipped = stream.skip(remaining)
                    if (skipped <= 0) {
                        if (stream.read() < 0) break
                        remaining--
                    } else {
                        remaining -= skipped
                    }
                }
            }
            object : FilterInputStream(stream) {
                private val released = AtomicBoolean(false)
                override fun close() {
                    if (released.compareAndSet(false, true)) {
                        try { super.close() } finally { releaseReader(opened) }
                    }
                }
            }
        } catch (e: Throwable) {
            runCatching { input?.close() }
            releaseReader(opened)
            throw if (e is IOException) e.toVfs(archive) else e
        }
    }

    private fun IOException.toVfs(archive: VfsPath): VfsException = when (this) {
        is NeedsPassword -> VfsException.PasswordRequired(archive, wrong)
        is UnsupportedArchive -> VfsException.Unsupported(message ?: "archive")
        else -> VfsException.Io(message ?: "Could not read ${archive.name}", this)
    }

    override suspend fun createDirectory(path: VfsPath) = readOnly()
    override suspend fun createFile(path: VfsPath) = readOnly()
    override suspend fun rename(path: VfsPath, newName: String): VfsPath = readOnly()
    override suspend fun delete(path: VfsPath) = readOnly()
    override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = readOnly()

    private fun readOnly(): Nothing = throw VfsException.Unsupported("archives are read-only")

    /**
     * A zip archive on this device that can be changed: files and folders are added, replaced, renamed, moved and
     * deleted in place (zip4j). Reading goes through the shared index like for any archive; every change drops
     * it, so the next listing shows the new content. Encrypted zips stay read-only (new entries would need the
     * password and the same encryption).
     */
    private inner class ZipView(private val archive: VfsPath) : FileSystem {
        override val capabilities = setOf(Capability.WRITE, Capability.MOVE_WITHIN, Capability.WRITE_ON_CLOSE, Capability.DELETE_TREE, Capability.NO_SYMLINKS)
        private val lock = Mutex()
        private val file = File(archive.path)

        // Entries of an editable zip can be changed (editors open them for writing).
        override suspend fun list(dir: VfsPath) = this@ArchiveFileSystem.list(dir).map { it.copy(canWrite = true) }
        override suspend fun stat(path: VfsPath) = this@ArchiveFileSystem.stat(path)?.copy(canWrite = true)
        override suspend fun openRead(path: VfsPath, offset: Long) = this@ArchiveFileSystem.openRead(path, offset)
        override suspend fun freeSpace(path: VfsPath): Long? = file.parentFile?.usableSpace
        override suspend fun maxFileSize(path: VfsPath): Long? = null

        override suspend fun createDirectory(path: VfsPath) {
            if (stat(path) != null) throw VfsException.AlreadyExists(path)
            change(path) { zip, name -> zip.addStream(ByteArrayInputStream(ByteArray(0)), parameters("$name/")) }
        }

        override suspend fun createFile(path: VfsPath) {
            if (stat(path) != null) throw VfsException.AlreadyExists(path)
            change(path) { zip, name -> zip.addStream(ByteArrayInputStream(ByteArray(0)), parameters(name)) }
        }

        override suspend fun rename(path: VfsPath, newName: String): VfsPath {
            val target = path.sibling(newName)
            move(path, target)
            return target
        }

        override suspend fun move(source: VfsPath, target: VfsPath) {
            if (ArchivePaths.archiveOf(target) != archive) throw VfsException.Unsupported("moving between archives")
            if (stat(target) != null) throw VfsException.AlreadyExists(target)
            val entry = stat(source) ?: throw VfsException.NotFound(source)
            val newName = innerPath(target)
            if (newName.isEmpty() || newName == innerPath(source)) return
            change(source) { zip, name -> rename(zip, name, newName, entry.isDirectory) }
        }

        private fun rename(zip: ZipFile, name: String, newName: String, isDirectory: Boolean) {
            if (isDirectory) {
                // Every entry below the folder, so folders the zip has no entry of its own for move too.
                val renames = zip.fileHeaders.map { it.fileName }.filter { it.startsWith("$name/") }
                    .associateWith { newName + "/" + it.removePrefix("$name/") }
                if (renames.isNotEmpty()) zip.renameFiles(renames)
            } else {
                zip.renameFile(name, newName)
            }
        }

        override suspend fun delete(path: VfsPath) {
            val entry = stat(path) ?: throw VfsException.NotFound(path)
            change(path) { zip, name ->
                if (entry.isDirectory) {
                    val names = zip.fileHeaders.map { it.fileName }.filter { it.startsWith("$name/") }
                    if (names.isNotEmpty()) zip.removeFiles(names)
                } else {
                    zip.removeFile(name)
                }
            }
        }

        /** Collects the content in a temporary file and adds it to the zip when the stream is closed. */
        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
            if (append) throw VfsException.Unsupported("appending inside a zip")
            val name = innerPath(path).ifEmpty { throw VfsException.Io("Not a file: $path") }
            checkWritable()
            val temp = withContext(Dispatchers.IO) {
                tempDir.mkdirs() // the cache folder may not exist yet (or was cleared)
                File.createTempFile("zip-add", ".tmp", tempDir)
            }
            return object : FileOutputStream(temp), DiscardableStream {
                private var closed = false
                private var discarded = false

                override fun discard() {
                    discarded = true
                }

                override fun close() {
                    if (closed) return
                    closed = true
                    super.close()
                    if (discarded) {
                        temp.delete()
                        return
                    }
                    try {
                        runBlocking {
                            change(path) { zip, _ -> temp.inputStream().use { zip.addStream(it, parameters(name)) } }
                        }
                    } catch (e: VfsException) {
                        throw IOException(e.message, e)
                    } finally {
                        temp.delete()
                    }
                }
            }
        }

        private suspend fun checkWritable() {
            val opened = index(archive)
            if (opened.anyEncrypted) throw VfsException.Unsupported("changing encrypted zip archives")
        }

        /** Runs one change of the zip; afterwards the archive is read anew. */
        private suspend fun change(path: VfsPath, block: (ZipFile, String) -> Unit) {
            checkWritable()
            lock.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        // The index's reader holds the zip open: let go of it before the file is rewritten.
                        synchronized(open) { open.remove(archive)?.let { retire(it) } }
                        ZipFile(file).use { zip -> block(zip, innerPath(path)) }
                    } catch (e: ZipException) {
                        throw VfsException.Io(e.message ?: "Could not change ${archive.name}", e)
                    } finally {
                        synchronized(open) { open.remove(archive)?.let { retire(it) } }
                    }
                }
            }
        }

        private fun parameters(name: String) = ZipParameters().apply {
            fileNameInZip = name
            compressionMethod = CompressionMethod.DEFLATE
            lastModifiedFileTime = System.currentTimeMillis()
        }
    }

    private companion object {
        const val MAX_OPEN = 4
    }
}
