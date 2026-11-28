package net.lenni0451.fileexplorer.data

import kotlin.math.abs

/**
 * Which APKs of a `.apks` bundle belong on this device. Bundles saved from a phone (this app, SAI) hold what was
 * installed there; ones made from an app bundle hold splits for several processors and screens to choose from.
 */
object ApkBundle {
    sealed interface Selection {
        /** The APKs to install, as entry names, the base APK first. */
        data class Apks(val names: List<String>) : Selection

        /** Made for several Android versions at once: choosing needs the bundle's table of contents. */
        data object SeveralVariants : Selection

        /** Its native code is only for other processors. */
        data object WrongProcessor : Selection
        data object NoApks : Selection
    }

    private val ABIS = setOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64", "riscv64")
    private val DENSITIES = mapOf("ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240, "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640)

    /** As Android names installed splits: `split_config.xxhdpi`, `split_maps.config.arm64_v8a`. */
    private val INSTALLED_SPLIT = Regex("""(?:split_)?(?:(.+)\.)?config\.([A-Za-z0-9_]+)""")

    /** As bundletool names them: `base-xxhdpi`, `maps-arm64_v8a`. */
    private val BUNDLE_SPLIT = Regex("""([A-Za-z0-9_]+)-([A-Za-z0-9_]+)""")

    private class Split(val name: String, val module: String, val qualifier: String?)

    /** [abis] are the device's processor architectures, best first; [densityDpi] its screen's. */
    fun select(entries: List<String>, abis: List<String>, densityDpi: Int): Selection {
        val apks = entries.filter { it.endsWith(".apk", ignoreCase = true) && !it.startsWith("__MACOSX/") }
        val fromBundletool = apks.any { it.startsWith("splits/") }
        // bundletool also adds complete APKs for very old devices, next to the splits.
        val candidates = if (fromBundletool) apks.filter { it.startsWith("splits/") } else apks.filter { '/' !in it }
        if (candidates.isEmpty()) return Selection.NoApks
        if (fromBundletool && candidates.any { Regex(""".*_\d\.apk""").matches(it) }) return Selection.SeveralVariants

        val splits = candidates.map { entry ->
            val file = entry.substringAfterLast('/').dropLast(".apk".length)
            val installed = INSTALLED_SPLIT.matchEntire(file)
            val bundled = BUNDLE_SPLIT.matchEntire(file).takeIf { fromBundletool }
            when {
                installed != null -> Split(entry, installed.groupValues[1].ifEmpty { "base" }, installed.groupValues[2])
                bundled != null -> Split(entry, bundled.groupValues[1], bundled.groupValues[2].takeIf { it != "master" })
                else -> Split(entry, file, null)
            }
        }
        val supported = abis.map { it.replace('-', '_') }
        val dropped = mutableSetOf<String>()
        for ((_, module) in splits.groupBy { it.module }) {
            val native = module.filter { it.qualifier in ABIS }
            if (native.isNotEmpty()) {
                val best = supported.firstNotNullOfOrNull { abi -> native.firstOrNull { it.qualifier == abi } }
                    ?: return Selection.WrongProcessor
                native.filter { it !== best }.forEach { dropped += it.name }
            }
            val screens = module.filter { it.qualifier in DENSITIES }
            if (screens.size > 1) {
                // The smallest that is at least as sharp as the screen, else the sharpest there is.
                val best = screens.filter { DENSITIES.getValue(it.qualifier!!) >= densityDpi }
                    .minByOrNull { DENSITIES.getValue(it.qualifier!!) }
                    ?: screens.minBy { abs(DENSITIES.getValue(it.qualifier!!) - densityDpi) }
                screens.filter { it !== best }.forEach { dropped += it.name }
            }
            // Languages and features all stay: they only take up a little room.
        }
        val chosen = splits.filter { it.name !in dropped }
        val base = chosen.firstOrNull { it.qualifier == null && it.module == "base" }
            ?: chosen.firstOrNull { it.qualifier == null && !it.name.substringAfterLast('/').startsWith("split_") }
            ?: return Selection.NoApks
        return Selection.Apks(listOf(base.name) + chosen.filter { it !== base }.map { it.name })
    }
}
