package net.lenni0451.fileexplorer.vfs

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test

class CaseRenameTest {
    /** A folder on a server that ignores case: names that differ only in case are the same file. */
    private class Server(vararg names: String) {
        val names = names.toMutableList()
        var moves = 0
        var failOn = emptySet<Int>()

        fun list(dir: VfsPath) = names.map { FileEntry(dir.child(it), isDirectory = false) }

        fun move(source: VfsPath, target: VfsPath) {
            if (++moves in failOn) throw VfsException.Io("disconnected")
            if (names.any { it.equals(target.name, ignoreCase = true) }) throw VfsException.AlreadyExists(target)
            check(names.remove(source.name))
            names += target.name
        }
    }

    private val file = VfsPath.parse("smb://1/share/a.txt")

    private fun rename(server: Server, newName: String) =
        runBlocking { renameAllowingCaseChange(file, newName, server::list, server::move) }

    @Test
    fun changesOnlyTheCaseThroughATemporaryName() {
        val server = Server("a.txt")
        assertThat(rename(server, "A.txt").name).isEqualTo("A.txt")
        assertThat(server.names).containsExactly("A.txt")
        assertThat(server.moves).isEqualTo(2)
    }

    @Test
    fun otherRenamesTakeOneStep() {
        val server = Server("a.txt", "b.txt")
        assertThat(runCatching { rename(server, "b.txt") }.exceptionOrNull()).isInstanceOf(VfsException.AlreadyExists::class.java)
        rename(server, "c.txt")
        assertThat(server.names).containsExactly("b.txt", "c.txt")
        assertThat(server.moves).isEqualTo(2)
    }

    @Test
    fun aSeparateFileWithThatSpellingIsNotTouched() {
        val server = Server("a.txt", "A.txt")
        assertThat(runCatching { rename(server, "A.txt") }.exceptionOrNull()).isInstanceOf(VfsException.AlreadyExists::class.java)
        assertThat(server.names).containsExactly("a.txt", "A.txt")
    }

    @Test
    fun aFailedSecondStepPutsTheOldNameBack() {
        val server = Server("a.txt").apply { failOn = setOf(2) }
        assertThat(runCatching { rename(server, "A.txt") }.exceptionOrNull()).isInstanceOf(VfsException.Io::class.java)
        assertThat(server.names).containsExactly("a.txt")
    }

    @Test
    fun aFailedRollbackSaysWhereTheFileIs() {
        val server = Server("a.txt").apply { failOn = setOf(2, 3) }
        val error = runCatching { rename(server, "A.txt") }.exceptionOrNull()
        assertThat(error).hasMessageThat().contains(server.names.single())
    }
}
