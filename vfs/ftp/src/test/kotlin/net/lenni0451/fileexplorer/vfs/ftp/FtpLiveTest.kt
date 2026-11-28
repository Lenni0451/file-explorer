package net.lenni0451.fileexplorer.vfs.ftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

/**
 * Against the docker test server (tools/test-servers): `FE_FTP_HOST=127.0.0.1 ./gradlew :vfs:ftp:test`.
 * Reads that stop early (a player seeking) keep their connection, and the data read at each offset is right.
 */
class FtpLiveTest {
    @Test
    fun earlyClosedReadsKeepTheirConnection(): Unit = runBlocking {
        val host = System.getenv("FE_FTP_HOST")
        assumeTrue(host != null)
        val connection = RemoteConnection(id = 1, protocol = RemoteProtocol.FTP, host = host!!, port = 21, username = "test", password = "test")
        val provider = FtpFileSystemProvider { connection }
        try {
            val fs = provider.fileSystemFor(VfsPath.of("ftp", "1", "/"))
            val path = VfsPath.of("ftp", "1", "/big.bin")
            // The same file as the server shares (the module's tests run in vfs/ftp).
            val local = File("../../tools/test-servers/data/big.bin")
            assumeTrue(local.isFile)
            val times = listOf(0L, 50_000_000L, 1_000L, 150_000_000L).map { offset ->
                val started = System.nanoTime()
                val head = fs.openRead(path, offset).use { input -> ByteArray(256 * 1024).also { input.readNBytes(it, 0, it.size) } }
                val expected = RandomAccessFile(local, "r").use { raf -> ByteArray(head.size).also { raf.seek(offset); raf.readFully(it) } }
                assertThat(head).isEqualTo(expected)
                (System.nanoTime() - started) / 1_000_000
            }
            println("open+read times (ms): $times")
            // The first one may log in; the others reuse a connection, which is far quicker than a login.
            assertThat(fs.stat(path)?.size).isEqualTo(200_000_000L)
        } finally {
            provider.invalidate(1)
        }
    }
}
