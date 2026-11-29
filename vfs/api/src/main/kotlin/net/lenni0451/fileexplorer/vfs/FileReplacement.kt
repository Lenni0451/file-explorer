package net.lenni0451.fileexplorer.vfs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.WeakHashMap

/** Writes and commits replacement content without discarding the previous file before success. */
object FileReplacement {
    private val locks = WeakHashMap<FileSystem, Mutex>()
    private const val MAX_LINKS = 40

    /** A unique hidden sibling name, without creating it. [suffix] identifies the kind of staging file. */
    fun temporarySibling(target: VfsPath, suffix: String): VfsPath =
        target.sibling(".fe-${UUID.randomUUID()}$suffix")

    /**
     * The file [path] leads to if it is a symbolic link, otherwise [path]. Saving an edit goes there, so that the
     * linked file changes and the link stays a link.
     */
    suspend fun followLinks(fs: FileSystem, path: VfsPath): VfsPath {
        var current = path
        repeat(MAX_LINKS) {
            if (current.scheme == "content" || fs.stat(current)?.isSymlink != true) return current
            val link = fs.linkTarget(current) ?: return current
            val segments = if (link.startsWith("/")) mutableListOf() else current.parent?.segments.orEmpty().toMutableList()
            for (part in link.split('/')) {
                when (part) {
                    "", "." -> {}
                    ".." -> segments.removeLastOrNull()
                    else -> segments += part
                }
            }
            current = VfsPath.of(current.scheme, current.authority, segments.joinToString("/", prefix = "/"))
        }
        throw VfsException.Io("Too many symbolic links: $path")
    }

    /**
     * Writes one complete file. [writer] may close its stream (e.g. an archive encoder); only this primitive
     * closes the underlying stream, after validation. Partial writes are discarded; failed commits preserve
     * completed recovery content unless [discardIfNew] applies. [expectedSize] also catches short input reads.
     *
     * [beforeCommit] runs once the content is complete, before any original is changed. It may take long (reading the
     * original again), so other replacements don't wait for it, except where the target is written directly.
     * [localFile], when writable, enables a synced atomic local replacement. Content URIs cannot be renamed and must be written directly.
     */
    suspend fun write(
        fs: FileSystem,
        target: VfsPath,
        overwrite: Boolean,
        expectedSize: Long? = null,
        tempSuffix: String = ".fe-part",
        discardIfNew: Boolean = false,
        localFile: File? = null,
        beforeCommit: suspend () -> Unit = {},
        writer: suspend (OutputStream) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        require(expectedSize == null || expectedSize >= 0) { "Negative expected size" }
        require(localFile == null || target == VfsPath.local(localFile.absolutePath)) { "Local replacement must name the target" }
        if (target.scheme == "content" || Capability.WRITE_ON_CLOSE in fs.capabilities) {
            lockFor(fs).withLock {
                val existing = fs.stat(target)
                if (existing != null && (!overwrite || existing.isDirectory)) throw VfsException.AlreadyExists(target)
                val output = fs.openWrite(target)
                try {
                    val counted = writeContent(output, expectedSize, writer)
                    beforeCommit()
                    currentCoroutineContext().ensureActive()
                    // Closing WRITE_ON_CLOSE publishes the file, just like the staged rename below.
                    withContext(NonCancellable) { output.close() }
                    // Another app's provider may report the size from before the write until it rescans the file.
                    if (target.scheme != "content") verifySize(fs, target, counted)
                } catch (failure: Throwable) {
                    withContext(NonCancellable) {
                        runCatching { (output as? DiscardableStream)?.discard() }.onFailure(failure::addSuppressed)
                        runCatching { output.close() }.onFailure(failure::addSuppressed)
                    }
                    throw failure
                }
            }
            return@withContext
        }

        val atomicFile = localFile?.takeIf { it.parentFile?.canWrite() == true }
        val localTemp = atomicFile?.let { File.createTempFile(".fe-", tempSuffix, it.parentFile) }
        val temp = localTemp?.let { VfsPath.local(it.absolutePath) } ?: temporarySibling(target, tempSuffix)
        var committing = false
        try {
            val count = if (localTemp != null) {
                FileOutputStream(localTemp).use { output ->
                    writeContent(output, expectedSize, writer).also { output.fd.sync() }
                }
            } else {
                fs.openWrite(temp).use { writeContent(it, expectedSize, writer) }
            }
            verifySize(fs, temp, count)
            if (overwrite) keepPermissions(fs, target, temp)
            beforeCommit()
            currentCoroutineContext().ensureActive()
            committing = true
            commitPrepared(fs, temp, target, overwrite, discardIfNew, replaceDirectory = false, localFile = atomicFile)
        } finally {
            if (!committing) withContext(NonCancellable) {
                runCatching { if (localTemp != null) localTemp.delete() else fs.delete(temp) }
            }
        }
    }

