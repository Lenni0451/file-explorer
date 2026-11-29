package net.lenni0451.fileexplorer.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.ApkInstallOptions
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.local.toFile
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/** An APK or `.apks` bundle ready to be installed: local files, the base APK first. */
data class PreparedApks(val source: FileEntry, val apks: List<File>) {
    val base: File get() = apks.first()
}

/** Why a bundle can't be installed. */
class UnsupportedBundle(val reason: ApkBundle.Selection) : Exception()

/** Something about an app that failed (or needs saying), to be shown to the user. */
data class AppMessage(val title: String, val message: String)

/**
 * Installs APK files and `.apks` bundles: through Android's installer, which asks the user, or through extended
 * access without asking if the user turned that on.
 */
@Singleton
class ApkInstaller @Inject constructor(
    @ApplicationContext private val context: Context,
    private val copies: LocalCopies,
    private val settings: SettingsRepository,
    private val elevated: ElevatedAccessManager,
    private val openWith: OpenWithController,
    private val systemApps: SystemApps,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _message = MutableStateFlow<AppMessage?>(null)
    val message: StateFlow<AppMessage?> = _message.asStateFlow()
    private var listening = false

    fun dismissMessage() {
        _message.value = null
    }

    fun show(message: AppMessage) {
        _message.value = message
    }

    /** Adds the app as a system app (root). */
    fun installAsSystemApp(prepared: PreparedApks, packageName: String, label: String) {
        scope.launch {
            val name = prepared.source.name
            val error = systemApps.addAsSystemApp(packageName, label, prepared)
            if (error != null) {
                fail(name, error)
            } else {
                show(AppMessage(context.getString(R.string.apps_system_added), context.getString(R.string.apps_system_added_text, label)))
            }
        }
    }

    /**
     * Makes the APKs of [entry] local files (copied from a share or an archive, unpacked from a bundle). Throws
     * [UnsupportedBundle], or what reading it threw.
     */
    suspend fun prepare(entry: FileEntry): PreparedApks {
        val local = copies.localEntry(entry)
        if (!isBundle(entry)) return PreparedApks(entry, listOf(local.path.toFile()))
        return withContext(Dispatchers.IO) {
            ZipFile(local.path.toFile()).use { zip ->
                val names = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList()
                val selection = ApkBundle.select(names, Build.SUPPORTED_ABIS.toList(), context.resources.displayMetrics.densityDpi)
                val chosen = (selection as? ApkBundle.Selection.Apks)?.names ?: throw UnsupportedBundle(selection)
                val root = File(context.cacheDir, UNPACK_DIR)
                // Earlier ones; the system has its own copy of whatever it was given.
                root.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > KEEP_MILLIS }?.forEach { it.deleteRecursively() }
                val dir = File(root, System.nanoTime().toString()).apply { mkdirs() }
                PreparedApks(
                    entry,
                    chosen.mapIndexed { index, name ->
                        // Numbered names of our own: entry names are not to be trusted as paths.
                        File(dir, "$index.apk").also { target ->
                            zip.getInputStream(zip.getEntry(name)).use { input -> target.outputStream().use(input::copyTo) }
                        }
                    },
                )
            }
        }
    }

    /** Installs [entry] straight away (a tap with "install" as the action). */
    fun install(entry: FileEntry) {
        scope.launch {
            val prepared = try {
                prepare(entry)
            } catch (e: UnsupportedBundle) {
                fail(entry.name, describe(e))
                return@launch
            } catch (e: VfsException) {
                fail(entry.name, e.message.orEmpty())
                return@launch
            } catch (e: CancellationException) {
                throw e // The download was cancelled: nothing failed.
            } catch (e: Exception) {
                fail(entry.name, context.getString(R.string.apps_apk_invalid))
                return@launch
            }
            install(prepared)
        }
    }

    /** With [advanced] options, through extended access whatever the settings say. */
    fun install(prepared: PreparedApks, advanced: ApkInstallOptions? = null) {
        scope.launch {
            val name = prepared.source.name
            val options = advanced ?: settings.apkInstall.first()
            val service = elevated.service.takeIf { advanced != null || options.withoutAsking }
            try {
                when {
                    service != null -> installElevated(name, prepared, options)
                    // Asked for these options: installing without them would not be what was meant.
                    advanced != null -> fail(name, context.getString(R.string.apps_install_no_access))
                    // A single APK goes to the system installer as before.
                    !isBundle(prepared.source) -> withContext(Dispatchers.Main) {
                        if (!openWith.install(prepared.source)) openWith.open(prepared.source, forceChooser = true)
                    }
                    else -> installSession(name, prepared)
                }
            } catch (e: Exception) {
                fail(name, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun describe(e: UnsupportedBundle): String = context.getString(
        when (e.reason) {
            ApkBundle.Selection.SeveralVariants -> R.string.apps_bundle_variants
            ApkBundle.Selection.WrongProcessor -> R.string.apps_bundle_processor
            else -> R.string.apps_apk_invalid
        },
    )

    private suspend fun installElevated(name: String, prepared: PreparedApks, options: ApkInstallOptions) {
        val service = elevated.service ?: return
        toast(context.getString(R.string.apps_installing, name))
        val flags = buildList {
            if (options.allowDowngrade) add("-d")
            if (options.allowTestOnly) add("-t")
            if (options.grantPermissions) add("-g")
            if (options.allowOldTarget && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) add("--bypass-low-target-sdk-block")
        }
        val error = withContext(Dispatchers.IO) {
            // Handed over as open files: the other process can't read the app's cache.
            val files = prepared.apks.map { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
            try {
                service.installApks(files.toTypedArray(), prepared.apks.map { it.length() }.toLongArray(), flags.toTypedArray())
            } finally {
                files.forEach { runCatching { it.close() } }
            }
        }
        if (error.isEmpty()) toast(context.getString(R.string.apps_installed, name)) else fail(name, error)
    }

    private suspend fun installSession(name: String, prepared: PreparedApks) {
        listen()
        toast(context.getString(R.string.apps_installing, name))
        withContext(Dispatchers.IO) {
            val installer = context.packageManager.packageInstaller
            val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            try {
                installer.openSession(id).use { session ->
                    prepared.apks.forEachIndexed { index, apk ->
                        session.openWrite("$index.apk", 0, apk.length()).use { out ->
                            apk.inputStream().use { it.copyTo(out) }
                            session.fsync(out)
                        }
                    }
                    val result = Intent(ACTION_RESULT).setPackage(context.packageName).putExtra(EXTRA_NAME, name)
                    // Mutable: the system adds the status to it.
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                    session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
                }
            } catch (e: Exception) {
                runCatching { installer.abandonSession(id) }
                throw e
            }
        }
    }

    @Synchronized
    private fun listen() {
        if (listening) return
        listening = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                        runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { fail(name, it.message.orEmpty()) }
                    }
                    PackageInstaller.STATUS_SUCCESS -> toast(context.getString(R.string.apps_installed, name))
                    else -> {
                        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                        // "Aborted" also covers Play Protect refusing; only the user's own "no" needs no word.
                        val cancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED && message?.startsWith("INSTALL_FAILED_ABORTED") == true
                        if (!cancelled) fail(name, message ?: "Status $status")
                    }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_RESULT), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun fail(name: String, message: String) {
        show(AppMessage(context.getString(R.string.apps_install_failed, name), message))
    }

    private fun toast(text: String) {
        scope.launch(Dispatchers.Main) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        private const val ACTION_RESULT = "net.lenni0451.fileexplorer.action.INSTALL_RESULT"
        private const val EXTRA_NAME = "name"
        private const val UNPACK_DIR = "apk-install"
        private const val KEEP_MILLIS = 60 * 60 * 1000L

        fun isBundle(entry: FileEntry): Boolean = entry.name.endsWith(".apks", ignoreCase = true)
    }
}
