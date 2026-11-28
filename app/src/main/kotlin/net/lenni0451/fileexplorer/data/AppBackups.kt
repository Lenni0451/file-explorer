package net.lenni0451.fileexplorer.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.ops.ImportItem
import net.lenni0451.fileexplorer.ops.OperationRequest
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Saves installed apps' APKs to the folder chosen in the app list's settings, as background operations. */
@Singleton
class AppBackups @Inject constructor(
    private val settings: SettingsRepository,
    private val operations: OperationsController,
) {
    /** The folder APKs are saved to. */
    suspend fun folder(): VfsPath = folderFor(settings.appList.first().saveFolder)

    /**
     * Saves [apps] into [folder] and returns it. An app in one APK becomes `Label 1.2.apk`; an app installed in
     * splits needs all of them, which go into one `Label 1.2.apks` (a zip of the APKs, the format split installers
     * like SAI read).
     */
    suspend fun save(apps: List<AppInfo>): VfsPath {
        val folder = folder()
        withContext(Dispatchers.IO) { File(folder.path).mkdirs() }
        val single = apps.filter { !it.isSplit }
        if (single.isNotEmpty()) {
            operations.start(
                OperationRequest.Import(single.map { ImportItem(VfsPath.local(it.apks.first()), fileName(it, "apk")) }, folder),
            )
        }
        apps.filter { it.isSplit }.forEach { app ->
            operations.start(
                // APKs are compressed already (or must stay uncompressed inside): storing is all a zip should do.
                OperationRequest.Compress(
                    sources = app.apks.map(VfsPath::local),
                    target = folder.child(fileName(app, "apks")),
                    format = CompressFormat.ZIP,
                    level = CompressLevel.STORE,
                ),
            )
        }
        return folder
    }

    companion object {
        /** [setting] (relative to the internal storage, or absolute) as a path. */
        fun folderFor(setting: String): VfsPath {
            val trimmed = setting.trim().trimEnd('/')
            @Suppress("DEPRECATION") // the plain path is what the rest of the app works with
            val root = Environment.getExternalStorageDirectory().absolutePath
            return VfsPath.local(if (trimmed.startsWith("/")) trimmed else "$root/${trimmed.trimStart('/')}")
        }

        /** [folder] the way the setting names it: relative to the internal storage when it is in there. */
        fun describe(folder: VfsPath): String {
            @Suppress("DEPRECATION")
            val root = Environment.getExternalStorageDirectory().absolutePath + "/"
            return folder.path.removePrefix(root)
        }

        /** `Label 1.2.apk`, with characters file systems refuse replaced. */
        fun fileName(app: AppInfo, extension: String): String {
            val base = listOfNotNull(app.label, app.versionName).joinToString(" ")
            val clean = base.map { if (it in INVALID || it.code < 32) '_' else it }.joinToString("").trim().ifEmpty { app.packageName }
            return "$clean.$extension"
        }

        private const val INVALID = "/\\:*?\"<>|"
    }
}
