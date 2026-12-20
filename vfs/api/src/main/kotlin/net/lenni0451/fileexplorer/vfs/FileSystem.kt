package net.lenni0451.fileexplorer.vfs

import java.io.InputStream
import java.io.OutputStream

enum class Capability {
    WRITE,

    /** [FileSystem.openRead] honours offsets efficiently (needed for media streaming). */
    SEEKABLE_READ,

    /** [FileSystem.stat] reliably identifies symbolic links even when other metadata describes their target. */
    SYMLINK_STAT,

    /** There are no symbolic links in this file system, so paths never lead anywhere else. */
    NO_SYMLINKS,

    /** [FileSystem.move] works for arbitrary targets inside this file system (no copy needed). */
    MOVE_WITHIN,

    /** Thumbnails can be loaded directly from the file without downloading it. */
    LOCAL_THUMBNAILS,

    /**
     * A file written with [FileSystem.openWrite] only appears once its stream is closed: copies go to their real
     * name directly (renaming a temporary file afterwards would be the expensive step, e.g. inside a zip).
     * Output streams implement [DiscardableStream] so a failed write can be abandoned before closing.
     */
    WRITE_ON_CLOSE,

    /** [FileSystem.delete] of a folder is one cheap step; deleting its content first would only be slower. */
    DELETE_TREE,
}

/**
 * One file system (local storage, one remote connection, one archive...). All functions may block on
 * I/O and must be called from a background dispatcher; implementations throw [VfsException]s.
 */
interface FileSystem {
    val capabilities: Set<Capability>

    suspend fun list(dir: VfsPath): List<FileEntry>

    /**
     * Lists [dir] for adding up sizes (storage tools): only name, [FileEntry.isDirectory], size, lastModified and
     * [FileEntry.isSymlink] have to be right, which some file systems can do much faster than [list].
     */
    suspend fun scan(dir: VfsPath): List<FileEntry> = list(dir)
    suspend fun stat(path: VfsPath): FileEntry?

    /** [path] with every symbolic link in it resolved, or null if it doesn't exist or this can't be told for sure. */
    suspend fun realPath(path: VfsPath): VfsPath? = null

    /** What the symbolic link at [path] points to, as written in it; null if this file system can't tell. */
    suspend fun linkTarget(path: VfsPath): String? = null

    /**
     * Gives the file at [to] the permissions of the one at [from], and its owner where that is allowed, as far as
     * this file system has such things. For a new file that is about to take the place of an old one.
     */
    suspend fun copyPermissions(from: VfsPath, to: VfsPath) {}
    suspend fun createDirectory(path: VfsPath)
    suspend fun createFile(path: VfsPath)

    /** Renames inside the same parent folder and returns the new path. */
    suspend fun rename(path: VfsPath, newName: String): VfsPath

    /** Moves inside this file system. Only supported when [Capability.MOVE_WITHIN] is present. */
    suspend fun move(source: VfsPath, target: VfsPath): Unit = throw VfsException.Unsupported("move")

    /** Deletes a file or a directory including its content. */
    suspend fun delete(path: VfsPath)

    suspend fun openRead(path: VfsPath, offset: Long = 0): InputStream
    suspend fun openWrite(path: VfsPath, append: Boolean = false): OutputStream

    /** Bytes that can still be written at [path] (a folder), or null if this file system can't tell. */
    suspend fun freeSpace(path: VfsPath): Long? = null

    /** The largest single file that can be stored at [path] (4 GB on FAT32), or null if there is no known limit. */
    suspend fun maxFileSize(path: VfsPath): Long? = null
}

/**
 * An output stream (of a file system with [Capability.WRITE_ON_CLOSE]) whose content can be dropped: after
 * [discard], closing it doesn't create or replace the file. For writes that failed halfway.
 */
interface DiscardableStream {
    fun discard()
}

/** Supplies the [FileSystem] for all paths with one [scheme]. */
interface FileSystemProvider {
    val scheme: String
    fun fileSystemFor(path: VfsPath): FileSystem
}

class VfsRegistry(providers: Iterable<FileSystemProvider>) {
    private val byScheme = providers.associateBy { it.scheme }

    fun fileSystemFor(path: VfsPath): FileSystem =
        (byScheme[path.scheme] ?: throw VfsException.Unsupported("scheme '${path.scheme}'")).fileSystemFor(path)
}

sealed class VfsException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotFound(val path: VfsPath) : VfsException("Not found: $path")
    class AccessDenied(val path: VfsPath) : VfsException("Access denied: $path")
    class AlreadyExists(val path: VfsPath) : VfsException("Already exists: $path")
    class Unsupported(what: String) : VfsException("Unsupported: $what")
    class Io(message: String, cause: Throwable? = null) : VfsException(message, cause)

    /** [path] is protected by a password (e.g. an encrypted archive); [wrong] if the one given didn't fit. */
    class PasswordRequired(val path: VfsPath, val wrong: Boolean = false) :
        VfsException(if (wrong) "Wrong password: $path" else "Password required: $path")

    /** A remote server rejected the login of connection [connectionId]; [detail] is empty for plain wrong credentials. */
    class AuthFailed(val connectionId: String, val detail: String = "") :
        VfsException(if (detail.isEmpty()) "Login failed" else "Login failed: $detail")

    /**
     * The server of connection [connectionId] presented a key (SFTP) or certificate (FTPS) that isn't trusted
     * yet. [fingerprint] is what the server sent; [changed] if a different one was trusted before.
     */
    class Untrusted(val connectionId: String, val fingerprint: String, val changed: Boolean) :
        VfsException(if (changed) "Server identity changed" else "Unknown server identity")

    /** The destination can't hold what is about to be written into it. */
    class NotEnoughSpace(val path: VfsPath, val needed: Long, val available: Long) :
        VfsException("Not enough space: $needed bytes needed, $available bytes free")

    /** [path] is larger than the destination's file system can store in one file (FAT32: 4 GB). */
    class FileTooLarge(val path: VfsPath, val size: Long, val limit: Long) :
        VfsException("File too large for the destination: $size bytes, at most $limit bytes per file")

    /** The server can't be reached (offline, wrong host or port, timeout). */
    open class Unreachable(message: String, cause: Throwable? = null) : VfsException(message, cause)

    /** An open connection broke or the server stopped answering on it; the next request opens a new one. */
    class ConnectionLost(cause: Throwable? = null) : Unreachable("The connection to the server was lost", cause)
}