    /**
     * The new file takes the old one's place, so the same people should be able to use it (and a script stay
     * executable). Best effort: a server that refuses doesn't make the save fail.
     */
    private suspend fun keepPermissions(fs: FileSystem, target: VfsPath, temp: VfsPath) {
        try {
            val existing = fs.stat(target) ?: return
            if (!existing.isDirectory && !existing.isSymlink) fs.copyPermissions(target, temp)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun verifySize(fs: FileSystem, path: VfsPath, expected: Long) {
        val actual = fs.stat(path)?.size ?: throw VfsException.NotFound(path)
        if (actual >= 0 && actual != expected) throw VfsException.Io("Size mismatch after writing $path: expected $expected, found $actual")
    }

    /** Encoder close/flush must not publish a WRITE_ON_CLOSE file before validation or hide later failures. */
    private suspend fun writeContent(output: OutputStream, expectedSize: Long?, writer: suspend (OutputStream) -> Unit): Long {
        val context = currentCoroutineContext()
        val counted = object : OutputStream() {
            var count = 0L
            override fun write(value: Int) {
                context.ensureActive()
                output.write(value)
                count++
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                context.ensureActive()
                output.write(bytes, offset, length)
                count += length
            }
            override fun flush() = output.flush()
            override fun close() = flush()
        }
        writer(counted)
        currentCoroutineContext().ensureActive()
        counted.flush()
        if (expectedSize != null && counted.count != expectedSize) {
            throw VfsException.Io("Size mismatch: expected $expectedSize, wrote ${counted.count}")
        }
        return counted.count
    }

    private fun lockFor(fs: FileSystem): Mutex = synchronized(locks) { locks.getOrPut(fs) { Mutex() } }

    /**
     * Takes ownership of the completed [temp] file and renames it to [target]. The old file is moved aside and
     * restored on failure. If a commit or rollback fails, recovery files stay and their paths are in the error.
     * Cancellation while waiting to commit discards [temp]; once renaming starts, the commit/rollback finishes.
     *
     * [replaceDirectory] permits replacing an existing directory with a fully staged tree or file. Callers
     * must explicitly opt in after resolving a file/folder conflict.
     *
     * With [discardIfNew] the content still exists elsewhere (the file being copied, the client uploading). If
     * there is no previous file to protect then, a failed commit removes [temp] instead of leaving it behind.
     */
    suspend fun commit(fs: FileSystem, temp: VfsPath, target: VfsPath, overwrite: Boolean, discardIfNew: Boolean = false, replaceDirectory: Boolean = false) =
        commitPrepared(fs, temp, target, overwrite, discardIfNew, replaceDirectory, localFile = null)

    private suspend fun commitPrepared(
        fs: FileSystem,
        temp: VfsPath,
        target: VfsPath,
        overwrite: Boolean,
        discardIfNew: Boolean,
        replaceDirectory: Boolean,
        localFile: File?,
    ) {
        require(temp != target && temp.parent == target.parent) { "Replacement needs a distinct sibling file" }
        val lock = lockFor(fs)
        try {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                // A cancelled remote rename may still finish on its server. Keep the transaction together,
                // including rollback, rather than abandoning it halfway and releasing the commit lock.
                withContext(NonCancellable + Dispatchers.IO) {
                    if (localFile == null) {
                        commitLocked(fs, temp, target, overwrite, discardIfNew, replaceDirectory)
                    } else {
                        commitLocal(fs, temp, target, overwrite, discardIfNew, localFile)
                    }
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { fs.delete(temp) } }
            throw e
        }
    }

    private suspend fun commitLocal(fs: FileSystem, temp: VfsPath, target: VfsPath, overwrite: Boolean, discardIfNew: Boolean, file: File) {
        try {
            val existing = fs.stat(target)
            if (existing != null && (!overwrite || existing.isDirectory)) {
                if (discardIfNew) runCatching { fs.delete(temp) }
                throw VfsException.AlreadyExists(target)
            }
            try {
                Files.move(File(temp.path).toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                commitLocked(fs, temp, target, overwrite, discardIfNew)
            }
            // Shared storage carries the replaced file's modification time over to the new one.
            file.setLastModified(System.currentTimeMillis())
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            throw VfsException.Io("Could not save ${file.name}. Recovery paths: $file, $temp. ${failure.message.orEmpty()}", failure)
        }
    }

    private suspend fun commitLocked(
        fs: FileSystem,
        temp: VfsPath,
        target: VfsPath,
        overwrite: Boolean,
        discardIfNew: Boolean,
        replaceDirectory: Boolean = false,
    ) {
        val existing = try {
            fs.stat(target)
        } catch (e: Exception) {
            throw VfsException.Io("Could not inspect $target. Completed content remains at $temp: ${e.message.orEmpty()}", e)
        }
        if (existing != null && (!overwrite || (existing.isDirectory && !replaceDirectory))) {
            if (discardIfNew) runCatching { fs.delete(temp) }
            throw VfsException.AlreadyExists(target)
        }
        var backup: VfsPath? = null
        try {
            if (existing != null) {
                // Record the backup name before the call: a server may rename successfully and then disconnect.
                backup = temporarySibling(target, ".fe-backup")
                fs.rename(target, backup.name)
            }
            fs.rename(temp, target.name)
        } catch (e: Exception) {
            val previous = backup
            // Nothing was there before. (If the rename did happen and only its answer was lost, there is no
            // temporary file anymore and this does nothing.)
            if (previous == null && discardIfNew && runCatching { fs.delete(temp) }.isSuccess) {
                throw VfsException.Io("Could not create ${target.name}: ${e.message.orEmpty()}", e)
            }
            val rollbackFailure = if (previous != null) runCatching {
                // A failed response doesn't prove the rename failed. Never overwrite a target that is present:
                // it may already hold the new content, or have been changed by someone else.
                if (fs.stat(previous) != null && fs.stat(target) == null) fs.rename(previous, target.name)
            }.exceptionOrNull() else null
            val paths = listOfNotNull(target, temp, previous).joinToString()
            val rollback = rollbackFailure?.let { " Rollback failed: ${it.message.orEmpty()}" }.orEmpty()
            throw VfsException.Io("Could not replace ${target.name}. Recovery paths: $paths. ${e.message.orEmpty()}$rollback", e).also {
                rollbackFailure?.let(it::addSuppressed)
            }
        }
        backup?.let { previous ->
            try {
                fs.delete(previous)
            } catch (e: Exception) {
                throw VfsException.Io("Replaced ${target.name}, but previous content remains at $previous: ${e.message.orEmpty()}", e)
            }
        }
    }
}
