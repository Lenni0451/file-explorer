package net.lenni0451.fileexplorer.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.ThemeMode
import net.lenni0451.fileexplorer.core.model.BackBehavior
import net.lenni0451.fileexplorer.core.model.ConflictDefault
import net.lenni0451.fileexplorer.core.model.OpenWithRanking
import net.lenni0451.fileexplorer.core.model.ProgressDisplay
import net.lenni0451.fileexplorer.core.model.ViewSheetTab
import net.lenni0451.fileexplorer.core.ui.components.SettingsClickItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsSectionHeader
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.core.ui.theme.supportsDynamicColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenFolderOverrides: () -> Unit,
    onOpenDefaultViewOptions: () -> Unit,
    onOpenDefaultApps: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    onOpenHomeLayout: () -> Unit,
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
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(contentPadding = padding) {
            item { SettingsSectionHeader(stringResource(R.string.settings_section_appearance)) }
            item {
                ChoiceItem(
                    title = stringResource(R.string.settings_theme),
                    options = listOf(
                        ThemeMode.SYSTEM to R.string.settings_theme_system,
                        ThemeMode.LIGHT to R.string.settings_theme_light,
                        ThemeMode.DARK to R.string.settings_theme_dark,
                    ),
                    selected = appearance.themeMode,
                    onSelect = viewModel::setThemeMode,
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

            item { SettingsSectionHeader(stringResource(R.string.settings_section_browser)) }
            item {
                SettingsClickItem(
                    title = stringResource(R.string.settings_home_layout),
                    summary = stringResource(R.string.settings_home_layout_summary),
                    onClick = onOpenHomeLayout,
                )
            }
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
                ChoiceItem(
                    title = stringResource(R.string.settings_view_sheet_tab),
                    options = listOf(
                        ViewSheetTab.FOLDER to R.string.view_tab_folder,
                        ViewSheetTab.GLOBAL to R.string.view_tab_global,
                    ),
                    selected = sheetTab,
                    onSelect = viewModel::setViewSheetTab,
                )
            }
            item {
                ChoiceItem(
                    title = stringResource(R.string.settings_back_behavior),
                    options = listOf(
                        BackBehavior.HISTORY to R.string.settings_back_history,
                        BackBehavior.PARENT to R.string.settings_back_parent,
                    ),
                    selected = backBehavior,
                    onSelect = viewModel::setBackBehavior,
                )
            }

            item { SettingsSectionHeader(stringResource(R.string.settings_section_operations)) }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_use_recycle_bin),
                    summary = stringResource(R.string.settings_use_recycle_bin_summary),
                    checked = operations.useRecycleBin,
                    onCheckedChange = viewModel::setUseRecycleBin,
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_confirm_delete),
                    checked = operations.confirmDelete,
                    onCheckedChange = viewModel::setConfirmDelete,
                )
            }
            item {
                ChoiceItem(
                    title = stringResource(R.string.settings_progress_display),
                    options = listOf(
                        ProgressDisplay.MINIMIZED to R.string.settings_progress_minimized,
                        ProgressDisplay.DIALOG to R.string.settings_progress_panel,
                    ),
                    selected = operations.progressDisplay,
                    onSelect = viewModel::setProgressDisplay,
                )
            }
            item {
                ChoiceItem(
                    title = stringResource(R.string.settings_conflict_default),
                    options = listOf(
                        ConflictDefault.ASK to R.string.settings_conflict_ask,
                        ConflictDefault.SKIP to R.string.settings_conflict_skip,
                        ConflictDefault.OVERWRITE to R.string.settings_conflict_replace,
                        ConflictDefault.KEEP_BOTH to R.string.settings_conflict_keep_both,
                    ),
                    selected = operations.conflictDefault,
                    onSelect = viewModel::setConflictDefault,
                )
            }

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
                    title = stringResource(R.string.settings_viewer_player),
                    summary = stringResource(R.string.settings_viewer_player_summary),
                    checked = viewers.builtInPlayer,
                    onCheckedChange = viewModel::setBuiltInPlayer,
                )
            }
            item {
                SettingsClickItem(
                    title = stringResource(R.string.settings_player),
                    summary = stringResource(R.string.settings_player_summary),
                    onClick = onOpenPlayerSettings,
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
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_viewer_apk),
                    summary = stringResource(R.string.settings_viewer_apk_summary),
                    checked = viewers.apkDirectInstall,
                    onCheckedChange = viewModel::setApkDirectInstall,
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_viewer_network_thumbnails),
                    summary = stringResource(R.string.settings_viewer_network_thumbnails_summary),
                    checked = viewers.networkThumbnails,
                    onCheckedChange = viewModel::setNetworkThumbnails,
                )
            }

            item { SettingsSectionHeader(stringResource(R.string.settings_section_open_with)) }
            item {
                ChoiceItem(
                    title = stringResource(R.string.settings_open_with_ranking),
                    options = listOf(
                        OpenWithRanking.MOST_USED to R.string.settings_ranking_most_used,
                        OpenWithRanking.LAST_USED to R.string.settings_ranking_last_used,
                        OpenWithRanking.ALPHABETICAL to R.string.settings_ranking_alphabetical,
                    ),
                    selected = openWith.ranking,
                    onSelect = viewModel::setOpenWithRanking,
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_system_chooser),
                    summary = stringResource(R.string.settings_system_chooser_summary),
                    checked = openWith.useSystemChooser,
                    onCheckedChange = viewModel::setUseSystemChooser,
                )
            }
            item {
                SettingsClickItem(
                    title = stringResource(R.string.settings_default_apps),
                    summary = pluralStringResource(R.plurals.settings_default_apps_summary, defaultApps.size, defaultApps.size),
                    onClick = onOpenDefaultApps,
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                item { SettingsSectionHeader(stringResource(R.string.settings_section_general)) }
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
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ChoiceItem(
    title: String,
    options: List<Pair<T, Int>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            SingleChoiceSegmentedButtonRow(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                options.forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = selected == value,
                        onClick = { onSelect(value) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    ) {
                        Text(stringResource(label), maxLines = 1)
                    }
                }
            }
        },
    )
}
