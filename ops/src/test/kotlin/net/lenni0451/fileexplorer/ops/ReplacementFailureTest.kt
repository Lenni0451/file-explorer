package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class ReplacementFailureTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun copyRestoresOriginalAndKeepsCompletedCopyWhenCommitFails(): Unit = runBlocking {
        val source = file("src/a.txt", "new")
        val target = file("dst/a.txt", "old")
        val job = runJob(FailCommit(target.name), OperationRequest.Copy(listOf(path(source)), path(target.parentFile)))

        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(source.readText()).isEqualTo("new")
        assertThat(target.readText()).isEqualTo("old")
        assertThat(recoveryFile(target).readText()).isEqualTo("new")
    }

    @Test
    fun copyOfANewFileThatCannotBeNamedLeavesNothingBehind(): Unit = runBlocking {
        val source = file("src/a.txt", "new")
        val folder = File(tmp.root, "dst").apply { mkdirs() }
        val job = runJob(FailCommit("a.txt"), OperationRequest.Copy(listOf(path(source)), path(folder)))

        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(source.readText()).isEqualTo("new")
        assertThat(folder.list()).isEmpty()
    }

    @Test
    fun compressionRestoresOriginalAndKeepsCompletedArchiveWhenCommitFails(): Unit = runBlocking {
        val source = file("src/a.txt", "new")
        val target = file("dst/archive.zip", "old")
        val job = runJob(FailCommit(target.name), OperationRequest.Compress(listOf(path(source)), path(target)))

        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(target.readText()).isEqualTo("old")
        ZipFile(recoveryFile(target)).use { zip ->
            assertThat(zip.getInputStream(zip.getEntry("a.txt")).readBytes().decodeToString()).isEqualTo("new")
        }
    }

    @Test
    fun textSaveRestoresOriginalAndKeepsCompletedSaveWhenCommitFails(): Unit = runBlocking {
        val target = file("dst/a.txt", "old")
        val failure = runCatching { SafeWrite.replace(FailCommit(target.name), path(target), "new".toByteArray()) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(VfsException.Io::class.java)
        assertThat(target.readText()).isEqualTo("old")
        assertThat(recoveryFile(target).readText()).isEqualTo("new")
    }

    @Test
    fun hexSaveRestoresOriginalAndKeepsCompletedSaveWhenCommitFails(): Unit = runBlocking {
        val target = file("dst/a.txt", "old")
        val failure = runCatching {
            HexFiles.save(FailCommit(target.name), path(target), sortedMapOf(1L to 'X'.code.toByte()), localFile = null)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(VfsException.Io::class.java)
        assertThat(target.readText()).isEqualTo("old")
        assertThat(recoveryFile(target).readText()).isEqualTo("oXd")
    }

    @Test
    fun copyDoesNotDeleteAnExistingFileWithTheOldStagingName(): Unit = runBlocking {
        val source = file("src/a.txt", "new")
        val target = file("dst/a.txt", "old")
        val unrelated = file("dst/.a.txt.fe-part", "keep")

        val job = runJob(LocalFileSystem(), OperationRequest.Copy(listOf(path(source)), path(target.parentFile)))

        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(target.readText()).isEqualTo("new")
        assertThat(unrelated.readText()).isEqualTo("keep")
        assertThat(target.parentFile.listFiles()).asList().containsExactly(target, unrelated)
    }

    private fun file(name: String, text: String): File = File(tmp.root, name).apply { parentFile.mkdirs(); writeText(text) }
    private fun path(file: File): VfsPath = VfsPath.local(file.absolutePath)
    private fun recoveryFile(target: File): File = target.parentFile.listFiles()!!.filter { it != target }.single()

    private suspend fun runJob(fs: FileSystemProvider, request: OperationRequest): JobInfo {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = OperationEngine(VfsRegistry(listOf(fs)), FakeTrash(path(File(tmp.root, "trash"))), scope)
            val id = engine.enqueue(request, ConflictPolicy.OVERWRITE)
            return withTimeout(10_000) { engine.jobs.first { !it.single().isActive }.single { it.id == id } }
        } finally {
            scope.cancel()
        }
    }

    /** Staging and rollback work, but the final rename of newly written data is rejected. */
    private class FailCommit(private val targetName: String, private val local: LocalFileSystem = LocalFileSystem()) :
        FileSystem by local, FileSystemProvider {
        override val scheme = VfsPath.SCHEME_FILE
        private var previous: VfsPath? = null
        override fun fileSystemFor(path: VfsPath): FileSystem = this
        override suspend fun rename(path: VfsPath, newName: String): VfsPath {
            if (newName == targetName && path != previous) throw VfsException.Io("Commit refused")
            return local.rename(path, newName).also { if (path.name == targetName) previous = it }
        }
    }
}
