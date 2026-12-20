package net.lenni0451.fileexplorer.navigation

import net.lenni0451.fileexplorer.ui.settings.BackupScreen
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import net.lenni0451.fileexplorer.ui.browser.AdvancedRenameScreen
import net.lenni0451.fileexplorer.ui.browser.BrowserPanes
import net.lenni0451.fileexplorer.ui.browser.BrowserScreen
import net.lenni0451.fileexplorer.ui.browser.secondPaneViewModel
import net.lenni0451.fileexplorer.ui.connections.ConnectionEditScreen
import net.lenni0451.fileexplorer.ui.home.HomeScreen
import net.lenni0451.fileexplorer.ui.image.ImageViewerScreen
import net.lenni0451.fileexplorer.ui.editor.HexEditorScreen
import net.lenni0451.fileexplorer.ui.editor.TextEditorScreen
import net.lenni0451.fileexplorer.ui.open.FileOpener
import net.lenni0451.fileexplorer.ui.open.OpenAction
import net.lenni0451.fileexplorer.ui.pdf.PdfViewerScreen
import net.lenni0451.fileexplorer.ui.apps.ApkDetailsScreen
import net.lenni0451.fileexplorer.ui.apps.AppDetailsScreen
import net.lenni0451.fileexplorer.ui.apps.AppsScreen
import net.lenni0451.fileexplorer.ui.search.SearchScreen
import net.lenni0451.fileexplorer.ui.server.ServerScreen
import net.lenni0451.fileexplorer.ui.settings.DefaultAppsScreen
import net.lenni0451.fileexplorer.ui.settings.ElevatedAccessScreen
import net.lenni0451.fileexplorer.ui.settings.SettingsCategory
import net.lenni0451.fileexplorer.ui.settings.SettingsCategoryScreen
import net.lenni0451.fileexplorer.ui.settings.DefaultViewOptionsScreen
import net.lenni0451.fileexplorer.ui.trash.TrashScreen
import net.lenni0451.fileexplorer.ui.storage.StorageToolScreen
import net.lenni0451.fileexplorer.ui.storage.StorageToolsScreen
import net.lenni0451.fileexplorer.ui.settings.FolderOverridesScreen
import net.lenni0451.fileexplorer.ui.settings.PlayerSettingsScreen
import net.lenni0451.fileexplorer.ui.settings.SettingsScreen
import androidx.compose.runtime.CompositionLocalProvider
import net.lenni0451.fileexplorer.core.ui.components.LocalSettingsHighlight
import net.lenni0451.fileexplorer.core.ui.components.rememberSettingsHighlight
import net.lenni0451.fileexplorer.ui.settings.SettingsPage

@Serializable
data object HomeRoute

/** [path] is a VfsPath string. */
@Serializable
data class BrowserRoute(val path: String)

/** Find-and-replace rename of what is selected in the browser below it, in its second pane if [secondPane]. */
@Serializable
data class AdvancedRenameRoute(val secondPane: Boolean, val replace: String = "")

@Serializable
data object SettingsRoute

@Serializable
data object FolderOverridesRoute

@Serializable
data object DefaultViewOptionsRoute

/** [root] is a VfsPath string. */
@Serializable
data class SearchRoute(val root: String)

@Serializable
data object TrashRoute

/** [root] (a VfsPath string) is offered as the location besides the storage volumes. */
@Serializable
data class StorageToolsRoute(val root: String? = null)

/** [tool] is a StorageTool name, [root] the VfsPath string of the scanned folder. */
@Serializable
data class StorageToolRoute(val tool: String, val root: String)

@Serializable
data object DefaultAppsRoute

// [highlight] on settings pages: the title of the setting to scroll to and light up (from the settings search).

@Serializable
data class PlayerSettingsRoute(val highlight: String? = null)

@Serializable
data class ElevatedAccessRoute(val highlight: String? = null)

@Serializable
data class BackupRoute(val highlight: String? = null)

/** [category] is a SettingsCategory name. */
@Serializable
data class SettingsCategoryRoute(val category: String, val highlight: String? = null)

