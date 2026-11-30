package net.lenni0451.fileexplorer.vfs.ftp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import net.lenni0451.fileexplorer.core.model.FtpSecurity
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.renameAllowingCaseChange
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.abortOnCancel
import net.lenni0451.fileexplorer.vfs.remote.ConnectionSource
import net.lenni0451.fileexplorer.vfs.remote.RemoteFileSystemProvider
import net.lenni0451.fileexplorer.vfs.remote.RemoteTimings
import net.lenni0451.fileexplorer.vfs.remote.remoteIo
import net.lenni0451.fileexplorer.vfs.remote.toVfsException
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPFileFilters
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * FTP and FTPS via commons-net. A control connection can only do one thing at a time, so each connection
 * has a small pool of logged-in clients; open streams keep theirs until closed.
 */
class FtpFileSystemProvider(connections: ConnectionSource) : RemoteFileSystemProvider(connections) {
    override val protocol = RemoteProtocol.FTP

    private class Pool(val connection: RemoteConnection) {
        val idle = ConcurrentLinkedDeque<Pair<FTPClient, Long>>()
        val permits = Semaphore(MAX_CLIENTS)
        @Volatile var features: Features? = null

        /** No longer used: clients still borrowed are closed when they come back. */
        @Volatile var retired = false
    }

    private class Features(val mlst: Boolean, val mlsd: Boolean)

    private val pools = ConcurrentHashMap<Long, Pool>()

