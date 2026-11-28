package net.lenni0451.fileexplorer.vfs.archive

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
    override val capabilities: Set<Capability> = emptySet()

    override fun fileSystemFor(path: VfsPath): FileSystem = this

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
    }

    private val passwords = ConcurrentHashMap<VfsPath, String>()
    private val open = object : LinkedHashMap<VfsPath, Opened>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<VfsPath, Opened>): Boolean =
            (size > MAX_OPEN).also { if (it) runCatching { eldest.value.reader.close() } }
    }

    /** Remembers [password] for [archive] (for this process only) and reopens it with it. */
    fun setPassword(archive: VfsPath, password: String) {
        passwords[archive] = password
        synchronized(open) { open.remove(archive)?.let { runCatching { it.reader.close() } } }
    }

    /** Drops the password of [archive] again (e.g. a wrong one). */
    fun forgetPassword(archive: VfsPath) {
        passwords.remove(archive)
        synchronized(open) { open.remove(archive)?.let { runCatching { it.reader.close() } } }
    }

    /**
     * Whether the password set for [archive] is right. Zip archives only notice a wrong one when content is read
     * (their file names aren't encrypted), so this reads the start of the smallest encrypted file. True if
     * nothing in the archive needs a password, or if the check failed for another reason.
     */
    suspend fun passwordWorks(archive: VfsPath): Boolean {
        val opened = try {
            index(archive)
        } catch (_: VfsException.PasswordRequired) {
            return false
        }
        val sample = opened.byPath.values.filter { it.encrypted && !it.isDirectory }.minByOrNull { it.size } ?: return true
        return cancellableIo(onAbandoned = {}) {
            val job = coroutineContext.job
            try {
                opened.reader.open(sample) { job.ensureActive() }.use { it.read() }
                true
            } catch (e: IOException) {
                e.toVfs(archive) !is VfsException.PasswordRequired
            }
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
    private suspend fun index(archive: VfsPath): Opened {
        val format = ArchiveFormat.of(archive.name) ?: throw VfsException.Unsupported("archive type of ${archive.name}")
        val file = localFile(archive)
        return cancellableIo(onAbandoned = {}) {
            val job = coroutineContext.job
            indexLocks.computeIfAbsent(archive) { Mutex() }.withLock { indexBlocking(archive, format, file) { job.ensureActive() } }
        }
    }

    private fun indexBlocking(archive: VfsPath, format: ArchiveFormat, file: File, check: () -> Unit): Opened {
        val password = passwords[archive]
        synchronized(open) {
            open[archive]?.let { cached ->
                if (cached.file == file && cached.length == file.length() && cached.modified == file.lastModified() && cached.password == password) {
                    return cached
                }
                open.remove(archive)
                runCatching { cached.reader.close() }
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
        synchronized(open) { open[archive] = opened }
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

    override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
        val archive = ArchivePaths.archiveOf(path)
        val opened = index(archive)
        val entry = opened.byPath[innerPath(path)] ?: throw VfsException.NotFound(path)
        if (entry.isDirectory) throw VfsException.Io("Is a directory: $path")
        opened.reader.openAt(entry, offset)?.let { return it }
        // Some formats extract the entry into a temp file here.
        return cancellableIo {
            val job = coroutineContext.job
            val input = try {
                opened.reader.open(entry) { job.ensureActive() }
            } catch (e: IOException) {
                throw e.toVfs(archive)
            }
            // InputStream.skipNBytes needs Android 13; skip() may skip less than asked.
            var remaining = offset
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped <= 0) {
                    if (input.read() < 0) break
                    remaining--
                } else {
                    remaining -= skipped
                }
            }
            input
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

    private companion object {
        const val MAX_OPEN = 4
    }
}
