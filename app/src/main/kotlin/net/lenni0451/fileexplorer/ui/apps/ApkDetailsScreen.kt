package net.lenni0451.fileexplorer.ui.apps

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.ApkFileInfo
import net.lenni0451.fileexplorer.data.InstalledApps
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.navigation.ApkDetailsRoute
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.ui.common.ApkIcon
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.vfs.local.toFile
import javax.inject.Inject

sealed interface ApkDetailsState {
    data object Loading : ApkDetailsState
    data object Invalid : ApkDetailsState

    /** [local] is the APK itself, or its copy for one on a share or in an archive. */
    data class Ready(val info: ApkFileInfo, val local: FileEntry) : ApkDetailsState
}

@HiltViewModel
class ApkDetailsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val installed: InstalledApps,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
    private val openWith: OpenWithController,
    @ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {
    val path: VfsPath = VfsPath.parse(savedStateHandle.toRoute<ApkDetailsRoute>().path)
    private val entry = FileEntry(path, isDirectory = false)

    private val _state = MutableStateFlow<ApkDetailsState>(ApkDetailsState.Loading)
    val state: StateFlow<ApkDetailsState> = _state.asStateFlow()

    init {
        load()
        // Installing (or removing) the app changes how this APK relates to it.
        viewModelScope.launch { installed.changes.collect { load() } }
    }

    private fun load() {
        viewModelScope.launch {
            val local = try {
                copies.localEntry(entry)
            } catch (e: VfsException.PasswordRequired) {
                passwords.ask(e.path, e.wrong) { load() }
                return@launch
            } catch (_: Exception) {
                null
            }
            val info = local?.let { installed.inspect(it.path.toFile()) }
            _state.value = if (info != null && local != null) ApkDetailsState.Ready(info, local) else ApkDetailsState.Invalid
        }
    }

    fun launchIntent(packageName: String) = installed.launchIntent(packageName)

    /** The system installer, or the "Open with" chooser if there is none (or it refuses). */
    fun install() {
        appScope.launch { if (!openWith.install(entry)) openWith.open(entry, forceChooser = true) }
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
                ApkDetailsState.Invalid -> Text(
                    stringResource(R.string.apps_apk_invalid),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
                is ApkDetailsState.Ready -> {
                    val info = s.info
                    val current = info.installed
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
                        item {
                            PackageHeader(ApkIcon(s.local.path.toFile()), info.label, info.packageName, versionText(info.versionName, info.versionCode))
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
                                    add(PackageAction(stringResource(installLabel), Icons.Outlined.InstallMobile, viewModel::install))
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
                            InfoRow(stringResource(R.string.apps_size_apk), formatSize(s.local.size.coerceAtLeast(s.local.path.toFile().length())))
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
