package net.lenni0451.fileexplorer.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.hilt.lifecycle.viewmodel.HiltViewModelFactory
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject

/**
 * Windows at least this wide show two panes: tablets, unfolded foldables, phones in landscape (about 730 to 900 dp),
 * while each pane keeps the width of a small phone.
 */
private val TWO_PANE_MIN_WIDTH = 640.dp

@HiltViewModel
class BrowserPanesViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val twoPanes: StateFlow<Boolean?> = settings.twoPanes.stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

/**
 * The browser of [entry]: one folder, or on wide windows (if the setting allows) two side by side. The first pane
 * is the same browser as in single mode, so turning the device keeps its state; the second has its own.
 *
 * The second pane's back arrow (or back at its first folder) shows [home] in that pane instead of leaving the
 * screen, so it can switch to any other place (a server, a library, ...); a place chosen there opens in the pane.
 */
@Composable
fun BrowserPanes(
    entry: NavBackStackEntry,
    home: @Composable (onOpenFolder: (VfsPath) -> Unit, onBack: () -> Unit) -> Unit,
    screen: @Composable (BrowserPane?, BrowserViewModel) -> Unit,
) {
    val first: BrowserViewModel = hiltViewModel(entry)
    val settings: BrowserPanesViewModel = hiltViewModel(entry)
    val twoPanes by settings.twoPanes.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val second = if (twoPanes == true && maxWidth >= TWO_PANE_MIN_WIDTH) secondPaneViewModel(entry) else null
        var active by rememberSaveable { mutableIntStateOf(0) }
        // Not remembered beyond the screen: the pane opens at its last folder, where it is useful right away.
        var secondHome by rememberSaveable { mutableStateOf(false) }
        val firstState by first.uiState.collectAsStateWithLifecycle()
        val secondState = second?.uiState?.collectAsStateWithLifecycle()?.value
        Row(Modifier.fillMaxSize()) {
            // Each pane keeps the system bars' insets of its own outer side only.
            val firstInsets = if (second == null) Modifier else Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
            // One call for both layouts: saved state (an open dialog) belongs to the place in the composition, so
            // separate calls would lose it when turning the device switches between one and two panes.
            Box(Modifier.weight(1f).fillMaxHeight().then(firstInsets)) {
                screen(
                    secondState?.let {
                        BrowserPane(
                            active = active == 0,
                            onActivate = { active = 0 },
                            other = it.path.takeIf { _ -> it.canWrite && !secondHome },
                            onExit = null,
                            showOperations = false,
                        )
                    },
                    first,
                )
            }
            if (second == null) return@Row
            VerticalDivider()
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                    .pointerInput(Unit) {
                        // Seen before anything inside handles it, and left for them: a touch activates the pane.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            active = 1
                        }
                    },
            ) {
                if (secondHome) {
                    BackHandler(enabled = active == 1) { secondHome = false }
                    home({ path -> second.openRoot(path); secondHome = false }, { secondHome = false })
                } else {
                    // Registered before the browser's own handler, which therefore goes first while it has a
                    // folder to go back to.
                    BackHandler(enabled = active == 1) { secondHome = true }
                    screen(
                        BrowserPane(
                            active = active == 1,
                            onActivate = { active = 1 },
                            other = firstState.path.takeIf { firstState.canWrite },
                            onExit = { secondHome = true },
                            showOperations = true,
                        ),
                        second,
                    )
                }
            }
        }
    }
}

/** The second pane's browser: its own ViewModel in [entry], marked as the second pane (see [BrowserViewModel.isSecondPane]). */
@Composable
internal fun secondPaneViewModel(entry: NavBackStackEntry): BrowserViewModel {
    val context = LocalContext.current
    return viewModel(
        modelClass = BrowserViewModel::class,
        viewModelStoreOwner = entry,
        key = SECOND_PANE_KEY,
        factory = HiltViewModelFactory(context, entry.defaultViewModelProviderFactory),
        extras = MutableCreationExtras(entry.defaultViewModelCreationExtras).apply {
            // The route's own arguments (its folder, where the pane starts if it has none of its own yet) plus the mark.
            val args = bundleOf(KEY_SECOND_PANE to true)
            entry.arguments?.let { args.putAll(it) }
            set(DEFAULT_ARGS_KEY, args)
        },
    )
}

private const val SECOND_PANE_KEY = "secondPane"
