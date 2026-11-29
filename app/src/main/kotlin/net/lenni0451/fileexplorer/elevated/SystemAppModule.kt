package net.lenni0451.fileexplorer.elevated

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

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

    /** Next to the modules folder: on the same file system for renaming, but not loaded by Magisk. */
    private const val WORK = "fe-module-work"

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
    @Synchronized
    fun hide(modules: File, packageName: String, label: String, apkPath: String): File {
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        val folder = requireNotNull(hiddenFolder(apkPath)) { "Not an app that can be removed: $apkPath" }
        val id = HIDDEN + packageName
        return stage(modules, id) { staging ->
            val replaced = File(staging, folder)
            if (!replaced.mkdirs()) throw IOException("Could not create ${replaced.path}")
            File(replaced, ".replace").writeText("")
            File(staging, "module.prop").writeText(
                "id=$id\nname=Removed: ${propValue(label)}\nversion=1\nversionCode=1\nauthor=File Explorer\n" +
                    "description=Removes $packageName from the system. Remove this module to bring it back.\n",
            )
        }
    }

    /** The apps hidden by [hide], as package name and label. */
    @Synchronized
    fun hidden(modules: File): List<Pair<String, String>> = modules.listFiles().orEmpty()
        .filter { it.name.startsWith(HIDDEN) && it.isDirectory }
        .map { module ->
            val label = runCatching {
                File(module, "module.prop").readLines().first { it.startsWith("name=") }.substringAfter("Removed: ")
            }.getOrDefault("")
            module.name.removePrefix(HIDDEN) to label
        }

    @Synchronized
    fun unhide(modules: File, packageName: String) {
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        if (!File(modules, HIDDEN + packageName).deleteRecursively()) throw IOException("Could not remove the module")
    }

    /**
     * Writes the module into [modules], replacing an earlier one for the same app; [apks] is the base APK first.
     * [label] names the module in Magisk's list.
     */
    @Synchronized
    fun write(modules: File, packageName: String, label: String, apks: List<InputStream>): File {
        // The name becomes folder names.
        require(PACKAGE.matches(packageName)) { "Not a package name: $packageName" }
        require(apks.isNotEmpty())
        val id = id(packageName)
        return stage(modules, id) { staging ->
            val app = File(staging, "system/app/$packageName")
            if (!app.mkdirs()) throw IOException("Could not create ${app.path}")
            apks.forEachIndexed { index, input ->
                File(app, if (index == 0) "base.apk" else "split_$index.apk").outputStream().use { input.copyTo(it) }
            }
            File(staging, "module.prop").writeText(
                "id=$id\nname=System app: ${propValue(label.ifBlank { packageName })}\nversion=1\nversionCode=1\nauthor=File Explorer\n" +
                    "description=Makes $packageName a system app. Remove this module to undo.\n",
            )
        }
    }

    /** module.prop holds one value per line. */
    private fun propValue(text: String) = text.replace('\n', ' ').replace('\r', ' ')

    /**
     * Builds off to the side; only a complete, readable module may replace the current one. Magisk loads every
     * folder in [modules], hidden ones too, so unfinished and left-over copies are kept outside of it.
     */
    private fun stage(modules: File, id: String, build: (File) -> Unit): File {
        val work = File(modules.absoluteFile.parentFile, WORK)
        val staging = File(work, "${UUID.randomUUID()}.tmp")
        var complete = false
        try {
            build(staging)
            staging.walk().forEach {
                if (!it.setReadable(true, false) || (it.isDirectory && !it.setExecutable(true, false))) {
                    throw IOException("Could not set permissions on ${it.path}")
                }
            }
            complete = true
            return commit(staging, File(modules, id))
        } finally {
            // Once commit starts, keep completed recovery content if it cannot be installed.
            if (!complete) staging.deleteRecursively()
            // Only succeeds once nothing is left to recover.
            work.delete()
        }
    }

    /** Commits a prepared module, restoring the previous one if the final rename fails. */
    internal fun commit(staging: File, target: File, rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) }): File {
        require(staging != target)
        val backup = File(staging.parentFile, "${UUID.randomUUID()}.backup")
        if (target.exists() && !rename(target, backup)) {
            throw IOException("Could not preserve ${target.path}. Completed module remains at ${staging.path}")
        }
        try {
            if (!rename(staging, target)) throw IOException("Could not install ${target.path}")
        } catch (e: Exception) {
            val rollback = runCatching {
                if (backup.exists() && !target.exists() && !rename(backup, target)) {
                    throw IOException("Could not restore ${target.path}")
                }
            }.exceptionOrNull()
            throw IOException("Module replacement failed. Recovery paths: $target, $staging, $backup", e).also {
                rollback?.let(it::addSuppressed)
            }
        }
        if (backup.exists() && !backup.deleteRecursively()) {
            throw IOException("Installed ${target.path}, but previous module remains at ${backup.path}")
        }
        return target
    }
}
