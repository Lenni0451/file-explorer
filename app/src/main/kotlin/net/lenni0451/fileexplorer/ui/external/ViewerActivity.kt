package net.lenni0451.fileexplorer.ui.external

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.MainViewModel
import net.lenni0451.fileexplorer.core.ui.theme.FileExplorerTheme
import net.lenni0451.fileexplorer.core.ui.theme.isDarkTheme
import net.lenni0451.fileexplorer.navigation.HexEditorRoute
import net.lenni0451.fileexplorer.navigation.PdfViewerRoute
import net.lenni0451.fileexplorer.navigation.ImageViewerRoute
import net.lenni0451.fileexplorer.navigation.TextEditorRoute
import net.lenni0451.fileexplorer.navigation.back
import net.lenni0451.fileexplorer.player.PlayerController
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswordHost
import net.lenni0451.fileexplorer.ui.editor.HexEditorScreen
import net.lenni0451.fileexplorer.ui.editor.TextEditorScreen
import net.lenni0451.fileexplorer.ui.image.ImageViewerScreen
import net.lenni0451.fileexplorer.ui.pdf.PdfViewerScreen
import net.lenni0451.fileexplorer.ui.open.DownloadHost
import net.lenni0451.fileexplorer.ui.open.InternalViewer
import net.lenni0451.fileexplorer.ui.openwith.OpenWithHost
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.ContentFileSystem
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The built-in viewers as apps of their own: other apps can open files with them. Each viewer is an
 * activity-alias of [ViewerActivity] that the user turns on in the settings (off by default, so File Explorer
 * doesn't show up in every "Open with" list unasked).
 */
@Singleton
class SystemViewers @Inject constructor(@ApplicationContext private val context: Context) {
    private val _enabled = MutableStateFlow(read())
    val enabled: StateFlow<Set<InternalViewer>> = _enabled.asStateFlow()

    fun setEnabled(viewer: InternalViewer, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            component(viewer),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        _enabled.value = read()
    }

    private fun read(): Set<InternalViewer> = InternalViewer.entries.filterTo(mutableSetOf()) { viewer ->
        when (context.packageManager.getComponentEnabledSetting(component(viewer))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            else -> false // the manifest's default: off
        }
    }

    private fun component(viewer: InternalViewer) = ComponentName(context, aliasName(context, viewer))

    companion object {
        private val aliases = mapOf(
            InternalViewer.TEXT_EDITOR to ".TextEditorAlias",
            InternalViewer.IMAGE_VIEWER to ".ImageViewerAlias",
            InternalViewer.PLAYER to ".PlayerAlias",
            InternalViewer.HEX_EDITOR to ".HexEditorAlias",
            InternalViewer.PDF_VIEWER to ".PdfViewerAlias",
        )

        fun aliasName(context: Context, viewer: InternalViewer) = context.packageName + aliases.getValue(viewer)

        /** Which viewer an intent was sent to (by the alias it came through). */
        fun viewerFor(context: Context, component: ComponentName?): InternalViewer? =
            InternalViewer.entries.firstOrNull { aliasName(context, it) == component?.className }
    }
}

/** Shows a file another app opened with one of the [SystemViewers]. */
@AndroidEntryPoint
class ViewerActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    @Inject lateinit var player: PlayerController
    @Inject lateinit var content: ContentFileSystem

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        val viewer = SystemViewers.viewerFor(this, intent.component)
        val path = uri?.let {
            runCatching {
                when (it.scheme) {
                    "file" -> VfsPath.local(it.path!!)
                    "content" -> VfsPath.parse(it.toString())
                    else -> null
                }
            }.getOrNull()
        }
        if (viewer == null || path == null || isPrivateFile(uri)) {
            finish()
            return
        }
        lifecycleScope.launch {
            // Content providers may be another slow or unresponsive app; never query them in onCreate.
            val title = if (path.scheme == "content") content.describe(uri).first else null
            showFile(viewer, path, title)
        }
    }

    private fun showFile(viewer: InternalViewer, path: VfsPath, title: String?) {
        if (viewer == InternalViewer.PLAYER) {
            lifecycleScope.launch {
                val entry = FileEntry(path, isDirectory = false)
                val video = intent.type?.startsWith("video/") ?: (entry.kind == net.lenni0451.fileexplorer.vfs.FileKind.VIDEO)
                player.playFrom(entry, listOf(entry), video = video, name = title)
                player.openPlayer()
                finish()
            }
            return
        }

        setContent {
            val appearance by mainViewModel.appearance.collectAsStateWithLifecycle()
            val current = appearance ?: return@setContent
            val dark = current.isDarkTheme()
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            )
            FileExplorerTheme(appearance = current) {
                val navController = rememberNavController()
                val start: Any = when (viewer) {
                    InternalViewer.TEXT_EDITOR -> TextEditorRoute(path.toString(), title)
                    InternalViewer.HEX_EDITOR -> HexEditorRoute(path.toString(), title)
                    InternalViewer.PDF_VIEWER -> PdfViewerRoute(path.toString(), title)
                    else -> ImageViewerRoute((path.parent ?: path).toString(), path.toString())
                }
                val close = { entry: androidx.navigation.NavBackStackEntry ->
                    if (navController.previousBackStackEntry == null) finish() else navController.back(entry)
                }
                NavHost(navController, startDestination = start) {
                    composable<TextEditorRoute> { entry ->
                        TextEditorScreen(
                            onBack = { close(entry) },
                            onOpenHex = { p, t -> navController.navigate(HexEditorRoute(p.toString(), t)) },
                        )
                    }
                    composable<HexEditorRoute> { entry ->
                        HexEditorScreen(
                            onBack = { close(entry) },
                            onOpenText = { p, t -> navController.navigate(TextEditorRoute(p.toString(), t)) },
                        )
                    }
                    composable<ImageViewerRoute> { entry -> ImageViewerScreen(onBack = { close(entry) }) }
                    composable<PdfViewerRoute> { entry -> PdfViewerScreen(onBack = { close(entry) }) }
                }
                ArchivePasswordHost()
                DownloadHost()
                OpenWithHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Another file: start over with it.
        setIntent(intent)
        recreate()
    }
}
