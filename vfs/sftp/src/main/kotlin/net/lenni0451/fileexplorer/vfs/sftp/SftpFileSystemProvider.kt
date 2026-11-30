package net.lenni0451.fileexplorer.vfs.sftp

import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.renameAllowingCaseChange
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.remote.RemoteTimings
import net.lenni0451.fileexplorer.vfs.remote.ConnectionSource
import net.lenni0451.fileexplorer.vfs.remote.RemoteFileSystemProvider
import net.lenni0451.fileexplorer.vfs.remote.SessionCache
import net.lenni0451.fileexplorer.vfs.remote.remoteIo
import net.lenni0451.fileexplorer.vfs.remote.rootMessage
import net.lenni0451.fileexplorer.vfs.remote.toVfsException
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.sftp.FileAttributes
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteFile
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Security
import java.util.Base64
import java.util.EnumSet

/** SFTP via sshj. Paths are `sftp://<id>/<absolute server path>`. Host keys are trusted on first use. */
class SftpFileSystemProvider(connections: ConnectionSource) : RemoteFileSystemProvider(connections) {
    override val protocol = RemoteProtocol.SFTP

    internal class SftpSession(val ssh: SSHClient, val sftp: SFTPClient) {
        val alive: Boolean get() = ssh.isConnected && ssh.isAuthenticated

        fun close() {
            runCatching { sftp.close() }
            runCatching { ssh.disconnect() }
        }
    }

    private val sessions = SessionCache(
        // A session that connects after its caller gave up is closed right away.
        open = { remoteIo(onAbandoned = { it.close() }) { connect(it) } },
        isAlive = { it.alive },
        close = { it.close() },
    )

    init {
        ensureBouncyCastle()
    }

    override fun createFileSystem(id: Long): FileSystem = SftpFileSystem(id)

    override fun invalidate(id: Long) = sessions.invalidate(id)

    override suspend fun startPath(connection: RemoteConnection): VfsPath {
        if (connection.pathSegments.isNotEmpty()) return pathOf(connection, connection.pathSegments.joinToString("/", "/"))
        // No folder configured: start in the login (home) folder.
        val home = remoteIo { sessions.use(connection) { it.sftp.canonicalize(".") } }
        return pathOf(connection, home)
    }

    override suspend fun test(connection: RemoteConnection) = remoteIo {
        val session = connect(connection)
        try {
            val dir = connection.pathSegments.joinToString("/", "/").takeIf { connection.pathSegments.isNotEmpty() } ?: "."
            mapErrors(pathOf(connection, "/")) { session.sftp.ls(dir) }
            Unit
        } finally {
            session.close()
        }
    }

