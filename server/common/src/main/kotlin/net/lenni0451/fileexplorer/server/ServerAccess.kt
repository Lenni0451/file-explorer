package net.lenni0451.fileexplorer.server

import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.security.MessageDigest

/** Login for the servers; `null` credentials in [ServerAccess] mean anyone may connect. */
data class Credentials(val username: String, val password: String) {
    override fun toString(): String = "Credentials($username)"
}

/**
 * What clients of the FTP and HTTP server may see and do: everything below [root], nothing above it.
 *
 * Client paths are `/`-separated and relative to [root]; `.` and `..` are resolved but never leave it.
 * Without [showHidden], names starting with a dot are neither listed nor reachable.
 */
class ServerAccess(
    private val registry: VfsRegistry,
    val root: VfsPath,
    val readOnly: Boolean,
    val showHidden: Boolean,
    val credentials: Credentials?,
    /** Deletes for clients (e.g. into the recycle bin); null deletes for good. */
    private val remover: (suspend (VfsPath) -> Unit)? = null,
    /** Whether [remover] keeps deleted items restorable, so clients can say so before deleting. */
    val keepsDeleted: Boolean = false,
) {
    /** Deletes [path] (with its contents) the way the user chose: for good or into the recycle bin. */
    suspend fun remove(path: VfsPath) {
        remover?.invoke(path) ?: fileSystem.delete(path)
    }

    val fileSystem: FileSystem get() = registry.fileSystemFor(root)

    val anonymous: Boolean get() = credentials == null

    /** Compares in constant time, so the password can't be guessed by timing. */
    fun checkLogin(username: String?, password: String?): Boolean {
        val expected = credentials ?: return true
        val userOk = MessageDigest.isEqual(expected.username.toByteArray(), (username ?: "").toByteArray())
        val passOk = MessageDigest.isEqual(expected.password.toByteArray(), (password ?: "").toByteArray())
        return userOk and passOk
    }

    /**
     * Segments below [root] for [clientPath]; relative paths start at [base]. Null if the path names a
     * hidden file while those are off, or contains a name the file system can't have.
     */
    fun resolveSegments(clientPath: String, base: List<String> = emptyList()): List<String>? {
        val result = if (clientPath.startsWith("/")) mutableListOf() else base.toMutableList()
        for (part in clientPath.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> result.removeLastOrNull()
                else -> {
                    if (!VfsPath.isValidName(part) || (!showHidden && part.startsWith("."))) return null
                    result += part
                }
            }
        }
        return result
    }

    fun resolve(clientPath: String, base: List<String> = emptyList()): VfsPath? =
        resolveSegments(clientPath, base)?.let(::pathOf)

    fun pathOf(segments: List<String>): VfsPath = segments.fold(root) { path, name -> path.child(name) }

    /** The client's view of [path], always starting with `/`. */
    fun clientPath(path: VfsPath): String = "/" + path.segments.drop(root.segments.size).joinToString("/")

    fun isVisible(entry: FileEntry): Boolean = showHidden || !entry.name.startsWith(".")
}

/** Whether clients may use [name] for a file directly inside a folder. */
fun ServerAccess.isValidChildName(name: String): Boolean = VfsPath.isValidName(name) && (showHidden || !name.startsWith("."))
