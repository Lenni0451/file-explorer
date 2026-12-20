package net.lenni0451.fileexplorer.vfs.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskEntry
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import kotlinx.coroutines.CancellationException
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.core.model.SmbDialect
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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * SMB 2/3 via smbj. Paths are `smb://<id>/<share>/<path>`; the connection root lists the shares.
 */
class SmbFileSystemProvider(connections: ConnectionSource) : RemoteFileSystemProvider(connections) {
    override val protocol = RemoteProtocol.SMB

    internal class SmbSession(
        private val client: SMBClient,
        val connection: Connection,
        val session: Session,
        private val transport: SmbTransportFactory,
    ) {
        private val shares = ConcurrentHashMap<String, DiskShare>()

        fun share(name: String): DiskShare {
            shares[name]?.takeIf { it.isConnected }?.let { return it }
            val share = session.connectShare(name) as? DiskShare ?: throw VfsException.Unsupported("non-disk share '$name'")
            shares[name] = share
            return share
        }

        /** Set when the session is of no use anymore although its socket may still be open. */
        @Volatile private var lost = false

        val alive: Boolean get() = !lost && connection.isConnected

        /** The next request gets a new session; streams still open on this one may go on. */
        fun markLost() {
            lost = true
        }

        /**
         * Without logging off: that waits for answers, for minutes if the server is gone, while others wait for a new
         * session. The server cleans up when the socket closes.
         */
        fun close() {
            transport.disconnect()
            runCatching { client.close() }
        }
    }

    private val sessions = SessionCache(
        // A session that connects after its caller gave up is closed right away.
        open = { remoteIo(onAbandoned = { it.close() }) { connect(it) } },
        isAlive = { it.alive },
        close = { it.close() },
    )

    override fun createFileSystem(id: Long): FileSystem = SmbFileSystem(id)

    override fun invalidate(id: Long) = sessions.invalidate(id)

    override suspend fun startPath(connection: RemoteConnection): VfsPath =
        pathOf(connection, "/" + connection.pathSegments.joinToString("/"))

    override suspend fun test(connection: RemoteConnection) = remoteIo {
        val session = connect(connection)
        try {
            val segments = connection.pathSegments
            mapErrors(startPathFor(connection)) {
                if (segments.isEmpty()) listShares(session) else session.share(segments.first()).list(smbPath(segments.drop(1)))
            }
            Unit
        } finally {
            session.close()
        }
    }

    private fun startPathFor(connection: RemoteConnection) = pathOf(connection, "/" + connection.pathSegments.joinToString("/"))

