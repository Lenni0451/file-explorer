package net.lenni0451.fileexplorer.vfs.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local storage through java.io. Relies on all-files access (MANAGE_EXTERNAL_STORAGE) on API 30+.
 *
 * Where Android keeps the app out (other apps' `Android/data`, system folders), [elevated] access (Shizuku or
 * root) takes over when it is set up: always for [isRestrictedByAndroid] paths, elsewhere when access is denied.
 */
@Singleton
class LocalFileSystem @Inject constructor(private val elevated: ElevatedAccess) : FileSystem, FileSystemProvider {
    constructor() : this(ElevatedAccess.NONE)

    override val scheme: String = VfsPath.SCHEME_FILE
    override fun fileSystemFor(path: VfsPath): FileSystem = this

    override val capabilities: Set<Capability> = setOf(
        Capability.WRITE, Capability.SEEKABLE_READ, Capability.SYMLINK_STAT, Capability.MOVE_WITHIN, Capability.LOCAL_THUMBNAILS,
    )

    /** Elevated access for [paths] if any of them is out of the app's reach anyway. */
    private fun elevatedFor(vararg paths: VfsPath): ElevatedFiles? =
        if (paths.any { isRestrictedByAndroid(it.path) }) elevated.current() else null

    /**
     * The file for [path]: for other apps' `Android/data` and `Android/obb` without Shizuku or root, by the
     * [HiddenAndroidRoute] while that works; Android's refusal shows as usual once it doesn't.
     */
    private fun file(path: VfsPath): File {
        require(path.scheme == VfsPath.SCHEME_FILE) { "Not a local path: $path" }
        if (elevated.current() == null) HiddenAndroidRoute.rewrite(path.path)?.let { return File(it) }
        return File(path.path)
    }

    /** Runs [local]; if Android denies it, retries with elevated access when that's available. */
    private inline fun <T> orElevated(local: () -> T, retry: (ElevatedFiles) -> T): T = try {
        local()
    } catch (e: VfsException.AccessDenied) {
        retry(elevated.current() ?: throw e)
    }

    override suspend fun list(dir: VfsPath): List<FileEntry> = io {
        elevatedFor(dir)?.let { return@io it.list(dir.path).map { e -> e.toEntry(dir.child(e.name)) } }
        orElevated({
            val file = file(dir)
            // Apps may not list "/" itself, but can still reach most folders in it.
            val children = file.listFiles() ?: if (dir.isRoot && elevated.current() == null) rootFolders() else null
            if (children == null) {
                when {
                    !file.exists() -> throw missing(dir)
                    !file.isDirectory ->
                        throw if (canStat(file)) VfsException.Io("Not a directory: $dir") else VfsException.AccessDenied(dir)
                    else -> throw VfsException.AccessDenied(dir)
                }
            }
            children.map { it.toEntry(dir.child(it.name)) }
        }) { it.list(dir.path).map { e -> e.toEntry(dir.child(e.name)) } }
    }

    /** One `lstat` per entry instead of the half dozen calls (and a listing of every subfolder) of [list]. */
    override suspend fun scan(dir: VfsPath): List<FileEntry> {
        if (dir.isRoot || elevatedFor(dir) != null) return list(dir)
        return try {
            io { fastList(dir) }
        } catch (e: VfsException.AccessDenied) {
            if (elevated.current() != null) list(dir) else throw e
        }
    }