    private fun connect(connection: RemoteConnection): SftpSession {
        val ssh = SSHClient(DefaultConfig())
        var presented: String? = null
        ssh.addHostKeyVerifier(object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                val fingerprint = fingerprint(key)
                presented = fingerprint
                return fingerprint == connection.trustedFingerprint
            }

            override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
        })
        ssh.connectTimeout = RemoteTimings.connectMillis.toInt()
        ssh.timeout = RemoteTimings.responseMillis.toInt()
        try {
            try {
                ssh.connect(connection.host, connection.effectivePort)
            } catch (e: IOException) {
                val seen = presented
                if (seen != null && seen != connection.trustedFingerprint) {
                    throw VfsException.Untrusted(connection.id.toString(), seen, changed = connection.trustedFingerprint.isNotEmpty())
                }
                throw e
            }
            ssh.connection.keepAlive.keepAliveInterval = 30
            authenticate(ssh, connection)
            return SftpSession(ssh, ssh.newSFTPClient())
        } catch (e: Exception) {
            runCatching { ssh.disconnect() }
            if (e is VfsException) throw e
            throw e.toVfsException()
        }
    }

    private fun authenticate(ssh: SSHClient, connection: RemoteConnection) {
        val user = connection.username.ifBlank { if (connection.anonymous) "anonymous" else "" }
        if (connection.privateKey.isNotBlank()) {
            val passphrase = connection.keyPassphrase
            val finder = object : PasswordFinder {
                override fun reqPassword(resource: Resource<*>?): CharArray = passphrase.toCharArray()
                override fun shouldRetry(resource: Resource<*>?): Boolean = false
            }
            val keys = try {
                ssh.loadKeys(connection.privateKey, null, if (passphrase.isEmpty()) null else finder)
            } catch (e: IOException) {
                throw VfsException.AuthFailed(connection.id.toString(), "Private key: ${e.rootMessage()}")
            }
            try {
                ssh.authPublickey(user, keys)
                return
            } catch (_: UserAuthException) {
                // The password may still work.
            }
        }
        if (connection.password.isNotEmpty() || connection.privateKey.isBlank()) {
            try {
                ssh.authPassword(user, connection.password)
                return
            } catch (_: UserAuthException) {
            }
        }
        throw VfsException.AuthFailed(connection.id.toString())
    }

    private inner class SftpFileSystem(private val id: Long) : FileSystem {
        override val capabilities = setOf(Capability.WRITE, Capability.SEEKABLE_READ, Capability.SYMLINK_STAT, Capability.MOVE_WITHIN)

        private suspend fun <T> withSftp(path: VfsPath, block: (SFTPClient) -> T): T = remoteIo {
            sessions.use(connection(id, path)) { mapErrors(path) { block(it.sftp) } }
        }

        override suspend fun list(dir: VfsPath): List<FileEntry> = withSftp(dir) { sftp ->
            sftp.ls(dir.path).filter { it.name != "." && it.name != ".." }.map { info ->
                var attrs = info.attributes
                val link = attrs.type == FileMode.Type.SYMLINK
                // Links show what they point to; broken ones stay plain files.
                if (link) attrs = runCatching { sftp.stat(info.path) }.getOrDefault(attrs)
                entry(dir.child(info.name), attrs, link)
            }
        }

        override suspend fun stat(path: VfsPath): FileEntry? = try {
            withSftp(path) { sftp ->
                val attrs = sftp.lstat(path.path)
                val link = attrs.type == FileMode.Type.SYMLINK
                val target = if (link) runCatching { sftp.stat(path.path) }.getOrDefault(attrs) else attrs
                entry(path, target, symlink = link)
            }
        } catch (_: VfsException.NotFound) {
            null
        }

        override suspend fun linkTarget(path: VfsPath): String = withSftp(path) { sftp -> sftp.readlink(path.path) }

        override suspend fun copyPermissions(from: VfsPath, to: VfsPath): Unit = withSftp(to) { sftp ->
            val old = sftp.stat(from.path)
            val new = sftp.stat(to.path)
            fun own(uid: Int, gid: Int) =
                runCatching { sftp.setattr(to.path, FileAttributes.Builder().withUIDGID(uid, gid).build()) }.isSuccess
            // Only root may give a file away; others can at most hand it to another of their groups.
            if ((old.uid != new.uid || old.gid != new.gid) && !own(old.uid, old.gid) && old.gid != new.gid) own(new.uid, old.gid)
            // After the owner: changing that clears the set-id bits.
            sftp.chmod(to.path, old.mode.permissionsMask)
        }

        override suspend fun createDirectory(path: VfsPath) = withSftp(path) { sftp ->
            if (sftp.statExistence(path.path) != null) throw VfsException.AlreadyExists(path)
            sftp.mkdir(path.path)
        }

        override suspend fun createFile(path: VfsPath) = withSftp(path) { sftp ->
            if (sftp.statExistence(path.path) != null) throw VfsException.AlreadyExists(path)
            sftp.open(path.path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)).close()
        }

        override suspend fun rename(path: VfsPath, newName: String): VfsPath =
            renameAllowingCaseChange(path, newName, ::list, ::move)

        override suspend fun move(source: VfsPath, target: VfsPath) = withSftp(source) { sftp ->
            if (sftp.statExistence(target.path) != null) throw VfsException.AlreadyExists(target)
            sftp.rename(source.path, target.path)
        }

        override suspend fun delete(path: VfsPath) = withSftp(path) { sftp -> deleteRecursively(sftp, path.path) }

        private fun deleteRecursively(sftp: SFTPClient, path: String) {
            val attrs = sftp.lstat(path)
            if (attrs.type == FileMode.Type.DIRECTORY) {
                for (child in sftp.ls(path)) {
                    if (child.name == "." || child.name == "..") continue
                    deleteRecursively(sftp, child.path)
                }
                sftp.rmdir(path)
            } else {
                sftp.rm(path)
            }
        }

        override suspend fun openRead(path: VfsPath, offset: Long): InputStream = remoteIo {
            val lease = sessions.lease(connection(id, path))
            try {
                val file = mapErrors(path) { lease.session.sftp.open(path.path, EnumSet.of(OpenMode.READ)) }
                lease.wrap(closing(file.ReadAheadRemoteFileInputStream(READ_AHEAD, offset), file))
            } catch (e: Throwable) {
                lease.release()
                throw e
            }
        }

        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = remoteIo {
            val lease = sessions.lease(connection(id, path))
            try {
                val modes = if (append) EnumSet.of(OpenMode.WRITE, OpenMode.CREAT)
                else EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)
                val file = mapErrors(path) { lease.session.sftp.open(path.path, modes) }
                val start = if (append) file.length() else 0L
                val out = file.RemoteFileOutputStream(start, WRITE_AHEAD)
                lease.wrap(object : OutputStream() {
                    override fun write(b: Int) = out.write(b)
                    // sshj sends every write as one packet; servers reject packets above ~32-256 KB.
                    private val chunk = (MAX_WRITE - file.outgoingPacketOverhead).coerceAtLeast(4096)
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        var pos = off
                        val end = off + len
                        while (pos < end) {
                            val n = minOf(chunk, end - pos)
                            out.write(b, pos, n)
                            pos += n
                        }
                    }
                    override fun flush() = out.flush()
                    override fun close() = try { out.close() } finally { file.close() }
                })
            } catch (e: Throwable) {
                lease.release()
                throw e
            }
        }
    }

    private fun closing(input: InputStream, file: RemoteFile): InputStream = object : InputStream() {
        override fun read(): Int = input.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = input.read(b, off, len)
        override fun skip(n: Long): Long = input.skip(n)
        override fun available(): Int = input.available()
        override fun close() = try { input.close() } finally { file.close() }
    }

    companion object {
        private const val READ_AHEAD = 16
        private const val WRITE_AHEAD = 16
        private const val MAX_WRITE = 32 * 1024

        private fun entry(path: VfsPath, attrs: FileAttributes, symlink: Boolean): FileEntry {
            val isDir = attrs.type == FileMode.Type.DIRECTORY
            return FileEntry(
                path = path,
                isDirectory = isDir,
                size = if (isDir) -1 else attrs.size,
                lastModified = attrs.mtime * 1000,
                isSymlink = symlink,
            )
        }

        /** OpenSSH style: `SHA256:<base64 without padding>`. */
        fun fingerprint(key: PublicKey): String {
            val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
            val digest = MessageDigest.getInstance("SHA-256").digest(blob)
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
        }

        /** sshj looks Bouncy Castle up as "BC"; Android registers a stripped provider under that name. */
        @Synchronized
        fun ensureBouncyCastle() {
            if (Security.getProvider("BC") is BouncyCastleProvider) return
            Security.removeProvider("BC")
            Security.addProvider(BouncyCastleProvider())
        }

        private inline fun <T> mapErrors(path: VfsPath, block: () -> T): T = try {
            block()
        } catch (e: SFTPException) {
            throw when (e.statusCode) {
                Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> VfsException.NotFound(path)
                Response.StatusCode.PERMISSION_DENIED, Response.StatusCode.WRITE_PROTECT -> VfsException.AccessDenied(path)
                Response.StatusCode.FILE_ALREADY_EXISTS -> VfsException.AlreadyExists(path)
                else -> VfsException.Io(e.message ?: e.statusCode.name, e)
            }
        }
    }
}
