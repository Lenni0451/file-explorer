package net.lenni0451.fileexplorer.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Renames [path] to [newName] with [move] (which refuses existing targets), also when only the case changes.
 * A server that ignores case takes the new name for an existing file, or for nothing to do, so such a rename
 * goes through a temporary name. A [list]ed entry spelled exactly like [newName] is a different file, which
 * [move] then refuses as usual.
 */
suspend fun renameAllowingCaseChange(
    path: VfsPath,
    newName: String,
    list: suspend (VfsPath) -> List<FileEntry>,
    move: suspend (source: VfsPath, target: VfsPath) -> Unit,
): VfsPath {
    val target = path.sibling(newName)
    val parent = path.parent
    val onlyCase = newName != path.name && newName.equals(path.name, ignoreCase = true)
    if (!onlyCase || parent == null || list(parent).any { it.name == newName }) {
        move(path, target)
        return target
    }
    val between = FileReplacement.temporarySibling(path, ".fe-rename")
    // Cancelling halfway would leave the file under a hidden name.
    withContext(NonCancellable + Dispatchers.IO) {
        move(path, between)
        try {
            move(between, target)
        } catch (e: Exception) {
            try {
                move(between, path)
            } catch (rollback: Exception) {
                throw VfsException.Io("Could not rename ${path.name}. It is now called ${between.name}.", e).also {
                    it.addSuppressed(rollback)
                }
            }
            throw e
        }
    }
    return target
}