    private fun connect(connection: RemoteConnection): SmbSession {
        val dialects = when (connection.smbDialect) {
            SmbDialect.AUTO -> listOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)
            SmbDialect.SMB2 -> listOf(SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)
            SmbDialect.SMB3 -> listOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0)
        }
        val transport = SmbTransportFactory()
        val config = SmbConfig.builder()
            .withTransportLayerFactory(transport)
            // Android's crippled built-in "BC" provider lacks MD4 (NTLM); smbj talks to Bouncy Castle directly.
            .withSecurityProvider(BCSecurityProvider())
            .withDialects(dialects)
            .withTimeout(RemoteTimings.responseMillis, TimeUnit.MILLISECONDS)
            // smbj always reads, so a socket timeout would break every connection that is merely unused for that long.
            // Requests have the timeout above.
            .withSoTimeout(0, TimeUnit.MILLISECONDS)
            .withDfsEnabled(false)
            .build()
        val client = SMBClient(config)
        try {
            val conn = client.connect(connection.host, connection.effectivePort)
            val auth = when {
                connection.anonymous && connection.username.isBlank() -> AuthenticationContext.guest()
                connection.anonymous -> AuthenticationContext.anonymous()
                else -> AuthenticationContext(connection.username, connection.password.toCharArray(), connection.domain.ifBlank { null })
            }
            val session = try {
                conn.authenticate(auth)
            } catch (e: SMBApiException) {
                if (e.status == NtStatus.STATUS_LOGON_FAILURE || e.status == NtStatus.STATUS_ACCESS_DENIED ||
                    e.status == NtStatus.STATUS_ACCOUNT_DISABLED || e.status == NtStatus.STATUS_PASSWORD_EXPIRED
                ) {
                    // Wrong credentials need no technical detail; other refusals (disabled account...) keep the status name.
                    throw VfsException.AuthFailed(connection.id.toString(), if (e.status == NtStatus.STATUS_LOGON_FAILURE) "" else e.status.name)
                }
                throw e
            }
            return SmbSession(client, conn, session, transport)
        } catch (e: Exception) {
            transport.disconnect()
            client.close()
            if (e is VfsException) throw e
            throw e.toVfsException()
        }
    }

    private fun listShares(session: SmbSession): List<String> {
        val transport = SMBTransportFactories.SRVSVC.getTransport(session.session)
        return ServerService(transport).shares1
            // Disk shares only (no printers, IPC$); the high bit marks special/admin shares.
            .filter { it.type and 0xFFFF == 0 }
            .map { it.netName }
    }

    private inner class SmbFileSystem(private val id: Long) : FileSystem {
        override val capabilities = setOf(Capability.WRITE, Capability.SEEKABLE_READ, Capability.MOVE_WITHIN)

        private suspend fun <T> withSession(path: VfsPath, block: (SmbSession) -> T): T = remoteIo {
            val connection = connection(id, path)
            var used: SmbSession? = null
            try {
                sessions.use(connection) {
                    used = it
                    reportingLoss(it) { mapErrors(path) { block(it) } }
                }
            } catch (e: VfsException.ConnectionLost) {
                // Only now, so a request without an answer isn't repeated: the server may have carried it out.
                used?.markLost()
                throw e
            }
        }

        override suspend fun list(dir: VfsPath): List<FileEntry> = withSession(dir) { s ->
            if (dir.isRoot) {
                try {
                    listShares(s).map { name -> FileEntry(dir.child(name), isDirectory = true, isHidden = name.endsWith("$")) }
                } catch (e: TransportException) {
                    throw VfsException.ConnectionLost(e)
                } catch (e: IOException) {
                    throw VfsException.Unsupported("share listing (${e.rootMessage()}); add the share to the connection's path")
                }
            } else {
                val share = s.share(dir.segments.first())
                share.list(smbPath(dir)).filter { it.fileName != "." && it.fileName != ".." }.map { info ->
                    val attrs = info.fileAttributes
                    val isDir = attrs.has(FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                    FileEntry(
                        path = dir.child(info.fileName),
                        isDirectory = isDir,
                        size = if (isDir) -1 else info.endOfFile,
                        lastModified = info.lastWriteTime.toEpochMillis(),
                        isHidden = info.fileName.startsWith(".") || attrs.has(FileAttributes.FILE_ATTRIBUTE_HIDDEN),
                        isSymlink = attrs.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT),
                        canWrite = !attrs.has(FileAttributes.FILE_ATTRIBUTE_READONLY),
                    )
                }
            }
        }

        override suspend fun freeSpace(path: VfsPath): Long? = if (path.isRoot) null else try {
            // The caller's share of the free space (respects quotas).
            withSession(path) { s -> s.share(path.segments.first()).shareInformation.callerFreeSpace }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // Not every server tells.
        }

        override suspend fun stat(path: VfsPath): FileEntry? = try {
            withSession(path) { s ->
                if (path.isRoot) return@withSession FileEntry(path, isDirectory = true)
                val share = s.share(path.segments.first())
                val info = share.getFileInformation(smbPath(path))
                val attrs = info.basicInformation.fileAttributes
                val isDir = info.standardInformation.isDirectory
                // The server follows a junction and describes its target; only the entry itself says it is one.
                val isLink = attrs.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT) ||
                    isDir && path.segments.size > 1 && ownAttributes(share, smbPath(path)).has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT)
                FileEntry(
                    path = path,
                    isDirectory = isDir,
                    size = if (isDir) -1 else info.standardInformation.endOfFile,
                    lastModified = info.basicInformation.lastWriteTime.toEpochMillis(),
                    isHidden = path.name.startsWith(".") || attrs.has(FileAttributes.FILE_ATTRIBUTE_HIDDEN),
                    isSymlink = isLink,
                    canWrite = !attrs.has(FileAttributes.FILE_ATTRIBUTE_READONLY),
                )
            }
        } catch (_: VfsException.NotFound) {
            null
        }

        override suspend fun createDirectory(path: VfsPath) = withSession(path) { s ->
            requireInShare(path)
            s.share(path.segments.first()).mkdir(smbPath(path))
        }

        override suspend fun createFile(path: VfsPath) = withSession(path) { s ->
            requireInShare(path)
            s.share(path.segments.first()).openFile(
                smbPath(path), EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_CREATE, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
            ).close()
        }

        override suspend fun rename(path: VfsPath, newName: String): VfsPath =
            renameAllowingCaseChange(path, newName, ::list, ::move)

        override suspend fun move(source: VfsPath, target: VfsPath) = withSession(source) { s ->
            requireInShare(source)
            requireInShare(target)
            if (source.segments.first() != target.segments.first()) throw VfsException.Unsupported("move between shares")
            val share = s.share(source.segments.first())
            if (runCatching { share.getFileInformation(smbPath(target)) }.isSuccess) throw VfsException.AlreadyExists(target)
            share.open(
                smbPath(source), EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, null,
            ).use { it.rename(smbPath(target), false) }
        }

        override suspend fun delete(path: VfsPath) = withSession(path) { s ->
            requireInShare(path)
            val share = s.share(path.segments.first())
            val smb = smbPath(path)
            deleteTree(share, smb, ownAttributes(share, smb))
        }

        /** Not smbj's recursive rmdir: that descends into junctions and links, deleting what they point to. */
        private fun deleteTree(share: DiskShare, path: String, attributes: Long) {
            val directory = attributes.has(FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
            if (attributes.has(FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT)) {
                try {
                    openItself(share, path, AccessMask.DELETE).use { it.deleteOnClose() }
                    return
                } catch (e: SMBApiException) {
                    // A junction or link is empty itself. Not empty: a folder only marked as a reparse point (cloud
                    // storage, for example), whose content is its own.
                    if (!directory || e.status != NtStatus.STATUS_DIRECTORY_NOT_EMPTY) throw e
                }
            }
            if (!directory) {
                share.rm(path)
                return
            }
            for (child in share.list(path)) {
                if (child.fileName == "." || child.fileName == "..") continue
                deleteTree(share, "$path\\${child.fileName}", child.fileAttributes)
            }
            share.rmdir(path, false)
        }

        override suspend fun openRead(path: VfsPath, offset: Long): InputStream = remoteIo {
            requireInShare(path)
            val connection = connection(id, path)
            val lease = sessions.lease(connection)
            try {
                val file = mapErrors(path) {
                    lease.session.share(path.segments.first()).openFile(
                        smbPath(path), EnumSet.of(AccessMask.GENERIC_READ), null,
                        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE, SMB2ShareAccess.FILE_SHARE_DELETE),
                        SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                    )
                }
                val chunk = lease.session.connection.negotiatedProtocol.maxReadSize.coerceIn(64 * 1024, 4 shl 20)
                lease.wrap(SmbInputStream(lease.session, file, offset, chunk))
            } catch (e: Throwable) {
                if (e is VfsException.ConnectionLost) lease.session.markLost()
                lease.release()
                throw e
            }
        }

        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = remoteIo {
            requireInShare(path)
            val connection = connection(id, path)
            val lease = sessions.lease(connection)
            try {
                val file = mapErrors(path) {
                    lease.session.share(path.segments.first()).openFile(
                        smbPath(path), EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
                        if (append) SMB2CreateDisposition.FILE_OPEN_IF else SMB2CreateDisposition.FILE_OVERWRITE_IF,
                        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                    )
                }
                val out = file.getOutputStream(append)
                lease.wrap(object : OutputStream() {
                    private val session = lease.session
                    override fun write(b: Int) = streaming(session) { out.write(b) }
                    override fun write(b: ByteArray, off: Int, len: Int) = streaming(session) { out.write(b, off, len) }
                    override fun flush() = streaming(session) { out.flush() }
                    override fun close() = streaming(session) { try { out.close() } finally { file.close() } }
                })
            } catch (e: Throwable) {
                if (e is VfsException.ConnectionLost) lease.session.markLost()
                lease.release()
                throw e
            }
        }
    }

    /** Sequential reader starting anywhere in the file (smbj's own stream always starts at 0). */
    private class SmbInputStream(
        private val session: SmbSession,
        private val file: File,
        private var position: Long,
        private val chunk: Int,
    ) : InputStream() {
        private var buffer = ByteArray(0)
        private var bufferPos = 0
        private var bufferLen = 0
        private var eof = false

        private fun fill(): Boolean {
            if (eof) return false
            if (buffer.isEmpty()) buffer = ByteArray(chunk)
            val read = try {
                streaming(session) { file.read(buffer, position, 0, chunk) }
            } catch (e: SMBRuntimeException) {
                throw IOException(e.message, e)
            }
            if (read <= 0) {
                eof = true
                return false
            }
            position += read
            bufferPos = 0
            bufferLen = read
            return true
        }

        override fun read(): Int {
            if (bufferPos >= bufferLen && !fill()) return -1
            return buffer[bufferPos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (bufferPos >= bufferLen && !fill()) return -1
            val n = minOf(len, bufferLen - bufferPos)
            System.arraycopy(buffer, bufferPos, b, off, n)
            bufferPos += n
            return n
        }

        override fun skip(n: Long): Long {
            if (n <= 0) return 0
            val inBuffer = (bufferLen - bufferPos).toLong()
            if (n <= inBuffer) {
                bufferPos += n.toInt()
                return n
            }
            bufferPos = bufferLen
            position += n - inBuffer
            return n
        }

        override fun available(): Int = bufferLen - bufferPos

        override fun close() = streaming(session) { file.close() }
    }

    private companion object {
        fun smbPath(segments: List<String>): String = segments.joinToString("\\")

        /** Path inside the share (without the share name). */
        fun smbPath(path: VfsPath): String = smbPath(path.segments.drop(1))

        /** The entry at [path] itself, not what it leads to if it is a junction or link. */
        fun openItself(share: DiskShare, path: String, access: AccessMask): DiskEntry = share.open(
            path, EnumSet.of(access), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT),
        )

        fun ownAttributes(share: DiskShare, path: String): Long =
            openItself(share, path, AccessMask.FILE_READ_ATTRIBUTES).use { it.fileInformation.basicInformation.fileAttributes }

        fun requireInShare(path: VfsPath) {
            if (path.segments.isEmpty()) throw VfsException.AccessDenied(path)
        }

        fun Long.has(attribute: FileAttributes) = this and attribute.value != 0L

        /** The server doesn't know the session or its share anymore, e.g. after a restart or when the login expired. */
        val LOST_SESSION = setOf(
            NtStatus.STATUS_USER_SESSION_DELETED, NtStatus.STATUS_NETWORK_SESSION_EXPIRED, NtStatus.STATUS_NETWORK_NAME_DELETED,
            NtStatus.STATUS_CONNECTION_DISCONNECTED, NtStatus.STATUS_CONNECTION_RESET,
        )

        fun Throwable.isTimeout() = generateSequence(this) { it.cause }.any { it is TimeoutException }

        /** Marks [session] as lost if [block] finds out that it is, except by a timeout (see withSession). */
        inline fun <T> reportingLoss(session: SmbSession, block: () -> T): T = try {
            block()
        } catch (e: VfsException.ConnectionLost) {
            if (!e.isTimeout()) session.markLost()
            throw e
        }

        /** For streams, whose users expect [IOException]s when the connection breaks. */
        inline fun <T> streaming(session: SmbSession, block: () -> T): T = try {
            block()
        } catch (e: SMBRuntimeException) {
            if (e is SMBApiException && e.status !in LOST_SESSION) throw e
            session.markLost()
            throw IOException("The connection to the server was lost", e)
        }

        inline fun <T> mapErrors(path: VfsPath, block: () -> T): T = try {
            block()
        } catch (e: SMBApiException) {
            throw when (e.status) {
                in LOST_SESSION -> VfsException.ConnectionLost(e)
                NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE,
                NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_NOT_FOUND, NtStatus.STATUS_DELETE_PENDING -> VfsException.NotFound(path)
                NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_SHARING_VIOLATION, NtStatus.STATUS_CANNOT_DELETE -> VfsException.AccessDenied(path)
                NtStatus.STATUS_OBJECT_NAME_COLLISION -> VfsException.AlreadyExists(path)
                else -> VfsException.Io(e.status?.name ?: e.message ?: "SMB error", e)
            }
        } catch (e: SMBRuntimeException) {
            throw VfsException.ConnectionLost(e)
        }
    }
}
