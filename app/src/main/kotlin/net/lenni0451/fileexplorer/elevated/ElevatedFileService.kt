package net.lenni0451.fileexplorer.elevated

import java.io.InputStream
import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import androidx.annotation.Keep
import net.lenni0451.fileexplorer.vfs.local.renameEntry
import net.lenni0451.fileexplorer.vfs.local.sameRenameEntry
import java.nio.file.LinkOption
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.system.exitProcess

/**
 * Runs outside the app, in a process started by Shizuku (as the shell user) or libsu (as root), and does the
 * file work there. Only java.io and file descriptors: the process has no app context to speak of.
 */
@Keep
class ElevatedFileService() : IElevatedFileService.Stub() {
    /** Shizuku passes a context on newer versions. */
    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    override fun list(path: String): ParcelFileDescriptor {
        val dir = File(path)
        val children = dir.listFiles() ?: throw when {
            !dir.exists() -> fail("notfound", path)
            !dir.isDirectory -> fail("io", "Not a folder: $path")
            else -> fail("denied", path)
        }
        val (read, write) = ParcelFileDescriptor.createPipe()
        // Written while the app reads, so any number of entries fits.
        Thread {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                val data = DataOutputStream(out.buffered())
                runCatching {
                    for (child in children) ElevatedProtocol.writeEntry(data, child)
                    ElevatedProtocol.writeEnd(data)
                    data.flush()
                }
            }
        }.start()
        return read
    }

    override fun stat(path: String): ByteArray? {
        val file = File(path)
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) return null
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { ElevatedProtocol.writeEntry(it, file) }
        return bytes.toByteArray()
    }

    override fun readLink(path: String): String? =
        runCatching { Files.readSymbolicLink(File(path).toPath()).toString() }.getOrNull()

    override fun installApks(apks: Array<ParcelFileDescriptor>, sizes: LongArray, flags: Array<String>): String {
        val streams = apks.map { ParcelFileDescriptor.AutoCloseInputStream(it) }
        try {
            val allowed = setOf("-d", "-t", "-g", "--bypass-low-target-sdk-block")
            val created = pm(null, "install-create", "-r", *flags.filter { it in allowed }.toTypedArray())
            val session = Regex("""\[(\d+)]""").find(created)?.groupValues?.get(1) ?: return created
            streams.forEachIndexed { index, input ->
                val written = pm(input, "install-write", "-S", sizes[index].toString(), session, "$index.apk", "-")
                if (!written.startsWith("Success")) {
                    pm(null, "install-abandon", session)
                    return written
                }
            }
            val committed = pm(null, "install-commit", session)
            return if (committed.startsWith("Success")) "" else committed
        } catch (e: IOException) {
            return e.message ?: "Could not run pm"
        } finally {
            streams.forEach { runCatching { it.close() } }
        }
    }

    override fun uninstallForUser(packageName: String, user: Int): String =
        succeeded(pm(null, "uninstall", "-k", "--user", user.toString(), packageName))

    override fun restoreForUser(packageName: String, user: Int): String =
        succeeded(pm(null, "install-existing", "--user", user.toString(), packageName))

    /** Empty if pm reported success. */
    private fun succeeded(output: String): String =
        if (output.startsWith("Success") || output.contains("installed for user")) "" else output

    override fun installSystemApp(packageName: String, label: String, apks: Array<ParcelFileDescriptor>): String {
        val streams = apks.map { ParcelFileDescriptor.AutoCloseInputStream(it) }
        return try {
            magiskProblem()?.let { return it }
            val modules = File("/data/adb/modules").apply { mkdirs() }
            val module = SystemAppModule.write(modules, packageName, label, streams)
            ProcessBuilder("/system/bin/chcon", "-R", "u:object_r:system_file:s0", module.path).start().waitFor()
            ""
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            streams.forEach { runCatching { it.close() } }
        }
    }

    override fun removeFromSystem(packageName: String, label: String, apkPath: String): String = withModules { modules ->
        val module = SystemAppModule.hide(modules, packageName, label, apkPath)
        ProcessBuilder("/system/bin/chcon", "-R", "u:object_r:system_file:s0", module.path).start().waitFor()
    }

    override fun removedFromSystem(): Array<String> =
        SystemAppModule.hidden(File("/data/adb/modules")).map { (name, label) -> "$name\n$label" }.toTypedArray()

    override fun restoreToSystem(packageName: String): String = withModules { SystemAppModule.unhide(it, packageName) }

    /** Runs [change] on Magisk's modules; returns why it failed, or an empty string. */
    private fun withModules(change: (File) -> Unit): String = try {
        magiskProblem() ?: run {
            change(File("/data/adb/modules").apply { mkdirs() })
            ""
        }
    } catch (e: Exception) {
        e.message ?: e.javaClass.simpleName
    }

    /**
     * Why Magisk won't load a module, or null if it will. Magisk loads modules only with its binaries in
     * /data/adb/magisk (it logs "Magisk environment incomplete" otherwise); its app installs them in a setup
     * step after rooting, which may not have run yet.
     */
    private fun magiskProblem(): String? = when {
        File("/data/adb/magisk").isDirectory -> null
        File("/data/adb/magisk.db").isFile -> "Magisk isn't fully set up yet: open the Magisk app and let it finish its setup."
        else -> "This needs Magisk."
    }

    /** Runs the package manager's command line tool (no shell in between) and returns what it said. */
    private fun pm(input: InputStream?, vararg args: String): String {
        val process = ProcessBuilder("/system/bin/pm", *args).redirectErrorStream(true).start()
        process.outputStream.use { out -> input?.copyTo(out) }
        val output = process.inputStream.bufferedReader().readText().trim()
        process.waitFor()
        return output.ifEmpty { "pm ${args.first()} failed (${process.exitValue()})" }
    }

    override fun openRead(path: String): ParcelFileDescriptor {
        val file = File(path)
        if (!file.exists()) throw fail("notfound", path)
        return open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun openWrite(path: String, append: Boolean): ParcelFileDescriptor {
        val mode = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
            if (append) ParcelFileDescriptor.MODE_APPEND else ParcelFileDescriptor.MODE_TRUNCATE
        return open(File(path), mode)
    }

    override fun copyPermissions(from: String, to: String) {
        try {
            val old = Os.stat(from)
            // Root restores the owner; the shell user may not, and then keeps its own.
            runCatching { Os.chown(to, old.st_uid, old.st_gid) }
            // After the owner: changing that clears the set-id bits.
            Os.chmod(to, old.st_mode and 0xFFF)
        } catch (e: ErrnoException) {
            throw fail("io", "Could not set the permissions of $to: ${e.message}")
        }
    }

    override fun createDirectory(path: String) {
        val file = File(path)
        if (file.exists()) throw fail("exists", path)
        if (!file.mkdir()) throw fail(if (file.parentFile?.exists() == false) "notfound" else "denied", path)
    }

    override fun createFile(path: String) {
        val file = File(path)
        val created = try {
            file.createNewFile()
        } catch (e: IOException) {
            throw fail("denied", "$path: ${e.message}")
        }
        if (!created) throw fail("exists", path)
    }

    override fun delete(path: String) {
        val file = File(path)
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) throw fail("notfound", path)
        if (!deleteRecursively(file)) throw fail("denied", path)
    }

    override fun rename(from: String, to: String) {
        val source = File(from)
        val target = File(to)
        if (!source.exists()) throw fail("notfound", from)
        // Only an alias of this directory entry may already exist, never a distinct case-sensitive entry.
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS) && !sameRenameEntry(source, target)) throw fail("exists", to)
        if (renameEntry(source, target)) return
        // Android/data and Android/obb are mounts of their own: moving across them needs a copy.
        if (target.exists()) throw fail("io", "Could not move $from to $to")
        try {
            copyRecursively(source, target)
        } catch (e: IOException) {
            deleteRecursively(target)
            throw fail("io", "Could not move $from to $to: ${e.message}")
        }
        if (!deleteRecursively(source)) throw fail("io", "Moved $from to $to, but could not remove the original")
    }

    private fun copyRecursively(source: File, target: File) {
        if (source.isDirectory && !Files.isSymbolicLink(source.toPath())) {
            if (!target.mkdir()) throw IOException("Could not create ${target.path}")
            source.listFiles()?.forEach { copyRecursively(it, File(target, it.name)) }
                ?: throw IOException("Could not list ${source.path}")
        } else {
            Files.copy(source.toPath(), target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }
        target.setLastModified(source.lastModified())
    }

    // StorageManager's allocatable bytes would need an app context, which this process doesn't have.
    @android.annotation.SuppressLint("UsableSpace")
    override fun usableSpace(path: String): Long = File(path).usableSpace

    override fun destroy() {
        exitProcess(0)
    }

    private fun open(file: File, mode: Int): ParcelFileDescriptor = try {
        ParcelFileDescriptor.open(file, mode)
    } catch (e: IOException) {
        throw fail(if (file.exists() || file.parentFile?.exists() == true) "denied" else "notfound", "${file.path}: ${e.message}")
    }

    /** Doesn't follow symlinks into other folders, so deleting a link never deletes what it points to. */
    private fun deleteRecursively(file: File): Boolean {
        if (file.isDirectory && !Files.isSymbolicLink(file.toPath())) {
            file.listFiles()?.forEach { if (!deleteRecursively(it)) return false }
        }
        return file.delete()
    }

    private fun fail(code: String, detail: String) = IllegalStateException("$code:$detail")
}
