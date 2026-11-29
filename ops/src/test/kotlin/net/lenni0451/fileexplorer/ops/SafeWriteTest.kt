package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

class SafeWriteTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun atomicReplacementPreservesExecutablePermissions(): Unit = runBlocking {
        val file = tmp.newFile("script.sh").apply { writeText("old") }
        val permissions = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
        Files.setPosixFilePermissions(file.toPath(), permissions)
        SafeWrite.replace(LocalFileSystem(), VfsPath.local(file.path), "new".toByteArray(), file)
        assertThat(file.readText()).isEqualTo("new")
        assertThat(Files.getPosixFilePermissions(file.toPath())).isEqualTo(permissions)
    }

    @Test
    fun replacesLocalFileAtomically(): Unit = runBlocking {
        val file = tmp.newFile("note.txt").apply { writeText("old content that is longer") }
        SafeWrite.replace(LocalFileSystem(), VfsPath.local(file.absolutePath), "new".toByteArray(), file)
        assertThat(file.readText()).isEqualTo("new")
        assertThat(tmp.root.list()).asList().containsExactly("note.txt")
    }

    @Test
    fun replacesThroughTheFileSystem(): Unit = runBlocking {
        val file = tmp.newFile("note.txt").apply { writeText("old") }
        // No local file: the way network shares go (temporary sibling, then renamed into place).
        SafeWrite.replace(LocalFileSystem(), VfsPath.local(file.absolutePath), "new content".toByteArray(), null)
        assertThat(file.readText()).isEqualTo("new content")
        assertThat(tmp.root.list()).asList().containsExactly("note.txt")
    }

    @Test
    fun localCommitFailureKeepsCompletedContentAndExistingDirectory(): Unit = runBlocking {
        // The original file may have been replaced by a directory since the editor loaded it.
        val target = tmp.newFolder("note.txt")
        val kept = java.io.File(target, "keep.txt").apply { writeText("old") }

        val failure = runCatching {
            SafeWrite.replace(LocalFileSystem(), VfsPath.local(target.absolutePath), "new".toByteArray(), target)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(VfsException.Io::class.java)
        assertThat(kept.readText()).isEqualTo("old")
        val completed = tmp.root.listFiles()!!.single { it != target }
        assertThat(completed.readText()).isEqualTo("new")
        assertThat(failure!!.message).contains(completed.name)
    }
}
