package net.lenni0451.fileexplorer.elevated

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class ModuleReplacementTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedStagingKeepsPreviousModule() {
        val modules = tmp.newFolder()
        val old = SystemAppModule.write(modules, "com.example.app", "Example", listOf("old".byteInputStream()))
        val broken = object : InputStream() { override fun read(): Int = throw IOException("read failed") }
        assertThrows(IOException::class.java) { SystemAppModule.write(modules, "com.example.app", "Example", listOf(broken)) }
        assertThat(File(old, "system/app/com.example.app/base.apk").readText()).isEqualTo("old")
        assertThat(modules.list()!!.toList()).containsExactly(old.name)
    }

    @Test fun failedCommitRestoresPreviousModule() {
        val target = tmp.newFolder("target")
        File(target, "content").writeText("old")
        val staged = tmp.newFolder("staged")
        File(staged, "content").writeText("new")
        val error = assertThrows(IOException::class.java) {
            SystemAppModule.commit(staged, target) { from, to ->
                if (from == staged) false else from.renameTo(to)
            }
        }
        assertThat(File(target, "content").readText()).isEqualTo("old")
        assertThat(File(staged, "content").readText()).isEqualTo("new")
        assertThat(error.message).contains(staged.path)
        assertThat(tmp.root.list()!!.toList()).containsExactly("target", "staged")
    }

    @Test fun failedBackupDoesNotTouchPreviousModule() {
        val target = tmp.newFolder("target")
        File(target, "content").writeText("old")
        val staged = tmp.newFolder("staged")
        File(staged, "content").writeText("new")
        assertThrows(IOException::class.java) { SystemAppModule.commit(staged, target) { _, _ -> false } }
        assertThat(File(target, "content").readText()).isEqualTo("old")
        assertThat(File(staged, "content").readText()).isEqualTo("new")
    }

    @Test fun failedRollbackLeavesBothModulesForRecovery() {
        val target = tmp.newFolder("target")
        File(target, "content").writeText("old")
        val staged = tmp.newFolder("staged")
        File(staged, "content").writeText("new")
        val error = assertThrows(IOException::class.java) {
            SystemAppModule.commit(staged, target) { from, to -> from == target && from.renameTo(to) }
        }
        val backup = tmp.root.listFiles()!!.single { it.name.endsWith(".backup") }
        assertThat(File(backup, "content").readText()).isEqualTo("old")
        assertThat(File(staged, "content").readText()).isEqualTo("new")
        assertThat(error.suppressed).hasLength(1)
        assertThat(error.message).contains(backup.path)
    }

    @Test fun replacingHiddenModuleCommitsCompleteMetadata() {
        val modules = tmp.newFolder()
        val path = "/system/app/Bloat/Bloat.apk"
        SystemAppModule.hide(modules, "com.example.bloat", "Old", path)
        val target = SystemAppModule.hide(modules, "com.example.bloat", "New", path)
        assertThat(SystemAppModule.hidden(modules)).containsExactly("com.example.bloat" to "New")
        assertThat(File(target, "system/app/Bloat/.replace").exists()).isTrue()
        assertThat(modules.list()!!.toList()).containsExactly(target.name)
    }

    @Test fun unfinishedModulesAreNeverInTheFolderMagiskLoads() {
        val modules = File(tmp.root, "modules").apply { mkdirs() }
        var seen = emptyList<String>()
        val apk = object : InputStream() {
            override fun read(): Int {
                seen = modules.list()!!.toList()
                return -1
            }
        }
        val module = SystemAppModule.write(modules, "com.example.app", "Example", listOf(apk))
        assertThat(seen).isEmpty()
        assertThat(modules.list()!!.toList()).containsExactly(module.name)
        assertThat(tmp.root.list()!!.toList()).containsExactly("modules")
    }
}
