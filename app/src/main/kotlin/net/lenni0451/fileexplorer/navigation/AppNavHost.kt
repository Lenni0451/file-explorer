package net.lenni0451.fileexplorer.navigation

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.serialization.Serializable
import net.lenni0451.fileexplorer.ui.browser.BrowserScreen
import net.lenni0451.fileexplorer.ui.home.HomeScreen
import net.lenni0451.fileexplorer.ui.search.SearchScreen
import net.lenni0451.fileexplorer.ui.settings.DefaultAppsScreen
import net.lenni0451.fileexplorer.ui.settings.DefaultViewOptionsScreen
import net.lenni0451.fileexplorer.ui.trash.TrashScreen
import net.lenni0451.fileexplorer.ui.settings.FolderOverridesScreen
import net.lenni0451.fileexplorer.ui.settings.SettingsScreen

@Serializable
data object HomeRoute

/** [path] is a VfsPath string. */
@Serializable
data class BrowserRoute(val path: String)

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

@Serializable
data object DefaultAppsRoute

private const val DURATION = 320
private val EASING = FastOutSlowInEasing

@Composable
fun AppNavHost(pendingNavigation: PendingNavigation) {
    val navController = rememberNavController()
    // Home screen shortcuts and other outside requests to open a folder.
    LaunchedEffect(pendingNavigation) {
        pendingNavigation.folders.collect { navController.navigate(BrowserRoute(it.toString())) }
    }
    // Full slide: a new screen slides in completely over the current one, which drifts slightly left;
    // back is the exact reverse (NavHost draws the popped screen on top). No crossfade.
    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        enterTransition = { slideInHorizontally(tween(DURATION, easing = EASING)) { it } },
        exitTransition = { slideOutHorizontally(tween(DURATION, easing = EASING)) { -it / 4 } },
        popEnterTransition = { slideInHorizontally(tween(DURATION, easing = EASING)) { -it / 4 } },
        popExitTransition = { slideOutHorizontally(tween(DURATION, easing = EASING)) { it } },
        // Predictive back (gesture, or a held 3-button back press on Android 16) has its own transitions that
        // default to a scale-down; use the same slide so every back looks identical.
        predictivePopEnterTransition = { slideInHorizontally(tween(DURATION, easing = EASING)) { -it / 4 } },
        predictivePopExitTransition = { slideOutHorizontally(tween(DURATION, easing = EASING)) { it } },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
                onOpenTrash = { navController.navigate(TrashRoute) },
            )
        }
        composable<BrowserRoute> {
            BrowserScreen(
                onExit = { navController.popBackStack() },
                onSearch = { navController.navigate(SearchRoute(it.toString())) },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenFolderOverrides = { navController.navigate(FolderOverridesRoute) },
                onOpenDefaultViewOptions = { navController.navigate(DefaultViewOptionsRoute) },
                onOpenDefaultApps = { navController.navigate(DefaultAppsRoute) },
            )
        }
        composable<FolderOverridesRoute> {
            FolderOverridesScreen(
                onBack = { navController.popBackStack() },
                onOpenFolder = { navController.navigate(BrowserRoute(it)) },
            )
        }
        composable<DefaultViewOptionsRoute> {
            DefaultViewOptionsScreen(onBack = { navController.popBackStack() })
        }
        composable<SearchRoute> {
            SearchScreen(
                onBack = { navController.popBackStack() },
                onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
            )
        }
        composable<TrashRoute> {
            TrashScreen(onBack = { navController.popBackStack() })
        }
        composable<DefaultAppsRoute> {
            DefaultAppsScreen(onBack = { navController.popBackStack() })
        }
    }
}
