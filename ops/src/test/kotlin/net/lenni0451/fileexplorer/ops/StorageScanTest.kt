package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class StorageScanTest {
    @get:Rule val tmp = TemporaryFolder()

    private val registry = VfsRegistry(listOf(LocalFileSystem()))

    private fun file(path: String, size: Int) = File(tmp.root, path).apply {
        parentFile.mkdirs()
        writeBytes(ByteArray(size))
    }

    private fun scan(): SizeTree = runBlocking { StorageScan(registry).scan(VfsPath.local(tmp.root.absolutePath)) }

    @Test
    fun totalsAddUpAndChildrenAreSorted() {
        file("a/small.txt", 10)
        file("a/b/big.mp4", 1000)
        file("c/mid.jpg", 500)
        file("top.zip", 1)
        File(tmp.root, "empty").mkdirs()
        val tree = scan()
        assertThat(tree.root.size).isEqualTo(1511)
        assertThat(tree.root.files).isEqualTo(4)
        assertThat(tree.root.folders).isEqualTo(4)
        assertThat(tree.root.children.map { it.name }).containsExactly("a", "c", "top.zip", "empty").inOrder()
        val a = tree.root.children.first()
        assertThat(a.size).isEqualTo(1010)
        assertThat(a.folders).isEqualTo(1)
        assertThat(a.children.first().path).isEqualTo(VfsPath.local(File(tmp.root, "a/b").absolutePath))
    }

    @Test
    fun findAndRemoveUpdateTheTotals() {
        file("a/b/big.mp4", 1000)
        file("a/small.txt", 10)
        val tree = scan()
        val b = tree.find(VfsPath.local(File(tmp.root, "a/b").absolutePath))!!
        assertThat(b.name).isEqualTo("b")
        assertThat(tree.find(VfsPath.local(File(tmp.root, "nope").absolutePath))).isNull()
        tree.remove(b)
        assertThat(tree.root.size).isEqualTo(10)
        assertThat(tree.root.files).isEqualTo(1)
        assertThat(tree.root.folders).isEqualTo(1)
        assertThat(tree.root.children.single().children.map { it.name }).containsExactly("small.txt")
    }

    @Test
    fun largestFilesAndKinds() {
        file("x/1.mp4", 300)
        file("x/y/2.mp4", 200)
        file("3.jpg", 250)
        file("4.txt", 5)
        val tree = scan()
        assertThat(SizeTree.largestFiles(tree.root, 3).map { it.name }).containsExactly("1.mp4", "3.jpg", "2.mp4").inOrder()
        val kinds = SizeTree.byKind(tree.root)
        assertThat(kinds.first()).isEqualTo(KindTotal(FileKind.VIDEO, 500, 2))
        assertThat(kinds.map { it.kind }).containsExactly(FileKind.VIDEO, FileKind.IMAGE, FileKind.TEXT).inOrder()
    }

    @Test
    fun symlinksAreNotFollowed() {
        file("real/data.bin", 400)
        Files.createSymbolicLink(File(tmp.root, "loop").toPath(), tmp.root.toPath())
        val tree = scan()
        assertThat(tree.root.files).isEqualTo(2) // data.bin and the link itself
        assertThat(tree.root.children.first { it.name == "loop" }.isDirectory).isFalse()
    }
}
