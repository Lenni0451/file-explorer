package net.lenni0451.fileexplorer.ui.external

import androidx.compose.runtime.staticCompositionLocalOf
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath

/** Set when the home screen and browser run on behalf of another app (picking a file, saving shared files). */
sealed interface ExternalMode {
    /** Another app wants files of [mimeTypes] (exact types or wildcard patterns). */
    data class Pick(val mimeTypes: List<String>, val multiple: Boolean, val onPick: (List<FileEntry>) -> Unit) : ExternalMode {
        fun accepts(entry: FileEntry): Boolean = entry.isDirectory || mimeTypes.any { mimeMatches(it, entry.mimeType) }
    }

    /** Files shared with us; [onSave] stores them in the chosen folder. */
    data class Save(val count: Int, val onSave: (VfsPath) -> Unit) : ExternalMode
}

/** Whether [mime] fits [pattern]; patterns may have a wildcard subtype or match everything. */
fun mimeMatches(pattern: String, mime: String): Boolean {
    if (pattern == "*/*" || pattern == "*") return true
    val (type, sub) = pattern.lowercase().split('/', limit = 2).let { it[0] to it.getOrElse(1) { "*" } }
    val (mType, mSub) = mime.lowercase().split('/', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    return type == mType && (sub == "*" || sub == mSub)
}

val LocalExternalMode = staticCompositionLocalOf<ExternalMode?> { null }
