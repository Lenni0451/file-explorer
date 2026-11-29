package net.lenni0451.fileexplorer.vfs.local

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

class RenameEntriesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fs = LocalFileSystem()

    @Test
    fun caseOnlyRenameDoesNotReplaceAnotherFile(): Unit = runBlocking {
        val lower = tmp.newFile("a.txt").apply { writeText("source") }
        val upper = tmp.newFile("A.txt").apply { writeText("keep") }
        val error = runCatching { fs.rename(VfsPath.local(lower.path), upper.name) }.exceptionOrNull()
        assertThat(error).isInstanceOf(VfsException.AlreadyExists::class.java)
        assertThat(lower.readText()).isEqualTo("source")
        assertThat(upper.readText()).isEqualTo("keep")
    }

    @Test
    fun distinctHardLinksAreNotTheSameRenameEntry() {
        val source = tmp.newFile("a").apply { writeText("keep") }
        val target = File(tmp.root, "A")
        Files.createLink(target.toPath(), source.toPath())
        assertThat(sameRenameEntry(source, target)).isFalse()
        assertThat(sameRenameEntry(source, source)).isTrue()
    }

    @Test
    fun caseAliasWithDifferentInodesIsTheSameRenameEntry() {
        val source = tmp.newFile("a").apply { writeText("source") }
        val aliasMetadata = tmp.newFile("alias-metadata")
        // Model sdcardfs: lookup of A succeeds, but stat returns a different inode from a.
        val target = object : File(tmp.root, "A") {
            override fun exists(): Boolean = true
            override fun toPath(): Path = aliasMetadata.toPath()
        }
        assertThat(Files.isSameFile(source.toPath(), target.toPath())).isFalse()
        assertThat(sameRenameEntry(source, target)).isTrue()
    }

    @Test
    fun missingCaseVariantIsNotAnExistingAlias() {
        val source = tmp.newFile("a")
        assertThat(sameRenameEntry(source, File(tmp.root, "A"))).isFalse()
    }

    @Test
    fun symlinkDestinationsAreNotOverwritten(): Unit = runBlocking {
        val source = tmp.newFile("a").apply { writeText("source") }
        val target = File(tmp.root, "A")
        Files.createSymbolicLink(target.toPath(), source.toPath())
        assertThat(sameRenameEntry(source, target)).isFalse()
        assertThat(runCatching { fs.rename(VfsPath.local(source.path), target.name) }.exceptionOrNull())
            .isInstanceOf(VfsException.AlreadyExists::class.java)
        Files.delete(target.toPath())
        Files.createSymbolicLink(target.toPath(), File(tmp.root, "missing").toPath())
        assertThat(runCatching { fs.rename(VfsPath.local(source.path), target.name) }.exceptionOrNull())
            .isInstanceOf(VfsException.AlreadyExists::class.java)
        assertThat(Files.isSymbolicLink(target.toPath())).isTrue()
        assertThat(source.readText()).isEqualTo("source")
    }

    @Test
    fun renameCanStillChangeOnlyTheCase(): Unit = runBlocking {
        val source = tmp.newFile("a.txt").apply { writeText("source") }
        val target = fs.rename(VfsPath.local(source.path), "A.txt")
        assertThat(target.name).isEqualTo("A.txt")
        assertThat(File(tmp.root, "A.txt").readText()).isEqualTo("source")
        assertThat(tmp.root.list()).asList().containsExactly("A.txt")
    }

    @Test
    fun moveDoesNotReplaceADanglingLink(): Unit = runBlocking {
        val source = tmp.newFile("source").apply { writeText("source") }
        val target = File(tmp.root, "target")
        Files.createSymbolicLink(target.toPath(), File(tmp.root, "missing").toPath())
        assertThat(runCatching { fs.move(VfsPath.local(source.path), VfsPath.local(target.path)) }.exceptionOrNull())
            .isInstanceOf(VfsException.AlreadyExists::class.java)
        assertThat(source.readText()).isEqualTo("source")
        assertThat(Files.isSymbolicLink(target.toPath())).isTrue()
    }
}
