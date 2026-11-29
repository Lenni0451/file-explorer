package net.lenni0451.fileexplorer.vfs.local

import java.io.File
import java.nio.file.Files
import java.util.UUID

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

/**
 * [File.renameTo], also for a rename that only changes the case. Case-insensitive storage takes both spellings
 * for the same entry and does nothing (yet reports success), so that goes through a temporary name. The caller
 * has to rule out that [target] is a different file.
 */
fun renameEntry(source: File, target: File): Boolean {
    if (source == target || !target.exists() || !sameRenameEntry(source, target)) return source.renameTo(target)
    val between = File(source.parentFile, ".fe-${UUID.randomUUID()}.fe-rename")
    if (!source.renameTo(between)) return false
    if (between.renameTo(target)) return true
    between.renameTo(source)
    return false
}