    private fun fastList(dir: VfsPath): List<FileEntry> {
        val out = ArrayList<FileEntry>()
        try {
            Files.newDirectoryStream(file(dir).toPath()).use { stream ->
                for (child in stream) {
                    val attrs = try {
                        Files.readAttributes(child, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    } catch (_: IOException) {
                        continue // Gone in the meantime.
                    }
                    out += FileEntry(
                        path = dir.child(child.fileName.toString()),
                        isDirectory = attrs.isDirectory,
                        size = if (attrs.isDirectory) -1 else attrs.size(),
                        lastModified = attrs.lastModifiedTime().toMillis(),
                        isSymlink = attrs.isSymbolicLink,
                    )
                }
            }
        } catch (_: NoSuchFileException) {
            throw missing(dir)
        } catch (_: AccessDeniedException) {
            throw VfsException.AccessDenied(dir)
        } catch (e: IOException) {
            throw VfsException.Io("Could not list $dir", e)
        }
        return out
    }

    private fun rootFolders(): Array<File> = ROOT_FOLDERS.map { File("/", it) }.filter { it.exists() }.toTypedArray()

    override suspend fun freeSpace(path: VfsPath): Long? = io {
        elevatedFor(path)?.let { return@io it.usableSpace(path.path).takeIf { free -> free > 0 } }
        // File.usableSpace is 0 for paths that don't exist (or can't be queried): unknown, not full.
        val file = file(path)
        if (file.exists()) file.usableSpace.takeIf { it > 0 || file.totalSpace > 0 } else null
    }

    override suspend fun maxFileSize(path: VfsPath): Long? = io { FileSizeLimits.maxFileSize(path.path) }

    override suspend fun stat(path: VfsPath): FileEntry? = io {
        elevatedFor(path)?.let { return@io it.stat(path.path)?.toEntry(path) }
        val file = file(path)
        when {
            file.exists() || isSymlink(file) ->
                if (canStat(file)) file.toEntry(path)
                else elevated.current()?.stat(path.path)?.toEntry(path) ?: file.toEntry(path)
            // Not visible to the app doesn't mean it isn't there: ask with more rights if possible.
            else -> elevated.current()?.takeIf { file.parentFile?.canRead() == false }?.stat(path.path)?.toEntry(path)
        }
    }

    // Not for paths read with elevated rights: this process may not see where their links lead.
    override suspend fun realPath(path: VfsPath): VfsPath? = io {
        // The hidden route would show up in the real path.
        if (isRestrictedByAndroid(path.path)) null
        else runCatching { VfsPath.local(file(path).toPath().toRealPath().toString()) }.getOrNull()
    }

    override suspend fun linkTarget(path: VfsPath): String? = io {
        elevatedFor(path)?.let { return@io it.readLink(path.path) }
        runCatching { Files.readSymbolicLink(file(path).toPath()).toString() }.getOrNull()
            // A link in a folder the app can't look into: ask with more rights if possible.
            ?: elevated.current()?.readLink(path.path)
    }

    // Shared storage has no permissions of its own: there this silently changes nothing.
    override suspend fun copyPermissions(from: VfsPath, to: VfsPath): Unit = io {
        elevatedFor(from, to)?.let { return@io it.copyPermissions(from.path, to.path) }
        try {
            Files.setPosixFilePermissions(file(to).toPath(), Files.getPosixFilePermissions(file(from).toPath()))
        } catch (_: IOException) {
            // Files only reachable with more rights.
            elevated.current()?.copyPermissions(from.path, to.path)
        }
    }

    override suspend fun createDirectory(path: VfsPath) = io {
        elevatedFor(path)?.let { return@io it.createDirectory(path.path) }
        orElevated({
            val file = file(path)
            if (file.exists()) throw VfsException.AlreadyExists(path)
            if (!file.mkdir()) throw failure(path, "Could not create folder")
        }) { it.createDirectory(path.path) }
    }

    override suspend fun createFile(path: VfsPath) = io {
        elevatedFor(path)?.let { return@io it.createFile(path.path) }
        orElevated({
            val file = file(path)
            val created = try {
                file.createNewFile()
            } catch (e: IOException) {
                throw if (file.parentFile?.canWrite() == false) VfsException.AccessDenied(path) else VfsException.Io("Could not create file: $path", e)
            }
            if (!created) throw VfsException.AlreadyExists(path)
        }) { it.createFile(path.path) }
    }

    override suspend fun rename(path: VfsPath, newName: String): VfsPath = io {
        val target = path.sibling(newName)
        elevatedFor(path)?.let {
            it.rename(path.path, target.path)
            return@io target
        }
        orElevated({
            val from = file(path)
            val to = file(target)
            if (!from.exists()) throw missing(path)
            // A different spelling may alias the source on case-insensitive storage, but not a distinct entry.
            if (Files.exists(to.toPath(), LinkOption.NOFOLLOW_LINKS) && !sameRenameEntry(from, to)) {
                throw VfsException.AlreadyExists(target)
            }
            if (!renameEntry(from, to)) throw failure(path, "Could not rename")
        }) { it.rename(path.path, target.path) }
        target
    }

    override suspend fun move(source: VfsPath, target: VfsPath) = io {
        elevatedFor(source, target)?.let { return@io it.rename(source.path, target.path) }
        orElevated({
            val from = file(source)
            val to = file(target)
            if (!from.exists()) throw missing(source)
            if (Files.exists(to.toPath(), LinkOption.NOFOLLOW_LINKS)) throw VfsException.AlreadyExists(target)
            if (!from.renameTo(to)) {
                if (from.parentFile?.canWrite() == false || to.parentFile?.canWrite() == false) throw VfsException.AccessDenied(source)
                throw VfsException.Io("Could not move $source to $target (different volume?)")
            }
        }) { it.rename(source.path, target.path) }
    }

    override suspend fun delete(path: VfsPath) = io {
        elevatedFor(path)?.let { return@io it.delete(path.path) }
        orElevated({
            val file = file(path)
            if (!file.exists() && !isSymlink(file)) throw missing(path)
            if (!deleteRecursively(file)) throw failure(path, "Could not delete")
        }) { it.delete(path.path) }
    }

    override suspend fun openRead(path: VfsPath, offset: Long): InputStream = io {
        elevatedFor(path)?.let { return@io it.openRead(path.path, offset) }
        orElevated({
            val file = file(path)
            try {
                FileInputStream(file).also { if (offset > 0) it.channel.position(offset) }
            } catch (e: IOException) {
                throw when {
                    file.exists() && !file.canRead() -> VfsException.AccessDenied(path)
                    !file.exists() && file.parentFile?.canRead() == false -> VfsException.AccessDenied(path)
                    !file.exists() -> VfsException.NotFound(path)
                    else -> VfsException.Io("Could not open $path", e)
                }
            }
        }) { it.openRead(path.path, offset) }
    }

    override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = io {
        elevatedFor(path)?.let { return@io it.openWrite(path.path, append) }
        orElevated({
            try {
                FileOutputStream(file(path), append)
            } catch (e: IOException) {
                val parent = file(path).parentFile
                throw if (parent != null && !parent.canWrite()) VfsException.AccessDenied(path) else VfsException.Io("Could not write $path", e)
            }
        }) { it.openWrite(path.path, append) }
    }

    /**
     * Not visible isn't the same as not there: below a folder the app can't look into, more rights may find it.
     * The nearest folder the app sees decides, since everything under a closed one looks missing too.
     */
    private fun missing(path: VfsPath): VfsException {
        // Gone through the hidden route may mean the route closed: then it is Android's refusal, as without it.
        if (elevated.current() == null && isRestrictedByAndroid(path.path) && !HiddenAndroidRoute.recheck(path.path)) {
            return VfsException.AccessDenied(path)
        }
        var parent = file(path).parentFile
        while (parent != null && !parent.exists()) parent = parent.parentFile
        val closed = parent != null && !(parent.canRead() && parent.canExecute())
        return if (closed) VfsException.AccessDenied(path) else VfsException.NotFound(path)
    }

    /** Does not follow symlinks into other directories, so deleting a link never deletes its target's content. */
    private fun deleteRecursively(file: File): Boolean {
        if (file.isDirectory && !Files.isSymbolicLink(file.toPath())) {
            file.listFiles()?.forEach { if (!deleteRecursively(it)) return false }
        }
        return file.delete()
    }

    /**
     * SELinux may let the app see that something exists but not stat it (`/data/adb`): then it looks like an
     * empty file, neither folder nor file, and only more rights can say what it is.
     */
    private fun canStat(file: File) =
        runCatching { Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.isSuccess

    /** A link counts as there even when what it points to doesn't (`exists` follows it). */
    private fun isSymlink(file: File) = Files.isSymbolicLink(file.toPath())

    private fun failure(path: VfsPath, message: String): VfsException {
        val parent = file(path).parentFile
        return if (parent != null && !parent.canWrite()) VfsException.AccessDenied(path) else VfsException.Io("$message: $path")
    }

    private suspend inline fun <T> io(crossinline block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        /** Top-level folders of Android devices (AOSP plus common vendor additions). */
        val ROOT_FOLDERS = listOf(
            "acct", "apex", "bin", "cache", "config", "d", "data", "data_mirror", "debug_ramdisk", "dev", "efs", "etc",
            "linkerconfig", "metadata", "mnt", "odm", "odm_dlkm", "oem", "postinstall", "proc", "product", "sdcard",
            "second_stage_resources", "storage", "sys", "system", "system_dlkm", "system_ext", "tmp", "vendor",
            "vendor_dlkm",
        )
    }
}

fun VfsPath.toFile(): File {
    require(scheme == VfsPath.SCHEME_FILE) { "Not a local path: $this" }
    return File(path)
}

internal fun File.toEntry(path: VfsPath): FileEntry {
    val dir = isDirectory
    return FileEntry(
        path = path,
        isDirectory = dir,
        size = if (dir) -1 else length(),
        lastModified = lastModified(),
        childCount = if (dir) list()?.size else null,
        isSymlink = Files.isSymbolicLink(toPath()),
        canWrite = canWrite(),
    )
}

private fun ElevatedEntry.toEntry(path: VfsPath) = FileEntry(
    path = path,
    isDirectory = isDirectory,
    size = if (isDirectory) -1 else size,
    lastModified = lastModified,
    childCount = childCount,
    isSymlink = isSymlink,
    canWrite = canWrite,
)
