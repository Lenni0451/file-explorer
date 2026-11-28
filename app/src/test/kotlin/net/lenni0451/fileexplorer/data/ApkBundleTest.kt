package net.lenni0451.fileexplorer.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ApkBundleTest {
    private val phone = listOf("arm64-v8a", "armeabi-v7a")

    private fun select(vararg names: String, dpi: Int = 450) = ApkBundle.select(names.toList(), phone, dpi)

    @Test
    fun aBundleSavedFromAPhoneIsInstalledAsItIs() {
        val selection = select("split_config.arm64_v8a.apk", "base.apk", "split_config.de.apk", "split_config.en.apk", "split_config.xxhdpi.apk")
        assertThat((selection as ApkBundle.Selection.Apks).names).containsExactly(
            "base.apk", "split_config.arm64_v8a.apk", "split_config.de.apk", "split_config.en.apk", "split_config.xxhdpi.apk",
        ).inOrder()
    }

    @Test
    fun oneProcessorAndScreenAreChosenFromABundleForMany() {
        val selection = select(
            "toc.pb", "splits/base-master.apk", "splits/base-x86_64.apk", "splits/base-armeabi_v7a.apk", "splits/base-arm64_v8a.apk",
            "splits/base-hdpi.apk", "splits/base-xxhdpi.apk", "splits/base-xxxhdpi.apk", "splits/base-fr.apk",
            "splits/maps-master.apk", "standalones/standalone-arm64_v8a.apk",
        )
        assertThat((selection as ApkBundle.Selection.Apks).names).containsExactly(
            "splits/base-master.apk", "splits/base-arm64_v8a.apk", "splits/base-xxhdpi.apk", "splits/base-fr.apk", "splits/maps-master.apk",
        )
        assertThat(selection.names.first()).isEqualTo("splits/base-master.apk")
    }

    @Test
    fun featureModulesKeepTheirOwnSplits() {
        val selection = select("base.apk", "split_maps.apk", "split_maps.config.arm64_v8a.apk", "split_maps.config.x86.apk")
        assertThat((selection as ApkBundle.Selection.Apks).names).containsExactly("base.apk", "split_maps.apk", "split_maps.config.arm64_v8a.apk")
    }

    @Test
    fun whatCannotBeInstalledSaysWhy() {
        assertThat(select("base.apk", "split_config.x86_64.apk")).isEqualTo(ApkBundle.Selection.WrongProcessor)
        assertThat(select("splits/base-master.apk", "splits/base-master_2.apk")).isEqualTo(ApkBundle.Selection.SeveralVariants)
        assertThat(select("readme.txt")).isEqualTo(ApkBundle.Selection.NoApks)
        assertThat(select("split_config.de.apk")).isEqualTo(ApkBundle.Selection.NoApks)
    }
}
