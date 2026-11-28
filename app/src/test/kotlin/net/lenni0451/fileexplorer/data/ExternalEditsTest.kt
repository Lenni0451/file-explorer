package net.lenni0451.fileexplorer.data

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

class ExternalEditsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalFileSystem()

    @Test
    fun recoveryRecognizesAnUploadCommittedBeforeItsBaselineWasRecorded(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("old") }
        val copy = tmp.newFile("copy").apply { writeText("old") }
        val expected = ExternalEdits.fingerprint(copy)
        copy.writeText("committed edit")
        source.writeText("committed edit")
        val fs = object : FileSystem by local {
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = error("Must not upload twice")
        }
        val version = ExternalEdits.upload(fs, VfsPath.local(source.path), copy, expected)
        assertThat(version).isEqualTo(ExternalEdits.fingerprint(source))
        assertThat(source.readText()).isEqualTo("committed edit")
        assertThat(tmp.root.list()).asList().containsExactly("original", "copy")
    }

    @Test
    fun uploadCommitsAStableSnapshot(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("old") }
        val copy = tmp.newFile("copy").apply { writeText("old") }
        val expected = ExternalEdits.fingerprint(copy)
        copy.writeText("first edit")
        val fs = object : FileSystem by local {
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                copy.writeText("next edit")
                return local.openWrite(path, append)
            }
        }
        val version = ExternalEdits.upload(fs, VfsPath.local(source.path), copy, expected)
        assertThat(source.readText()).isEqualTo("first edit")
        assertThat(copy.readText()).isEqualTo("next edit")
        assertThat(version).isEqualTo(ExternalEdits.fingerprint(source))
        assertThat(tmp.root.list()).asList().containsExactly("original", "copy")
    }

    @Test
    fun failedAndCancelledUploadsNeverTruncateTheOriginal(): Unit = runBlocking {
        for (cancel in listOf(false, true)) {
            val folder = tmp.newFolder()
            val source = File(folder, "original").apply { writeText("old") }
            val copy = File(folder, "copy").apply { writeText("old") }
            val expected = ExternalEdits.fingerprint(copy)
            copy.writeText("edited content")
            val fs = object : FileSystem by local {
                override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                    val output = local.openWrite(path, append)
                    return object : FilterOutputStream(output) {
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            out.write(b, off, 1)
                            if (cancel) throw CancellationException("cancel") else throw IOException("disconnected")
                        }
                    }
                }
            }
            val error = runCatching { ExternalEdits.upload(fs, VfsPath.local(source.path), copy, expected) }.exceptionOrNull()
            assertThat(error).isInstanceOf(if (cancel) CancellationException::class.java else IOException::class.java)
            assertThat(source.readText()).isEqualTo("old")
            assertThat(copy.readText()).isEqualTo("edited content")
            assertThat(folder.list()).asList().containsExactly("original", "copy")
        }
    }

    @Test
    fun sameSizeRemoteChangesAndDeletionAreConflicts(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("old") }
        val copy = tmp.newFile("copy").apply { writeText("old") }
        val expected = ExternalEdits.fingerprint(copy)
        copy.writeText("edited")
        source.writeText("new")
        assertThat(runCatching { ExternalEdits.upload(local, VfsPath.local(source.path), copy, expected) }.exceptionOrNull())
            .isInstanceOf(ExternalEditConflict::class.java)
        assertThat(source.readText()).isEqualTo("new")
        source.delete()
        assertThat(runCatching { ExternalEdits.upload(local, VfsPath.local(source.path), copy, expected) }.exceptionOrNull())
            .isInstanceOf(ExternalEditConflict::class.java)
        assertThat(source.exists()).isFalse()
        assertThat(copy.readText()).isEqualTo("edited")
    }

    @Test
    fun remoteChangeDuringUploadIsPreserved(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("old") }
        val copy = tmp.newFile("copy").apply { writeText("old") }
        val expected = ExternalEdits.fingerprint(copy)
        copy.writeText("edited")
        val fs = object : FileSystem by local {
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                val output = local.openWrite(path, append)
                return object : FilterOutputStream(output) {
                    override fun close() {
                        super.close()
                        source.writeText("theirs")
                    }
                }
            }
        }
        assertThat(runCatching { ExternalEdits.upload(fs, VfsPath.local(source.path), copy, expected) }.exceptionOrNull())
            .isInstanceOf(ExternalEditConflict::class.java)
        assertThat(source.readText()).isEqualTo("theirs")
        assertThat(copy.readText()).isEqualTo("edited")
        assertThat(tmp.root.list()).asList().containsExactly("original", "copy")
    }

    @Test
    fun failedCommitPreservesTheEditAndRestoresTheOriginal(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("old") }
        val copy = tmp.newFile("copy").apply { writeText("old") }
        val expected = ExternalEdits.fingerprint(copy)
        copy.writeText("edited")
        val fs = object : FileSystem by local {
            override suspend fun rename(path: VfsPath, newName: String): VfsPath {
                if (path.name.endsWith(".fe-upload")) throw IOException("rename failed")
                return local.rename(path, newName)
            }
        }
        assertThat(runCatching { ExternalEdits.upload(fs, VfsPath.local(source.path), copy, expected) }.exceptionOrNull())
            .isInstanceOf(VfsException.Io::class.java)
        assertThat(source.readText()).isEqualTo("old")
        assertThat(copy.readText()).isEqualTo("edited")
        assertThat(tmp.root.listFiles()!!.single { it.name.endsWith(".fe-upload") }.readText()).isEqualTo("edited")
    }

    @Test
    fun aCopyCountsAsEditedOnlyWhenItsContentChanged(): Unit = runBlocking {
        val copy = tmp.newFile("copy").apply { writeText("old") }
        val baseline = ExternalEdits.baseline(copy)
        assertThat(ExternalEdits.isEdited(copy, baseline)).isFalse()
        // Saved again without changing anything.
        copy.setLastModified(baseline.modified + 5_000)
        assertThat(ExternalEdits.isEdited(copy, baseline)).isFalse()
        copy.writeText("new")
        copy.setLastModified(baseline.modified + 10_000)
        assertThat(ExternalEdits.isEdited(copy, baseline)).isTrue()
        assertThat(ExternalEdits.isEdited(copy, ExternalEdits.Baseline(baseline.fingerprint))).isTrue()
        copy.delete()
        assertThat(ExternalEdits.isEdited(copy, baseline)).isFalse()
    }

    @Test
    fun overwritingReplacesAChangedOrDeletedOriginal(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("theirs") }
        val copy = tmp.newFile("copy").apply { writeText("mine") }
        val version = ExternalEdits.upload(local, VfsPath.local(source.path), copy, expected = null)
        assertThat(source.readText()).isEqualTo("mine")
        assertThat(version).isEqualTo(ExternalEdits.fingerprint(copy))
        source.delete()
        ExternalEdits.upload(local, VfsPath.local(source.path), copy, expected = null)
        assertThat(source.readText()).isEqualTo("mine")
        assertThat(tmp.root.list()).asList().containsExactly("original", "copy")
    }

    @Test
    fun keepingBothNeverReplacesAnExistingFile(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("theirs") }
        tmp.newFile("original 1").writeText("taken")
        val copy = tmp.newFile("copy").apply { writeText("mine") }
        val (second, _) = ExternalEdits.saveBeside(local, VfsPath.local(source.path), copy) { "original $it" }
        assertThat(second.name).isEqualTo("original 2")
        assertThat(File(tmp.root, "original 2").readText()).isEqualTo("mine")
        assertThat(File(tmp.root, "original 1").readText()).isEqualTo("taken")
        assertThat(source.readText()).isEqualTo("theirs")
        assertThat(tmp.root.list()).asList().containsExactly("original", "original 1", "original 2", "copy")
    }
}
