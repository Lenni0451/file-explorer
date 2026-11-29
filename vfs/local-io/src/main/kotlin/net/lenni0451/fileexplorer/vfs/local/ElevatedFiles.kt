package net.lenni0451.fileexplorer.vfs.local

import java.io.InputStream
import java.io.OutputStream

/**
 * File access with more rights than the app has (through Shizuku or root), for the folders Android keeps apps
 * out of. Paths are absolute file system paths. Calls block; failures are [net.lenni0451.fileexplorer.vfs.VfsException]s.
 */
interface ElevatedFiles {
    fun list(path: String): List<ElevatedEntry>
    fun stat(path: String): ElevatedEntry?

    /** What the symbolic link [path] points to, or null if it isn't one (or can't be read). */
    fun readLink(path: String): String?
    fun openRead(path: String, offset: Long): InputStream
    fun openWrite(path: String, append: Boolean): OutputStream
    fun createDirectory(path: String)
    fun createFile(path: String)

    /** Deletes [path] with everything in it (without following symlinks). */
    fun delete(path: String)

    /** Renames or moves (within one volume) [from] to the full path [to]. */
    fun rename(from: String, to: String)

    /** Gives [to] the mode of [from], and its owner if these rights allow that. */
    fun copyPermissions(from: String, to: String) {}
    fun usableSpace(path: String): Long
}

data class ElevatedEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val isSymlink: Boolean,
    val canWrite: Boolean,
    val childCount: Int?,
)

/** Where elevated access comes from: [current] is null while it's turned off or not connected. */
fun interface ElevatedAccess {
    fun current(): ElevatedFiles?

    companion object {
        val NONE = ElevatedAccess { null }
    }
}

/**
 * The app-specific folders of other apps (`Android/data`, `Android/obb`) on any volume. Android hides them
 * from apps entirely, even from ones with all-files access.
 */
fun isRestrictedByAndroid(path: String): Boolean {
    val segments = path.trimStart('/').split('/')
    val android = when {
        // /storage/emulated/<user>/Android/...
        segments.size >= 5 && segments[0] == "storage" && segments[1] == "emulated" -> 3
        // /storage/<volume id>/Android/...
        segments.size >= 4 && segments[0] == "storage" -> 2
        // /mnt/media_rw/<volume id>/Android/...
        segments.size >= 5 && segments[0] == "mnt" && segments[1] == "media_rw" -> 3
        else -> return false
    }
    return segments[android] == "Android" && segments[android + 1] in setOf("data", "obb")
}
