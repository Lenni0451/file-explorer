package net.lenni0451.fileexplorer.vfs.local

import net.lenni0451.fileexplorer.vfs.local.FileSystemTypes.Mount

/**
 * Per-file size limits of the file system a path lives on. USB sticks and SD cards are often FAT32, which can't
 * store files of 4 GB or more; writing one fails only once the limit is reached.
 */
internal object FileSizeLimits {
    /** FAT32 stores sizes in 32 bits. */
    const val FAT_MAX_FILE_SIZE = 0xFFFF_FFFFL

    private val fatTypes = setOf("vfat", "msdos", "fat")

    /** The largest file [path] can hold, or null if there is no practical limit (or it can't be told). */
    fun maxFileSize(path: String, mounts: List<Mount> = FileSystemTypes.readMounts()): Long? {
        val type = FileSystemTypes.type(path, mounts) ?: return null
        return if (type in fatTypes) FAT_MAX_FILE_SIZE else null
    }
}
