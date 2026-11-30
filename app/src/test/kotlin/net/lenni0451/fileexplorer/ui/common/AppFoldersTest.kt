package net.lenni0451.fileexplorer.ui.common

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Test

class AppFoldersTest {
    private fun pkg(path: String) = appFolderPackage(VfsPath.local(path))

    @Test
    fun appFoldersNameTheirPackage() {
        assertThat(pkg("/storage/emulated/0/Android/data/com.android.chrome")).isEqualTo("com.android.chrome")
        assertThat(pkg("/storage/emulated/0/Android/obb/com.example.game")).isEqualTo("com.example.game")
        assertThat(pkg("/storage/emulated/0/Android/media/org.telegram.messenger")).isEqualTo("org.telegram.messenger")
        assertThat(pkg("/storage/1234-ABCD/Android/data/com.example")).isEqualTo("com.example")
        assertThat(pkg("/data/data/com.example")).isEqualTo("com.example")
        assertThat(pkg("/data/user/0/com.example")).isEqualTo("com.example")
        assertThat(pkg("/data/user_de/10/com.example")).isEqualTo("com.example")
    }

    @Test
    fun otherFoldersAreNot() {
        assertThat(pkg("/storage/emulated/0/Android/data")).isNull()
        assertThat(pkg("/storage/emulated/0/Android/data/com.example/files")).isNull()
        assertThat(pkg("/storage/emulated/0/Download/com.example")).isNull()
        assertThat(pkg("/storage/emulated/0/Android/data/.nomedia")).isNull()
        assertThat(pkg("/storage/emulated/0/Android/data/notapackage")).isNull()
        assertThat(pkg("/data/data")).isNull()
        assertThat(pkg("/data/user/0")).isNull()
        assertThat(pkg("/data/app/com.example")).isNull()
        assertThat(appFolderPackage(VfsPath.of("smb", "1", "/Android/data/com.example"))).isNull()
    }
}
