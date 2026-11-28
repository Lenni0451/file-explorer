package net.lenni0451.fileexplorer.vfs.sftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

class SftpFileSystemTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: SshServer
    private lateinit var home: File
    private lateinit var connection: RemoteConnection
    private lateinit var provider: SftpFileSystemProvider

    @Before
    fun setUp() {
        home = tmp.newFolder("home")
        server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(tmp.root.toPath().resolve("hostkey.ser"))
            setPasswordAuthenticator { user, pass, _ -> user == "test" && pass == "secret" }
            subsystemFactories = listOf(SftpSubsystemFactory())
            fileSystemFactory = VirtualFileSystemFactory(home.toPath())
            start()
        }
        connection = RemoteConnection(id = 7, protocol = RemoteProtocol.SFTP, host = "127.0.0.1", port = server.port, username = "test", password = "secret")
        provider = SftpFileSystemProvider { id -> connection.takeIf { it.id == id } }
    }

    @After
    fun tearDown() {
        provider.invalidate(7)
        server.stop(true)
    }

    private fun path(p: String) = VfsPath.of("sftp", "7", p)

    /** The first contact asks to trust the host key; afterwards the pinned key is accepted. */
    private fun trust(): FileSystem {
        val e = assertThrows(VfsException.Untrusted::class.java) { runBlocking { provider.test(connection) } }
        assertThat(e.changed).isFalse()
        assertThat(e.fingerprint).startsWith("SHA256:")
        connection = connection.copy(trustedFingerprint = e.fingerprint)
        return provider.fileSystemFor(path("/"))
    }

    @Test
    fun browseReadWrite(): Unit = runBlocking {
        val fs = trust()
        File(home, "dir with space").mkdirs()
        File(home, "dir with space/ü.txt").writeText("0123456789")
        assertThat(fs.list(path("/")).map { it.name to it.isDirectory }).contains("dir with space" to true)
        assertThat(fs.stat(path("/dir with space/ü.txt"))!!.size).isEqualTo(10)
        assertThat(fs.stat(path("/nope"))).isNull()
        assertThat(fs.openRead(path("/dir with space/ü.txt"), 4).use { it.readBytes().decodeToString() }).isEqualTo("456789")

        fs.createDirectory(path("/new"))
        assertThrows(VfsException.AlreadyExists::class.java) { runBlocking { fs.createDirectory(path("/new")) } }
        val data = ByteArray(1_000_000) { (it * 7).toByte() }
        fs.openWrite(path("/new/a.bin")).use { it.write(data) }
        assertThat(File(home, "new/a.bin").readBytes()).isEqualTo(data)
        fs.openWrite(path("/new/a.bin"), append = true).use { it.write(byteArrayOf(1, 2)) }
        assertThat(File(home, "new/a.bin").length()).isEqualTo(1_000_002)

        fs.createFile(path("/new/e.txt"))
        fs.rename(path("/new/e.txt"), "r.txt")
        fs.move(path("/new/r.txt"), path("/dir with space/r.txt"))
        assertThat(File(home, "dir with space/r.txt").exists()).isTrue()
        fs.delete(path("/new"))
        assertThat(File(home, "new").exists()).isFalse()
        assertThrows(VfsException.NotFound::class.java) { runBlocking { fs.list(path("/new")) } }
    }

    @Test
    fun statPreservesDirectoryAndDanglingSymlinks(): Unit = runBlocking {
        val fs = trust()
        File(home, "target").mkdir()
        File(home, "target/keep.txt").writeText("keep")
        // Relative targets also resolve inside the embedded server's virtual root.
        val link = File(home, "link").toPath()
        val dangling = File(home, "dangling").toPath()
        Files.createSymbolicLink(link, java.nio.file.Path.of("target"))
        Files.createSymbolicLink(dangling, java.nio.file.Path.of("missing"))

        val directory = fs.stat(path("/link"))!!
        assertThat(directory.isSymlink).isTrue()
        assertThat(directory.isDirectory).isTrue()
        assertThat(fs.stat(path("/dangling"))!!.isSymlink).isTrue()
        assertThat(fs.linkTarget(path("/link"))).endsWith("target")
        assertThat(fs.linkTarget(path("/dangling"))).endsWith("missing")

        fs.delete(path("/link"))
        fs.delete(path("/dangling"))
        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isFalse()
        assertThat(Files.exists(dangling, LinkOption.NOFOLLOW_LINKS)).isFalse()
        assertThat(File(home, "target/keep.txt").readText()).isEqualTo("keep")
    }

    @Test
    fun invalidationKeepsOpenTransfersAlive(): Unit = runBlocking {
        val fs = trust()
        val data = ByteArray(200_000) { (it * 7).toByte() }
        File(home, "source.bin").writeBytes(data)
        fs.openRead(path("/source.bin")).use { input ->
            val prefix = input.readNBytes(1024)
            provider.invalidate(connection.id)
            assertThat(fs.stat(path("/source.bin"))?.size).isEqualTo(data.size.toLong())
            assertThat(prefix + input.readBytes()).isEqualTo(data)
        }
        fs.openWrite(path("/target.bin")).use { output ->
            output.write(data, 0, 1024)
            provider.invalidate(connection.id)
            fs.list(path("/"))
            output.write(data, 1024, data.size - 1024)
        }
        assertThat(File(home, "target.bin").readBytes()).isEqualTo(data)
    }

    @Test
    fun changedHostKeyIsReported() {
        connection = connection.copy(trustedFingerprint = "SHA256:somethingElse")
        val e = assertThrows(VfsException.Untrusted::class.java) { runBlocking { provider.test(connection) } }
        assertThat(e.changed).isTrue()
    }

    @Test
    fun wrongPasswordIsAuthFailure() {
        trust()
        connection = connection.copy(password = "nope")
        assertThrows(VfsException.AuthFailed::class.java) { runBlocking { provider.test(connection) } }
    }

    @Test
    fun startPathIsHome(): Unit = runBlocking {
        trust()
        assertThat(provider.startPath(connection)).isEqualTo(path("/"))
    }
}
