package net.lenni0451.fileexplorer.ui.settings

import androidx.compose.material.icons.outlined.SettingsBackupRestore
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.Cached
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import net.lenni0451.fileexplorer.ui.common.formatSize
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.ThemeMode
import net.lenni0451.fileexplorer.core.model.TimingSettings
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.core.model.ThumbnailType
import net.lenni0451.fileexplorer.core.model.BackBehavior
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.core.model.ConflictDefault
import net.lenni0451.fileexplorer.ui.archive.compressFormatLabel
import net.lenni0451.fileexplorer.ui.archive.compressLevelLabel
import net.lenni0451.fileexplorer.core.model.OpenWithRanking
import net.lenni0451.fileexplorer.core.model.ApkAction
import net.lenni0451.fileexplorer.core.model.ProgressDisplay
import net.lenni0451.fileexplorer.core.model.ViewSheetTab
import net.lenni0451.fileexplorer.core.ui.components.SettingsClickItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsRadioItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsSectionHeader
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.core.ui.theme.supportsDynamicColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import net.lenni0451.fileexplorer.core.ui.components.SettingsHighlightScroller
import net.lenni0451.fileexplorer.core.ui.components.settingsHighlight

/** The settings pages that live on [SettingsCategoryScreen]; the others have screens of their own. */
enum class SettingsCategory(@StringRes val title: Int, @StringRes val summary: Int, val icon: ImageVector) {
    APPEARANCE(R.string.settings_section_appearance, R.string.settings_appearance_summary, Icons.Outlined.Palette),
    BROWSER(R.string.settings_section_browser, R.string.settings_browser_summary, Icons.Outlined.Folder),
    THUMBNAILS(R.string.settings_section_thumbnails, R.string.settings_thumbnails_summary, Icons.Outlined.PhotoLibrary),
    OPERATIONS(R.string.settings_section_operations, R.string.settings_operations_summary, Icons.Outlined.ContentCopy),
    OPENING(R.string.settings_section_opening, R.string.settings_opening_summary, Icons.AutoMirrored.Outlined.OpenInNew),
    CACHE(R.string.settings_section_cache, R.string.settings_cache_summary, Icons.Outlined.Cached),
    TIMINGS(R.string.settings_section_timings, R.string.settings_timings_summary, Icons.Outlined.Timer),
}

