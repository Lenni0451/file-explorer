package net.lenni0451.fileexplorer.ui.apps

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import net.lenni0451.fileexplorer.data.SystemApps
import net.lenni0451.fileexplorer.elevated.ElevatedState
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.core.model.ApkInstallOptions
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import android.os.Build
import net.lenni0451.fileexplorer.data.UnsupportedBundle
import net.lenni0451.fileexplorer.data.PreparedApks
import net.lenni0451.fileexplorer.data.ApkInstaller
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.ApkFileInfo
import net.lenni0451.fileexplorer.data.InstalledApps
import net.lenni0451.fileexplorer.navigation.ApkDetailsRoute
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.ui.common.ApkIcon
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import javax.inject.Inject

sealed interface ApkDetailsState {
    data object Loading : ApkDetailsState
    /** [message] says why, where there is more to say than that it isn't an app. */
    data class Invalid(val message: String? = null) : ApkDetailsState

    /** The user cancelled fetching the file. */
    data object Cancelled : ApkDetailsState

    data class Ready(val info: ApkFileInfo, val apks: PreparedApks) : ApkDetailsState
}

@HiltViewModel
class ApkDetailsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val installed: InstalledApps,
    private val installer: ApkInstaller,
    private val passwords: ArchivePasswords,
    private val openWith: OpenWithController,
    elevated: ElevatedAccessManager,
    settings: SettingsRepository,
    systemApps: SystemApps,
) : ViewModel() {
    val hasRootAccess: StateFlow<Boolean> = systemApps.connectedAsRoot.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Whether installing with options of one's own is possible. */
    val hasExtendedAccess: StateFlow<Boolean> = elevated.state.map { it == ElevatedState.Connected }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** What the advanced install starts out with: the saved defaults. */
    val defaultOptions: StateFlow<ApkInstallOptions> = settings.apkInstall
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ApkInstallOptions())

    val path: VfsPath = VfsPath.parse(savedStateHandle.toRoute<ApkDetailsRoute>().path)
    private val entry = FileEntry(path, isDirectory = false)

    private val _state = MutableStateFlow<ApkDetailsState>(ApkDetailsState.Loading)
    val state: StateFlow<ApkDetailsState> = _state.asStateFlow()

    init {
        load()
        // Installing (or removing) the app changes how this APK relates to it.
        // Not after a cancelled download: that would start it again unasked.
        viewModelScope.launch { installed.changes.collect { if (_state.value != ApkDetailsState.Cancelled) load() } }
    }

    fun retry() {
        _state.value = ApkDetailsState.Loading
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val apks = try {
                installer.prepare(entry)
            } catch (e: VfsException.PasswordRequired) {
                passwords.ask(e.path, e.wrong) { load() }
                return@launch
            } catch (e: UnsupportedBundle) {
                _state.value = ApkDetailsState.Invalid(installer.describe(e))
                return@launch
            } catch (e: CancellationException) {
                ensureActive() // Unless only the download was cancelled, the screen is going away.
                _state.value = ApkDetailsState.Cancelled
                return@launch
            } catch (_: Exception) {
                null
            }
            val info = apks?.let { installed.inspect(it.base) }
            _state.value = if (info != null && apks != null) ApkDetailsState.Ready(info, apks) else ApkDetailsState.Invalid()
        }
    }

    fun launchIntent(packageName: String) = installed.launchIntent(packageName)

    fun installAsSystemApp() {
        (_state.value as? ApkDetailsState.Ready)?.let { installer.installAsSystemApp(it.apks, it.info.packageName, it.info.label) }
    }

    fun install(advanced: ApkInstallOptions? = null) {
        (_state.value as? ApkDetailsState.Ready)?.let { installer.install(it.apks, advanced) }
    }

    fun openWith() {
        viewModelScope.launch { openWith.open(entry, forceChooser = true) }
    }
}