/** [id] 0 creates a new connection, preset to [protocol] (a RemoteProtocol name). */
@Serializable
data class ConnectionEditRoute(val id: Long = 0, val protocol: String? = null)

/** [share] (a VfsPath string) becomes the shared folder when set. */
@Serializable
data class ServerRoute(val share: String? = null, val highlight: String? = null)

/** [container] is the folder (or library category) to page through, [path] the image shown first. */
@Serializable
data class ImageViewerRoute(val container: String, val path: String)

/** [title] replaces the file name (files shared by other apps: their URI rarely ends in the name). */
@Serializable
/** [line] (1-based, 0 for none) and [find]: where to open, e.g. a match of a content search. */
data class TextEditorRoute(val path: String, val title: String? = null, val line: Int = 0, val find: String? = null)

@Serializable
data object AppsRoute

@Serializable
data class AppDetailsRoute(val packageName: String)

/** [path] is the VfsPath string of an APK file. */
@Serializable
data class ApkDetailsRoute(val path: String)

/** [title] replaces the file name, as for [TextEditorRoute]. */
@Serializable
data class PdfViewerRoute(val path: String, val title: String? = null)

@Serializable
data class HexEditorRoute(val path: String, val title: String? = null)

private const val DURATION = 320
private val EASING = FastOutSlowInEasing

/**
 * How long a newly opened screen holds still before it slides in. Its first frames (building the whole screen,
 * then rendering it for the first time) take a few times as long as a normal frame, and the slide's clock is
 * already running then: without the hold, the first visible step jumps a good part of the way in.
 */
private const val ENTER_HOLD = 60

// Full slide: a new screen slides in completely over the current one, which drifts slightly left;
// back is the exact reverse (NavHost draws the popped screen on top). No crossfade.
internal val slideEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition =
    { slideInHorizontally(tween(DURATION, delayMillis = ENTER_HOLD, easing = EASING)) { it } }
internal val slideExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition =
    { slideOutHorizontally(tween(DURATION, delayMillis = ENTER_HOLD, easing = EASING)) { -it / 4 } }
internal val slidePopEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition =
    { slideInHorizontally(tween(DURATION, easing = EASING)) { -it / 4 } }
internal val slidePopExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition =
    { slideOutHorizontally(tween(DURATION, easing = EASING)) { it } }

/**
 * Leaves the screen of [entry], but only while it is the one on top: taps that arrive during the closing
 * animation (or a second, quick tap on a back button) would otherwise pop the screens below it, and finally the
 * start screen, which leaves nothing to show.
 */
fun NavController.back(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id && previousBackStackEntry != null) popBackStack()
}

