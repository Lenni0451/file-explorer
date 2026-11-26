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
        )
        fs.move(target, record.trashPath)
        trash.add(record)
        return record
    }

    private suspend fun ensureTrashDir(fs: FileSystem, dir: VfsPath) {
        if (fs.stat(dir) != null) return
        fs.createDirectory(dir)
        // Keep media scanners out of the recycle bin.
        runCatching { fs.createFile(dir.child(TRASH_NOMEDIA)) }
    }

    private const val TRASH_NOMEDIA = ".nomedia"
}
