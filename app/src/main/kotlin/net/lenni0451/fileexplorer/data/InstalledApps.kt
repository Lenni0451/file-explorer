package net.lenni0451.fileexplorer.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** An installed app. [apks] are its APK files, the base APK first (more for apps installed in splits). */
data class AppInfo(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val system: Boolean,
    /** A system app with an update installed on top: "uninstall" removes the update. */
    val updatedSystem: Boolean,
    val enabled: Boolean,
    val installed: Long,
    val updated: Long,
    val apks: List<String>,
    val apkBytes: Long,
    val minSdk: Int,
    val targetSdk: Int,
    /** The app's private data folder, which only root can look into. */
    val dataDir: String? = null,
) {
    val canUninstall: Boolean get() = !system || updatedSystem
    val isSplit: Boolean get() = apks.size > 1
}

/** Storage an app takes, as the system's settings count it. [data] includes [cache]. */
data class AppSizes(val app: Long, val data: Long, val cache: Long) {
    val total: Long get() = app + data
}

/** A permission an app asks for; [granted] is null for an APK that isn't installed. */
data class AppPermission(val name: String, val label: String?, val granted: Boolean?, val dangerous: Boolean)

/** What an APK file contains, and how it relates to what is installed. */
data class ApkFileInfo(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<AppPermission>,
    /** The installed version of the same package, if any. */
    val installed: AppInfo?,
)

/** The installed apps, and what APK files contain, from the package manager. */
@Singleton
class InstalledApps @Inject constructor(@ApplicationContext private val context: Context) {
    private val pm: PackageManager get() = context.packageManager

    /** Emits whenever an app was installed, updated or removed. */
    val changes: Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    suspend fun list(): List<AppInfo> = withContext(Dispatchers.IO) {
        installedPackages().mapNotNull { it.toAppInfo() }
    }

    suspend fun app(packageName: String): AppInfo? = withContext(Dispatchers.IO) {
        packageInfo(packageName, 0)?.toAppInfo()
    }

    /** Whether the user allowed usage access, which reading other apps' data and cache sizes needs. */
    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService<AppOpsManager>() ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** The sizes of [packageName], or null without usage access (or if the system doesn't tell). */
    suspend fun sizes(packageName: String): AppSizes? = withContext(Dispatchers.IO) {
        if (!hasUsageAccess()) return@withContext null
        val stats = context.getSystemService<StorageStatsManager>() ?: return@withContext null
        runCatching {
            val s = stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle())
            AppSizes(app = s.appBytes, data = s.dataBytes, cache = s.cacheBytes)
        }.getOrNull()
    }

    /** The permissions [packageName] asks for, with whether they are granted. */
    suspend fun permissions(packageName: String): List<AppPermission> = withContext(Dispatchers.IO) {
        val info = packageInfo(packageName, PackageManager.GET_PERMISSIONS) ?: return@withContext emptyList()
        permissionsOf(info, installed = true)
    }

    /** The app store (or other app) that installed [packageName], by its name. */
    suspend fun installerOf(packageName: String): String? = withContext(Dispatchers.IO) {
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(packageName)
            }
        }.getOrNull() ?: return@withContext null
        packageInfo(installer, 0)?.applicationInfo?.loadLabel(pm)?.toString() ?: installer
    }

    fun launchIntent(packageName: String): Intent? = pm.getLaunchIntentForPackage(packageName)

    /** What the APK [file] is; null if it isn't a readable APK. */
    suspend fun inspect(file: File): ApkFileInfo? = withContext(Dispatchers.IO) {
        @Suppress("DEPRECATION")
        val info = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_PERMISSIONS) ?: return@withContext null
        val app = info.applicationInfo ?: return@withContext null
        // Resources (label, icon) are only found when the paths point at the archive itself.
        app.sourceDir = file.absolutePath
        app.publicSourceDir = file.absolutePath
        ApkFileInfo(
            packageName = info.packageName,
            label = app.loadLabel(pm).toString(),
            versionName = info.versionName,
            versionCode = info.versionCodeCompat,
            minSdk = app.minSdkVersion,
            targetSdk = app.targetSdkVersion,
            permissions = permissionsOf(info, installed = false),
            installed = packageInfo(info.packageName, 0)?.toAppInfo(),
        )
    }

    private fun installedPackages(): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }

    private fun packageInfo(packageName: String, flags: Int): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, flags)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun PackageInfo.toAppInfo(): AppInfo? {
        val app = applicationInfo ?: return null
        val apks = listOfNotNull(app.sourceDir) + app.splitSourceDirs.orEmpty()
        return AppInfo(
            packageName = packageName,
            label = app.loadLabel(pm).toString(),
            versionName = versionName,
            versionCode = versionCodeCompat,
            system = app.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            updatedSystem = app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
            enabled = app.enabled,
            installed = firstInstallTime,
            updated = lastUpdateTime,
            apks = apks,
            apkBytes = apks.sumOf { File(it).length() },
            minSdk = app.minSdkVersion,
            targetSdk = app.targetSdkVersion,
            dataDir = app.dataDir,
        )
    }

    private fun permissionsOf(info: PackageInfo, installed: Boolean): List<AppPermission> {
        val names = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags
        return names.mapIndexed { i, name ->
            val permission = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val protection = permission?.let {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.protection else @Suppress("DEPRECATION") it.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
            }
            AppPermission(
                name = name,
                label = permission?.loadLabel(pm)?.toString()?.takeIf { it != name },
                granted = if (installed) flags != null && flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 else null,
                dangerous = protection == PermissionInfo.PROTECTION_DANGEROUS,
            )
        }.sortedWith(compareBy<AppPermission> { !it.dangerous }.thenBy { (it.label ?: it.name).lowercase() })
    }

    private val PackageInfo.versionCodeCompat: Long
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong()
}
