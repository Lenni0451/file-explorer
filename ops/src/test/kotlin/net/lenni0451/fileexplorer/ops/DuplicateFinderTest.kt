package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class DuplicateFinderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val registry = VfsRegistry(listOf(LocalFileSystem()))

    private fun file(path: String, bytes: ByteArray, modified: Long = 1_000_000) = File(tmp.root, path).apply {
        parentFile.mkdirs()
        writeBytes(bytes)
        setLastModified(modified)
    }

    private fun find(minSize: Long = 0): List<List<String>> = runBlocking {
        val tree = StorageScan(registry).scan(VfsPath.local(tmp.root.absolutePath))
        DuplicateFinder(registry).find(tree.root, minSize).map { group -> group.files.map { it.path.path.removePrefix(tmp.root.absolutePath + "/") } }
    }

    @Test
    fun findsSmallAndBigDuplicates() {
        val small = Random(1).nextBytes(1000)
        val big = Random(2).nextBytes(600_000)
        file("a/small.txt", small, 2_000_000)
        file("b/copy.txt", small, 1_000_000)
        file("big1.bin", big)
        file("x/big2.bin", big)
        file("x/y/big3.bin", big)
        val groups = find()
        // Biggest waste first; oldest copy first.
        assertThat(groups).hasSize(2)
        assertThat(groups[0]).containsExactly("big1.bin", "x/big2.bin", "x/y/big3.bin")
        assertThat(groups[1]).containsExactly("b/copy.txt", "a/small.txt").inOrder()
    }

    @Test
    fun sameSizeOrSameEdgesIsNotEnough() {
        val base = Random(3).nextBytes(600_000)
        val middleChanged = base.copyOf().also { it[300_000] = (it[300_000] + 1).toByte() }
        file("one.bin", base)
        file("two.bin", middleChanged)
        file("three.bin", Random(4).nextBytes(600_000))
        file("s1.txt", "abc".toByteArray())
        file("s2.txt", "abd".toByteArray())
        assertThat(find()).isEmpty()
    }

    @Test
    fun emptyAndTooSmallFilesAreIgnored() {
        file("e1", ByteArray(0))
        file("e2", ByteArray(0))
        file("t1", "same".toByteArray())
        file("t2", "same".toByteArray())
        assertThat(find()).hasSize(1)
        assertThat(find(minSize = 100)).isEmpty()
    }
}
