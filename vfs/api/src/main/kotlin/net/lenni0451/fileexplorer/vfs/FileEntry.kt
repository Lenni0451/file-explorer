package net.lenni0451.fileexplorer.vfs

data class FileEntry(
    val path: VfsPath,
    val isDirectory: Boolean,
    /** Size in bytes, or -1 if unknown. Always -1 for directories unless computed explicitly. */
    val size: Long = -1,
    /** Last modification in epoch millis, or 0 if unknown. */
    val lastModified: Long = 0,
    val isHidden: Boolean = path.name.startsWith("."),
    /** Number of direct children for directories, if cheaply known. */
    val childCount: Int? = null,
    val isSymlink: Boolean = false,
    val canWrite: Boolean = true,
) {
    val name: String get() = path.name
    val extension: String get() = if (isDirectory) "" else path.extension
    val kind: FileKind get() = if (isDirectory) FileKind.FOLDER else FileKind.forExtension(extension)
    val mimeType: String get() = if (isDirectory) "inode/directory" else MimeTypes.forExtension(extension)
}
