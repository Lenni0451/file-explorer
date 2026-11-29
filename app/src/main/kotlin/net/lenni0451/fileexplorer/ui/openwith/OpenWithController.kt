package net.lenni0451.fileexplorer.ui.openwith

import androidx.core.net.toUri
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.di.ApplicationScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.data.AppChoice
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.data.OpenWithRepository
import net.lenni0451.fileexplorer.ui.common.FileShare
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.ui.open.InternalViewer
import net.lenni0451.fileexplorer.ui.open.InternalViewers
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A pending "Open with" choice. [mimeOverride] is set for "Open as". [container] and [visible] are where the
 * file is shown, for the built-in viewers (image viewer and player page through the neighbours).
 */
class OpenRequest(
    val entry: FileEntry,
    val mimeOverride: String?,
    val container: VfsPath? = null,
    val visible: List<FileEntry>? = null,
) {
    val mime: String get() = mimeOverride ?: entry.mimeType

    /** Usage and defaults are remembered per extension, or per MIME type for files without one. */
    val key: String get() = mimeOverride ?: entry.extension.ifEmpty { entry.mimeType }

    /** The built-in viewers that fit, offered before other apps. */
    val viewers: List<InternalViewer> get() = InternalViewer.entries.filter { it.accepts(mime, entry.kind) }
}

/**
 * Opens files with the built-in viewers or other apps. Uses the stored default for the file type if there is
 * one, otherwise shows the own chooser (ranked by usage) or, if configured, the system chooser.
 */
@Singleton
class OpenWithController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: OpenWithRepository,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
    private val viewers: InternalViewers,
) {
    private val _request = MutableStateFlow<OpenRequest?>(null)
    val request: StateFlow<OpenRequest?> = _request.asStateFlow()

    private val _errors = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emitted when no app can open a file. */
    val noAppFound: SharedFlow<Unit> = _errors.asSharedFlow()

    /** True if the user chose an app (or built-in viewer) to always open files like [entry] with. */
    suspend fun hasDefault(entry: FileEntry): Boolean = repository.defaultFor(OpenRequest(entry, null).key) != null

    /**
     * Opens [entry] with its default app, or asks. [forceChooser] skips the default ("Open with" menu).
     * [container] and [visible]: see [OpenRequest].
     */
    suspend fun open(entry: FileEntry, forceChooser: Boolean = false, container: VfsPath? = null, visible: List<FileEntry>? = null) {
        val request = OpenRequest(entry, mimeOverride = null, container, visible)
        if (!forceChooser) repository.defaultFor(request.key)?.let { default ->
            val viewer = InternalViewer.of(default.component)
            if (viewer != null) {
                viewers.open(viewer, entry, container, visible)
                return
            }
            val component = ComponentName.unflattenFromString(default.component)
            if (component != null && launchLocal(request, component)) return
            if (component == null || !isInstalled(component)) repository.clearDefault(request.key) // app was uninstalled
            else return
        }
        show(request)
    }

    suspend fun openAs(entry: FileEntry, mime: String) {
        show(OpenRequest(entry, mime))
    }

    private suspend fun show(request: OpenRequest) {
        if (settings.openWith.first().useSystemChooser) {
            val local = local(request.entry) { show(request) } ?: return
            val chooser = Intent.createChooser(viewIntent(local.path, request.mime), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(chooser)
            } catch (_: ActivityNotFoundException) {
                _errors.tryEmit(Unit)
            }
        } else {
            _request.value = request
        }
    }

    /** Hands an APK to the system package installer. Returns false if there is none. */
    suspend fun install(entry: FileEntry): Boolean {
        val local = local(entry, editable = false) { install(entry) } ?: return true
        val installer = query(queryIntent(APK_MIME)).firstOrNull {
            it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        } ?: return false
        return launch(viewIntent(local.path, APK_MIME), ComponentName(installer.activityInfo.packageName, installer.activityInfo.name))
    }

    /**
     * Other apps need a real file: files inside archives (or remote ones) are copied to the cache first. With
     * [editable], what the app saves into the copy of a remote file is uploaded.
     * If that needs a password, it is asked for and [retry] runs once it was entered.
     */
    private suspend fun local(entry: FileEntry, editable: Boolean = true, retry: suspend () -> Unit): FileEntry? = try {
        if (editable) copies.editableEntry(entry) else copies.localEntry(entry)
    } catch (e: VfsException.PasswordRequired) {
        passwords.ask(e.path, e.wrong) { scope.launch { retry() } }
        null
    } catch (e: CancellationException) {
        throw e // The download was cancelled: nothing failed.
    } catch (_: Exception) {
        _errors.tryEmit(Unit)
        null
    }

    fun dismiss() {
        _request.value = null
    }

    /** Apps able to open [request], ranked by the user's setting. Excludes this app. */
    suspend fun appsFor(request: OpenRequest): List<AppChoice> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val apps = query(queryIntent(request.mime))
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                AppChoice(
                    component = ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString(),
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName,
                )
            }
            .distinctBy { it.component }
        repository.rank(request.key, apps, settings.openWith.first().ranking)
    }

    /**
     * Runs in the application scope: closing the chooser (first step) disposes its UI scope, which must not
     * cancel copying the file, recording the usage and the default.
     */
    fun choose(request: OpenRequest, app: AppChoice, always: Boolean) {
        _request.value = null
        val component = ComponentName.unflattenFromString(app.component) ?: return
        scope.launch {
            if (launchLocal(request, component)) {
                repository.recordUse(request.key, app)
                if (always) repository.setDefault(request.key, app)
            }
        }
    }

    fun choose(request: OpenRequest, viewer: InternalViewer, always: Boolean) {
        _request.value = null
        val app = AppChoice(viewer.component, context.getString(viewer.label), context.packageName)
        scope.launch {
            repository.recordUse(request.key, app)
            if (always) repository.setDefault(request.key, app)
            viewers.open(viewer, request.entry, request.container, request.visible, request.mime)
        }
    }

    /** Other apps get a real file: files inside archives (or remote ones) are copied to the cache first. */
    private suspend fun launchLocal(request: OpenRequest, component: ComponentName): Boolean {
        val local = local(request.entry) { launchLocal(request, component) } ?: return false
        return launch(viewIntent(local.path, request.mime), component)
    }

    private fun isInstalled(component: ComponentName): Boolean =
        runCatching { context.packageManager.getActivityInfo(component, 0) }.isSuccess

    private fun query(intent: Intent): List<ResolveInfo> {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
    }

    private fun launch(intent: Intent, component: ComponentName): Boolean {
        val explicit = Intent(intent).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(explicit)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }.also { if (!it) _errors.tryEmit(Unit) }
    }

    private fun viewIntent(local: VfsPath, mime: String): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileShare.contentUri(context, local), mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    /** For finding the apps: only the scheme and the type matter, the file doesn't have to exist (yet). */
    private fun queryIntent(mime: String): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType("content://${context.packageName}.files/query".toUri(), mime)

    private companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
