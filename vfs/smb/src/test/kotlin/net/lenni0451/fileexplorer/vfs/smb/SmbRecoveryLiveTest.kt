package net.lenni0451.fileexplorer.vfs.smb

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.remote.RemoteTimings
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

/** How SMB connections get over interruptions; needs the same server as [SmbFileSystemLiveTest]. */
class SmbRecoveryLiveTest {
    private val host: String? = System.getenv("FE_SMB_HOST")
    private val responseMillis = RemoteTimings.responseMillis
    private val proxy by lazy { Proxy(host!!, System.getenv("FE_SMB_PORT")?.toInt() ?: 445) }
    private val provider = SmbFileSystemProvider { id ->
        RemoteConnection(id = id, protocol = RemoteProtocol.SMB, host = "127.0.0.1", port = proxy.port, username = "test", password = "test")
    }
    private val dir = VfsPath.of("smb", "3", "/share/fe-recovery-test")
    private val fs = provider.fileSystemFor(dir)

    @Before
    fun connect(): Unit = runBlocking {
        assumeTrue(host != null)
        RemoteTimings.responseMillis = TIMEOUT
        fs.list(VfsPath.of("smb", "3", "/")) // Connects IPC$ as well, as browsing from the top does.
        runCatching { fs.delete(dir) }
        fs.createDirectory(dir)
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        if (host == null) return@runBlocking
        runCatching { fs.delete(dir) }
        provider.invalidate(3)
        proxy.close()
        RemoteTimings.responseMillis = responseMillis
    }

    private fun createQuickly(name: String) {
        val took: Duration = measureTime { runBlocking { fs.createFile(dir.child(name)) } }
        assertThat(took).isLessThan((TIMEOUT / 2).milliseconds)
    }

    @Test
    fun unusedConnectionStaysUsable() {
        Thread.sleep(TIMEOUT * 3 / 2)
        createQuickly("a")
        assertThat(proxy.connections).isEqualTo(1)
    }

    @Test
    fun connectionClosedByTheServerIsReplaced() {
        proxy.drop()
        createQuickly("a")
        assertThat(proxy.connections).isEqualTo(2)
    }

    @Test
    fun silentConnectionIsReplacedAfterOneTimeout() {
        proxy.silence()
        assertThrows(VfsException.ConnectionLost::class.java) { runBlocking { fs.createFile(dir.child("a")) } }
        createQuickly("b")
        assertThat(proxy.connections).isEqualTo(2)
    }

    @Test
    fun changingTheConnectionDoesNotWaitForASilentServer() {
        proxy.silence()
        assertThat(measureTime { provider.invalidate(3) }).isLessThan((TIMEOUT / 2).milliseconds)
        createQuickly("a")
    }

    /** Between the app and the server, to interrupt connections that are open; new ones work normally. */
    private class Proxy(private val host: String, private val serverPort: Int) {
        private class Link(val client: Socket, val server: Socket) {
            @Volatile var silent = false
        }

        private val listener = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val links = CopyOnWriteArrayList<Link>()
        val port: Int get() = listener.localPort
        val connections: Int get() = links.size

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val client = listener.accept()
                        val link = Link(client, Socket(host, serverPort))
                        links += link
                        pump(link, link.client, link.server)
                        pump(link, link.server, link.client)
                    }
                }
            }
        }

        private fun pump(link: Link, from: Socket, to: Socket) = thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = from.getInputStream().read(buffer)
                    if (n < 0) break
                    if (!link.silent) to.getOutputStream().write(buffer, 0, n)
                }
            }
            runCatching { to.close() }
        }

        fun silence() = links.forEach { it.silent = true }

        fun drop() = links.forEach { it.client.close(); it.server.close() }

        fun close() {
            listener.close()
            drop()
        }
    }

    private companion object {
        const val TIMEOUT = 3_000L
    }
}
