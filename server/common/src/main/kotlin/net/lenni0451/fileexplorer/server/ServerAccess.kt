package net.lenni0451.fileexplorer.server

import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Login for the servers; `null` credentials in [ServerAccess] mean anyone may connect. */
data class Credentials(val username: String, val password: String) {
    override fun toString(): String = "Credentials($username)"
}

/**
 * What clients of the FTP and HTTP server may see and do: everything below [root], nothing above it.
 *
 * Client paths are `/`-separated and relative to [root]; `.` and `..` are resolved but never leave it.
 * Without [showHidden], names starting with a dot are neither listed nor reachable. Links below the selected
 * root are never exposed. Backslashes are rejected because some backends interpret them as path separators.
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
        if (remover != null) {
            checkMutation(path)
            checkTree(path)
            remover.invoke(path)
        } else {
            fileSystem.delete(path)
        }
    }

    private val base: FileSystem by lazy { registry.fileSystemFor(root) }

    /** Every server operation checks the boundary, including paths guessed without listing a folder first. */
    val fileSystem: FileSystem by lazy {
        object : FileSystem by base {
            override suspend fun list(dir: VfsPath): List<FileEntry> {
                checkPath(dir)
                return base.list(dir).filter { it.path.parent == dir && isVisible(it) }
            }

            override suspend fun scan(dir: VfsPath): List<FileEntry> = list(dir)
            override suspend fun stat(path: VfsPath): FileEntry? {
                checkPath(path)
                return base.stat(path)
            }
            override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
                checkPath(path)
                return base.openRead(path, offset)
            }
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                checkMutation(path)
                return base.openWrite(path, append)
            }

            override suspend fun createFile(path: VfsPath) {
                checkMutation(path)
                base.createFile(path)
            }
            override suspend fun createDirectory(path: VfsPath) {
                checkMutation(path)
                base.createDirectory(path)
            }
            override suspend fun rename(path: VfsPath, newName: String): VfsPath {
                checkMutation(path)
                checkMutation(path.sibling(newName))
                return base.rename(path, newName)
            }

            override suspend fun move(source: VfsPath, target: VfsPath) {
                checkMutation(source)
                checkMutation(target)
                base.move(source, target)
            }

            override suspend fun delete(path: VfsPath) {
                checkMutation(path)
                checkTree(path)
                base.delete(path)
            }
            override suspend fun freeSpace(path: VfsPath): Long? {
                checkPath(path)
                return base.freeSpace(path)
            }
            override suspend fun maxFileSize(path: VfsPath): Long? {
                checkPath(path)
                return base.maxFileSize(path)
            }
        }
    }

    private suspend fun checkPath(path: VfsPath) {
        if (!root.isAncestorOrSelf(path)) throw VfsException.AccessDenied(path)
        // The selected root may itself be an alias chosen by the user. Links below that root are never
        // followed: lexical containment alone does not describe where the OS/server will open a file.
        var current = root
        for (name in path.segments.drop(root.segments.size)) {
            if ('\\' in name) throw VfsException.AccessDenied(path)
            val child = current.child(name)
            val entry = if (Capability.SYMLINK_STAT in base.capabilities) {
                base.stat(child)
            } else {
                // Some protocols follow links when statting by name but identify them in directory listings.
                val listed = base.list(current).firstOrNull { it.path == child }
                if (listed == null && base.stat(child) != null) throw VfsException.AccessDenied(path)
                listed
            }
            if (entry?.isSymlink == true) throw VfsException.AccessDenied(path)
            if (entry == null && child != path) throw VfsException.NotFound(path)
            current = child
        }
    }

    private suspend fun checkMutation(path: VfsPath) {
        if (readOnly || path == root) throw VfsException.AccessDenied(path)
        checkPath(path)
    }

    private suspend fun checkTree(path: VfsPath) {
        checkPath(path)
        if (base.stat(path)?.isDirectory != true) return
        for (child in base.list(path)) {
            if (child.path.parent != path || child.isSymlink) throw VfsException.AccessDenied(path)
            checkTree(child.path)
        }
    }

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
                    if (!VfsPath.isValidName(part) || '\\' in part || (!showHidden && part.startsWith("."))) return null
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

    fun isVisible(entry: FileEntry): Boolean =
        !entry.isSymlink && '\\' !in entry.name && (showHidden || !entry.name.startsWith("."))
}

/** Whether clients may use [name] for a file directly inside a folder. */
fun ServerAccess.isValidChildName(name: String): Boolean =
    VfsPath.isValidName(name) && '\\' !in name && (showHidden || !name.startsWith("."))
