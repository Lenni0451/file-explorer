package net.lenni0451.fileexplorer.server.ftp

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.server.Credentials
import net.lenni0451.fileexplorer.server.ServerAccess
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class VfsFtpServerTest {
    @get:Rule val tmp = TemporaryFolder()

    private var server: VfsFtpServer? = null
    private lateinit var root: File

    private fun start(readOnly: Boolean = false, showHidden: Boolean = false, credentials: Credentials? = Credentials("user", "pw")): Int {
        root = tmp.newFolder("root")
        val access = ServerAccess(VfsRegistry(listOf(LocalFileSystem())), VfsPath.local(root.absolutePath), readOnly, showHidden, credentials)
        return VfsFtpServer(access, 0).also { server = it }.start()
    }

    private fun client(port: Int, user: String = "user", password: String = "pw"): FTPClient = FTPClient().apply {
        controlEncoding = "UTF-8"
        connect("127.0.0.1", port)
        check(login(user, password)) { "login failed: $replyString" }
        enterLocalPassiveMode()
        setFileType(FTP.BINARY_FILE_TYPE)
    }

    @After
    fun tearDown() {
        server?.stop()
    }

    @Test
    fun browseUploadDownload() {
        val port = start()
        File(root, "Music").mkdirs()
        File(root, "Music/ü song.txt").writeText("0123456789")
        File(root, ".hidden").writeText("secret")
        val ftp = client(port)

        assertThat(ftp.listFiles().map { it.name to it.isDirectory }).containsExactly("Music" to true)
        assertThat(ftp.changeWorkingDirectory("Music")).isTrue()
        assertThat(ftp.printWorkingDirectory()).isEqualTo("/Music")
        assertThat(ftp.changeWorkingDirectory("../..")).isTrue()
        assertThat(ftp.printWorkingDirectory()).isEqualTo("/")

        val out = ByteArrayOutputStream()
        ftp.restartOffset = 4
        assertThat(ftp.retrieveFile("/Music/ü song.txt", out)).isTrue()
        assertThat(out.toString(Charsets.UTF_8)).isEqualTo("456789")
        assertThat(ftp.retrieveFile("/.hidden", ByteArrayOutputStream())).isFalse()

        assertThat(ftp.makeDirectory("New")).isTrue()
        assertThat(ftp.storeFile("New/a.bin", ByteArrayInputStream(ByteArray(200_000) { it.toByte() }))).isTrue()
        assertThat(File(root, "New/a.bin").readBytes()).isEqualTo(ByteArray(200_000) { it.toByte() })
        assertThat(ftp.rename("New/a.bin", "New/b.bin")).isTrue()
        assertThat(ftp.rename("New/b.bin", "Music/b.bin")).isTrue()
        assertThat(File(root, "Music/b.bin").isFile).isTrue()
        assertThat(ftp.removeDirectory("Music")).isFalse() // not empty
        assertThat(ftp.deleteFile("Music/b.bin")).isTrue()
        assertThat(ftp.removeDirectory("New")).isTrue()
        assertThat(File(root, "New").exists()).isFalse()
        ftp.disconnect()
    }

    @Test
    fun linksCannotEscapeSharedFolder() {
        val port = start(showHidden = true)
        val outside = tmp.newFolder("outside")
        val secret = File(outside, "secret.txt").apply { writeText("keep") }
        File(root, "ordinary.txt").writeText("ordinary")
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "alias.txt").toPath(), secret.toPath())
        val ftp = client(port)
        try {
            assertThat(ftp.listFiles().map { it.name }).containsExactly("alias.txt", "link", "ordinary.txt")
            assertThat(ftp.changeWorkingDirectory("/link")).isFalse()
            assertThat(ftp.retrieveFile("/link/secret.txt", ByteArrayOutputStream())).isFalse()
            assertThat(ftp.retrieveFile("/alias.txt", ByteArrayOutputStream())).isFalse()
            assertThat(ftp.storeFile("/link/new.txt", ByteArrayInputStream("bad".toByteArray()))).isFalse()
            assertThat(ftp.deleteFile("/link/secret.txt")).isFalse()
            assertThat(ftp.rename("/ordinary.txt", "/link/moved.txt")).isFalse()
            // The links themselves can go; what they point to stays.
            assertThat(ftp.deleteFile("/alias.txt")).isTrue()
            assertThat(ftp.removeDirectory("/link")).isTrue()
            assertThat(root.list()).asList().containsExactly("ordinary.txt")
            assertThat(secret.readText()).isEqualTo("keep")
            assertThat(outside.list()).asList().containsExactly("secret.txt")
        } finally {
            ftp.disconnect()
        }
    }

    @Test
    fun readOnlyAndLogin() {
        val port = start(readOnly = true)
        File(root, "a.txt").writeText("a")
        FTPClient().apply {
            connect("127.0.0.1", port)
            assertThat(login("user", "wrong")).isFalse()
            assertThat(login("anonymous", "x")).isFalse()
            disconnect()
        }
        val ftp = client(port)
        assertThat(ftp.storeFile("b.txt", ByteArrayInputStream(byteArrayOf(1)))).isFalse()
        assertThat(ftp.deleteFile("a.txt")).isFalse()
        assertThat(ftp.makeDirectory("x")).isFalse()
        assertThat(FTPReply.isPositiveCompletion(ftp.replyCode)).isFalse()
        assertThat(File(root, "a.txt").exists()).isTrue()
        ftp.disconnect()
    }

    @Test
    fun anonymousAndHidden() {
        val port = start(showHidden = true, credentials = null)
        File(root, ".config").writeText("c")
        val ftp = client(port, "anonymous", "guest@")
        assertThat(ftp.listFiles().map { it.name }).containsExactly(".config")
        ftp.disconnect()
    }
}
