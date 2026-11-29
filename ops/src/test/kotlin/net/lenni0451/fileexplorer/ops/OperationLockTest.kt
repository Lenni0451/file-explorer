package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import net.lenni0451.fileexplorer.vfs.*
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OperationLockTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun nestedArchiveAndBackingFileCannotBeChangedTogether(): Unit = runBlocking {
        val backing = File(tmp.root, "outer.zip").apply { writeText("archive") }
        val outer = ArchivePaths.root(VfsPath.local(backing.path))
        val inner = ArchivePaths.root(outer.child("inner.zip")).child("entry")
        val changingArchive = CompletableDeferred<Unit>()
        val finishArchive = CompletableDeferred<Unit>()
        val deletedBacking = CompletableDeferred<Unit>()
        val local = LocalFileSystem()
        val archives = object : FileSystem by local, FileSystemProvider {
            override val scheme = ArchivePaths.SCHEME
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun stat(path: VfsPath) = FileEntry(path, isDirectory = false, size = 1)
            override suspend fun delete(path: VfsPath) {
                changingArchive.complete(Unit)
                finishArchive.await()
            }
        }
        val files = object : FileSystem by local, FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun delete(path: VfsPath) {
                deletedBacking.complete(Unit)
                local.delete(path)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val engine = OperationEngine(VfsRegistry(listOf(archives, files)), FakeTrash(VfsPath.local(File(tmp.root, "trash").path)), scope)
            engine.enqueue(OperationRequest.Delete(listOf(inner)))
            withTimeout(5000) { changingArchive.await() }
            engine.enqueue(OperationRequest.Delete(listOf(VfsPath.local(backing.path))))
            assertThat(withTimeoutOrNull(200) { deletedBacking.await() }).isNull()
            finishArchive.complete(Unit)
            withTimeout(5000) { engine.jobs.first { jobs -> jobs.size == 2 && jobs.none { it.isActive } } }
            assertThat(deletedBacking.isCompleted).isTrue()
            assertThat(engine.jobs.value.map { it.status }).containsExactly(JobStatus.COMPLETED, JobStatus.COMPLETED)
        } finally {
            finishArchive.complete(Unit)
            scope.cancel()
        }
    }
}
