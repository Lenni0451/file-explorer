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
