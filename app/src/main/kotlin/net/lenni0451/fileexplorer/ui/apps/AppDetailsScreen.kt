package net.lenni0451.fileexplorer.ui.apps

import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.data.SystemApps
import net.lenni0451.fileexplorer.data.AppMessage
import net.lenni0451.fileexplorer.data.ApkInstaller
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import net.lenni0451.fileexplorer.elevated.ElevatedState
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.core.model.ElevatedMode
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import androidx.compose.material.icons.outlined.FolderSpecial
import android.content.Context
import android.os.Environment
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.AppBackups
import net.lenni0451.fileexplorer.data.AppInfo
import net.lenni0451.fileexplorer.data.AppPermission
import net.lenni0451.fileexplorer.data.AppSizes
import net.lenni0451.fileexplorer.data.InstalledApps
import net.lenni0451.fileexplorer.navigation.AppDetailsRoute
import net.lenni0451.fileexplorer.ui.common.AppIcon
import net.lenni0451.fileexplorer.ui.common.FileShare
import net.lenni0451.fileexplorer.ui.common.formatDate
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.ops.OperationsIndicator
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import javax.inject.Inject

data class AppDetailsState(
    val loaded: Boolean = false,
    /** Null once loaded: the app isn't installed (anymore). */
    val app: AppInfo? = null,
    val sizes: AppSizes? = null,
    val hasUsageAccess: Boolean = false,
    val installer: String? = null,
    val permissions: List<AppPermission> = emptyList(),
)

@HiltViewModel
class AppDetailsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val installed: InstalledApps,
    private val backups: AppBackups,
    @ApplicationContext private val context: Context,
    elevated: ElevatedAccessManager,
    settings: SettingsRepository,
    private val systemApps: SystemApps,
    private val installer: ApkInstaller,
    @ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {
    /** Whether this is a system app that extended access may remove. */
    val canRemoveSystemApp: StateFlow<Boolean> = combine(systemApps.connected, installed.changes.map { }.onStart { emit(Unit) }) { connected, _ ->
        connected && installed.app(savedStateHandle.toRoute<AppDetailsRoute>().packageName)?.system == true &&
            !systemApps.isEssential(savedStateHandle.toRoute<AppDetailsRoute>().packageName)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Whether, besides removing it for this user, root can take it out of the system. */
    val canRemoveFromSystem: StateFlow<Boolean> = systemApps.connectedAsRoot
        .map { it && systemApps.canRemoveFromSystem(savedStateHandle.toRoute<AppDetailsRoute>().packageName) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun removeSystemApp(fromSystem: Boolean) {
        val app = _state.value.app ?: return
        // Outlives the screen: it closes as soon as the app is gone.
        appScope.launch {
            val error = if (fromSystem) systemApps.removeFromSystem(app.packageName) else systemApps.remove(app.packageName)
            if (error != null) {
                installer.show(AppMessage(context.getString(R.string.apps_remove_system_failed, app.label), error))
            } else if (fromSystem) {
                installer.show(AppMessage(context.getString(R.string.apps_system_added), context.getString(R.string.apps_system_removed_text, app.label)))
            }
        }
    }

    val packageName: String = savedStateHandle.toRoute<AppDetailsRoute>().packageName

    private val _state = MutableStateFlow(AppDetailsState())
    val state: StateFlow<AppDetailsState> = _state.asStateFlow()

    /** Whether apps' private data can be looked into: extended access is connected, and as root. */
    val hasRootAccess: StateFlow<Boolean> = combine(elevated.state, settings.elevatedMode) { state, mode ->
        // Shizuku's shell user can't read it.
        state == ElevatedState.Connected && mode == ElevatedMode.ROOT
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _saved = Channel<VfsPath>(Channel.BUFFERED)
    val saved = _saved.receiveAsFlow()

    init {
        load()
        // Updated or uninstalled meanwhile (also by this screen's own Uninstall).
        viewModelScope.launch { installed.changes.collect { load() } }
    }

    fun load() {
        viewModelScope.launch {
            val app = installed.app(packageName)
            _state.value = AppDetailsState(
                loaded = true,
                app = app,
                sizes = app?.let { installed.sizes(packageName) },
                hasUsageAccess = installed.hasUsageAccess(),
                installer = app?.let { installed.installerOf(packageName) },
                permissions = if (app != null) installed.permissions(packageName) else emptyList(),
            )
        }
    }

    fun onResume() {
        if (_state.value.loaded && installed.hasUsageAccess() != _state.value.hasUsageAccess) load()
    }

    fun launchIntent() = installed.launchIntent(packageName)

    /**
     * Hands the APK to [launch] as a copy named like a saved one ("Label 1.2.apk"): the receiving app shows that
     * name, and every installed APK is called "base.apk".
     */
    fun shareApk(launch: (FileEntry) -> Unit) {
        val app = _state.value.app ?: return
        viewModelScope.launch {
            val copy = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, SHARE_DIR)
                    dir.deleteRecursively()
                    dir.mkdirs()
                    File(app.apks.first()).copyTo(File(dir, AppBackups.fileName(app, "apk")))
                }.getOrNull()
            } ?: return@launch
            launch(FileEntry(VfsPath.local(copy.absolutePath), isDirectory = false))
        }
    }

    fun save() {
        val app = _state.value.app ?: return
        viewModelScope.launch { _saved.send(backups.save(listOf(app))) }
    }

    private companion object {
        const val SHARE_DIR = "shared-apks"
    }
}

