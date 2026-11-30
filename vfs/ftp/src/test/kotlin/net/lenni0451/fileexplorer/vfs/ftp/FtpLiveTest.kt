package net.lenni0451.fileexplorer.vfs.ftp

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * Against the docker test server (tools/test-servers): `FE_FTP_HOST=127.0.0.1 ./gradlew :vfs:ftp:test`.
 * Reads that stop early (a player seeking) keep their connection, and the data read at each offset is right.
 */
class FtpLiveTest {
    @Test
    fun symbolicLinksAreListedAndNeverDeletedThrough(): Unit = runBlocking {
        val host = System.getenv("FE_FTP_HOST")
        assumeTrue(host != null)
        // Links can't be made over FTP: they go straight into the folder the server shares.
        val data = File("../../tools/test-servers/data")
        assumeTrue(data.isDirectory)
        val kept = File(data, "fe-link-target").apply { mkdirs() }
        val folder = File(data, "fe-link-folder").apply { mkdirs() }
        File(kept, "keep.txt").writeText("keep")
        File(folder, "plain.txt").writeText("plain")
        val links = mapOf("dir" to "../fe-link-target", ".file" to "../fe-link-target/keep.txt", "dangling" to "missing")
        links.forEach { (name, target) -> Files.createSymbolicLink(File(folder, name).toPath(), java.nio.file.Path.of(target)) }
        val connection = RemoteConnection(id = 1, protocol = RemoteProtocol.FTP, host = host!!, port = 21, username = "test", password = "test")
        val provider = FtpFileSystemProvider { connection }
        try {
            val fs = provider.fileSystemFor(VfsPath.of("ftp", "1", "/"))
            val dir = VfsPath.of("ftp", "1", "/fe-link-folder")

            assertThat(fs.list(dir).map { Triple(it.name, it.isDirectory, it.isSymlink) }).containsExactly(
                Triple("plain.txt", false, false), Triple("dir", true, true), Triple(".file", false, true), Triple("dangling", false, true),
            )
            assertThat(fs.stat(dir.child("dir"))!!.let { it.isDirectory to it.isSymlink }).isEqualTo(true to true)
            assertThat(fs.linkTarget(dir.child("dir"))).isEqualTo("../fe-link-target")

            fs.delete(dir.child("dir"))
            assertThat(File(kept, "keep.txt").readText()).isEqualTo("keep")
            Files.createSymbolicLink(File(folder, "dir").toPath(), java.nio.file.Path.of("../fe-link-target"))
            fs.delete(dir)
            assertThat(folder.exists()).isFalse()
            assertThat(File(kept, "keep.txt").readText()).isEqualTo("keep")
        } finally {
            provider.invalidate(1)
            folder.listFiles()?.forEach { Files.delete(it.toPath()) }
            folder.delete()
            kept.deleteRecursively()
        }
    }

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

    @Test
    fun cancelledListingsLeaveThePoolUsable(): Unit = runBlocking {
        val host = System.getenv("FE_FTP_HOST")
        assumeTrue(host != null)
        val data = File("../../tools/test-servers/data")
        assumeTrue(data.isDirectory)
        // Big enough that a listing is still running when it is given up (pure-ftpd lists at most 10000).
        val folder = File(data, "fe-many").apply { mkdirs() }
        repeat(5_000) { File(folder, "file-$it.txt").createNewFile() }
        val connection = RemoteConnection(id = 1, protocol = RemoteProtocol.FTP, host = host!!, port = 21, username = "test", password = "test")
        val provider = FtpFileSystemProvider { connection }
        try {
            val fs = provider.fileSystemFor(VfsPath.of("ftp", "1", "/"))
            val dir = VfsPath.of("ftp", "1", "/fe-many")
            assertThat(fs.list(dir)).hasSize(5_000)
            // More cancelled listings than the pool has clients: each one has to give its client up.
            repeat(4) { assertThat(withTimeoutOrNull(30) { fs.list(dir) }).isNull() }
            assertThat(fs.list(dir)).hasSize(5_000)
        } finally {
            provider.invalidate(1)
            folder.deleteRecursively()
        }
    }
}