@Composable
fun AppNavHost(pendingNavigation: PendingNavigation, fileOpener: FileOpener, modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    // Home screen shortcuts and other outside requests to open a folder.
    LaunchedEffect(pendingNavigation) {
        // A shortcut (or another outside request) starts over from the home screen: back from the folder leads
        // there, not into whatever was open before.
        pendingNavigation.folders.collect { navController.navigate(BrowserRoute(it.toString())) { popUpTo<HomeRoute>() } }
    }
    LaunchedEffect(pendingNavigation) {
        pendingNavigation.serverScreen.collect { navController.navigate(ServerRoute()) { launchSingleTop = true } }
    }
    // Files opened anywhere that need a screen of their own.
    LaunchedEffect(fileOpener) {
        fileOpener.actions.collect { action ->
            when (action) {
                is OpenAction.ShowImage -> navController.navigate(ImageViewerRoute(action.container.toString(), action.file.toString()))
                is OpenAction.Browse -> navController.navigate(BrowserRoute(action.path.toString()))
                is OpenAction.EditText -> navController.navigate(TextEditorRoute(action.file.toString(), line = action.line, find = action.find))
                is OpenAction.EditHex -> navController.navigate(HexEditorRoute(action.file.toString()))
                is OpenAction.ShowPdf -> navController.navigate(PdfViewerRoute(action.file.toString()))
                is OpenAction.ShowApk -> navController.navigate(ApkDetailsRoute(action.file.toString()))
            }
        }
    }
    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        modifier = modifier,
        enterTransition = slideEnter,
        exitTransition = slideExit,
        popEnterTransition = slidePopEnter,
        popExitTransition = slidePopExit,
        // Predictive back (gesture, or a held 3-button back press on Android 16) has its own transitions that
        // default to a scale-down; use the same slide so every back looks identical.
        predictivePopEnterTransition = { slidePopEnter() },
        predictivePopExitTransition = { slidePopExit() },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
                onOpenTrash = { navController.navigate(TrashRoute) },
                onOpenStorageTools = { navController.navigate(StorageToolsRoute()) },
                onOpenApps = { navController.navigate(AppsRoute) },
                onEditConnection = { navController.navigate(ConnectionEditRoute(it)) },
                onOpenServer = { navController.navigate(ServerRoute()) },
            )
        }
        composable<ElevatedAccessRoute> { entry ->
            SettingsHighlightProvider(entry.toRoute<ElevatedAccessRoute>().highlight) {
                ElevatedAccessScreen(onBack = { navController.back(entry) })
            }
        }
        composable<ServerRoute> { entry ->
            SettingsHighlightProvider(entry.toRoute<ServerRoute>().highlight) {
                ServerScreen(onBack = { navController.back(entry) })
            }
        }
        composable<ConnectionEditRoute> { entry ->
            ConnectionEditScreen(onDone = { navController.back(entry) })
        }
        composable<BrowserRoute> { entry ->
            BrowserPanes(
                entry,
                home = { onOpenFolder, onBack ->
                    HomeScreen(
                        onOpenSettings = { navController.navigate(SettingsRoute) },
                        onOpenFolder = onOpenFolder,
                        onOpenTrash = { navController.navigate(TrashRoute) },
                        onOpenStorageTools = { navController.navigate(StorageToolsRoute()) },
                        onOpenApps = { navController.navigate(AppsRoute) },
                        onEditConnection = { navController.navigate(ConnectionEditRoute(it)) },
                        onOpenServer = { navController.navigate(ServerRoute()) },
                        onBack = onBack,
                        viewModel = hiltViewModel(entry),
                    )
                },
            ) { pane, viewModel ->
                BrowserScreen(
                    onExit = { navController.back(entry) },
                    onSearch = { navController.navigate(SearchRoute(it.toString())) },
                    onEditConnection = { navController.navigate(ConnectionEditRoute(it)) },
                    onShareOnNetwork = { navController.navigate(ServerRoute(share = it.toString())) },
                    onSetUpElevatedAccess = { navController.navigate(ElevatedAccessRoute()) },
                    onStorageTools = { navController.navigate(StorageToolsRoute(it.toString())) },
                    onAdvancedRename = { navController.navigate(AdvancedRenameRoute(viewModel.isSecondPane, it)) },
                    pane = pane,
                    viewModel = viewModel,
                )
            }
        }
        composable<AdvancedRenameRoute> { entry ->
            val route = entry.toRoute<AdvancedRenameRoute>()
            // The selection lives in the browser's own ViewModel.
            val browser = remember(entry) { navController.getBackStackEntry<BrowserRoute>() }
            AdvancedRenameScreen(
                initialReplace = route.replace,
                onBack = { navController.back(entry) },
                viewModel = if (route.secondPane) secondPaneViewModel(browser) else hiltViewModel(browser),
            )
        }
        composable<SettingsRoute> { entry ->
            SettingsScreen(
                onBack = { navController.back(entry) },
                onOpenCategory = { navController.navigate(SettingsCategoryRoute(it.name)) },
                onOpenPlayerSettings = { navController.navigate(PlayerSettingsRoute()) },
                onOpenServer = { navController.navigate(ServerRoute()) },
                onOpenElevatedAccess = { navController.navigate(ElevatedAccessRoute()) },
                onOpenBackup = { navController.navigate(BackupRoute()) },
                onOpenSearchResult = { page, highlight ->
                    navController.navigate(
                        when (page) {
                            is SettingsPage.Category -> SettingsCategoryRoute(page.category.name, highlight)
                            SettingsPage.Player -> PlayerSettingsRoute(highlight)
                            SettingsPage.Server -> ServerRoute(highlight = highlight)
                            SettingsPage.ElevatedAccess -> ElevatedAccessRoute(highlight)
                            SettingsPage.Backup -> BackupRoute(highlight)
                        },
                    )
                },
            )
        }
        composable<BackupRoute> { entry ->
            SettingsHighlightProvider(entry.toRoute<BackupRoute>().highlight) {
                BackupScreen(onBack = { navController.back(entry) })
            }
        }
        composable<SettingsCategoryRoute> { entry ->
            val route = entry.toRoute<SettingsCategoryRoute>()
            SettingsHighlightProvider(route.highlight) {
                SettingsCategoryScreen(
                    category = SettingsCategory.valueOf(route.category),
                    onBack = { navController.back(entry) },
                    onOpenFolderOverrides = { navController.navigate(FolderOverridesRoute) },
                    onOpenDefaultViewOptions = { navController.navigate(DefaultViewOptionsRoute) },
                    onOpenDefaultApps = { navController.navigate(DefaultAppsRoute) },
                )
            }
        }
        composable<FolderOverridesRoute> { entry ->
            FolderOverridesScreen(
                onBack = { navController.back(entry) },
                onOpenFolder = { navController.navigate(BrowserRoute(it)) },
            )
        }
        composable<DefaultViewOptionsRoute> { entry ->
            DefaultViewOptionsScreen(onBack = { navController.back(entry) })
        }
        composable<SearchRoute> { entry ->
            SearchScreen(
                onBack = { navController.back(entry) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
            )
        }
        composable<StorageToolsRoute> { entry ->
            StorageToolsScreen(
                onBack = { navController.back(entry) },
                onOpenTool = { tool, root -> navController.navigate(StorageToolRoute(tool.name, root.toString())) },
            )
        }
        composable<StorageToolRoute> { entry ->
            StorageToolScreen(
                onBack = { navController.back(entry) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
            )
        }
        composable<TrashRoute> { entry ->
            TrashScreen(onBack = { navController.back(entry) })
        }
        composable<DefaultAppsRoute> { entry ->
            DefaultAppsScreen(onBack = { navController.back(entry) })
        }
        composable<PlayerSettingsRoute> { entry ->
            SettingsHighlightProvider(entry.toRoute<PlayerSettingsRoute>().highlight) {
                PlayerSettingsScreen(onBack = { navController.back(entry) })
            }
        }
        composable<ImageViewerRoute> { entry ->
            ImageViewerScreen(onBack = { navController.back(entry) })
        }
        composable<TextEditorRoute> { entry ->
            TextEditorScreen(
                onBack = { navController.back(entry) },
                onOpenHex = { path, title -> navController.navigate(HexEditorRoute(path.toString(), title)) },
            )
        }
        composable<AppsRoute> { entry ->
            AppsScreen(
                onBack = { navController.back(entry) },
                onOpenApp = { navController.navigate(AppDetailsRoute(it)) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
            )
        }
        composable<AppDetailsRoute> { entry ->
            AppDetailsScreen(
                onBack = { navController.back(entry) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
            )
        }
        composable<ApkDetailsRoute> { entry ->
            ApkDetailsScreen(
                onBack = { navController.back(entry) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
                onOpenApp = { navController.navigate(AppDetailsRoute(it)) },
            )
        }
        composable<PdfViewerRoute> { entry ->
            PdfViewerScreen(onBack = { navController.back(entry) })
        }
        composable<HexEditorRoute> { entry ->
            HexEditorScreen(
                onBack = { navController.back(entry) },
                onOpenText = { path, title -> navController.navigate(TextEditorRoute(path.toString(), title)) },
            )
        }
    }
}

/** Lets the settings page in [content] scroll to and light up the setting titled [highlight]. */
@Composable
private fun SettingsHighlightProvider(highlight: String?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSettingsHighlight provides rememberSettingsHighlight(highlight), content = content)
}
