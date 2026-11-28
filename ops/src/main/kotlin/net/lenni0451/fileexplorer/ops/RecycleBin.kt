package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.util.UUID

/** Moving items into the recycle bin, for file operations and for anything else that deletes (the servers). */
object RecycleBin {
    private val transitions = Mutex()

    /** Moves [target] into its volume's recycle bin and records it there. */
    suspend fun moveToTrash(registry: VfsRegistry, trash: TrashStore, target: VfsPath): TrashRecord {
        val fs = registry.fileSystemFor(target)
        val (record, needsSize) = transitions.withLock {
            val entry = fs.stat(target) ?: throw VfsException.NotFound(target)
            val trashDir = trash.trashDirFor(target) ?: throw VfsException.Unsupported("recycle bin here")
            ensureTrashDir(fs, trashDir)
            val record = TrashRecord(
                id = UUID.randomUUID().toString(),
                originalPath = target,
                trashPath = trashDir.child(UUID.randomUUID().toString()),
                isDirectory = entry.isDirectory,
                size = if (entry.isDirectory) -1 else entry.size,
                deletedAt = System.currentTimeMillis(),
            )
            currentCoroutineContext().ensureActive()
            // Persist the destination before moving. A crash or an unavailable database can no longer strand
            // an anonymous UUID with no way to discover its original path.
            trash.add(record.copy(pending = true))
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    fs.move(target, record.trashPath)
                    trash.add(record)
                } catch (failure: Throwable) {
                    try {
                        reconcile(fs, trash, record)
                    } catch (recovery: Throwable) {
                        failure.addSuppressed(recovery)
                    }
                    throw failure
                }
            }
            record to (entry.isDirectory && !entry.isSymlink)
        }
        // Size is optional bookkeeping: the payload already has a finalized, restorable record.
        if (needsSize) {
            try {
                val size = sizeOf(fs, record.trashPath)
                trash.updateSize(record.id, size)
                return record.copy(size = size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Inaccessible children leave the folder's size unknown.
            }
        }
        return record
    }

    /** Reconciles moves interrupted by a previous process; active transitions cannot race recovery. */
    suspend fun recoverPending(
        registry: VfsRegistry,
        trash: TrashStore,
        available: (VfsPath) -> Boolean = { true },
        onError: (TrashRecord, Exception) -> Unit = { _, _ -> },
    ) = transitions.withLock {
        for (record in trash.pending()) {
            if (!available(record.trashPath)) continue
            try {
                reconcile(registry.fileSystemFor(record.trashPath), trash, record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(record, e)
            }
        }
    }

    private suspend fun reconcile(fs: FileSystem, trash: TrashStore, record: TrashRecord) {
        if (fs.stat(record.trashPath) != null) {
            trash.add(record.copy(pending = false))
        } else if (fs.stat(record.originalPath) != null) {
            // The intent was saved but the move never happened. Unavailable or ambiguous paths stay recorded.
            trash.remove(listOf(record.id))
        }
    }

    private suspend fun sizeOf(fs: FileSystem, dir: VfsPath): Long = fs.list(dir).sumOf { entry ->
        if (entry.isDirectory && !entry.isSymlink) sizeOf(fs, entry.path) else entry.size.coerceAtLeast(0)
    }

    private suspend fun ensureTrashDir(fs: FileSystem, dir: VfsPath) {
        if (fs.stat(dir) != null) return
        // The parents (Android/.Trash) may be missing too, e.g. on a fresh USB drive.
        dir.parent?.let { ensureDir(fs, it) }
        fs.createDirectory(dir)
        // Keep media scanners out of the recycle bin.
        runCatching { fs.createFile(dir.child(TRASH_NOMEDIA)) }
    }

    private suspend fun ensureDir(fs: FileSystem, dir: VfsPath) {
        if (fs.stat(dir) != null) return
        dir.parent?.let { ensureDir(fs, it) }
        fs.createDirectory(dir)
    }

    private const val TRASH_NOMEDIA = ".nomedia"
}
