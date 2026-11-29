package net.lenni0451.fileexplorer.vfs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.WeakHashMap

/** Commits completed sibling files without deleting the previous content before the replacement succeeds. */
object FileReplacement {
    private val locks = WeakHashMap<FileSystem, Mutex>()

    /** A unique hidden sibling name, without creating it. [suffix] identifies the kind of staging file. */
    fun temporarySibling(target: VfsPath, suffix: String): VfsPath =
        target.sibling(".fe-${UUID.randomUUID()}$suffix")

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
    suspend fun commit(fs: FileSystem, temp: VfsPath, target: VfsPath, overwrite: Boolean, discardIfNew: Boolean = false, replaceDirectory: Boolean = false) {
        require(temp != target && temp.parent == target.parent) { "Replacement needs a distinct sibling file" }
        val lock = synchronized(locks) { locks.getOrPut(fs) { Mutex() } }
        try {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                // A cancelled remote rename may still finish on its server. Keep the transaction together,
                // including rollback, rather than abandoning it halfway and releasing the commit lock.
                withContext(NonCancellable + Dispatchers.IO) { commitLocked(fs, temp, target, overwrite, discardIfNew, replaceDirectory) }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { fs.delete(temp) } }
            throw e
        }
    }

    private suspend fun commitLocked(fs: FileSystem, temp: VfsPath, target: VfsPath, overwrite: Boolean, discardIfNew: Boolean, replaceDirectory: Boolean) {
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
