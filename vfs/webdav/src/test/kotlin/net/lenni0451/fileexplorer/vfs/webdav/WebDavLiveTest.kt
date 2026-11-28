package net.lenni0451.fileexplorer.vfs.webdav

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Against a real WebDAV server, e.g. WsgiDAV with Basic auth test/test:
 * `FE_WEBDAV_URL=http://127.0.0.1:8090/dav ./gradlew :vfs:webdav:test`. Works in a folder of its own and removes it.
 */
class WebDavLiveTest {
    @Test
    fun browseReadWriteMoveDelete(): Unit = runBlocking {
        val url = System.getenv("FE_WEBDAV_URL")
        assumeTrue(url != null)
        val connection = RemoteConnection(id = 1, protocol = RemoteProtocol.WEBDAV, host = url!!, username = "test", password = "test")
        val provider = WebDavFileSystemProvider { connection }
        provider.test(connection)
        fun path(p: String) = VfsPath.of("webdav", "1", p)
        val fs = provider.fileSystemFor(path("/"))
        val dir = path("/fe-live-test")
        runCatching { fs.delete(dir) }
        try {
            fs.createDirectory(dir)
            assertThat(fs.stat(dir)?.isDirectory).isTrue()
            assertThat(runCatching { fs.createDirectory(dir) }.exceptionOrNull()).isInstanceOf(VfsException.AlreadyExists::class.java)

            // Streamed upload of something larger than the pipe.
            val data = ByteArray(3_000_000) { (it * 31 % 251).toByte() }
            fs.openWrite(dir.child("data bin ä.bin")).use { out -> data.inputStream().copyTo(out, 64 * 1024) }
            val entry = fs.stat(dir.child("data bin ä.bin"))!!
            assertThat(entry.size).isEqualTo(data.size.toLong())
            assertThat(entry.lastModified).isGreaterThan(0L)
            assertThat(fs.openRead(entry.path).use { it.readBytes() }).isEqualTo(data)
            // Reads from an offset (range requests).
            assertThat(fs.openRead(entry.path, 2_500_000).use { it.readBytes() }).isEqualTo(data.copyOfRange(2_500_000, data.size))

            fs.createDirectory(dir.child("sub"))
            fs.move(entry.path, dir.child("sub").child("moved.bin"))
            fs.rename(dir.child("sub"), "renamed")
            assertThat(fs.list(dir).map { it.name to it.isDirectory }).containsExactly("renamed" to true)
            assertThat(fs.list(dir.child("renamed")).map { it.name }).containsExactly("moved.bin")
            assertThat(fs.stat(dir.child("nothing"))).isNull()
        } finally {
            runCatching { fs.delete(dir) }
            provider.invalidate(1)
        }
        assertThat(fs.stat(dir)).isNull()
    }
}
