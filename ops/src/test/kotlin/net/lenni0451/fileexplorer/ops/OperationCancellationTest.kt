package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OperationCancellationTest {
    @Test
    fun cancellingBeforeDispatchFinishesWithoutChangingFiles() = runTest {
        val fs = ControlledFileSystem("a")
        val engine = engine(backgroundScope, fs)
        val id = engine.enqueue(OperationRequest.Delete(listOf(fs.path("untouched"))))

        engine.cancel(id)
        runCurrent()

        assertThat(engine.job(id).status).isEqualTo(JobStatus.CANCELLED)
        assertThat(engine.job(id).finishedAt).isEqualTo(123L)
        assertThat(fs.deleted).isEmpty()
        engine.dismiss(id)
        assertThat(engine.jobs.value).isEmpty()
    }

    @Test
    fun cancellingPausedJobBeforeDispatchFinishes() = runTest {
        val fs = ControlledFileSystem("a")
        val engine = engine(backgroundScope, fs)
        val id = engine.enqueue(OperationRequest.Delete(listOf(fs.path("untouched"))))
        engine.pause(id)
        assertThat(engine.job(id).status).isEqualTo(JobStatus.PAUSED)

        engine.cancel(id)
        runCurrent()

        assertThat(engine.job(id).status).isEqualTo(JobStatus.CANCELLED)
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun cancellationWhenJobIsPublishedIsNotLost() = runTest {
        val fs = ControlledFileSystem("a")
        val engine = engine(backgroundScope, fs)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            val queued = engine.jobs.first { it.isNotEmpty() }.single()
            engine.cancel(queued.id)
        }

        val id = engine.enqueue(OperationRequest.Delete(listOf(fs.path("untouched"))))
        runCurrent()

        assertThat(engine.job(id).status).isEqualTo(JobStatus.CANCELLED)
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun cancelledScopeDoesNotLeaveQueuedJobsActive() = runTest {
        val fs = ControlledFileSystem("a")
        val scope = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        scope.cancel()
        val engine = engine(scope, fs)

        val id = engine.enqueue(OperationRequest.Delete(listOf(fs.path("untouched"))))
        runCurrent()

        assertThat(engine.job(id).status).isEqualTo(JobStatus.CANCELLED)
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun cancellationWhileWaitingForSecondLockReleasesOnlyAcquiredLocks() = runTest {
        val a = ControlledFileSystem("a")
        val b = ControlledFileSystem("b")
        val engine = engine(backgroundScope, a, b)
        val release = CompletableDeferred<Unit>()
        b.gates[b.path("held")] = release
        val holder = engine.enqueue(OperationRequest.Delete(listOf(b.path("held"))))
        runCurrent()
        assertThat(engine.job(holder).status).isEqualTo(JobStatus.RUNNING)

        // The waiter acquires A before waiting for B, which the holder still owns.
        val waiter = engine.enqueue(OperationRequest.Delete(listOf(a.path("untouched"), b.path("untouched"))))
        runCurrent()
        engine.cancel(waiter)
        runCurrent()
        assertThat(engine.job(waiter).status).isEqualTo(JobStatus.CANCELLED)

        val nextA = engine.enqueue(OperationRequest.Delete(listOf(a.path("next"))))
        val nextB = engine.enqueue(OperationRequest.Delete(listOf(b.path("next"))))
        runCurrent()
        assertThat(engine.job(nextA).status).isEqualTo(JobStatus.COMPLETED)
        assertThat(a.deleted).containsExactly(a.path("next"))
        assertThat(engine.job(nextB).status).isEqualTo(JobStatus.QUEUED)
        assertThat(b.deleted).isEmpty()

        release.complete(Unit)
        runCurrent()
        assertThat(engine.job(holder).status).isEqualTo(JobStatus.COMPLETED)
        assertThat(engine.job(nextB).status).isEqualTo(JobStatus.COMPLETED)
        assertThat(b.deleted).containsExactly(b.path("held"), b.path("next")).inOrder()
    }

    private fun engine(scope: CoroutineScope, vararg systems: ControlledFileSystem) = OperationEngine(
        VfsRegistry(systems.toList()),
        FakeTrash(VfsPath.of("test", "", "/trash")),
        scope,
        clock = { 123L },
    )

    private fun OperationEngine.job(id: Long): JobInfo = jobs.value.single { it.id == id }

    /** No IO dispatch for stat/delete, so the scheduler controls exactly where operations suspend. */
    private class ControlledFileSystem(override val scheme: String) : FileSystem by LocalFileSystem(), FileSystemProvider {
        val deleted = mutableListOf<VfsPath>()
        val gates = mutableMapOf<VfsPath, CompletableDeferred<Unit>>()

        fun path(name: String): VfsPath = VfsPath.of(scheme, "", "/$name")
        override fun fileSystemFor(path: VfsPath): FileSystem = this
        override suspend fun stat(path: VfsPath): FileEntry = FileEntry(path, isDirectory = false, size = 1)
        override suspend fun delete(path: VfsPath) {
            gates[path]?.await()
            deleted += path
        }
    }
}
