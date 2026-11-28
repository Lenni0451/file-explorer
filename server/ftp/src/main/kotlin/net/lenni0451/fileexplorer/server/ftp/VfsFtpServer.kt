package net.lenni0451.fileexplorer.server.ftp

import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.server.ServerAccess
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import org.apache.ftpserver.ConnectionConfigFactory
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.Authentication
import org.apache.ftpserver.ftplet.AuthenticationFailedException
import org.apache.ftpserver.ftplet.FileSystemFactory
import org.apache.ftpserver.ftplet.FileSystemView
import org.apache.ftpserver.ftplet.FtpFile
import org.apache.ftpserver.ftplet.User
import org.apache.ftpserver.ftplet.UserManager
import org.apache.ftpserver.listener.Listener
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.AnonymousAuthentication
import org.apache.ftpserver.usermanager.UsernamePasswordAuthentication
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.ConcurrentLoginPermission
import org.apache.ftpserver.usermanager.impl.TransferRatePermission
import org.apache.ftpserver.usermanager.impl.WritePermission
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** An FTP server sharing the folder of [access] (Apache FtpServer on top of the VFS). */
class VfsFtpServer(private val access: ServerAccess, private val port: Int) {
    private var server: FtpServer? = null
    private var listener: Listener? = null

    /** Starts listening on all interfaces and returns the port (useful when [port] is 0). */
    fun start(): Int {
        val listener = ListenerFactory().apply {
            port = this@VfsFtpServer.port
            idleTimeout = IDLE_TIMEOUT_SECONDS
        }.createListener()
        val factory = FtpServerFactory().apply {
            addListener("default", listener)
            userManager = SingleUserManager(access)
            fileSystem = FileSystemFactory { VfsView(access) }
            connectionConfig = ConnectionConfigFactory().apply {
                isAnonymousLoginEnabled = access.anonymous
                maxAnonymousLogins = MAX_LOGINS
                maxLogins = MAX_LOGINS
                maxLoginFailures = 5
                loginFailureDelay = 1000
            }.createConnectionConfig()
        }
        val server = factory.createServer()
        server.start()
        this.server = server
        this.listener = listener
        return listener.port
    }

    fun stop() {
        server?.stop()
        server = null
        listener = null
    }

    private companion object {
        const val IDLE_TIMEOUT_SECONDS = 300
        const val MAX_LOGINS = 20
    }
}

/** The one account of the server; in anonymous mode any name and password is accepted. */
private class SingleUserManager(private val access: ServerAccess) : UserManager {
    private fun user(name: String): User = BaseUser().apply {
        this.name = name
        homeDirectory = "/"
        enabled = true
        authorities = buildList {
            add(ConcurrentLoginPermission(0, 0))
            add(TransferRatePermission(0, 0))
            if (!access.readOnly) add(WritePermission())
        }
    }

    override fun authenticate(authentication: Authentication): User = when (authentication) {
        is AnonymousAuthentication ->
            if (access.anonymous) user(ANONYMOUS) else throw AuthenticationFailedException("Anonymous login is off")
        is UsernamePasswordAuthentication ->
            if (access.checkLogin(authentication.username, authentication.password)) user(authentication.username)
            else throw AuthenticationFailedException("Wrong username or password")
        else -> throw AuthenticationFailedException("Unsupported login")
    }

    override fun getUserByName(username: String): User = user(username)
    override fun getAllUserNames(): Array<String> = arrayOf(access.credentials?.username ?: ANONYMOUS)
    override fun delete(username: String) = Unit
    override fun save(user: User) = Unit
    override fun doesExist(username: String): Boolean = true
    override fun getAdminName(): String = ""
    override fun isAdmin(username: String): Boolean = false

    private companion object {
        const val ANONYMOUS = "anonymous"
    }
}

private class VfsView(private val access: ServerAccess) : FileSystemView {
    private var cwd: List<String> = emptyList()

    override fun getHomeDirectory(): FtpFile = file(emptyList())
    override fun getWorkingDirectory(): FtpFile = file(cwd)

    override fun changeWorkingDirectory(dir: String): Boolean {
        val target = access.resolveSegments(dir, cwd) ?: return false
        val entry = stat(target) ?: return false
        if (!entry.isDirectory) return false
        if (entry.isSymlink && !runBlocking { access.canOpen(access.pathOf(target)) }) return false
        cwd = target
        return true
    }

    override fun getFile(file: String): FtpFile {
        // Unreachable names (hidden ones while those are off) behave like files that don't exist.
        val segments = access.resolveSegments(file, cwd) ?: return MissingFile(file)
        return file(segments)
    }

    override fun isRandomAccessible(): Boolean = true
    override fun dispose() = Unit

    fun file(segments: List<String>, entry: FileEntry? = null): VfsFtpFile = VfsFtpFile(this, access, segments, entry)

    fun stat(segments: List<String>): FileEntry? =
        if (segments.isEmpty()) FileEntry(access.root, isDirectory = true)
        else runBlocking {
            val path = access.pathOf(segments)
            try {
                access.fileSystem.stat(path)
            } catch (_: VfsException.AccessDenied) {
                // A link that may not be followed can still be renamed or deleted: take it from its folder.
                runCatching { access.fileSystem.list(access.pathOf(segments.dropLast(1))) }.getOrNull()
                    ?.firstOrNull { it.path == path && it.isSymlink }
            } catch (_: VfsException) {
                null
            }
        }
}

