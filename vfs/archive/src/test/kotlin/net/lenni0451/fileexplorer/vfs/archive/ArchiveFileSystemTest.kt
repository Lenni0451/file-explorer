package net.lenni0451.fileexplorer.vfs.archive

import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.DiscardableStream
import net.lenni0451.fileexplorer.vfs.Capability
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveFileSystemTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun evictionDoesNotCloseAnActiveZipStream(): Unit = runBlocking {
        val archiveFs = fs()
        val payload = "archive stream content".repeat(20_000)
        val first = writeZip("first.zip", extra = mapOf("large.txt" to payload))
        val stream = archiveFs.openRead(ArchivePaths.root(local(first)).child("large.txt"))
        try {
            assertThat(stream.read()).isEqualTo(payload[0].code)
            repeat(12) { archiveFs.list(ArchivePaths.root(local(writeZip("other$it.zip")))) }
            assertThat(stream.readBytes().decodeToString()).isEqualTo(payload.substring(1))
        } finally {
            stream.close()
            stream.close()
        }
    }

    @Test
    fun passwordInvalidationDoesNotCloseExistingStreams(): Unit = runBlocking {
        val archiveFs = fs()
        val archive = local(writeZip("password.zip"))
        val path = ArchivePaths.root(archive).child("docs").child("deep").child("b.txt")
        val first = archiveFs.openRead(path)
        val second = archiveFs.openRead(path)
        try {
            archiveFs.setPassword(archive, "unused")
            first.close()
            first.close()
            archiveFs.forgetPassword(archive)
            assertThat(second.readBytes().decodeToString()).isEqualTo(files.getValue("docs/deep/b.txt"))
            archiveFs.openRead(path).use {
                assertThat(it.readBytes().decodeToString()).isEqualTo(files.getValue("docs/deep/b.txt"))
            }
        } finally {
            first.close()
            second.close()
        }
    }

    private val files = mapOf(
        "readme.txt" to "hello",
        "docs/a.txt" to "content a",
        "docs/deep/b.txt" to "content b".repeat(1000),
    )

    private fun fs() = ArchiveFileSystem(localFile = { File(it.path) }, tempDir = tmp.newFolder("temp"))

    private fun local(file: File) = VfsPath.local(file.absolutePath)

    private fun writeZip(name: String, password: String? = null, extra: Map<String, String> = emptyMap()): File {
        val file = tmp.root.resolve(name)
        ZipOutputStream(file.outputStream(), password?.toCharArray()).use { zip ->
            for ((path, text) in files + extra) {
                val params = ZipParameters().apply {
                    fileNameInZip = path
                    if (password != null) {
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.AES
                        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    }
                }
                zip.putNextEntry(params)
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private suspend fun ArchiveFileSystem.readText(path: VfsPath) = openRead(path).use { it.readBytes().decodeToString() }

    private fun assertContent(fs: ArchiveFileSystem, archive: File) = runBlocking {
        val root = ArchivePaths.root(local(archive))
        assertThat(fs.list(root).map { it.name to it.isDirectory }).containsExactly("readme.txt" to false, "docs" to true)
        val docs = root.child("docs")
        assertThat(fs.list(docs).map { it.name }).containsExactly("a.txt", "deep")
        assertThat(fs.readText(docs.child("deep").child("b.txt"))).isEqualTo(files["docs/deep/b.txt"])
        assertThat(fs.readText(root.child("readme.txt"))).isEqualTo("hello")
        assertThat(fs.stat(docs.child("a.txt"))?.size).isEqualTo(9)
    }

    @Test
    fun zip() = assertContent(fs(), writeZip("test.zip"))

    @Test
    fun sevenZip() {
        val file = tmp.root.resolve("test.7z")
        SevenZOutputFile(file).use { out ->
            for ((path, text) in files) {
                val entry = out.createArchiveEntry(File(path), path)
                out.putArchiveEntry(entry)
                out.write(text.toByteArray())
                out.closeArchiveEntry()
            }
        }
        assertContent(fs(), file)
    }

    @Test
    fun aFailedScratchFileIsNotAWrongPassword() = runBlocking<Unit> {
        val file = tmp.root.resolve("secret.7z")
        SevenZOutputFile(file, "pw".toCharArray()).use { out ->
            out.putArchiveEntry(out.createArchiveEntry(File("a.txt"), "a.txt"))
            out.write("hello".toByteArray())
            out.closeArchiveEntry()
        }
        // A file where the scratch folder should be: nothing can be written there, like on a full disk.
        val fs = ArchiveFileSystem(localFile = { File(it.path) }, tempDir = tmp.newFile("no-folder"))
        val archive = local(file)
        fs.setPassword(archive, "pw")
        assertThrows(VfsException.Io::class.java) { runBlocking { fs.readText(ArchivePaths.root(archive).child("a.txt")) } }
    }

    @Test
    fun tarGz() {
        val file = tmp.root.resolve("test.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(file.outputStream())).use { tar ->
            for ((path, text) in files) {
                val bytes = text.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(path).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        val fs = fs()
        assertContent(fs, file)
        // Out of order reads restart the stream instead of failing.
        val root = ArchivePaths.root(local(file))
        runBlocking { assertThat(fs.readText(root.child("readme.txt"))).isEqualTo("hello") }
    }

    @Test
    fun plainTar() {
        val file = tmp.root.resolve("test.tar")
        TarArchiveOutputStream(file.outputStream()).use { tar ->
            for ((path, text) in files) {
                val bytes = text.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(path).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        val fs = fs()
        assertContent(fs, file)
        // Random access: reading from an offset and reading entries in any order.
        val b = ArchivePaths.root(local(file)).child("docs").child("deep").child("b.txt")
        runBlocking {
            assertThat(fs.openRead(b, offset = 9).use { it.readBytes().decodeToString() }).isEqualTo(files["docs/deep/b.txt"]!!.drop(9))
        }
    }

    @Test
    fun zipEntriesOpenAtOffsets() = runBlocking {
        val file = tmp.root.resolve("media.zip")
        val data = ByteArray(300_000) { (it * 31 % 251).toByte() }
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, method) in listOf("stored.bin" to CompressionMethod.STORE, "deflated.bin" to CompressionMethod.DEFLATE)) {
                zip.putNextEntry(ZipParameters().apply {
                    fileNameInZip = name
                    compressionMethod = method
                    if (method == CompressionMethod.STORE) entrySize = data.size.toLong()
                })
                zip.write(data)
                zip.closeEntry()
            }
        }
        val fs = fs()
        val root = ArchivePaths.root(local(file))
        for (name in listOf("stored.bin", "deflated.bin")) {
            val path = root.child(name)
            assertThat(fs.canStream(path)).isTrue()
            assertThat(fs.openRead(path, offset = 123_457).use { it.readBytes() }).isEqualTo(data.copyOfRange(123_457, data.size))
            assertThat(fs.openRead(path).use { it.readBytes() }).isEqualTo(data)
        }
        assertThat(fs.canStream(ArchivePaths.root(local(writeZip("locked.zip", password = "pw"))).child("readme.txt"))).isFalse()
    }

    @Test
    fun indexingCanBeCancelled() = runBlocking<Unit> {
        // Big enough that decompressing all of it takes far longer than the cancellation may.
        val file = tmp.root.resolve("big.tar.gz")
        val random = java.util.Random(1)
        TarArchiveOutputStream(GzipCompressorOutputStream(file.outputStream())).use { tar ->
            val chunk = ByteArray(1 shl 20)
            repeat(4) { i ->
                tar.putArchiveEntry(TarArchiveEntry("blob$i").apply { size = 64L shl 20 })
                repeat(64) { random.nextBytes(chunk); tar.write(chunk) }
                tar.closeArchiveEntry()
            }
        }
        val fs = fs()
        val root = ArchivePaths.root(local(file))
        val listing = async(kotlinx.coroutines.Dispatchers.Default) { fs.list(root) }
        kotlinx.coroutines.delay(50)
        val started = System.nanoTime()
        listing.cancel()
        runCatching { listing.await() }
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(200L)
        // The archive can still be opened afterwards.
        assertThat(fs.list(root).map { it.name }).containsExactly("blob0", "blob1", "blob2", "blob3")
    }

    @Test
    fun encryptedZipNeedsPassword() = runBlocking {
        val file = writeZip("secret.zip", password = "pw")
        val fs = fs()
        val archive = local(file)
        val readme = ArchivePaths.root(archive).child("readme.txt")
        assertThat(fs.needsPassword(archive)).isTrue()
        assertThrows(VfsException.PasswordRequired::class.java) { runBlocking { fs.readText(readme) } }

        fs.setPassword(archive, "wrong")
        val wrong = assertThrows(VfsException.PasswordRequired::class.java) { runBlocking { fs.readText(readme) } }
        assertThat(wrong.wrong).isTrue()

        fs.setPassword(archive, "pw")
        assertThat(fs.needsPassword(archive)).isFalse()
        assertThat(fs.readText(readme)).isEqualTo("hello")
    }

    @Test
    fun entriesEscapingTheArchiveAreIgnored() = runBlocking {
        val file = writeZip("evil.zip", extra = mapOf("../../escape.txt" to "x", "/abs/ok.txt" to "y"))
        val fs = fs()
        val root = ArchivePaths.root(local(file))
        assertThat(fs.list(root).map { it.name }).containsExactly("readme.txt", "docs", "abs")
        assertThat(fs.readText(root.child("abs").child("ok.txt"))).isEqualTo("y")
    }

    @Test
    fun pathsRoundTrip() {
        val archive = VfsPath.local("/storage/emulated/0/Download/a b#c%.zip")
        val inner = ArchivePaths.root(archive).child("x").child("y.txt")
        val parsed = VfsPath.parse(inner.toString())
        assertThat(ArchivePaths.archiveOf(parsed)).isEqualTo(archive)
        assertThat(parsed.segments).containsExactly("x", "y.txt").inOrder()
    }

    @Test
    fun formatDetection() {
        assertThat(ArchiveFormat.of("a.tar.gz")).isEqualTo(ArchiveFormat.TAR_GZ)
        assertThat(ArchiveFormat.of("a.TGZ")).isEqualTo(ArchiveFormat.TAR_GZ)
        assertThat(ArchiveFormat.of("a.gz")).isEqualTo(ArchiveFormat.GZ)
        assertThat(ArchiveFormat.of("app.apk")).isEqualTo(ArchiveFormat.ZIP)
        assertThat(ArchiveFormat.of("notes.txt")).isNull()
    }

    // --- Editing zips ---

    private suspend fun FileSystem.text(path: VfsPath) = openRead(path).use { it.readBytes().decodeToString() }

    private fun names(archive: File): List<String> = net.lingala.zip4j.ZipFile(archive).use { zip -> zip.fileHeaders.map { it.fileName }.sorted() }

    @Test
    fun localZipsAreWritableOthersNot() {
        val archives = fs()
        val zip = writeZip("edit.zip")
        val root = ArchivePaths.root(local(zip))
        assertThat(archives.fileSystemFor(root).capabilities).contains(Capability.WRITE)
        // The same view every time: moves and locks compare file systems by identity.
        assertThat(archives.fileSystemFor(root.child("docs"))).isSameInstanceAs(archives.fileSystemFor(root))
        val encrypted = writeZip("secret.zip", password = "pw")
        assertThat(runCatching { runBlocking { archives.fileSystemFor(ArchivePaths.root(local(encrypted))).createDirectory(ArchivePaths.root(local(encrypted)).child("x")) } }.isFailure).isTrue()
    }

    @Test
    fun addRenameMoveAndDeleteInsideAZip(): Unit = runBlocking {
        val archives = fs()
        val zip = writeZip("edit.zip")
        val root = ArchivePaths.root(local(zip))
        val fs = archives.fileSystemFor(root)

        fs.createDirectory(root.child("new"))
        fs.openWrite(root.child("new").child("added.txt")).use { it.write("added!".toByteArray()) }
        assertThat(fs.text(root.child("new").child("added.txt"))).isEqualTo("added!")
        assertThat(fs.list(root).map { it.name }).containsAtLeast("new", "docs", "readme.txt")

        // Replacing a file keeps one entry of that name.
        fs.openWrite(root.child("readme.txt")).use { it.write("replaced".toByteArray()) }
        assertThat(fs.text(root.child("readme.txt"))).isEqualTo("replaced")
        assertThat(names(zip).count { it == "readme.txt" }).isEqualTo(1)

        // A folder rename takes everything below along (also folders without an entry of their own).
        fs.rename(root.child("docs"), "papers")
        assertThat(fs.text(root.child("papers").child("deep").child("b.txt"))).isEqualTo("content b".repeat(1000))
        assertThat(fs.stat(root.child("docs"))).isNull()

        fs.move(root.child("papers").child("a.txt"), root.child("new").child("a.txt"))
        assertThat(fs.text(root.child("new").child("a.txt"))).isEqualTo("content a")

        fs.delete(root.child("papers"))
        assertThat(names(zip).none { it.startsWith("papers") }).isTrue()
        assertThat(fs.list(root).map { it.name }).containsExactly("new", "readme.txt")
    }

    @Test
    fun aDiscardedWriteLeavesTheZipAsItWas(): Unit = runBlocking {
        val archives = fs()
        val zip = writeZip("edit.zip")
        val root = ArchivePaths.root(local(zip))
        val fs = archives.fileSystemFor(root)
        fs.openWrite(root.child("readme.txt")).use {
            it.write("half".toByteArray())
            (it as DiscardableStream).discard()
        }
        assertThat(fs.text(root.child("readme.txt"))).isEqualTo("hello")
    }
}
