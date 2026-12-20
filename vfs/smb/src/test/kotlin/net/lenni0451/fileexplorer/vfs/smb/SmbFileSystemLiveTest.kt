package net.lenni0451.fileexplorer.vfs.smb

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs against a real Samba server (tools/test-servers/docker-compose.yml), only when FE_SMB_HOST is set:
 * `FE_SMB_HOST=127.0.0.1 ./gradlew :vfs:smb:test` (`FE_SMB_PORT` if it isn't 445)
 */
class SmbFileSystemLiveTest {
    private val host: String? = System.getenv("FE_SMB_HOST")
    private val port = System.getenv("FE_SMB_PORT")?.toInt() ?: 0
    private val connection = RemoteConnection(id = 3, protocol = RemoteProtocol.SMB, host = host.orEmpty(), port = port, username = "test", password = "test")
    private val provider = SmbFileSystemProvider { id -> connection.takeIf { it.id == id } }

    private fun path(p: String) = VfsPath.of("smb", "3", p)

    @Test
    fun roundTrip(): Unit = runBlocking {
        assumeTrue(host != null)
        val fs = provider.fileSystemFor(path("/"))
        assertThat(fs.list(path("/")).map { it.name }).contains("share")
        val dir = path("/share/fe-live-test")
        runCatching { fs.delete(dir) }
        fs.createDirectory(dir)
        assertThrows(VfsException.AlreadyExists::class.java) { runBlocking { fs.createDirectory(dir) } }
        val data = ByteArray(3_000_000) { (it % 251).toByte() }
        fs.openWrite(dir.child("a b ü.bin")).use { it.write(data) }
        assertThat(fs.stat(dir.child("a b ü.bin"))!!.size).isEqualTo(data.size.toLong())
        assertThat(fs.openRead(dir.child("a b ü.bin"), 1_000_000).use { it.readBytes() }).isEqualTo(data.copyOfRange(1_000_000, data.size))
        fs.openWrite(dir.child("a b ü.bin"), append = true).use { it.write(byteArrayOf(1, 2, 3)) }
        assertThat(fs.stat(dir.child("a b ü.bin"))!!.size).isEqualTo(data.size + 3L)
        fs.createFile(dir.child("empty.txt"))
        assertThat(fs.rename(dir.child("empty.txt"), "renamed.txt")).isEqualTo(dir.child("renamed.txt"))
        fs.createDirectory(dir.child("sub"))
        fs.move(dir.child("renamed.txt"), dir.child("sub").child("moved.txt"))
        assertThat(fs.list(dir.child("sub")).map { it.name }).containsExactly("moved.txt")
        assertThat(fs.stat(dir.child("nope"))).isNull()
        assertThrows(VfsException.NotFound::class.java) { runBlocking { fs.list(dir.child("nope")) } }
        fs.delete(dir)
        assertThat(fs.stat(dir)).isNull()
    }

    @Test
    fun wrongPassword() {
        assumeTrue(host != null)
        val e = assertThrows(VfsException.AuthFailed::class.java) { runBlocking { provider.test(connection.copy(password = "nope")) } }
        assertThat(e.detail).isEmpty()
    }
}
