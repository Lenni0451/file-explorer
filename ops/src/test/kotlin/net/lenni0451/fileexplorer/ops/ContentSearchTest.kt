package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ContentSearchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fs = LocalFileSystem()

    private fun search(file: File, needle: String) = runBlocking {
        val entry = fs.stat(VfsPath.local(file.absolutePath))!!
        if (!ContentSearch.candidate(entry)) null else ContentSearch.firstMatch(fs, entry, needle)
    }

    @Test
    fun findsTheLineCaseInsensitively() {
        val file = tmp.newFile("notes.txt").apply { writeText("first\nsecond Line with NEEDLE inside\nthird needle") }
        assertThat(search(file, "needle")).isEqualTo(ContentMatch(2, "second Line with NEEDLE inside"))
    }

    @Test
    fun readsUtf16WithBom() {
        val file = tmp.newFile("wide.txt").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "a\nGrüße hier\n".toByteArray(Charsets.UTF_16LE)) }
        assertThat(search(file, "grüße")?.line).isEqualTo(2)
    }

    @Test
    fun skipsBinaryFilesAndMedia() {
        val binary = tmp.newFile("data.bin").apply { writeBytes(byteArrayOf(1, 0, 2) + "needle".toByteArray()) }
        assertThat(search(binary, "needle")).isNull()
        val image = tmp.newFile("photo.jpg").apply { writeText("needle") }
        assertThat(search(image, "needle")).isNull()
    }

    @Test
    fun cutsLongLinesAroundTheMatch() {
        val file = tmp.newFile("long.log").apply { writeText("x".repeat(300) + "needle" + "y".repeat(300)) }
        val match = search(file, "needle")!!
        assertThat(match.snippet).contains("needle")
        assertThat(match.snippet).startsWith("…")
        assertThat(match.snippet).endsWith("…")
        assertThat(match.snippet.length).isAtMost(82)
    }
}
