package net.lenni0451.fileexplorer.server

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import org.junit.Test

class ServerAccessTest {
    private val root = VfsPath.local("/storage/emulated/0")
    private fun access(showHidden: Boolean = false, credentials: Credentials? = null) =
        ServerAccess(VfsRegistry(emptyList()), root, readOnly = false, showHidden = showHidden, credentials = credentials)

    @Test
    fun pathsNeverLeaveTheRoot() {
        val a = access()
        assertThat(a.resolve("/../../etc/passwd")).isEqualTo(root.child("etc").child("passwd"))
        assertThat(a.resolve("Music/../Movies/./x.mp4")).isEqualTo(root.child("Movies").child("x.mp4"))
        assertThat(a.resolve("..", base = listOf("Music"))).isEqualTo(root)
        assertThat(a.resolve("b", base = listOf("a"))).isEqualTo(root.child("a").child("b"))
        assertThat(a.resolve("/b", base = listOf("a"))).isEqualTo(root.child("b"))
        assertThat(a.clientPath(root.child("a").child("b"))).isEqualTo("/a/b")
        assertThat(a.clientPath(root)).isEqualTo("/")
    }

    @Test
    fun hiddenNamesAreUnreachableUnlessShown() {
        assertThat(access().resolve("/.ssh/key")).isNull()
        assertThat(access(showHidden = true).resolve("/.ssh/key")).isEqualTo(root.child(".ssh").child("key"))
        assertThat(access().isValidChildName(".x")).isFalse()
        assertThat(access().isValidChildName("a\u0000")).isFalse()
        assertThat(access().resolve("/..\\outside")).isNull()
        assertThat(access().isValidChildName("..\\outside")).isFalse()
    }

    @Test
    fun login() {
        assertThat(access().checkLogin(null, null)).isTrue()
        val a = access(credentials = Credentials("user", "pw"))
        assertThat(a.checkLogin("user", "pw")).isTrue()
        assertThat(a.checkLogin("user", "pW")).isFalse()
        assertThat(a.checkLogin("other", "pw")).isFalse()
        assertThat(a.checkLogin(null, null)).isFalse()
    }
}
