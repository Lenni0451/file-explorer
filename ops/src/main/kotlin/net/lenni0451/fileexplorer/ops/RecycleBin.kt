package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.util.UUID

/** Moving items into the recycle bin, for file operations and for anything else that deletes (the servers). */
object RecycleBin {
    /** Moves [target] into its volume's recycle bin and records it there. */
    suspend fun moveToTrash(registry: VfsRegistry, trash: TrashStore, target: VfsPath): TrashRecord {
        val fs = registry.fileSystemFor(target)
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
        ).let { record ->
            fs.move(target, record.trashPath)
            // Folders get their size too, so the size limit can count them (best effort; -1 if unknown).
            if (record.isDirectory) record.copy(size = runCatching { sizeOf(fs, record.trashPath) }.getOrDefault(-1)) else record
        }
        trash.add(record)
        return record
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