private class VfsFtpFile(
    private val view: VfsView,
    private val access: ServerAccess,
    private val segments: List<String>,
    known: FileEntry?,
) : FtpFile {
    private val path = access.pathOf(segments)
    private val entry: FileEntry? by lazy { known ?: view.stat(segments) }
    private val fs get() = access.fileSystem

    override fun getAbsolutePath(): String = "/" + segments.joinToString("/")
    override fun getName(): String = segments.lastOrNull() ?: "/"
    /** Hidden files are either filtered out completely or wanted, so LIST shows them even without `-a`. */
    override fun isHidden(): Boolean = false
    override fun isDirectory(): Boolean = entry?.isDirectory == true
    override fun isFile(): Boolean = entry?.isDirectory == false
    override fun doesExist(): Boolean = entry != null
    override fun isReadable(): Boolean = doesExist()
    override fun isWritable(): Boolean = !access.readOnly && (entry?.canWrite ?: true)
    override fun isRemovable(): Boolean = !access.readOnly && segments.isNotEmpty() && doesExist()
    override fun getOwnerName(): String = "user"
    override fun getGroupName(): String = "user"
    override fun getLinkCount(): Int = if (isDirectory()) 3 else 1
    override fun getLastModified(): Long = entry?.lastModified ?: 0
    override fun setLastModified(time: Long): Boolean = false
    override fun getSize(): Long = entry?.size?.coerceAtLeast(0) ?: 0
    override fun getPhysicalFile(): Any = path

    override fun mkdir(): Boolean = vfs { fs.createDirectory(path) }

    /**
     * DELE removes a file, RMD an empty folder (clients delete the contents first). Files go where the user
     * chose (e.g. the recycle bin); the folders left empty are simply removed, nothing is lost with them.
     */
    override fun delete(): Boolean {
        if (!isRemovable()) return false
        // A link to a folder goes as a whole: what it points to isn't touched.
        if (isDirectory() && entry?.isSymlink != true) {
            if (runCatching { runBlocking { fs.list(path) } }.getOrNull()?.isNotEmpty() != false) return false
            return vfs { fs.delete(path) }
        }
        return vfs { access.remove(path) }
    }

    override fun move(destination: FtpFile): Boolean {
        val target = destination as? VfsFtpFile ?: return false
        if (access.readOnly || segments.isEmpty() || target.segments.isEmpty()) return false
        return vfs {
            if (target.segments.dropLast(1) == segments.dropLast(1)) {
                fs.rename(path, target.segments.last())
            } else if (Capability.MOVE_WITHIN in fs.capabilities) {
                fs.move(path, target.path)
            } else {
                throw VfsException.Unsupported("move")
            }
        }
    }

    override fun listFiles(): List<FtpFile> {
        if (!isDirectory()) return emptyList()
        val entries = runBlocking { runCatching { fs.list(path) }.getOrDefault(emptyList()) }
        return entries.filter(access::isVisible).sortedBy { it.name.lowercase() }
            .map { view.file(segments + it.name, it) }
    }

    override fun createInputStream(offset: Long): InputStream = io { fs.openRead(path, offset) }

    /** Resuming an upload (REST + STOR) only works from the current end of the file. */
    override fun createOutputStream(offset: Long): OutputStream {
        if (access.readOnly) throw IOException("Read-only")
        val append = when {
            offset <= 0 -> false
            offset == getSize() -> true
            else -> throw IOException("Can only resume at the end of the file")
        }
        // Buffered: the VFS stream may be a network connection where small writes are costly.
        return io { fs.openWrite(path, append) }.buffered(BUFFER)
    }

    override fun equals(other: Any?): Boolean = other is VfsFtpFile && other.segments == segments
    override fun hashCode(): Int = segments.hashCode()

    private fun vfs(block: suspend () -> Unit): Boolean = runCatching { runBlocking { block() } }.isSuccess

    private fun <T> io(block: suspend () -> T): T = try {
        runBlocking { block() }
    } catch (e: VfsException) {
        throw IOException(e.message, e)
    }

    private companion object {
        const val BUFFER = 1 shl 16
    }
}

/** A path clients may not see; all operations fail. */
private class MissingFile(private val name: String) : FtpFile {
    override fun getAbsolutePath(): String = "/"
    override fun getName(): String = name.substringAfterLast('/')
    override fun isHidden() = true
    override fun isDirectory() = false
    override fun isFile() = false
    override fun doesExist() = false
    override fun isReadable() = false
    override fun isWritable() = false
    override fun isRemovable() = false
    override fun getOwnerName() = "user"
    override fun getGroupName() = "user"
    override fun getLinkCount() = 0
    override fun getLastModified() = 0L
    override fun setLastModified(time: Long) = false
    override fun getSize() = 0L
    override fun getPhysicalFile(): Any = name
    override fun mkdir() = false
    override fun delete() = false
    override fun move(destination: FtpFile?) = false
    override fun listFiles(): List<FtpFile> = emptyList()
    override fun createOutputStream(offset: Long): OutputStream = throw IOException("Not allowed")
    override fun createInputStream(offset: Long): InputStream = throw IOException("Not found")
}
