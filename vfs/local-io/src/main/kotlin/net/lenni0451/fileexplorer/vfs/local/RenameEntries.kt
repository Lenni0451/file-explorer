package net.lenni0451.fileexplorer.vfs.local

import java.io.File
import java.nio.file.Files

/**
 * Whether an existing rename destination denotes the source's directory entry. Case-insensitive storage
 * accepts a different spelling of that entry; distinct files, hard links and symlinks must not be replaced.
 */
fun sameRenameEntry(source: File, target: File): Boolean {
    if (source == target) return true
    if (source.parentFile != target.parentFile || !source.name.equals(target.name, ignoreCase = true)) return false
    return runCatching {
        Files.isSameFile(source.toPath(), target.toPath()) &&
            source.parentFile?.list()?.none { it == target.name } == true
    }.getOrDefault(false)
}
