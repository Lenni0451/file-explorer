package net.lenni0451.fileexplorer.ui.external

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.compose.NavHost
import net.lenni0451.fileexplorer.navigation.back
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import net.lenni0451.fileexplorer.navigation.BrowserRoute
import net.lenni0451.fileexplorer.navigation.HomeRoute
import net.lenni0451.fileexplorer.navigation.SearchRoute
import net.lenni0451.fileexplorer.navigation.slideEnter
import net.lenni0451.fileexplorer.navigation.slideExit
import net.lenni0451.fileexplorer.navigation.slidePopEnter
import net.lenni0451.fileexplorer.navigation.slidePopExit
import net.lenni0451.fileexplorer.ui.browser.BrowserScreen
import net.lenni0451.fileexplorer.ui.home.HomeScreen
import net.lenni0451.fileexplorer.ui.search.SearchScreen

/** Home, browser and search, working for another app: picking files or choosing where to save shared ones. */
@Composable
fun ExternalNavHost(mode: ExternalMode, onClose: () -> Unit) {
    val navController = rememberNavController()
    CompositionLocalProvider(LocalExternalMode provides mode) {
        NavHost(
            navController = navController,
            startDestination = HomeRoute,
            enterTransition = slideEnter,
            exitTransition = slideExit,
            popEnterTransition = slidePopEnter,
            popExitTransition = slidePopExit,
            predictivePopEnterTransition = { slidePopEnter() },
            predictivePopExitTransition = { slidePopExit() },
        ) {
            composable<HomeRoute> {
                HomeScreen(
                    onOpenSettings = {},
                    onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
                    onOpenTrash = {},
                    onClose = onClose,
                )
            }
            composable<BrowserRoute> { entry ->
                BrowserScreen(
                    onExit = { navController.back(entry) },
                    onSearch = { navController.navigate(SearchRoute(it.toString())) },
                )
            }
            composable<SearchRoute> { entry ->
                SearchScreen(
                    onBack = { navController.back(entry) },
                    onOpenFolder = { navController.navigate(BrowserRoute(it.toString())) },
                )
            }
        }
    }
}
