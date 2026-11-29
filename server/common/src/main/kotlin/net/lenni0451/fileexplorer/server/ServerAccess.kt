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
import java.util.concurrent.ConcurrentHashMap

private const val LISTING_NANOS = 5_000_000_000L

/** Login for the servers; `null` credentials in [ServerAccess] mean anyone may connect. */
data class Credentials(val username: String, val password: String) {
    override fun toString(): String = "Credentials($username)"
}

/**
 * What clients of the FTP and HTTP server may see and do: everything below [root], nothing above it.
 *
 * Client paths are `/`-separated and relative to [root]; `.` and `..` are resolved but never leave it.
 * Without [showHidden], names starting with a dot are neither listed nor reachable. Backslashes are rejected
 * because some backends interpret them as path separators.
 *
 * Symbolic links are listed. One that leads to somewhere inside [root] works like what it points to; one that
 * leads outside (or where that can't be told, as on SMB, FTP and SFTP) only with [followLinks]. Renaming and
 * deleting act on the link itself either way.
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
    /** Follow symbolic links that lead out of [root]. */
    val followLinks: Boolean = false,
) {
    /** Deletes [path] (with its contents) the way the user chose: for good or into the recycle bin. */
    suspend fun remove(path: VfsPath) {
        if (remover != null) {
            checkMutation(path, followLast = false)
            checkTree(path)
            listings.clear()
            remover.invoke(path)
        } else {
            fileSystem.delete(path)
        }
    }

    private val base: FileSystem by lazy { registry.fileSystemFor(root) }

    private class Listing(val at: Long, val entries: Map<VfsPath, FileEntry>)

    private val listings = ConcurrentHashMap<VfsPath, Listing>()

    /** Whether [path] may be opened, links on the way included. */
    suspend fun canOpen(path: VfsPath): Boolean = try {
        checkPath(path)
        true
    } catch (_: VfsException) {
        false
    }

    suspend fun realPath(path: VfsPath): VfsPath? = base.realPath(path)

    /** Every server operation checks the boundary, including paths guessed without listing a folder first. */
    val fileSystem: FileSystem by lazy {
        object : FileSystem by base {
            override suspend fun list(dir: VfsPath): List<FileEntry> {
                checkPath(dir)
                return base.list(dir).also { remember(dir, it) }.filter { it.path.parent == dir && isVisible(it) }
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

            override suspend fun copyPermissions(from: VfsPath, to: VfsPath) {
                checkPath(from)
                checkMutation(to)
                base.copyPermissions(from, to)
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
                checkMutation(path, followLast = false)
                checkMutation(path.sibling(newName), followLast = false)
                listings.clear()
                return base.rename(path, newName)
            }

            override suspend fun move(source: VfsPath, target: VfsPath) {
                checkMutation(source, followLast = false)
                checkMutation(target, followLast = false)
                listings.clear()
                base.move(source, target)
            }

            override suspend fun delete(path: VfsPath) {
                checkMutation(path, followLast = false)
                checkTree(path)
                listings.clear()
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

    /** With [followLast] false the operation is on the last name itself, even if that is a link. */
    private suspend fun checkPath(path: VfsPath, followLast: Boolean = true) {
        if (!root.isAncestorOrSelf(path)) throw VfsException.AccessDenied(path)
        val names = path.segments.drop(root.segments.size)
        if (names.any { '\\' in it }) throw VfsException.AccessDenied(path)
        if (Capability.NO_SYMLINKS in base.capabilities) return
        // The selected root may itself be an alias chosen by the user; only what is below it is checked.
        var current = root
        names.forEachIndexed { index, name ->
            val last = index == names.lastIndex
            val child = current.child(name)
            val entry = lookUp(current, child)
            if (entry == null) {
                if (last) return
                throw VfsException.NotFound(path)
            }
            if (entry.isSymlink && (followLast || !last) && !mayFollow(child)) throw VfsException.AccessDenied(path)
            current = child
        }
    }

    private suspend fun lookUp(dir: VfsPath, child: VfsPath): FileEntry? {
        if (Capability.SYMLINK_STAT in base.capabilities) return base.stat(child)
        // Some protocols follow links when statting by name but identify them in directory listings. Those are
        // kept for a moment: listing every folder on the way for every file makes remote shares crawl.
        listings[dir]?.takeIf { System.nanoTime() - it.at < LISTING_NANOS }?.entries?.get(child)?.let { return it }
        val listed = remember(dir, base.list(dir))[child]
        if (listed == null && base.stat(child) != null) throw VfsException.AccessDenied(child)
        return listed
    }

    private fun remember(dir: VfsPath, entries: List<FileEntry>): Map<VfsPath, FileEntry> {
        val byPath = entries.associateBy { it.path }
        if (Capability.SYMLINK_STAT !in base.capabilities) listings[dir] = Listing(System.nanoTime(), byPath)
        return byPath
    }

    private suspend fun mayFollow(link: VfsPath): Boolean {
        if (followLinks) return true
        val target = base.realPath(link) ?: return false
        val shared = base.realPath(root) ?: return false
        return shared.isAncestorOrSelf(target) &&
            (showHidden || target.segments.drop(shared.segments.size).none { it.startsWith(".") })
    }

    private suspend fun checkMutation(path: VfsPath, followLast: Boolean = true) {
        if (readOnly || path == root) throw VfsException.AccessDenied(path)
        checkPath(path, followLast)
    }

    /**
     * Before deleting a folder where it isn't certain that deleting leaves link targets alone: none may be in it.
     * Local folders and SFTP delete the link itself.
     */
    private suspend fun checkTree(path: VfsPath) {
        val safe = followLinks || Capability.SYMLINK_STAT in base.capabilities || Capability.NO_SYMLINKS in base.capabilities
        if (safe) return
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
        '\\' !in entry.name && (showHidden || !entry.name.startsWith("."))
}

/** Whether clients may use [name] for a file directly inside a folder. */
fun ServerAccess.isValidChildName(name: String): Boolean =
    VfsPath.isValidName(name) && '\\' !in name && (showHidden || !name.startsWith("."))
