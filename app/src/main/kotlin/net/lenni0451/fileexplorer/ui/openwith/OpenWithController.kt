package net.lenni0451.fileexplorer.ui.openwith

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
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
import javax.inject.Inject
import javax.inject.Singleton

/** A pending "Open with" choice. [mimeOverride] is set for "Open as". */
data class OpenRequest(val entry: FileEntry, val mimeOverride: String?) {
    val mime: String get() = mimeOverride ?: entry.mimeType

    /** Usage and defaults are remembered per extension, or per MIME type for files without one. */
    val key: String get() = if (mimeOverride != null) mimeOverride else entry.extension.ifEmpty { entry.mimeType }
}

/**
 * Opens files with other apps. Uses the stored default for the file type if there is one, otherwise shows
 * the own chooser (ranked by usage) or, if configured, the system chooser.
 */
@Singleton
class OpenWithController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: OpenWithRepository,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
) {
    private val _request = MutableStateFlow<OpenRequest?>(null)
    val request: StateFlow<OpenRequest?> = _request.asStateFlow()

    private val _errors = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emitted when no app can open a file. */
    val noAppFound: SharedFlow<Unit> = _errors.asSharedFlow()

    /** Opens [entry] with its default app, or asks. [forceChooser] skips the default ("Open with" menu). */
    suspend fun open(entry: FileEntry, forceChooser: Boolean = false) {
        val request = OpenRequest(local(entry) { open(entry, forceChooser) } ?: return, mimeOverride = null)
        if (!forceChooser) repository.defaultFor(request.key)?.let { default ->
            val component = ComponentName.unflattenFromString(default.component)
            if (component != null && launch(request, component)) return
            repository.clearDefault(request.key) // app was uninstalled
        }
        show(request)
    }

    suspend fun openAs(entry: FileEntry, mime: String) {
        show(OpenRequest(local(entry) { openAs(entry, mime) } ?: return, mime))
    }

    private suspend fun show(request: OpenRequest) {
        if (settings.openWith.first().useSystemChooser) {
            val chooser = Intent.createChooser(viewIntent(request), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
        val request = OpenRequest(local(entry) { install(entry) } ?: return true, mimeOverride = APK_MIME)
        val installer = query(viewIntent(request)).firstOrNull {
            it.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        } ?: return false
        return launch(request, ComponentName(installer.activityInfo.packageName, installer.activityInfo.name))
    }

    /**
     * Other apps need a real file: files inside archives (or remote ones) are copied to the cache first.
     * If that needs a password, it is asked for and [retry] runs once it was entered.
     */
    private suspend fun local(entry: FileEntry, retry: suspend () -> Unit): FileEntry? = try {
        copies.localEntry(entry)
    } catch (e: VfsException.PasswordRequired) {
        passwords.ask(e.path, e.wrong) { scope.launch { retry() } }
        null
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
        val apps = query(viewIntent(request))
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
     * cancel recording the usage and the default.
     */
    fun choose(request: OpenRequest, app: AppChoice, always: Boolean) {
        _request.value = null
        val component = ComponentName.unflattenFromString(app.component) ?: return
        scope.launch {
            if (launch(request, component)) {
                repository.recordUse(request.key, app)
                if (always) repository.setDefault(request.key, app)
            }
        }
    }

    private fun query(intent: Intent): List<ResolveInfo> {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
    }

    private fun launch(request: OpenRequest, component: ComponentName): Boolean {
        val intent = viewIntent(request).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }.also { if (!it) _errors.tryEmit(Unit) }
    }

    private fun viewIntent(request: OpenRequest): Intent {
        val uri: Uri = FileShare.contentUri(context, request.entry.path)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, request.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    private companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