    init {
        reaper.scheduleWithFixedDelay(::closeIdle, IDLE_CHECK_MILLIS, IDLE_CHECK_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    override fun createFileSystem(id: Long): FileSystem = FtpFileSystem(id)

    override fun invalidate(id: Long) {
        pools.remove(id)?.let(::retire)
    }

    private fun retire(pool: Pool) {
        pool.retired = true
        drain(pool)
    }

    private fun drain(pool: Pool) {
        while (true) disconnect((pool.idle.pollFirst() ?: return).first)
    }

    override suspend fun startPath(connection: RemoteConnection): VfsPath {
        if (connection.pathSegments.isNotEmpty()) return pathOf(connection, connection.pathSegments.joinToString("/", "/"))
        val pwd = remoteIo { withClient(connection) { client, _ -> client.printWorkingDirectory() } }
        return pathOf(connection, pwd ?: "/")
    }

    override suspend fun test(connection: RemoteConnection) = remoteIo {
        val client = connect(connection)
        try {
            val dir = connection.pathSegments.joinToString("/", "/").takeIf { connection.pathSegments.isNotEmpty() }
            if (dir != null && !client.changeWorkingDirectory(dir)) throw VfsException.NotFound(pathOf(connection, dir))
            client.listFiles() ?: throw VfsException.Io(client.replyString.trim())
            Unit
        } finally {
            disconnect(client)
        }
    }

    private fun closeIdle() {
        val now = System.currentTimeMillis()
        for (pool in pools.values) {
            pool.idle.removeIf { (client, since) -> (now - since > RemoteTimings.idleMillis).also { if (it) disconnect(client) } }
        }
    }

    private fun pool(connection: RemoteConnection): Pool {
        var outdated: Pool? = null
        // Atomic: two callers creating a pool each would allow twice the logins the server is meant to see.
        val pool = pools.compute(connection.id) { _, current ->
            if (current?.connection == connection) current else Pool(connection).also { outdated = current }
        }!!
        outdated?.let(::retire)
        return pool
    }

    private class Borrowed(val client: FTPClient, val pool: Pool, val provider: FtpFileSystemProvider) {
        private var done = false

        /** [reusable] if the control connection is in a clean state again. */
        fun giveBack(reusable: Boolean) {
            if (done) return
            done = true
            if (reusable && client.isConnected && !pool.retired) {
                pool.idle.push(client to System.currentTimeMillis())
                // Retired just now: nobody else would close it.
                if (pool.retired) provider.drain(pool)
            } else {
                provider.disconnect(client)
            }
            pool.permits.release()
        }
    }

    /** [inUse] learns each client this talks to, so that a stuck NOOP or login can be aborted too. */
    private suspend fun borrow(connection: RemoteConnection, inUse: AtomicReference<FTPClient?>? = null): Borrowed {
        val pool = pool(connection)
        pool.permits.acquire()
        try {
            while (true) {
                val (client, _) = pool.idle.pollFirst() ?: break
                inUse?.set(client)
                // Drop clients the server has closed meanwhile (idle timeout on its side).
                // Exactly NOOP's own reply: anything else means replies are out of step with commands.
                if (runCatching { client.sendNoOp() && client.replyCode == 200 }.getOrDefault(false)) return Borrowed(client, pool, this)
                disconnect(client)
                // Aborted because the caller gave up: don't go on logging in.
                currentCoroutineContext().ensureActive()
            }
            val client = connect(connection) { inUse?.set(it) }
            if (pool.features == null) {
                pool.features = Features(mlst = client.hasFeature("MLST"), mlsd = client.hasFeature("MLSD"))
            }
            return Borrowed(client, pool, this)
        } catch (e: Throwable) {
            pool.permits.release()
            throw e
        }
    }

    /**
     * [abortOnCancel]: if the caller gives up and the server doesn't answer within [ABORT_GRACE_MILLIS], disconnect
     * the client in use. Blocking socket reads ignore cancellation, so an abandoned listing would otherwise keep one
     * of the few pooled clients until the server answers. Only for listings: reads keep their connection on purpose
     * (see the class comment).
     */
    private suspend fun <T> withClient(
        connection: RemoteConnection,
        abortOnCancel: Boolean = false,
        block: (FTPClient, Features) -> T,
    ): T {
        if (!abortOnCancel) return withClient(connection, inUse = null, block)
        val inUse = AtomicReference<FTPClient?>()
        return abortOnCancel(ABORT_GRACE_MILLIS, abort = { inUse.get()?.disconnect() }) { withClient(connection, inUse, block) }
    }

    private suspend fun <T> withClient(
        connection: RemoteConnection,
        inUse: AtomicReference<FTPClient?>?,
        block: (FTPClient, Features) -> T,
    ): T {
        repeat(2) { attempt ->
            val borrowed = borrow(connection, inUse)
            var reusable = false
            try {
                val result = block(borrowed.client, borrowed.pool.features ?: Features(mlst = false, mlsd = false))
                reusable = true
                return result
            } catch (e: VfsException) {
                reusable = true
                throw e
            } catch (e: IOException) {
                // Aborted because the caller gave up: no retry.
                currentCoroutineContext().ensureActive()
                // A stale control connection: try once more on a fresh one.
                if (attempt == 1 || borrowed.client.isConnected) throw e.toVfsException()
            } finally {
                borrowed.giveBack(reusable)
            }
        }
        error("unreachable")
    }

    /** [onClient] gets the client before it connects, to be able to abort the connect. */
    internal fun connect(connection: RemoteConnection, onClient: (FTPClient) -> Unit = {}): FTPClient {
        var presented: String? = null
        val client = when (connection.ftpSecurity) {
            FtpSecurity.NONE -> FTPClient()
            FtpSecurity.EXPLICIT, FtpSecurity.IMPLICIT -> FTPSClient(connection.ftpSecurity == FtpSecurity.IMPLICIT).apply {
                trustManager = PinningTrustManager(connection.trustedFingerprint) { presented = it }
                hostnameVerifier = null
            }
        }
        client.controlEncoding = connection.ftpEncoding.ifBlank { "UTF-8" }
        client.connectTimeout = RemoteTimings.connectMillis.toInt()
        client.defaultTimeout = RemoteTimings.responseMillis.toInt()
        client.setDataTimeout(Duration.ofMillis(RemoteTimings.responseMillis))
        client.bufferSize = 1 shl 20
        client.listHiddenFiles = true
        onClient(client)
        try {
            try {
                client.connect(connection.host, connection.effectivePort)
            } catch (e: IOException) {
                val seen = presented
                if (seen != null && seen != connection.trustedFingerprint) {
                    throw VfsException.Untrusted(connection.id.toString(), seen, changed = connection.trustedFingerprint.isNotEmpty())
                }
                throw e
            }
            if (!FTPReply.isPositiveCompletion(client.replyCode)) throw VfsException.Unreachable(client.replyString.trim())
            val user = if (connection.anonymous) connection.username.ifBlank { "anonymous" } else connection.username
            val password = if (connection.anonymous) connection.password.ifBlank { "anonymous@" } else connection.password
            if (!client.login(user, password)) {
                throw VfsException.AuthFailed(connection.id.toString())
            }
            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }
            // Servers that announce UTF8 may still need it switched on.
            if (connection.ftpEncoding.isBlank() && client.hasFeature("UTF8")) client.sendCommand("OPTS UTF8 ON")
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (connection.ftpPassive) client.enterLocalPassiveMode() else client.enterLocalActiveMode()
            return client
        } catch (e: Exception) {
            disconnect(client)
            if (e is VfsException) throw e
            throw e.toVfsException()
        }
    }

    /**
     * After a download was closed early: reads the server's answer to the cut transfer (426/451, 226 if it had
     * sent everything already; pure-ftpd sends a "150 ... measured here" line), then checks with PWD and NOOP
     * that commands and their replies are in step again. A reply arriving late would land on one of them and
     * fail the check; so would none in time. Then the connection isn't reused.
     */
    private fun FTPClient.recoverAfterCutTransfer(): Boolean {
        val timeout = soTimeout
        return try {
            soTimeout = CUT_TRANSFER_REPLY_MILLIS
            reply
            printWorkingDirectory() != null && replyCode == 257 && sendNoOp() && replyCode == 200
        } catch (_: IOException) {
            false
        } finally {
            runCatching { soTimeout = timeout }
        }
    }

    internal fun disconnect(client: FTPClient) {
        runCatching { if (client.isConnected) client.logout() }
        runCatching { client.disconnect() }
    }

    private inner class FtpFileSystem(private val id: Long) : FileSystem {
        override val capabilities = setOf(Capability.WRITE, Capability.SEEKABLE_READ, Capability.MOVE_WITHIN)

        private suspend fun <T> withFtp(path: VfsPath, abortOnCancel: Boolean = false, block: (FTPClient, Features) -> T): T =
            remoteIo { withClient(connection(id, path), abortOnCancel, block) }

        override suspend fun list(dir: VfsPath): List<FileEntry> =
            withFtp(dir, abortOnCancel = true) { ftp, features -> listWith(ftp, features, dir) }

        private fun listWith(ftp: FTPClient, features: Features, dir: VfsPath): List<FileEntry> {
            val files = if (features.mlsd) {
                // Null for each line Commons Net can't read. Symbolic links are such lines ("type=OS.unix=slink:"),
                // so then the classic listing, which knows them, fills the gaps.
                val parsed = ftp.initiateMListParsing(dir.path).getFiles(FTPFileFilters.ALL)
                if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw failure(ftp, dir)
                val known = parsed.filterNotNull()
                if (known.size == parsed.size) known else {
                    val names = known.mapTo(HashSet()) { it.name }
                    known + classicList(ftp, dir, hidden = true).filter { it.isSymbolicLink && it.name !in names }
                }
            } else {
                classicList(ftp, dir, hidden = false)
            }
            return files.filter { it.name != "." && it.name != ".." && it.name.isNotEmpty() && '/' !in it.name }
                .map { followed(ftp, entry(dir.child(it.name), it)) }
        }

        private fun classicList(ftp: FTPClient, dir: VfsPath, hidden: Boolean): List<FTPFile> {
            // LIST arguments are ambiguous (spaces, options); listing the working folder isn't.
            if (!ftp.changeWorkingDirectory(dir.path)) throw failure(ftp, dir)
            ftp.listHiddenFiles = hidden
            val files = try {
                ftp.listFiles()
            } finally {
                ftp.listHiddenFiles = false
            }
            if (files == null || !FTPReply.isPositiveCompletion(ftp.replyCode)) throw failure(ftp, dir)
            return files.filterNotNull()
        }

        /** A link to a folder shows as one (like in the other file systems); it stays marked as a link. */
        private fun followed(ftp: FTPClient, entry: FileEntry): FileEntry =
            if (entry.isSymlink && ftp.changeWorkingDirectory(entry.path.path)) entry.copy(isDirectory = true, size = -1) else entry

        override suspend fun stat(path: VfsPath): FileEntry? = withFtp(path) { ftp, features -> statWith(ftp, features, path) }

        private fun statWith(ftp: FTPClient, features: Features, path: VfsPath): FileEntry? {
            if (path.isRoot) return FileEntry(path, isDirectory = true)
            if (features.mlst) {
                val file = ftp.mlistFile(path.path)
                if (file != null) return followed(ftp, entry(path, file))
                if (ftp.replyCode == 550 || ftp.replyCode == 501) return null
            }
            // No MLST, or an answer that couldn't be read (a link): look the name up in the parent, which tells
            // links apart. Entering it first would take a link for a plain folder, and deleting would follow it.
            val parent = path.parent ?: return null
            if (ftp.changeWorkingDirectory(parent.path)) {
                ftp.listHiddenFiles = true
                val listed = try {
                    ftp.listFiles()?.firstOrNull { it?.name == path.name }
                } finally {
                    ftp.listHiddenFiles = false
                }
                if (listed != null) return followed(ftp, entry(path, listed))
            }
            return if (ftp.changeWorkingDirectory(path.path)) FileEntry(path, isDirectory = true) else null
        }

        // Only the classic LIST says where a link points.
        override suspend fun linkTarget(path: VfsPath): String? = withFtp(path) { ftp, _ ->
            val parent = path.parent ?: return@withFtp null
            classicList(ftp, parent, hidden = true).firstOrNull { it.name == path.name }?.link
        }

        override suspend fun copyPermissions(from: VfsPath, to: VfsPath): Unit = withFtp(to) { ftp, features ->
            val mode = (if (features.mlst) ftp.mlistFile(from.path)?.rawListing?.let(::unixMode) else null)
                ?: from.parent?.let { parent ->
                    classicList(ftp, parent, hidden = true).firstOrNull { it.name == from.name }?.rawListing?.let(::unixMode)
                }
            // Not part of FTP itself: a server without it just refuses.
            if (mode != null) ftp.sendSiteCommand("CHMOD ${mode.toString(8)} ${to.path}")
        }

        override suspend fun createDirectory(path: VfsPath) = withFtp(path) { ftp, features ->
            if (!ftp.makeDirectory(path.path)) {
                if (statWith(ftp, features, path) != null) throw VfsException.AlreadyExists(path)
                throw failure(ftp, path)
            }
        }

        override suspend fun createFile(path: VfsPath) = withFtp(path) { ftp, features ->
            if (statWith(ftp, features, path) != null) throw VfsException.AlreadyExists(path)
            if (!ftp.storeFile(path.path, ByteArrayInputStream(ByteArray(0)))) throw failure(ftp, path)
        }

        override suspend fun rename(path: VfsPath, newName: String): VfsPath =
            renameAllowingCaseChange(path, newName, ::list, ::move)

        override suspend fun move(source: VfsPath, target: VfsPath) = withFtp(source) { ftp, features ->
            if (statWith(ftp, features, target) != null) throw VfsException.AlreadyExists(target)
            if (!ftp.rename(source.path, target.path)) throw failure(ftp, source)
        }

        override suspend fun delete(path: VfsPath) = withFtp(path) { ftp, features ->
            val entry = statWith(ftp, features, path) ?: throw VfsException.NotFound(path)
            deleteRecursively(ftp, features, entry)
        }

        private fun deleteRecursively(ftp: FTPClient, features: Features, entry: FileEntry) {
            // A link goes by itself: what it points to stays.
            if (entry.isDirectory && !entry.isSymlink) {
                for (child in listWith(ftp, features, entry.path)) deleteRecursively(ftp, features, child)
                ftp.changeWorkingDirectory("/")
                if (!ftp.removeDirectory(entry.path.path)) throw failure(ftp, entry.path)
            } else if (!ftp.deleteFile(entry.path.path)) {
                throw failure(ftp, entry.path)
            }
        }

        override suspend fun openRead(path: VfsPath, offset: Long): InputStream = remoteIo {
            val borrowed = borrow(connection(id, path))
            try {
                val ftp = borrowed.client
                ftp.restartOffset = offset.coerceAtLeast(0)
                val input = ftp.retrieveFileStream(path.path) ?: throw failure(ftp, path)
                object : FilterInputStream(input) {
                    private var eof = false
                    override fun read(): Int = super.read().also { if (it < 0) eof = true }
                    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) eof = true }
                    override fun close() {
                        var clean = false
                        try {
                            super.close()
                            // Closed before the end (a player seeking): the server cuts the transfer. Keeping the
                            // connection saves a new login on the next read, which is most of a seek's time.
                            clean = if (eof) ftp.completePendingCommand() else ftp.recoverAfterCutTransfer()
                        } catch (_: IOException) {
                        } finally {
                            borrowed.giveBack(clean)
                        }
                    }
                }
            } catch (e: Throwable) {
                borrowed.giveBack(reusable = false)
                if (e is VfsException) throw e
                throw e.toVfsException()
            }
        }

        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = remoteIo {
            val borrowed = borrow(connection(id, path))
            try {
                val ftp = borrowed.client
                val output = (if (append) ftp.appendFileStream(path.path) else ftp.storeFileStream(path.path))
                    ?: throw failure(ftp, path)
                object : FilterOutputStream(output) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() {
                        var clean = false
                        try {
                            super.close()
                            clean = ftp.completePendingCommand()
                            if (!clean) throw IOException(ftp.replyString.trim().ifEmpty { "Upload failed" })
                        } finally {
                            borrowed.giveBack(clean)
                        }
                    }
                }
            } catch (e: Throwable) {
                borrowed.giveBack(reusable = false)
                if (e is VfsException) throw e
                throw e.toVfsException()
            }
        }
    }

    /** Trusts certificates the system trusts, plus the one pinned for this connection (self-signed servers). */
    private class PinningTrustManager(private val pinned: String, private val onPresented: (String) -> Unit) : X509TrustManager {
        private val system: X509TrustManager? = runCatching {
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
                .trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        }.getOrNull()

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = system?.acceptedIssuers ?: emptyArray()

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            val fingerprint = fingerprint(chain.first())
            if (fingerprint == pinned) return
            try {
                system?.checkServerTrusted(chain, authType) ?: throw CertificateException("No system trust store")
            } catch (e: CertificateException) {
                onPresented(fingerprint)
                throw e
            }
        }
    }

    companion object {
        private const val MAX_CLIENTS = 3

        /** How long a listing nobody waits for anymore may still finish before its client is disconnected. */
        private const val ABORT_GRACE_MILLIS = 2_000L
        private const val CUT_TRANSFER_REPLY_MILLIS = 3_000
        /** How often idle clients are looked for; how long they may idle is [RemoteTimings.idleMillis]. */
        private const val IDLE_CHECK_MILLIS = 5_000L

        private val reaper = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "ftp-pool-reaper").apply { isDaemon = true }
        }

        /** `SHA256:` + colon separated hex of the certificate, like browsers show it. */
        fun fingerprint(cert: X509Certificate): String =
            "SHA256:" + MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }

        private fun entry(path: VfsPath, file: FTPFile): FileEntry {
            val isDir = file.isDirectory
            return FileEntry(
                path = path,
                isDirectory = isDir,
                size = if (isDir) -1 else file.size,
                lastModified = file.timestamp?.timeInMillis ?: 0,
                isSymlink = file.isSymbolicLink,
            )
        }

        private val MLSD_MODE = Regex("""(?i)(?:^|;)UNIX\.mode=([0-7]{3,5});""")
        private val LIST_MODE = Regex("""^-([r-][w-][xsS-])([r-][w-][xsS-])([r-][w-][xtT-])""")

        /**
         * The permission bits a listing line states, in MLSD or `ls -l` form; null if it states none (a Windows
         * server, or an MLSD without the Unix facts), so that nothing gets guessed.
         */
        internal fun unixMode(listing: String): Int? {
            MLSD_MODE.find(listing)?.let { return it.groupValues[1].toInt(8) and 0xFFF }
            val parts = LIST_MODE.find(listing)?.groupValues?.drop(1) ?: return null
            var mode = 0
            parts.forEachIndexed { index, part ->
                val shift = 6 - index * 3
                if (part[0] == 'r') mode = mode or (4 shl shift)
                if (part[1] == 'w') mode = mode or (2 shl shift)
                if (part[2] == 'x' || part[2] == 's' || part[2] == 't') mode = mode or (1 shl shift)
                // Set-user-id, set-group-id, sticky.
                if (part[2].lowercaseChar() == 's' || part[2].lowercaseChar() == 't') mode = mode or (0x800 shr index)
            }
            return mode
        }

        private fun failure(ftp: FTPClient, path: VfsPath): VfsException {
            val reply = ftp.replyString?.trim().orEmpty()
            return when (ftp.replyCode) {
                550 -> if (reply.contains("denied", ignoreCase = true) || reply.contains("permission", ignoreCase = true)) {
                    VfsException.AccessDenied(path)
                } else {
                    VfsException.NotFound(path)
                }
                553, 532, 450 -> VfsException.AccessDenied(path)
                530 -> VfsException.AuthFailed(path.authority)
                else -> VfsException.Io(reply.ifEmpty { "FTP error" })
            }
        }
    }
}
