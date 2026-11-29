package net.lenni0451.fileexplorer.vfs

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class FileReplacementTest {
    private val target = VfsPath.of("test", "", "/folder/target.txt")
    private val temp = target.sibling("completed.tmp")

    @Test
    fun successfulCommitRemovesBackupOnlyAfterReplacement(): Unit = runBlocking {
        val fs = files()
        fs.beforeDelete = { assertThat(fs.files[target]).isEqualTo("new") }

        FileReplacement.commit(fs, temp, target, overwrite = true)

        assertThat(fs.files).containsExactly(target, "new")
        assertThat(fs.deleted).doesNotContain(target)
    }

    @Test
    fun newFileCommitsWithoutBackup(): Unit = runBlocking {
        val fs = files().apply { files.remove(target) }

        FileReplacement.commit(fs, temp, target, overwrite = false)

        assertThat(fs.files).containsExactly(target, "new")
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun nonOverwriteCommitDoesNotChangeExistingTarget(): Unit = runBlocking {
        val fs = files()

        val failure = runCatching { FileReplacement.commit(fs, temp, target, overwrite = false) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(VfsException.AlreadyExists::class.java)
        assertThat(fs.files).containsExactly(target, "old", temp, "new")
    }

    @Test
    fun failedCommitOfANewFileLeavesNothingWhenTheContentExistsElsewhere(): Unit = runBlocking {
        val fs = files().apply { files.remove(target) }
        fs.beforeRename = { _, _ -> throw VfsException.Io("Invalid name") }

        val failure = runCatching {
            FileReplacement.commit(fs, temp, target, overwrite = false, discardIfNew = true)
        }.exceptionOrNull()

        assertThat(failure!!.message).contains("Invalid name")
        assertThat(failure.message).doesNotContain(temp.name)
        assertThat(fs.files).isEmpty()
    }

    @Test
    fun failedCommitOfANewFileKeepsContentThatMayBeTheOnlyCopy(): Unit = runBlocking {
        val fs = files().apply { files.remove(target) }
        fs.beforeRename = { _, _ -> throw VfsException.Io("Invalid name") }

        val failure = failedCommit(fs)

        assertThat(fs.files).containsExactly(temp, "new")
        assertThat(failure.message).contains(temp.toString())
    }

    @Test
    fun refusedCommitDiscardsOnlyTheStagingFile(): Unit = runBlocking {
        val fs = files()

        val failure = runCatching {
            FileReplacement.commit(fs, temp, target, overwrite = false, discardIfNew = true)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(VfsException.AlreadyExists::class.java)
        assertThat(fs.files).containsExactly(target, "old")
    }

    @Test
    fun failureToStageOriginalPreservesBothFiles(): Unit = runBlocking {
        val fs = files()
        fs.beforeRename = { from, _ -> if (from == target) throw VfsException.Io("Backup refused") }

        val failure = failedCommit(fs)

        assertThat(fs.files).containsExactly(target, "old", temp, "new")
        assertThat(failure.message).contains(temp.toString())
    }

    @Test
    fun failedCommitRestoresOriginalAndPreservesNewContent(): Unit = runBlocking {
        val fs = files()
        fs.beforeRename = { from, _ -> if (from == temp) throw VfsException.Io("Commit refused") }

        failedCommit(fs)

        assertThat(fs.files).containsExactly(target, "old", temp, "new")
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun failedRollbackKeepsBothRecoveryFilesAndNamesThem(): Unit = runBlocking {
        val fs = files()
        fs.beforeRename = { from, _ -> if (from != target) throw VfsException.Io("Rename refused") }

        val failure = failedCommit(fs)

        assertThat(fs.files[temp]).isEqualTo("new")
        val backup = fs.files.entries.single { it.value == "old" }.key
        assertThat(backup).isNotEqualTo(target)
        assertThat(failure.message).contains(backup.toString())
        assertThat(failure.message).contains(temp.toString())
        assertThat(failure.message).contains("Rollback failed: Rename refused")
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun lostBackupRenameResponseStillRestoresOriginal(): Unit = runBlocking {
        val fs = files()
        fs.afterRename = { from, _ -> if (from == target) throw VfsException.Io("Response lost") }

        failedCommit(fs)

        assertThat(fs.files).containsExactly(target, "old", temp, "new")
    }

    @Test
    fun lostCommitResponseDoesNotOverwriteNewContentDuringRollback(): Unit = runBlocking {
        val fs = files()
        fs.afterRename = { from, _ -> if (from == temp) throw VfsException.Io("Response lost") }

        val failure = failedCommit(fs)

        assertThat(fs.files[target]).isEqualTo("new")
        val backup = fs.files.entries.single { it.value == "old" }.key
        assertThat(failure.message).contains(backup.toString())
        assertThat(fs.deleted).isEmpty()
    }

    @Test
    fun backupCleanupFailurePreservesNewTargetAndOldBackup(): Unit = runBlocking {
        val fs = files()
        fs.beforeDelete = { throw VfsException.Io("Delete refused") }

        val failure = failedCommit(fs)

        assertThat(fs.files[target]).isEqualTo("new")
        val backup = fs.files.entries.single { it.value == "old" }.key
        assertThat(failure.message).contains(backup.toString())
    }

    @Test
    fun cancellingWaitingCommitDiscardsOnlyItsOwnTemp(): Unit = runBlocking {
        val fs = files()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fs.beforeRename = { from, _ ->
            if (from == target) {
                entered.complete(Unit)
                release.await()
            }
        }
        val otherTarget = target.sibling("other.txt")
        val otherTemp = target.sibling("other.tmp")
        fs.files[otherTarget] = "other old"
        fs.files[otherTemp] = "other new"
        val holder = async { FileReplacement.commit(fs, temp, target, overwrite = true) }
        try {
            withTimeout(5000) { entered.await() }
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                FileReplacement.commit(fs, otherTemp, otherTarget, overwrite = true)
            }
            pending.cancelAndJoin()

            assertThat(fs.files).containsExactly(target, "old", temp, "new", otherTarget, "other old")
            assertThat(holder.isCompleted).isFalse()
        } finally {
            release.complete(Unit)
        }
        withTimeout(5000) { holder.await() }
        assertThat(fs.files[target]).isEqualTo("new")
    }

    @Test
    fun stagingNamesAreUniqueSiblings() {
        val first = FileReplacement.temporarySibling(target, ".part")
        val second = FileReplacement.temporarySibling(target, ".part")

        assertThat(first.parent).isEqualTo(target.parent)
        assertThat(first.name).startsWith(".")
        assertThat(first.name).endsWith(".part")
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun sharedWriteValidatesAndCommitsWithoutExposingPartialContent(): Unit = runBlocking {
        val fs = MemoryFileSystem().apply { files[target] = "old" }
        FileReplacement.write(fs, target, overwrite = true, expectedSize = 3) { output ->
            output.write("new".toByteArray())
            output.close()
            assertThat(fs.files[target]).isEqualTo("old")
        }
        assertThat(fs.files).containsExactly(target, "new")
    }

    @Test
    fun sharedWriteCleansPartialFailedOrShortWrites(): Unit = runBlocking {
        for (fail in listOf(false, true)) {
            val fs = MemoryFileSystem().apply { files[target] = "old" }
            val failure = runCatching {
                FileReplacement.write(fs, target, overwrite = true, expectedSize = 10) { output ->
                    output.write("part".toByteArray())
                    if (fail) throw IOException("disconnected")
                }
            }.exceptionOrNull()
            assertThat(failure).isNotNull()
            assertThat(fs.files).containsExactly(target, "old")
        }
    }

    @Test
    fun sharedWriteRejectsIncorrectStoredSize(): Unit = runBlocking {
        val base = MemoryFileSystem().apply { files[target] = "old" }
        val fs = object : FileSystem by base {
            override suspend fun stat(path: VfsPath): FileEntry? = base.stat(path)?.let {
                if (path.name.endsWith(".fe-part")) it.copy(size = 1) else it
            }
        }
        val failure = runCatching { FileReplacement.write(fs, target, overwrite = true) { it.write("new".toByteArray()) } }.exceptionOrNull()
        assertThat(failure).isInstanceOf(VfsException.Io::class.java)
        assertThat(base.files).containsExactly(target, "old")
    }

    @Test
    fun sharedWriteChecksConflictsBeforeTakingOwnershipOfCompletedContent(): Unit = runBlocking {
        val fs = MemoryFileSystem().apply { files[target] = "old" }
        val failure = runCatching {
            FileReplacement.write(fs, target, overwrite = true, beforeCommit = { throw IOException("conflict") }) {
                it.write("new".toByteArray())
            }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(fs.files).containsExactly(target, "old")
    }

    @Test
    fun aReplacementGetsTheOldFilesPermissionsBeforeItTakesItsPlace(): Unit = runBlocking {
        val base = MemoryFileSystem().apply { files[target] = "old" }
        val copied = mutableListOf<Pair<VfsPath, String?>>()
        var refuse = false
        val fs = object : FileSystem by base {
            override suspend fun copyPermissions(from: VfsPath, to: VfsPath) {
                // The new content is complete and the old file still there.
                copied += from to base.files[to]
                if (refuse) throw VfsException.AccessDenied(to)
            }
        }
        FileReplacement.write(fs, target, overwrite = true) { it.write("new".toByteArray()) }
        assertThat(copied).containsExactly(target to "new")

        // A new file has nothing to take over, and a refusal doesn't lose the save.
        FileReplacement.write(fs, target.sibling("fresh"), overwrite = true) { it.write("x".toByteArray()) }
        assertThat(copied).hasSize(1)
        refuse = true
        FileReplacement.write(fs, target, overwrite = true) { it.write("newer".toByteArray()) }
        assertThat(base.files[target]).isEqualTo("newer")
    }

    @Test
    fun aSlowCheckBeforeTheCommitDoesNotHoldUpOtherReplacements(): Unit = runBlocking {
        val fs = MemoryFileSystem().apply { files[target] = "old" }
        val other = target.sibling("other.txt")
        withTimeout(5000) {
            FileReplacement.write(fs, target, overwrite = true, beforeCommit = {
                FileReplacement.write(fs, other, overwrite = true) { it.write("meanwhile".toByteArray()) }
            }) { it.write("new".toByteArray()) }
        }
        assertThat(fs.files).containsExactly(target, "new", other, "meanwhile")
    }

    @Test
    fun sharedWriteKeepsCompletedContentWhenTheCommitFails(): Unit = runBlocking {
        val fs = MemoryFileSystem().apply { files[target] = "old" }
        fs.beforeRename = { from, to ->
            if (from.name.endsWith(".fe-part") && to == target) throw VfsException.Io("rename refused")
        }
        val failure = runCatching { FileReplacement.write(fs, target, overwrite = true) { it.write("new".toByteArray()) } }.exceptionOrNull()
        assertThat(failure).isInstanceOf(VfsException.Io::class.java)
        assertThat(fs.files[target]).isEqualTo("old")
        assertThat(fs.files.values).containsExactly("old", "new")
    }

    @Test
    fun sharedWriteDiscardsDeferredOutputEvenIfTheEncoderClosedThenFailed(): Unit = runBlocking {
        for (fail in listOf(false, true)) {
            val base = MemoryFileSystem().apply { files[target] = "old" }
            val fs = deferred(base)
            val failure = runCatching {
                FileReplacement.write(fs, target, overwrite = true, expectedSize = if (fail) 3 else 10) { output ->
                    output.write("new".toByteArray())
                    output.close()
                    assertThat(base.files[target]).isEqualTo("old")
                    if (fail) throw IOException("encoder failed after close")
                }
            }.exceptionOrNull()
            assertThat(failure).isNotNull()
            assertThat(base.files).containsExactly(target, "old")
        }
    }

    @Test
    fun sharedWriteTrustsAContentProvidersWriteOverItsReportedSize(): Unit = runBlocking {
        val uri = VfsPath.parse("content://media/external/file/1")
        val written = ByteArrayOutputStream()
        val fs = object : FileSystem by MemoryFileSystem() {
            // Still the size from before the write.
            override suspend fun stat(path: VfsPath) = FileEntry(path, isDirectory = false, size = 3)
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = written
        }
        FileReplacement.write(fs, uri, overwrite = true, expectedSize = 8) { it.write("new text".toByteArray()) }
        assertThat(written.toString()).isEqualTo("new text")
    }

    @Test
    fun sharedWritePublishesDeferredOutputOnlyAfterValidation(): Unit = runBlocking {
        val base = MemoryFileSystem().apply { files[target] = "old" }
        FileReplacement.write(deferred(base), target, overwrite = true, beforeCommit = {
            assertThat(base.files[target]).isEqualTo("old")
        }) { output -> output.write("new".toByteArray()); output.close() }
        assertThat(base.files).containsExactly(target, "new")
    }

    @Test
    fun sharedWriteCancellationRemovesOnlyItsStagingFile(): Unit = runBlocking {
        val fs = MemoryFileSystem().apply { files[target] = "old" }
        val started = CompletableDeferred<Unit>()
        val task = async {
            FileReplacement.write(fs, target, overwrite = true) { output ->
                output.write("partial".toByteArray())
                started.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        withTimeout(5000) { started.await() }
        task.cancelAndJoin()
        assertThat(fs.files).containsExactly(target, "old")
    }

    private fun deferred(base: MemoryFileSystem): FileSystem = object : FileSystem by base {
        override val capabilities = setOf(Capability.WRITE_ON_CLOSE)
        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = object : ByteArrayOutputStream(), DiscardableStream {
            private var discarded = false
            private var closed = false
            override fun discard() { discarded = true }
            override fun close() {
                if (closed) return
                closed = true
                if (!discarded) base.files[path] = toString(Charsets.UTF_8)
            }
        }
    }

    private fun files() = MemoryFileSystem().apply { files[target] = "old"; files[temp] = "new" }

    private suspend fun failedCommit(fs: MemoryFileSystem): VfsException.Io {
        val failure = runCatching { FileReplacement.commit(fs, temp, target, overwrite = true) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(VfsException.Io::class.java)
        return failure as VfsException.Io
    }

    private class MemoryFileSystem : FileSystem {
        override val capabilities = emptySet<Capability>()
        val files = ConcurrentHashMap<VfsPath, String>()
        val deleted = CopyOnWriteArrayList<VfsPath>()
        var beforeRename: suspend (VfsPath, VfsPath) -> Unit = { _, _ -> }
        var afterRename: suspend (VfsPath, VfsPath) -> Unit = { _, _ -> }
        var beforeDelete: (VfsPath) -> Unit = {}

        override suspend fun stat(path: VfsPath): FileEntry? = files[path]?.let { FileEntry(path, false, it.length.toLong()) }
        override suspend fun list(dir: VfsPath): List<FileEntry> = files.keys.filter { it.parent == dir }.mapNotNull { stat(it) }
        override suspend fun createDirectory(path: VfsPath): Unit = throw VfsException.Unsupported("test directories")
        override suspend fun createFile(path: VfsPath) {
            if (files.putIfAbsent(path, "") != null) throw VfsException.AlreadyExists(path)
        }
        override suspend fun rename(path: VfsPath, newName: String): VfsPath {
            val destination = path.sibling(newName)
            beforeRename(path, destination)
            val content = files[path] ?: throw VfsException.NotFound(path)
            if (files.putIfAbsent(destination, content) != null) throw VfsException.AlreadyExists(destination)
            files.remove(path)
            afterRename(path, destination)
            return destination
        }
        override suspend fun delete(path: VfsPath) {
            beforeDelete(path)
            if (files.remove(path) == null) throw VfsException.NotFound(path)
            deleted += path
        }
        override suspend fun openRead(path: VfsPath, offset: Long): InputStream =
            (files[path] ?: throw VfsException.NotFound(path)).toByteArray().inputStream().apply { skip(offset) }
        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                files[path] = (if (append) files[path].orEmpty() else "") + toString(Charsets.UTF_8)
            }
        }
    }
}
