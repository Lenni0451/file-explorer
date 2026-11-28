package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeWriteTest {
    @get:Rule val tmp = TemporaryFolder()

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
}
