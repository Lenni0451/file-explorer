package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.lenni0451.fileexplorer.vfs.*
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream

class OverwriteSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedMoveAndCopyPreserveOriginal() = checkReplacement(sourceDirectory = false, targetDirectory = false, move = true, failRead = true)
    @Test fun failedFolderCopyPreservesFile() = checkReplacement(sourceDirectory = true, targetDirectory = false, move = false, failRead = true)
    @Test fun failedFileCopyPreservesFolder() = checkReplacement(sourceDirectory = false, targetDirectory = true, move = false, failRead = true)
    @Test fun movingFolderOverFileCommitsWholeTree() = checkReplacement(sourceDirectory = true, targetDirectory = false, move = true, failRead = false)
    @Test fun movingFileOverFolderCommitsWholeFile() = checkReplacement(sourceDirectory = false, targetDirectory = true, move = true, failRead = false)
    @Test fun failedFolderCommitRestoresFile() = checkReplacement(sourceDirectory = true, targetDirectory = false, move = true, failRead = false, failCommit = true)
    @Test fun failedFileCommitRestoresFolder() = checkReplacement(sourceDirectory = false, targetDirectory = true, move = true, failRead = false, failCommit = true)

    @Test fun instantMovePreservesFileUntilCommit() = checkReplacement(sourceDirectory = false, targetDirectory = false, move = true, failRead = true, allowMove = true)
    @Test fun instantMoveRestoresDestinationWhenCommitFails() = checkReplacement(sourceDirectory = false, targetDirectory = false, move = true, failRead = true, failCommit = true, allowMove = true)

    @Test fun fallbackDoesNotAskToOverwriteTheSameFileTwice() = checkReplacement(sourceDirectory = false, targetDirectory = false, move = true, failRead = false, askOverwrite = true)
    @Test fun fallbackDoesNotAskToReplaceTheSameFolderTwice() = checkReplacement(sourceDirectory = false, targetDirectory = true, move = true, failRead = false, askOverwrite = true)

    @Test fun folderFallbackDoesNotAskToReplaceTheSameFileTwice() = checkReplacement(sourceDirectory = true, targetDirectory = false, move = true, failRead = false, askOverwrite = true)
    @Test fun nestedFallbackDoesNotAskToOverwriteTheSameFileTwice() = checkReplacement(sourceDirectory = true, targetDirectory = true, move = true, failRead = false, askOverwrite = true)

    private fun checkReplacement(sourceDirectory: Boolean, targetDirectory: Boolean, move: Boolean, failRead: Boolean, failCommit: Boolean = false, allowMove: Boolean = false, askOverwrite: Boolean = false): Unit = runBlocking {
        val source = File(tmp.root, "src/a")
        val target = File(tmp.root, "dst/a")
        fun content(file: File, directory: Boolean) = if (directory) File(file, "child") else file
        val sourceContent = content(source, sourceDirectory).apply { parentFile.mkdirs(); writeText("new") }
        val targetContent = content(target, targetDirectory).apply { parentFile.mkdirs(); writeText("keep") }
        val local = LocalFileSystem()
        val fs = object : FileSystem by local, FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun move(source: VfsPath, target: VfsPath) {
                if (!allowMove) throw VfsException.Io("move unavailable")
                local.move(source, target)
            }
            override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
                if (failRead) throw VfsException.Io("read unavailable")
                return local.openRead(path, offset)
            }
            override suspend fun rename(path: VfsPath, newName: String): VfsPath {
                if (failCommit && path.name.startsWith(".fe-") && newName == "a" && !path.name.endsWith(".fe-backup")) {
                    throw VfsException.Io("commit unavailable")
                }
                return local.rename(path, newName)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = OperationEngine(VfsRegistry(listOf(fs)), FakeTrash(VfsPath.local(File(tmp.root, "trash").path)), scope)
            val sources = listOf(VfsPath.local(source.path))
            val destination = VfsPath.local(target.parentFile.path)
            engine.enqueue(if (move) OperationRequest.Move(sources, destination) else OperationRequest.Copy(sources, destination), if (askOverwrite) ConflictPolicy.ASK else ConflictPolicy.OVERWRITE)
            if (askOverwrite) {
                withTimeout(5000) { engine.jobs.first { it.single().conflict != null } }
                engine.resolveConflict(engine.jobs.value.single().id, ConflictAction.OVERWRITE, applyToAll = false)
            }
            val job = withTimeout(5000) { engine.jobs.first { it.isNotEmpty() && !it.single().isActive }.single() }
            assertThat(job.filesDone).isAtMost(job.filesTotal)
            if ((!allowMove && failRead) || failCommit) {
                assertThat(job.status).isEqualTo(JobStatus.FAILED)
                assertThat(targetContent.readText()).isEqualTo("keep")
                if (allowMove) {
                    val recovery = target.parentFile.listFiles()!!.single { it.name.endsWith(".fe-part") }
                    assertThat(recovery.readText()).isEqualTo("new")
                } else {
                    assertThat(sourceContent.readText()).isEqualTo("new")
                }
                if (failRead && !failCommit) assertThat(target.parentFile.list()!!.toList()).containsExactly("a")
            } else {
                assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
                assertThat(content(target, sourceDirectory).readText()).isEqualTo("new")
                assertThat(source.exists()).isEqualTo(!move)
                assertThat(target.parentFile.list()!!.toList()).containsExactly("a")
            }
        } finally {
            scope.cancel()
        }
    }
}
