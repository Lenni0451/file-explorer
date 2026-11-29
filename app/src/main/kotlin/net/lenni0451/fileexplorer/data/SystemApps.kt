package net.lenni0451.fileexplorer.data

import net.lenni0451.fileexplorer.elevated.SystemAppModule
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.ElevatedMode
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.elevated.ElevatedState
import net.lenni0451.fileexplorer.elevated.IElevatedFileService
import javax.inject.Inject
import javax.inject.Singleton

/** A system app that was removed and can be brought back; [fromSystem] if by a Magisk module (root). */
data class RemovedApp(val packageName: String, val label: String, val fromSystem: Boolean = false)

/** What extended access can do with system apps: remove them for this user, bring them back, and (root) add one. */
@Singleton
class SystemApps @Inject constructor(
    @ApplicationContext private val context: Context,
    private val elevated: ElevatedAccessManager,
    settings: SettingsRepository,
) {
    val connected: Flow<Boolean> = elevated.state.map { it == ElevatedState.Connected }

    val connectedAsRoot: Flow<Boolean> = combine(connected, settings.elevatedMode) { connected, mode -> connected && mode == ElevatedMode.ROOT }

    /** Android users are 100000 uids apart. */
    private val user get() = Process.myUid() / 100_000

    /** Apps without which the device is hardly usable; they can't be removed here. */
    suspend fun isEssential(packageName: String): Boolean = withContext(Dispatchers.IO) {
        if (packageName in ESSENTIAL || packageName == context.packageName) return@withContext true
        val pm = context.packageManager
        fun handlerOf(intent: Intent) = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val home = handlerOf(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        @Suppress("DEPRECATION")
        val installer = handlerOf(Intent(Intent.ACTION_INSTALL_PACKAGE).setData(android.net.Uri.parse("content://x/x.apk")))
        val keyboard = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            handlerOf(Intent("android.intent.action.MANAGE_PERMISSIONS"))
        } else {
            null
        }
        packageName in listOf(home, installer, keyboard, permissions)
    }

    /** Removes [packageName] for this user, keeping its data. Returns why it failed, or null. */
    suspend fun remove(packageName: String): String? = withService { it.uninstallForUser(packageName, user) }

    suspend fun restore(app: RemovedApp): String? = withService {
        if (app.fromSystem) it.restoreToSystem(app.packageName) else it.restoreForUser(app.packageName, user)
    }

    /** Whether the app can be removed from the system as a whole (not an updated one, whose APK in use isn't there). */
    suspend fun canRemoveFromSystem(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val info = applicationInfo(packageName) ?: return@withContext false
        info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0 && SystemAppModule.hiddenFolder(info.sourceDir) != null
    }

    /** Makes the app disappear from the system at the next start (root). Returns why it failed, or null. */
    suspend fun removeFromSystem(packageName: String): String? {
        val info = withContext(Dispatchers.IO) { applicationInfo(packageName) } ?: return null
        val label = info.loadLabel(context.packageManager).toString()
        return withService { it.removeFromSystem(packageName, label, info.sourceDir) }
    }

    private fun applicationInfo(packageName: String): ApplicationInfo? =
        runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()

    suspend fun removed(): List<RemovedApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
        }
        val forUser = all.filter { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.flags and ApplicationInfo.FLAG_INSTALLED == 0 }
            .map { RemovedApp(it.packageName, it.loadLabel(pm).toString()) }
        // Only root can see the modules; others get an empty list or an error.
        val fromSystem = runCatching { elevated.service?.removedFromSystem() }.getOrNull().orEmpty().map {
            val (name, label) = it.split('\n', limit = 2)
            RemovedApp(name, label.ifEmpty { name }, fromSystem = true)
        }
        (fromSystem + forUser.filterNot { app -> fromSystem.any { it.packageName == app.packageName } }).sortedBy { it.label.lowercase() }
    }

    /** Adds the app as a system app through a Magisk module (root). Returns why it failed, or null. */
    suspend fun addAsSystemApp(packageName: String, label: String, prepared: PreparedApks): String? = withService { service ->
        val files = prepared.apks.map { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
        try {
            service.installSystemApp(packageName, label, files.toTypedArray())
        } finally {
            files.forEach { runCatching { it.close() } }
        }
    }

    private suspend fun withService(call: (IElevatedFileService) -> String): String? = withContext(Dispatchers.IO) {
        val service = elevated.service ?: return@withContext context.getString(net.lenni0451.fileexplorer.R.string.apps_install_no_access)
        try {
            call(service).ifEmpty { null }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    private companion object {
        val ESSENTIAL = setOf(
            "android", "com.android.systemui", "com.android.settings", "com.android.phone", "com.android.shell",
            "com.android.providers.settings", "com.android.providers.media", "com.android.externalstorage",
        )
    }
}
