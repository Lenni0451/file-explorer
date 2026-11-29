package net.lenni0451.fileexplorer.elevated

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SystemAppModuleTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun putsTheAppIntoSystemApp() {
        val modules = tmp.newFolder("modules")
        SystemAppModule.write(modules, "com.example.app", "Example", listOf("old".byteInputStream()))

        val module = SystemAppModule.write(modules, "com.example.app", "Example\nApp", listOf("base".byteInputStream(), "split".byteInputStream()))

        assertThat(module).isEqualTo(File(modules, "fe_system_com.example.app"))
        assertThat(File(module, "system/app/com.example.app").list()!!.sorted()).containsExactly("base.apk", "split_1.apk")
        assertThat(File(module, "system/app/com.example.app/base.apk").readText()).isEqualTo("base")
        // Magisk lists the module under the app's name; a line break would end the value early.
        assertThat(File(module, "module.prop").readText()).contains("id=fe_system_com.example.app\nname=System app: Example App\n")
        assertThat(modules.list()).asList().containsExactly("fe_system_com.example.app")
    }

    @Test
    fun hidingASystemAppReplacesItsFolderAndCanBeUndone() {
        val modules = tmp.newFolder("modules")

        SystemAppModule.hide(modules, "com.example.bloat", "Bloat", "/product/priv-app/Bloat/Bloat.apk")

        assertThat(File(modules, "fe_removed_com.example.bloat/system/product/priv-app/Bloat/.replace").exists()).isTrue()
        assertThat(SystemAppModule.hidden(modules)).containsExactly("com.example.bloat" to "Bloat")
        SystemAppModule.unhide(modules, "com.example.bloat")
        assertThat(modules.list()).isEmpty()
    }

    @Test
    fun onlyAppsWithAFolderOfTheirOwnCanBeHidden() {
        assertThat(SystemAppModule.hiddenFolder("/system/app/A/A.apk")).isEqualTo("system/app/A")
        assertThat(SystemAppModule.hiddenFolder("/system/system_ext/priv-app/B/B.apk")).isEqualTo("system/system_ext/priv-app/B")
        assertThat(SystemAppModule.hiddenFolder("/vendor/app/C/C.apk")).isEqualTo("system/vendor/app/C")
        for (path in listOf("/system/framework/framework-res.apk", "/system/app/A.apk", "/data/app/x/base.apk", "/apex/x/app/A/A.apk", "/system/app/../a.apk")) {
            assertThat(SystemAppModule.hiddenFolder(path)).isNull()
        }
    }

    @Test
    fun onlyPackageNamesBecomeFolders() {
        val modules = tmp.newFolder("modules")
        for (name in listOf("../escape", "com.example/../..", "noDot", "")) {
            assertThrows(IllegalArgumentException::class.java) { SystemAppModule.write(modules, name, "Example", listOf("x".byteInputStream())) }
        }
        assertThat(modules.list()).isEmpty()
    }
}
