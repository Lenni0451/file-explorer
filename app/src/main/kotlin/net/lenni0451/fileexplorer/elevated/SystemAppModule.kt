package net.lenni0451.fileexplorer.elevated

import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * A Magisk module that adds one app to `/system/app`. The system partition itself can't be written on current
 * Android; Magisk lays the module's files over it at the next start, and removing the module undoes it.
 *
 * Deliberately not `priv-app`: a privileged app with a permission that isn't allow-listed keeps Android from
 * booting.
 */
internal object SystemAppModule {
    private val PACKAGE = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+""")

    fun id(packageName: String) = "fe_system_$packageName"

    private const val HIDDEN = "fe_removed_"

    /** `/system/app/Name/Name.apk` and the like: an app with a folder of its own, on a partition Magisk can overlay. */
    private val SYSTEM_APK = Regex("""/(system(?:/product|/system_ext|/vendor)?|product|system_ext|vendor)/(app|priv-app)/([^/]+)/[^/]+\.apk""")

    /** Where the module has to mirror the folder of [apkPath], or null if that app can't be hidden. */
    fun hiddenFolder(apkPath: String): String? {
        val (partition, kind, name) = SYSTEM_APK.matchEntire(apkPath)?.destructured ?: return null
        if (name == "." || name == "..") return null
        // Magisk expects the other partitions below "system".
        val root = if (partition.startsWith("system/") || partition == "system") partition else "system/$partition"
        return "$root/$kind/$name"
    }

    /**
     * Writes a module that makes the system app at [apkPath] disappear: Magisk replaces its folder with the
     * module's empty one. The APK itself stays on the (read-only) partition, so removing the module undoes it.
     */
    fun hide(modules: File, packageName: String, label: String, apkPath: String): File {
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        val folder = requireNotNull(hiddenFolder(apkPath)) { "Not an app that can be removed: $apkPath" }
        val module = File(modules, HIDDEN + packageName)
        module.deleteRecursively()
        val replaced = File(module, folder)
        if (!replaced.mkdirs()) throw IOException("Could not create ${replaced.path}")
        File(replaced, ".replace").createNewFile()
        val name = label.replace('\n', ' ').replace('\r', ' ')
        File(module, "module.prop").writeText(
            "id=${module.name}\nname=Removed: $name\nversion=1\nversionCode=1\nauthor=File Explorer\n" +
                "description=Removes $packageName from the system. Remove this module to bring it back.\n",
        )
        module.walk().forEach {
            it.setReadable(true, false)
            if (it.isDirectory) it.setExecutable(true, false)
        }
        return module
    }

    /** The apps hidden by [hide], as package name and label. */
    fun hidden(modules: File): List<Pair<String, String>> = modules.listFiles().orEmpty()
        .filter { it.name.startsWith(HIDDEN) && it.isDirectory }
        .map { module ->
            val label = runCatching {
                File(module, "module.prop").readLines().first { it.startsWith("name=") }.substringAfter("Removed: ")
            }.getOrDefault("")
            module.name.removePrefix(HIDDEN) to label
        }

    fun unhide(modules: File, packageName: String) {
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        if (!File(modules, HIDDEN + packageName).deleteRecursively()) throw IOException("Could not remove the module")
    }

    /** Writes the module into [modules], replacing an earlier one for the same app; [apks] is the base APK first. */
    fun write(modules: File, packageName: String, apks: List<InputStream>): File {
        // The name becomes folder names.
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        require(apks.isNotEmpty())
        val id = id(packageName)
        val staging = File(modules, ".$id.tmp")
        staging.deleteRecursively()
        try {
            val app = File(staging, "system/app/$packageName")
            if (!app.mkdirs()) throw IOException("Could not create ${app.path}")
            apks.forEachIndexed { index, input ->
                File(app, if (index == 0) "base.apk" else "split_$index.apk").outputStream().use { input.copyTo(it) }
            }
            File(staging, "module.prop").writeText(
                "id=$id\nname=System app: $packageName\nversion=1\nversionCode=1\nauthor=File Explorer\n" +
                    "description=Makes $packageName a system app. Remove this module to undo.\n",
            )
            // The package manager has to be able to read it.
            staging.walk().forEach {
                it.setReadable(true, false)
                if (it.isDirectory) it.setExecutable(true, false)
            }
            val target = File(modules, id)
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("Could not create ${target.path}")
            return target
        } finally {
            staging.deleteRecursively()
        }
    }
}
