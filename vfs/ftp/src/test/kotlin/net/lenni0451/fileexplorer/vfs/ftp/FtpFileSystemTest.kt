package net.lenni0451.fileexplorer.vfs.ftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.DefaultFtplet
import org.apache.ftpserver.ftplet.Ftplet
import org.apache.ftpserver.ftplet.DefaultFtpReply
import org.apache.ftpserver.ftplet.FtpRequest
import org.apache.ftpserver.ftplet.FtpSession
import org.apache.ftpserver.ftplet.FtpletResult
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class FtpFileSystemTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: FtpServer
    private lateinit var home: File
    private var port = 0
    private lateinit var connection: RemoteConnection
    private lateinit var provider: FtpFileSystemProvider
    private lateinit var fs: FileSystem
    private val siteCommands = mutableListOf<String>()

    /** While set, the server doesn't answer listings until [release]: a server that hangs mid-listing. */
    private val stallListings = AtomicBoolean(false)
    private val release = CountDownLatch(1)

    @Before
    fun setUp() {
        home = tmp.newFolder("home")
        port = ServerSocket(0).use { it.localPort }
        val factory = FtpServerFactory()
        factory.addListener("default", ListenerFactory().apply { port = this@FtpFileSystemTest.port; serverAddress = "127.0.0.1" }.createListener())
        factory.userManager.save(BaseUser().apply {
            name = "test"
            password = "secret"
            homeDirectory = home.absolutePath
            authorities = listOf(WritePermission())
        })
        // The embedded server has no SITE CHMOD of its own.
        factory.ftplets = mutableMapOf<String, Ftplet>("site" to object : DefaultFtplet() {
            override fun onSite(session: FtpSession, request: FtpRequest): FtpletResult {
                siteCommands += request.argument
                session.write(DefaultFtpReply(200, "Done"))
                return FtpletResult.SKIP
            }
        }, "stall" to object : DefaultFtplet() {
            override fun beforeCommand(session: FtpSession, request: FtpRequest): FtpletResult {
                if (stallListings.get() && request.command in setOf("MLSD", "LIST", "NLST")) release.await(60, TimeUnit.SECONDS)
                return FtpletResult.DEFAULT
            }
        })
        server = factory.createServer().apply { start() }
        connection = RemoteConnection(id = 1, protocol = RemoteProtocol.FTP, host = "127.0.0.1", port = port, username = "test", password = "secret")
        provider = FtpFileSystemProvider { id -> connection.takeIf { it.id == id } }
        fs = provider.fileSystemFor(path("/"))
    }

    @After
    fun tearDown() {
        release.countDown()
        provider.invalidate(1)
        server.stop()
    }

    private fun path(p: String) = VfsPath.of("ftp", "1", p)

    @Test
    fun cancelledListingsLeaveThePoolUsable(): Unit = runBlocking {
        File(home, "dir").mkdirs()
        assertThat(fs.list(path("/dir"))).isEmpty()
        stallListings.set(true)
        // More given-up listings than the pool has clients, all stuck on the server.
        repeat(4) { assertThat(withTimeoutOrNull(300) { fs.list(path("/dir")) }).isNull() }
        stallListings.set(false)
        // Each one gives its client up after the grace; otherwise the pool would stay taken until the server answers.
        assertThat(withTimeout(15_000) { fs.list(path("/dir")) }).isEmpty()
    }

    @Test
    fun browseReadWrite() = runBlocking {
        File(home, "dir with space").mkdirs()
        File(home, "dir with space/ü.txt").writeText("0123456789")
        assertThat(fs.list(path("/")).map { it.name to it.isDirectory }).containsExactly("dir with space" to true)
        val entry = fs.stat(path("/dir with space/ü.txt"))!!
        assertThat(entry.size).isEqualTo(10)
        assertThat(fs.stat(path("/nope"))).isNull()
        assertThat(fs.openRead(path("/dir with space/ü.txt"), offset = 4).use { it.readBytes().decodeToString() }).isEqualTo("456789")
        // Several streams at once use different pooled clients.
        val a = fs.openRead(path("/dir with space/ü.txt"))
        val b = fs.openRead(path("/dir with space/ü.txt"), 8)
        assertThat(b.readBytes().decodeToString()).isEqualTo("89")
        assertThat(a.readBytes().decodeToString()).isEqualTo("0123456789")
        a.close(); b.close()

        fs.createDirectory(path("/new"))
        assertThrows(VfsException.AlreadyExists::class.java) { runBlocking { fs.createDirectory(path("/new")) } }
        fs.openWrite(path("/new/a.bin")).use { it.write(ByteArray(300_000) { i -> i.toByte() }) }
        assertThat(File(home, "new/a.bin").length()).isEqualTo(300_000)
        // Abandoning a read half way must not break the next operation.
        fs.openRead(path("/new/a.bin")).use { it.read(ByteArray(10)) }
        assertThat(fs.list(path("/new")).single().size).isEqualTo(300_000)

        fs.createFile(path("/new/empty.txt"))
        assertThat(fs.rename(path("/new/empty.txt"), "renamed.txt")).isEqualTo(path("/new/renamed.txt"))
        fs.move(path("/new/renamed.txt"), path("/dir with space/moved.txt"))
        assertThat(File(home, "dir with space/moved.txt").exists()).isTrue()
        fs.delete(path("/new"))
        assertThat(File(home, "new").exists()).isFalse()
    }

    @Test
    fun copiesPermissionsWithSiteChmod(): Unit = runBlocking {
        File(home, "old file.sh").writeText("old")
        File(home, "new.tmp").writeText("new")
        fs.copyPermissions(path("/old file.sh"), path("/new.tmp"))
        // This server's listing shows its own user's rights on the file.
        assertThat(siteCommands).containsExactly("CHMOD 600 /new.tmp")
    }

    @Test
    fun wrongPasswordIsAuthFailure() {
        val bad = connection.copy(password = "nope")
        assertThrows(VfsException.AuthFailed::class.java) { runBlocking { provider.test(bad) } }
    }

    @Test
    fun unreachable() {
        val closed = connection.copy(port = ServerSocket(0).use { it.localPort })
        assertThrows(VfsException.Unreachable::class.java) { runBlocking { provider.test(closed) } }
    }

    @Test
    fun startPathIsLoginFolder() = runBlocking {
        assertThat(provider.startPath(connection)).isEqualTo(path("/"))
        assertThat(provider.startPath(connection.copy(path = "a/b"))).isEqualTo(path("/a/b"))
    }
}