/** Everything about one installed app, with what can be done with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailsScreen(onBack: () -> Unit, onOpenFolder: (VfsPath) -> Unit, viewModel: AppDetailsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val showLabel = stringResource(R.string.action_show)
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose {}
    }
    LaunchedEffect(viewModel) {
        viewModel.saved.collect { folder ->
            val text = resources.getQuantityString(R.plurals.apps_saving, 1, 1, AppBackups.describe(folder))
            if (snackbar.showSnackbar(text, actionLabel = showLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) onOpenFolder(folder)
        }
    }
    val app = state.app
    val hasRootAccess by viewModel.hasRootAccess.collectAsStateWithLifecycle()
    val canRemoveSystemApp by viewModel.canRemoveSystemApp.collectAsStateWithLifecycle()
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val canRemoveFromSystem by viewModel.canRemoveFromSystem.collectAsStateWithLifecycle()
    if (confirmRemove) {
        // Chosen anew each time.
        var fromSystem by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.apps_remove_system_title, state.app?.label.orEmpty())) },
            text = {
                Column {
                    Text(stringResource(if (fromSystem) R.string.apps_remove_from_system_text else R.string.apps_remove_system_text))
                    if (canRemoveFromSystem) {
                        Row(
                            Modifier.fillMaxWidth().toggleable(fromSystem, role = Role.Checkbox) { fromSystem = it }.padding(top = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = fromSystem, onCheckedChange = null)
                            Text(stringResource(R.string.apps_remove_from_system), modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; viewModel.removeSystemApp(fromSystem) }) {
                    Text(stringResource(R.string.apps_remove_system_confirm))
                }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    // Uninstalled while shown (by its own Uninstall, usually): nothing left to look at, back to where it came from.
    // Opened for an app that isn't installed at all, the screen says so instead.
    var wasInstalled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(app == null) {
        if (app != null) wasInstalled = true else if (state.loaded && wasInstalled) onBack()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(app?.label.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (app != null) {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.apps_save_apk)) },
                                    leadingIcon = { Icon(Icons.Outlined.SaveAlt, contentDescription = null) },
                                    onClick = { menu = false; viewModel.save() },
                                )
                                if (app.canUninstall) {
                                    val label = if (app.system) R.string.apps_uninstall_updates else R.string.apps_uninstall
                                    DropdownMenuItem(
                                        text = { Text(stringResource(label)) },
                                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                        onClick = { menu = false; AppIntents.uninstall(context, app.packageName) },
                                    )
                                }
                                // An app in splits can't be installed from its base APK alone: nothing to share.
                                if (!app.isSplit) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.apps_share_apk)) },
                                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                        onClick = { menu = false; viewModel.shareApk { FileShare.share(context, listOf(it)) } },
                                    )
                                }
                                if (canRemoveSystemApp) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.apps_remove_system)) },
                                        leadingIcon = { Icon(Icons.Outlined.DeleteForever, contentDescription = null) },
                                        onClick = { menu = false; confirmRemove = true },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.apps_browse_apk)) },
                                    leadingIcon = { Icon(Icons.Outlined.FolderZip, contentDescription = null) },
                                    onClick = { menu = false; onOpenFolder(ArchivePaths.root(VfsPath.local(app.apks.first()))) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.apps_data_folder)) },
                                    leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                                    onClick = { menu = false; onOpenFolder(dataFolder(app.packageName)) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.apps_store_page)) },
                                    leadingIcon = { Icon(Icons.Outlined.Storefront, contentDescription = null) },
                                    onClick = { menu = false; AppIntents.storePage(context, app.packageName) },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = { OperationsIndicator() },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(
            Modifier
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .fillMaxSize(),
        ) {
            when {
                !state.loaded -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                app == null -> Text(
                    stringResource(R.string.apps_not_installed),
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
                    item { PackageHeader(AppIcon(app.packageName, app.updated), app.label, app.packageName, versionText(app.versionName, app.versionCode)) }
                    item {
                        val launch = remember(app) { viewModel.launchIntent() }
                        PackageActions(
                            buildList {
                                if (launch != null) {
                                    add(PackageAction(stringResource(R.string.action_open), Icons.AutoMirrored.Outlined.OpenInNew) { AppIntents.open(context, launch) })
                                }
                                add(PackageAction(stringResource(R.string.apps_system_info), Icons.Outlined.Info) { AppIntents.systemInfo(context, app.packageName) })
                                val privateData = app.dataDir
                                if (hasRootAccess && privateData != null) {
                                    add(
                                        PackageAction(stringResource(R.string.apps_private_data), Icons.Outlined.FolderSpecial) {
                                            onOpenFolder(VfsPath.local(privateData))
                                        },
                                    )
                                }
                            },
                        )
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    item { AppFacts(app, state) }
                    if (!state.hasUsageAccess) {
                        item { UsageAccessCard { AppIntents.usageAccessSettings(context) } }
                    }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                    item { PermissionList(state.permissions) }
                }
            }
        }
    }
}

@Composable
private fun AppFacts(app: AppInfo, state: AppDetailsState) {
    val context = LocalContext.current
    val sizes = state.sizes
    if (sizes != null) {
        InfoRow(stringResource(R.string.apps_size_total), formatSize(sizes.total))
        InfoRow(stringResource(R.string.apps_size_app), formatSize(sizes.app))
        InfoRow(stringResource(R.string.apps_size_data), formatSize(sizes.data - sizes.cache))
        InfoRow(stringResource(R.string.apps_size_cache), formatSize(sizes.cache))
    } else {
        InfoRow(stringResource(R.string.apps_size_apk), formatSize(app.apkBytes))
    }
    if (app.isSplit) InfoRow(stringResource(R.string.apps_split_apks), app.apks.size.toString())
    InfoRow(stringResource(R.string.apps_installed_on), formatDate(context, app.installed))
    if (app.updated > app.installed) InfoRow(stringResource(R.string.apps_updated_on), formatDate(context, app.updated))
    state.installer?.let { InfoRow(stringResource(R.string.apps_installer), it) }
    if (app.minSdk > 0) InfoRow(stringResource(R.string.apps_min_android), androidVersion(app.minSdk))
    InfoRow(stringResource(R.string.apps_target_android), androidVersion(app.targetSdk))
    InfoRow(
        stringResource(R.string.apps_kind),
        stringResource(
            when {
                app.updatedSystem -> R.string.apps_kind_updated_system
                app.system -> R.string.apps_kind_system
                else -> R.string.apps_kind_user
            },
        ) + if (!app.enabled) " · " + stringResource(R.string.apps_disabled) else "",
    )
}

/** `Android/data/<package>` on the internal storage (needs Extended access to look into on Android 11+). */
private fun dataFolder(packageName: String): VfsPath {
    @Suppress("DEPRECATION")
    val root = Environment.getExternalStorageDirectory().absolutePath
    return VfsPath.local("$root/Android/data/$packageName")
}