/** What an APK file is and how it relates to the installed app, with Install and the other ways to open it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkDetailsScreen(
    onBack: () -> Unit,
    onOpenFolder: (VfsPath) -> Unit,
    onOpenApp: (String) -> Unit,
    viewModel: ApkDetailsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val hasExtendedAccess by viewModel.hasExtendedAccess.collectAsStateWithLifecycle()
    val defaultOptions by viewModel.defaultOptions.collectAsStateWithLifecycle()
    var advanced by remember { mutableStateOf(false) }
    val hasRootAccess by viewModel.hasRootAccess.collectAsStateWithLifecycle()
    if (advanced) {
        AdvancedInstallDialog(
            initial = defaultOptions,
            // Not over an app that is part of the system already.
            canBeSystemApp = hasRootAccess && (state as? ApkDetailsState.Ready)?.info?.installed?.system != true,
            onInstallAsSystemApp = { advanced = false; viewModel.installAsSystemApp() },
            onInstall = { advanced = false; viewModel.install(it) },
            onDismiss = { advanced = false },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(viewModel.path.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (hasExtendedAccess && state is ApkDetailsState.Ready) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.apps_install_advanced)) },
                                    leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                                    onClick = { menu = false; advanced = true },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_with)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                onClick = { menu = false; viewModel.openWith() },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .fillMaxSize(),
        ) {
            when (val s = state) {
                ApkDetailsState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                ApkDetailsState.Cancelled -> Column(
                    Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.download_cancelled), textAlign = TextAlign.Center)
                    TextButton(onClick = viewModel::retry) { Text(stringResource(R.string.action_retry)) }
                }
                is ApkDetailsState.Invalid -> Text(
                    s.message ?: stringResource(R.string.apps_apk_invalid),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
                is ApkDetailsState.Ready -> {
                    val info = s.info
                    val current = info.installed
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
                        item {
                            PackageHeader(ApkIcon(s.apks.base), info.label, info.packageName, versionText(info.versionName, info.versionCode))
                        }
                        item {
                            val status = when {
                                current == null -> stringResource(R.string.apps_apk_not_installed)
                                current.versionCode == info.versionCode -> stringResource(R.string.apps_apk_same_version)
                                current.versionCode < info.versionCode ->
                                    stringResource(R.string.apps_apk_update, versionText(current.versionName, current.versionCode))
                                else -> stringResource(R.string.apps_apk_older, versionText(current.versionName, current.versionCode))
                            }
                            Text(
                                status,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (current != null && current.versionCode > info.versionCode) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            )
                        }
                        item {
                            val launch = remember(current) { current?.let { viewModel.launchIntent(it.packageName) } }
                            PackageActions(
                                buildList {
                                    val installLabel = when {
                                        current == null -> R.string.apps_install
                                        current.versionCode < info.versionCode -> R.string.apps_update
                                        else -> R.string.apps_reinstall
                                    }
                                    add(PackageAction(stringResource(installLabel), Icons.Outlined.InstallMobile) { viewModel.install() })
                                    if (launch != null) {
                                        add(PackageAction(stringResource(R.string.action_open), Icons.AutoMirrored.Outlined.OpenInNew) { AppIntents.open(context, launch) })
                                    }
                                    if (current != null) {
                                        add(PackageAction(stringResource(R.string.apps_installed_app), Icons.Outlined.Apps) { onOpenApp(current.packageName) })
                                    }
                                    add(PackageAction(stringResource(R.string.apps_browse_apk), Icons.Outlined.FolderZip) { onOpenFolder(ArchivePaths.root(viewModel.path)) })
                                },
                            )
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                        item {
                            InfoRow(stringResource(R.string.apps_size_apk), formatSize(s.apks.apks.sumOf { it.length() }))
                            if (s.apks.apks.size > 1) InfoRow(stringResource(R.string.apps_split_apks), s.apks.apks.size.toString())
                            if (info.minSdk > 0) InfoRow(stringResource(R.string.apps_min_android), androidVersion(info.minSdk))
                            InfoRow(stringResource(R.string.apps_target_android), androidVersion(info.targetSdk))
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                        item { PermissionList(info.permissions) }
                    }
                }
            }
        }
    }
}

/** Options for installing this one APK through extended access; they aren't saved. */
@Composable
private fun AdvancedInstallDialog(
    initial: ApkInstallOptions,
    canBeSystemApp: Boolean,
    onInstall: (ApkInstallOptions) -> Unit,
    onInstallAsSystemApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    var options by remember { mutableStateOf(initial) }
    // For this one APK only, never a saved default.
    var asSystemApp by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.apps_install_advanced)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(if (asSystemApp) R.string.apps_as_system_hint else R.string.apps_install_advanced_hint),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                if (canBeSystemApp) OptionRow(R.string.apps_as_system, asSystemApp) { asSystemApp = it }
                // The others are options of a normal installation.
                if (!asSystemApp) {
                    OptionRow(R.string.elevated_install_downgrade, options.allowDowngrade) { options = options.copy(allowDowngrade = it) }
                    OptionRow(R.string.elevated_install_test, options.allowTestOnly) { options = options.copy(allowTestOnly = it) }
                    OptionRow(R.string.elevated_install_permissions, options.grantPermissions) { options = options.copy(grantPermissions = it) }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        OptionRow(R.string.elevated_install_old, options.allowOldTarget) { options = options.copy(allowOldTarget = it) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (asSystemApp) onInstallAsSystemApp() else onInstall(options) }) {
                Text(stringResource(R.string.apps_install))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun OptionRow(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}