/** Top level: one entry per category. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenCategory: (SettingsCategory) -> Unit,
    onOpenPlayerSettings: () -> Unit,
    onOpenServer: () -> Unit,
    onOpenElevatedAccess: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenSearchResult: (page: SettingsPage, highlight: String?) -> Unit,
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val closeSearch = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching, onBack = closeSearch)
    val resources = LocalResources.current
    val packageManager = LocalContext.current.packageManager
    val items = remember(resources) {
        // Settings this device doesn't show aren't offered either.
        SettingsIndex.entries.filter { entry ->
            Build.VERSION.SDK_INT >= entry.minSdk && (entry.feature == null || packageManager.hasSystemFeature(entry.feature))
        }.map { entry ->
            val page = resources.getString(entry.page.title)
            SettingsSearchItem(
                entry = entry,
                title = resources.getString(entry.title),
                summary = entry.summary?.let(resources::getString),
                location = entry.section?.let { resources.getString(R.string.settings_search_location, page, resources.getString(it)) } ?: page,
                keywords = entry.keywords.map(resources::getString),
            )
        }
    }
    val results = remember(items, query) { SettingsSearch.search(items, query) }

    if (searching) {
        SettingsSearchScaffold(query = query, onQueryChange = { query = it }, onClose = closeSearch) {
            if (query.isNotBlank() && results.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.settings_search_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(results, key = { it.entry.page.toString() + "/" + it.title }) { result ->
                ListItem(
                    headlineContent = { Text(result.title) },
                    supportingContent = {
                        Column {
                            result.summary?.let { Text(it) }
                            Text(result.location, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        onOpenSearchResult(result.entry.page, result.entry.target?.let(resources::getString))
                    },
                )
            }
        }
        return
    }

    SettingsScaffold(
        stringResource(R.string.settings_title),
        onBack,
        actions = {
            IconButton(onClick = { searching = true }) {
                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.settings_search))
            }
        },
    ) {
        item { CategoryItem(SettingsCategory.APPEARANCE, onOpenCategory) }
        item { CategoryItem(SettingsCategory.BROWSER, onOpenCategory) }
        item { CategoryItem(SettingsCategory.THUMBNAILS, onOpenCategory) }
        item { CategoryItem(SettingsCategory.OPERATIONS, onOpenCategory) }
        item { CategoryItem(SettingsCategory.OPENING, onOpenCategory) }
        item { CategoryItem(SettingsCategory.CACHE, onOpenCategory) }
        item { CategoryItem(SettingsCategory.TIMINGS, onOpenCategory) }
        item {
            SettingsClickItem(
                title = stringResource(R.string.settings_player),
                summary = stringResource(R.string.settings_player_summary),
                icon = Icons.Outlined.PlayCircle,
                onClick = onOpenPlayerSettings,
            )
        }
        item {
            SettingsClickItem(
                title = stringResource(R.string.server_title_short),
                summary = stringResource(R.string.settings_server_summary),
                icon = Icons.Outlined.WifiTethering,
                onClick = onOpenServer,
            )
        }
        item {
            SettingsClickItem(
                title = stringResource(R.string.elevated_title),
                summary = stringResource(R.string.elevated_summary),
                icon = Icons.Outlined.AdminPanelSettings,
                onClick = onOpenElevatedAccess,
            )
        }
        item {
            SettingsClickItem(
                title = stringResource(R.string.backup_title),
                summary = stringResource(R.string.backup_summary),
                icon = Icons.Outlined.SettingsBackupRestore,
                onClick = onOpenBackup,
            )
        }
    }
}

@Composable
private fun CategoryItem(category: SettingsCategory, onOpen: (SettingsCategory) -> Unit) {
    SettingsClickItem(
        title = stringResource(category.title),
        summary = stringResource(category.summary),
        icon = category.icon,
        onClick = { onOpen(category) },
    )
}

@Composable
fun SettingsCategoryScreen(
    category: SettingsCategory,
    onBack: () -> Unit,
    onOpenFolderOverrides: () -> Unit,
    onOpenDefaultViewOptions: () -> Unit,
    onOpenDefaultApps: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val operations by viewModel.operations.collectAsStateWithLifecycle()
    val openWith by viewModel.openWith.collectAsStateWithLifecycle()
    val defaultApps by viewModel.defaultApps.collectAsStateWithLifecycle()
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val overrideCount by viewModel.overrideCount.collectAsStateWithLifecycle()
    val backBehavior by viewModel.backBehavior.collectAsStateWithLifecycle()
    val sheetTab by viewModel.viewSheetTab.collectAsStateWithLifecycle()
    val viewers by viewModel.viewers.collectAsStateWithLifecycle()
    val systemViewers by viewModel.systemViewersEnabled.collectAsStateWithLifecycle()
    val display by viewModel.display.collectAsStateWithLifecycle()
    val cache by viewModel.cache.collectAsStateWithLifecycle()
    val cacheUsage by viewModel.cacheUsage.collectAsStateWithLifecycle()
    val timings by viewModel.timings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val close = stringResource(R.string.action_close)
    val unsavedEdits by viewModel.unsavedEdits.collectAsStateWithLifecycle()

    unsavedEdits?.let { count ->
        AlertDialog(
            onDismissRequest = { viewModel.confirmClearCache(null) },
            title = { Text(stringResource(R.string.settings_cache_unsaved_title)) },
            text = { Text(pluralStringResource(R.plurals.settings_cache_unsaved, count, count)) },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmClearCache(true) }) { Text(stringResource(R.string.settings_cache_unsaved_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.confirmClearCache(false) }) { Text(stringResource(R.string.settings_cache_unsaved_keep)) }
            },
        )
    }

    SettingsScaffold(stringResource(category.title), onBack) {
        when (category) {
            SettingsCategory.APPEARANCE -> {
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_theme),
                        options = listOf(
                            ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                            ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                            ThemeMode.DARK to stringResource(R.string.settings_theme_dark),
                        ),
                        selected = appearance.themeMode,
                        onSelect = viewModel::setThemeMode,
                        dismissLabel = close,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_amoled),
                        summary = stringResource(R.string.settings_amoled_summary),
                        checked = appearance.amoledBlack,
                        onCheckedChange = viewModel::setAmoledBlack,
                        enabled = appearance.themeMode != ThemeMode.LIGHT,
                    )
                }
                if (supportsDynamicColor) {
                    item {
                        SettingsSwitchItem(
                            title = stringResource(R.string.settings_dynamic_color),
                            summary = stringResource(R.string.settings_dynamic_color_summary),
                            checked = appearance.dynamicColor,
                            onCheckedChange = viewModel::setDynamicColor,
                        )
                    }
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_size_units),
                        options = listOf(
                            true to stringResource(R.string.settings_size_units_binary),
                            false to stringResource(R.string.settings_size_units_decimal),
                        ),
                        selected = display.binarySizes,
                        onSelect = viewModel::setBinarySizes,
                        dismissLabel = close,
                    )
                }
                // Per-app languages are a system setting since Android 13.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    item {
                        SettingsClickItem(
                            title = stringResource(R.string.settings_language),
                            summary = stringResource(R.string.settings_language_summary),
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_LOCALE_SETTINGS)
                                        .setData(Uri.fromParts("package", context.packageName, null)),
                                )
                            },
                        )
                    }
                }
            }

            SettingsCategory.BROWSER -> {
                item { SettingsSectionHeader(stringResource(R.string.settings_section_view)) }
                item {
                    SettingsClickItem(
                        title = stringResource(R.string.settings_default_view),
                        summary = stringResource(R.string.settings_default_view_summary),
                        onClick = onOpenDefaultViewOptions,
                    )
                }
                item {
                    SettingsClickItem(
                        title = stringResource(R.string.settings_folder_overrides),
                        summary = pluralStringResource(R.plurals.settings_folder_overrides_summary, overrideCount, overrideCount),
                        onClick = onOpenFolderOverrides,
                    )
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_view_sheet_tab),
                        options = listOf(
                            ViewSheetTab.FOLDER to stringResource(R.string.view_tab_folder),
                            ViewSheetTab.GLOBAL to stringResource(R.string.view_tab_global),
                        ),
                        selected = sheetTab,
                        onSelect = viewModel::setViewSheetTab,
                        dismissLabel = close,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_dim_hidden),
                        summary = stringResource(R.string.settings_dim_hidden_summary),
                        checked = display.dimHidden,
                        onCheckedChange = viewModel::setDimHidden,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_network_folder_counts),
                        summary = stringResource(R.string.settings_network_folder_counts_summary),
                        checked = viewers.networkFolderCounts,
                        onCheckedChange = viewModel::setNetworkFolderCounts,
                    )
                }
                if (viewers.networkFolderCounts) {
                    item {
                        TimeLimitItem(
                            title = stringResource(R.string.settings_network_folder_count_limit),
                            millis = viewers.networkFolderCountMillis,
                            presets = listOf(250L, 500L, 1_000L, 2_000L, 5_000L, 10_000L),
                            range = 100L..600_000L,
                            onChange = viewModel::setNetworkFolderCountMillis,
                        )
                    }
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_navigation)) }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_back_behavior),
                        options = listOf(
                            BackBehavior.HISTORY to stringResource(R.string.settings_back_history),
                            BackBehavior.PARENT to stringResource(R.string.settings_back_parent),
                        ),
                        selected = backBehavior,
                        onSelect = viewModel::setBackBehavior,
                        dismissLabel = close,
                    )
                }
                item {
                    val twoPanes by viewModel.twoPanes.collectAsStateWithLifecycle()
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_two_panes),
                        summary = stringResource(R.string.settings_two_panes_summary),
                        checked = twoPanes,
                        onCheckedChange = viewModel::setTwoPanes,
                    )
                }
            }

            SettingsCategory.THUMBNAILS -> {
                item {
                    SettingsClickItem(
                        title = stringResource(R.string.settings_thumbnails_show),
                        summary = stringResource(R.string.settings_thumbnails_show_summary),
                        onClick = onOpenDefaultViewOptions,
                    )
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_thumbnail_types)) }
                val thumbnailTypes = listOf(
                    Triple(ThumbnailType.IMAGE, R.string.settings_thumbnails_images, R.string.settings_thumbnails_images_summary),
                    Triple(ThumbnailType.VIDEO, R.string.settings_thumbnails_videos, R.string.settings_thumbnails_videos_summary),
                    Triple(ThumbnailType.AUDIO, R.string.settings_thumbnails_audio, R.string.settings_thumbnails_audio_summary),
                    Triple(ThumbnailType.PDF, R.string.settings_thumbnails_pdf, R.string.settings_thumbnails_pdf_summary),
                    Triple(ThumbnailType.DOCUMENT, R.string.settings_thumbnails_documents, R.string.settings_thumbnails_documents_summary),
                    Triple(ThumbnailType.APK, R.string.settings_thumbnails_apk, R.string.settings_thumbnails_apk_summary),
                    Triple(ThumbnailType.APP_FOLDER, R.string.settings_thumbnails_app_folders, R.string.settings_thumbnails_app_folders_summary),
                )
                thumbnailTypes.forEach { (type, title, summary) ->
                    item(key = "thumbnails:" + type.name) {
                        SettingsSwitchItem(
                            title = stringResource(title),
                            summary = stringResource(summary),
                            checked = type !in viewers.thumbnailsOff,
                            onCheckedChange = { viewModel.setThumbnails(type, it) },
                        )
                    }
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_network_thumbnails),
                        summary = stringResource(R.string.settings_viewer_network_thumbnails_summary),
                        checked = viewers.networkThumbnails,
                        onCheckedChange = viewModel::setNetworkThumbnails,
                    )
                }
            }

            SettingsCategory.OPERATIONS -> {
                item { SettingsSectionHeader(stringResource(R.string.settings_section_deleting)) }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_use_recycle_bin),
                        summary = stringResource(R.string.settings_use_recycle_bin_summary),
                        checked = operations.useRecycleBin,
                        onCheckedChange = viewModel::setUseRecycleBin,
                    )
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_trash_max_age),
                        options = listOf(0, 7, 30, 90).map { days ->
                            days to if (days == 0) stringResource(R.string.settings_trash_keep_forever)
                            else pluralStringResource(R.plurals.settings_trash_days, days, days)
                        },
                        selected = operations.trashMaxAgeDays,
                        onSelect = { viewModel.setTrashMaxAgeDays(it) },
                        dismissLabel = close,
                        enabled = operations.useRecycleBin,
                    )
                }
                item {
                    SizeLimitItem(
                        title = stringResource(R.string.settings_trash_max_size),
                        bytes = operations.trashMaxSizeBytes,
                        onChange = { viewModel.setTrashMaxSizeBytes(it) },
                        enabled = operations.useRecycleBin,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_confirm_delete),
                        checked = operations.confirmDelete,
                        onCheckedChange = viewModel::setConfirmDelete,
                    )
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_copy_move)) }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_conflict_default),
                        options = listOf(
                            ConflictDefault.ASK to stringResource(R.string.settings_conflict_ask),
                            ConflictDefault.SKIP to stringResource(R.string.settings_conflict_skip),
                            ConflictDefault.OVERWRITE to stringResource(R.string.settings_conflict_replace),
                            ConflictDefault.KEEP_BOTH to stringResource(R.string.settings_conflict_keep_both),
                        ),
                        selected = operations.conflictDefault,
                        onSelect = viewModel::setConflictDefault,
                        dismissLabel = close,
                    )
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_progress_display),
                        options = listOf(
                            ProgressDisplay.MINIMIZED to stringResource(R.string.settings_progress_minimized),
                            ProgressDisplay.DIALOG to stringResource(R.string.settings_progress_panel),
                        ),
                        selected = operations.progressDisplay,
                        onSelect = viewModel::setProgressDisplay,
                        dismissLabel = close,
                    )
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_compress)) }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_compress_format),
                        options = CompressFormat.entries.map { it to compressFormatLabel(it) },
                        selected = operations.compressFormat,
                        onSelect = viewModel::setCompressFormat,
                        dismissLabel = close,
                    )
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_compress_level),
                        options = CompressLevel.entries.map { it to compressLevelLabel(it) },
                        selected = operations.compressLevel,
                        onSelect = viewModel::setCompressLevel,
                        dismissLabel = close,
                    )
                }
            }

            SettingsCategory.OPENING -> {
                item { SettingsSectionHeader(stringResource(R.string.settings_section_viewers)) }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_images),
                        summary = stringResource(R.string.settings_viewer_images_summary),
                        checked = viewers.builtInImageViewer,
                        onCheckedChange = viewModel::setBuiltInImageViewer,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_gif_controls),
                        summary = stringResource(R.string.settings_viewer_gif_controls_summary),
                        checked = viewers.gifControls,
                        onCheckedChange = viewModel::setGifControls,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_player),
                        summary = stringResource(R.string.settings_viewer_player_summary),
                        checked = viewers.builtInPlayer,
                        onCheckedChange = viewModel::setBuiltInPlayer,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_text),
                        summary = stringResource(R.string.settings_viewer_text_summary),
                        checked = viewers.builtInTextEditor,
                        onCheckedChange = viewModel::setBuiltInTextEditor,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_pdf),
                        summary = stringResource(R.string.settings_viewer_pdf_summary),
                        checked = viewers.builtInPdfViewer,
                        onCheckedChange = viewModel::setBuiltInPdfViewer,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_pdf_position),
                        summary = stringResource(R.string.settings_viewer_pdf_position_summary),
                        checked = viewers.pdfRememberPosition,
                        onCheckedChange = viewModel::setPdfRememberPosition,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_pdf_lock_axis),
                        summary = stringResource(R.string.settings_viewer_pdf_lock_axis_summary),
                        checked = viewers.pdfLockScrollAxis,
                        onCheckedChange = viewModel::setPdfLockScrollAxis,
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_viewer_archives),
                        summary = stringResource(R.string.settings_viewer_archives_summary),
                        checked = viewers.browseArchives,
                        onCheckedChange = viewModel::setBrowseArchives,
                    )
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_viewer_apk),
                        options = listOf(
                            ApkAction.DETAILS to stringResource(R.string.settings_apk_details),
                            ApkAction.INSTALL to stringResource(R.string.settings_apk_install),
                            ApkAction.OPEN_WITH to stringResource(R.string.settings_apk_open_with),
                        ),
                        selected = viewers.apkAction,
                        onSelect = viewModel::setApkAction,
                        dismissLabel = stringResource(R.string.action_cancel),
                    )
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_system_viewers)) }
                item {
                    Text(
                        stringResource(R.string.settings_system_viewers_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                items(net.lenni0451.fileexplorer.ui.open.InternalViewer.entries.toList(), key = { "system:" + it.name }) { viewer ->
                    SettingsSwitchItem(
                        title = stringResource(viewer.label),
                        checked = viewer in systemViewers,
                        onCheckedChange = { viewModel.setSystemViewer(viewer, it) },
                    )
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_open_with)) }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_system_chooser),
                        summary = stringResource(R.string.settings_system_chooser_summary),
                        checked = openWith.useSystemChooser,
                        onCheckedChange = viewModel::setUseSystemChooser,
                    )
                }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_open_with_ranking),
                        options = listOf(
                            OpenWithRanking.MOST_USED to stringResource(R.string.settings_ranking_most_used),
                            OpenWithRanking.LAST_USED to stringResource(R.string.settings_ranking_last_used),
                            OpenWithRanking.ALPHABETICAL to stringResource(R.string.settings_ranking_alphabetical),
                        ),
                        selected = openWith.ranking,
                        onSelect = viewModel::setOpenWithRanking,
                        dismissLabel = close,
                        // The system chooser has an order of its own.
                        enabled = !openWith.useSystemChooser,
                    )
                }
                item {
                    SettingsClickItem(
                        title = stringResource(R.string.settings_default_apps),
                        summary = pluralStringResource(R.plurals.settings_default_apps_summary, defaultApps.size, defaultApps.size),
                        onClick = onOpenDefaultApps,
                    )
                }
            }

            SettingsCategory.TIMINGS -> {
                item { SettingsSectionHeader(stringResource(R.string.settings_timings_section_network)) }
                timingItem(Timing.NETWORK_CONNECT, R.string.settings_timing_network_connect, R.string.settings_timing_network_connect_summary, timings, viewModel::setTiming)
                timingItem(Timing.NETWORK_RESPONSE, R.string.settings_timing_network_response, R.string.settings_timing_network_response_summary, timings, viewModel::setTiming)
                timingItem(Timing.NETWORK_IDLE, R.string.settings_timing_network_idle, R.string.settings_timing_network_idle_summary, timings, viewModel::setTiming)
                timingItem(Timing.SCAN_PROBE, R.string.settings_timing_scan_probe, R.string.settings_timing_scan_probe_summary, timings, viewModel::setTiming)
                timingItem(Timing.SCAN_LISTEN, R.string.settings_timing_scan_listen, R.string.settings_timing_scan_listen_summary, timings, viewModel::setTiming)
                item { SettingsSectionHeader(stringResource(R.string.settings_timings_section_player)) }
                timingItem(Timing.PLAYER_CONTROLS_HIDE, R.string.settings_timing_controls_hide, R.string.settings_timing_controls_hide_summary, timings, viewModel::setTiming)
                timingItem(Timing.SLEEP_FADE, R.string.settings_timing_sleep_fade, R.string.settings_timing_sleep_fade_summary, timings, viewModel::setTiming)
                timingItem(Timing.RESUME_MIN, R.string.settings_timing_resume_min, R.string.settings_timing_resume_min_summary, timings, viewModel::setTiming)
                timingItem(Timing.RESUME_END_MARGIN, R.string.settings_timing_resume_end, R.string.settings_timing_resume_end_summary, timings, viewModel::setTiming)
            }

            SettingsCategory.CACHE -> {
                item {
                    Text(
                        stringResource(R.string.settings_cache_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_cache_usage)) },
                        supportingContent = { Text(cacheUsage?.let { formatSize(it) } ?: "…") },
                        trailingContent = {
                            OutlinedButton(onClick = viewModel::clearCache, enabled = (cacheUsage ?: 0) > 0) {
                                Text(stringResource(R.string.settings_cache_clear))
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.settingsHighlight(stringResource(R.string.settings_cache_usage)),
                    )
                }
                item { SettingsSectionHeader(stringResource(R.string.settings_section_cache_cleanup)) }
                item {
                    SettingsRadioItem(
                        title = stringResource(R.string.settings_cache_max_age),
                        options = listOf(1, 24, 7 * 24, 30 * 24, 0).map { hours ->
                            hours to when {
                                hours == 0 -> stringResource(R.string.settings_cache_keep)
                                hours < 24 -> pluralStringResource(R.plurals.settings_cache_hours, hours, hours)
                                else -> pluralStringResource(R.plurals.settings_trash_days, hours / 24, hours / 24)
                            }
                        },
                        selected = cache.maxAgeHours,
                        onSelect = { viewModel.setCacheMaxAgeHours(it) },
                        dismissLabel = close,
                    )
                }
                item {
                    SizeLimitItem(
                        title = stringResource(R.string.settings_cache_max_size),
                        bytes = cache.maxSizeBytes,
                        onChange = { viewModel.setCacheMaxSizeBytes(it) },
                    )
                }
            }
        }
    }
}

private fun LazyListScope.timingItem(
    timing: Timing,
    @StringRes title: Int,
    @StringRes summary: Int,
    timings: TimingSettings,
    onChange: (Timing, Long) -> Unit,
) {
    item(key = timing.name) {
        TimeLimitItem(
            title = stringResource(title),
            summary = stringResource(summary),
            millis = timings[timing],
            presets = timing.presets,
            range = timing.range,
            onChange = { onChange(timing, it) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val listState = rememberLazyListState()
    SettingsHighlightScroller(listState) { listState.layoutInfo.viewportSize.height }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = actions,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(state = listState, contentPadding = padding, content = content)
    }
}

/** The settings page while searching: the search field in the top bar, the results below. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSearchScaffold(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = {
                    TextField(
                        value = query,
                        onValueChange = onQueryChange,
                        placeholder = { Text(stringResource(R.string.settings_search_hint)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_cancel))
                                }
                            }
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus),
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(contentPadding = padding, content = content)
    }
}
