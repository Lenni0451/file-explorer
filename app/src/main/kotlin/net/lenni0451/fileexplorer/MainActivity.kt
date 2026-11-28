package net.lenni0451.fileexplorer

import net.lenni0451.fileexplorer.ui.apps.InstallFailureHost
import net.lenni0451.fileexplorer.data.ApkInstaller
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import net.lenni0451.fileexplorer.ui.open.DownloadHost
import android.app.UiModeManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import net.lenni0451.fileexplorer.core.data.settings.ThemeMode
import net.lenni0451.fileexplorer.core.ui.theme.FileExplorerTheme
import net.lenni0451.fileexplorer.core.ui.theme.isDarkTheme
import net.lenni0451.fileexplorer.navigation.AppNavHost
import net.lenni0451.fileexplorer.navigation.PendingNavigation
import net.lenni0451.fileexplorer.network.ServerService
import net.lenni0451.fileexplorer.ops.OperationService
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.player.PlayerController
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswordHost
import net.lenni0451.fileexplorer.ui.open.FileOpener
import net.lenni0451.fileexplorer.ui.player.MiniPlayer
import net.lenni0451.fileexplorer.ui.common.Shortcuts
import net.lenni0451.fileexplorer.ui.openwith.OpenWithHost
import net.lenni0451.fileexplorer.ui.ops.OperationsHost
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    @Inject lateinit var operations: OperationsController
    @Inject lateinit var pendingNavigation: PendingNavigation
    @Inject lateinit var fileOpener: FileOpener
    @Inject lateinit var apkInstaller: ApkInstaller
    @Inject lateinit var player: PlayerController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        player.connect()

        setContent {
            val appearance by viewModel.appearance.collectAsStateWithLifecycle()
            val current = appearance ?: return@setContent
            val dark = current.isDarkTheme()

            DisposableEffect(dark, current.themeMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
                syncSystemNightMode(current.themeMode)
                onDispose {}
            }

            FileExplorerTheme(appearance = current) {
                val nowPlaying by player.nowPlaying.collectAsStateWithLifecycle()
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    // While the mini player is shown it owns the navigation bar inset (only the bottom: in landscape
                    // the navigation bar can be at the side, which the screens still have to avoid).
                    val insets = if (nowPlaying != null) Modifier.consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier
                    AppNavHost(pendingNavigation, fileOpener, Modifier.weight(1f).then(insets))
                    MiniPlayer(
                        nowPlaying = nowPlaying,
                        progress = player::progress,
                        onOpen = player::openPlayer,
                        onPlayPause = player::togglePlayPause,
                        onNext = player::next,
                        onClose = player::close,
                    )
                }
                OperationsHost()
                OpenWithHost()
                ArchivePasswordHost()
                InstallFailureHost(apkInstaller)
                DownloadHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Notification taps open the operations panel; home screen shortcuts open their folder. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(OperationService.EXTRA_SHOW_OPERATIONS, false)) operations.showPanel()
        if (intent.getBooleanExtra(ServerService.EXTRA_SHOW_SERVER, false)) pendingNavigation.openServerScreen()
        intent.getStringExtra(Shortcuts.EXTRA_OPEN_PATH)
            ?.let { runCatching { VfsPath.parse(it) }.getOrNull() }
            ?.let(pendingNavigation::openFolder)
    }

    /**
     * Tells the system about the app's own night mode (API 31+), so the splash screen and window
     * background match the chosen theme on the next cold start. The system persists this value.
     */
    private fun syncSystemNightMode(mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val uiModeManager = getSystemService<UiModeManager>() ?: return
        val target = when (mode) {
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        }
        uiModeManager.setApplicationNightMode(target)
    }
}
