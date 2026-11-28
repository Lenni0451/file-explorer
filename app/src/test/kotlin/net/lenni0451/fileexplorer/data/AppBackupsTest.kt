package net.lenni0451.fileexplorer.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AppBackupsTest {
    private fun app(label: String, version: String?) = AppInfo(
        packageName = "com.example.app", label = label, versionName = version, versionCode = 1, system = false,
        updatedSystem = false, enabled = true, installed = 0, updated = 0, apks = listOf("/data/app/base.apk"),
        apkBytes = 0, minSdk = 26, targetSdk = 36,
    )

    @Test
    fun nameAndVersion() {
        assertThat(AppBackups.fileName(app("Chrome", "158.0.1"), "apk")).isEqualTo("Chrome 158.0.1.apk")
    }

    @Test
    fun withoutVersion() {
        assertThat(AppBackups.fileName(app("Tool", null), "apks")).isEqualTo("Tool.apks")
    }

    @Test
    fun forbiddenCharactersReplaced() {
        assertThat(AppBackups.fileName(app("A/B: C?", "1.0 \"beta\""), "apk")).isEqualTo("A_B_ C_ 1.0 _beta_.apk")
    }

    @Test
    fun emptyLabelFallsBackToPackage() {
        assertThat(AppBackups.fileName(app(" ", null), "apk")).isEqualTo("com.example.app.apk")
    }
}
