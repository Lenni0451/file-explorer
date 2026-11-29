package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.TreeMap
import java.io.IOException
import kotlin.random.Random

class TextAndHexFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun failedLocalHexSaveDoesNotApplyOnlySomeEdits(): Unit = runBlocking {
        val original = ByteArray(200_000) { it.toByte() }
        val file = tmp.newFile("local.bin").apply { writeBytes(original) }
        val local = LocalFileSystem()
        val fs = object : FileSystem by local {
            override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
                val input = local.openRead(path, offset)
                return object : FilterInputStream(input) {
                    private var reads = 0
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (reads++ > 0) throw IOException("read failed")
                        return super.read(b, off, len)
                    }
                }
            }
        }
        assertThat(runCatching { HexFiles.save(fs, VfsPath.local(file.path), TreeMap(mapOf(0L to 99.toByte())), file) }.exceptionOrNull())
            .isInstanceOf(IOException::class.java)
        assertThat(file.readBytes()).isEqualTo(original)
        assertThat(tmp.root.list()).asList().containsExactly("local.bin")
    }

    @Test
    fun streamedHexSaveDoesNotBlockItsCallingDispatcher() {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "review-ui") }.asCoroutineDispatcher()
        val file = tmp.newFile("remote.bin").apply { writeText("old") }
        val local = LocalFileSystem()
        fun offUi() { assertThat(Thread.currentThread().name).isNotEqualTo("review-ui") }
        val fs = object : FileSystem by local {
            override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
                offUi()
                val input = local.openRead(path, offset)
                return object : FilterInputStream(input) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int { offUi(); return super.read(b, off, len) }
                }
            }
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                offUi()
                val output = local.openWrite(path, append)
                return object : FilterOutputStream(output) {
                    override fun write(b: ByteArray, off: Int, len: Int) { offUi(); out.write(b, off, len) }
                }
            }
        }
        try {
            runBlocking(ui) { HexFiles.save(fs, VfsPath.local(file.path), TreeMap(mapOf(0L to 'n'.code.toByte())), null) }
            assertThat(file.readText()).isEqualTo("nld")
        } finally {
            ui.close()
        }
    }

    @Test
    fun detectsEncodingBomAndLineEndings() {
        val utf8 = TextFiles.decode("grüße\r\nzwei\r\n".toByteArray())
        assertThat(utf8.text).isEqualTo("grüße\nzwei\n")
        assertThat(utf8.encoding).isEqualTo(TextEncoding.UTF_8)
        assertThat(utf8.lineEnding).isEqualTo(LineEnding.CRLF)
        assertThat(utf8.bom).isFalse()

        // Not valid UTF-8: Windows-1252.
        val latin = TextFiles.decode(byteArrayOf('a'.code.toByte(), 0xE4.toByte(), '\n'.code.toByte()))
        assertThat(latin.encoding).isEqualTo(TextEncoding.WINDOWS_1252)
        assertThat(latin.text).isEqualTo("aä\n")

        val bom16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hi\n".toByteArray(Charsets.UTF_16LE)
        val utf16 = TextFiles.decode(bom16)
        assertThat(utf16.encoding).isEqualTo(TextEncoding.UTF_16LE)
        assertThat(utf16.bom).isTrue()
        assertThat(utf16.text).isEqualTo("hi\n")
        assertThat(TextFiles.looksBinary(bom16)).isFalse()
        assertThat(TextFiles.looksBinary(byteArrayOf(1, 0, 2))).isTrue()
    }

    @Test
    fun encodeRoundTripsAndRejectsUnmappable() {
        val original = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "a\r\nb\r\n".toByteArray()
        val decoded = TextFiles.decode(original)
        val encoded = TextFiles.encode(decoded.text, decoded.encoding, decoded.bom, decoded.lineEnding)
        assertThat(encoded).isEqualTo(original)
        val e = assertThrows(UnmappableTextException::class.java) {
            TextFiles.encode("ok 😀", TextEncoding.ISO_8859_1, bom = false, LineEnding.LF)
        }
        assertThat(e.character).isEqualTo("😀")
    }

    @Test
    fun pagedReadsSearchAndSave() = runBlocking {
        val data = Random(7).nextBytes(300_000)
        val marker = "NEEDLE".toByteArray()
        marker.copyInto(data, 131_070) // across a 64 KiB page border and close to a search chunk border
        marker.copyInto(data, 5)
        val file = tmp.newFile("data.bin").apply { writeBytes(data) }
        val fs = LocalFileSystem()
        val path = VfsPath.local(file.absolutePath)
        val paged = PagedBytes(fs, path, data.size.toLong(), pageSize = 65_536, maxPages = 2)
        assertThat(paged.read(65_530, 20)).isEqualTo(data.copyOfRange(65_530, 65_550))
        assertThat(paged.read(299_990, 100)).isEqualTo(data.copyOfRange(299_990, 300_000))

        assertThat(HexFiles.find(paged, marker, 0, forward = true)).isEqualTo(5)
        assertThat(HexFiles.find(paged, marker, 6, forward = true)).isEqualTo(131_070)
        assertThat(HexFiles.find(paged, marker, 299_999, forward = false)).isEqualTo(131_070)
        assertThat(HexFiles.find(paged, marker, 131_069, forward = false)).isEqualTo(5)

        val edits = TreeMap<Long, Byte>(mapOf(0L to 0x41, 299_999L to 0x42, 131_070L to 0x6E))
        val patched = PatchedBytes(paged) { edits }
        assertThat(HexFiles.find(patched, "nEEDLE".toByteArray(), 0, forward = true)).isEqualTo(131_070)

        // In place for local files ...
        HexFiles.save(fs, path, edits, file)
        val expected = data.copyOf().also { d -> edits.forEach { (at, v) -> d[at.toInt()] = v } }
        assertThat(file.readBytes()).isEqualTo(expected)
        // ... and through a temporary copy otherwise.
        HexFiles.save(fs, path, TreeMap(mapOf(1L to 0x43.toByte())), localFile = null)
        assertThat(file.readBytes()).isEqualTo(expected.also { it[1] = 0x43 })
        assertThat(tmp.root.list()!!.toList()).containsExactly("data.bin")

        assertThat(HexFiles.parseHex("4f 6B")).isEqualTo(byteArrayOf(0x4F, 0x6B))
        assertThat(HexFiles.parseHex("4f6")).isNull()
        assertThat(HexFiles.parseHex("zz")).isNull()
    }

    @Test
    fun lineIndex() = runBlocking {
        val lines = (0 until 1000).map { i -> "line $i " + "x".repeat(i % 97) }
        val file = tmp.newFile("log.txt").apply { writeText(lines.joinToString("\r\n", postfix = "\r\n")) }
        val fs = LocalFileSystem()
        val path = VfsPath.local(file.absolutePath)
        val bytes = PagedBytes(fs, path, file.length(), pageSize = 4096, maxPages = 4)
        val index = LineIndex.build(fs, path, bytes)
        assertThat(index.lineCount).isEqualTo(1000)
        for (n in listOf(0, 1, 63, 64, 65, 500, 999)) {
            assertThat(index.line(n).first.decodeToString()).isEqualTo(lines[n])
            assertThat(index.lineAt(index.lineStart(n) + 3)).isEqualTo(n)
        }
        val (cut, wasCut) = index.line(999, maxBytes = 5)
        assertThat(cut.decodeToString()).isEqualTo("line ")
        assertThat(wasCut).isTrue()

        // No line break at the end; empty file.
        val other = tmp.newFile("b.txt").apply { writeText("a\nb") }
        val otherPath = VfsPath.local(other.absolutePath)
        val otherIndex = LineIndex.build(fs, otherPath, PagedBytes(fs, otherPath, other.length()))
        assertThat(otherIndex.lineCount).isEqualTo(2)
        assertThat(otherIndex.line(1).first.decodeToString()).isEqualTo("b")
        val empty = tmp.newFile("e.txt")
        val emptyPath = VfsPath.local(empty.absolutePath)
        assertThat(LineIndex.build(fs, emptyPath, PagedBytes(fs, emptyPath, 0)).lineCount).isEqualTo(0)
    }
}
