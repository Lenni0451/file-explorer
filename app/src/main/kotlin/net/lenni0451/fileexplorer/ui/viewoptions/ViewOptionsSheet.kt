package net.lenni0451.fileexplorer.ui.viewoptions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.ResolvedViewOptions
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.core.model.ViewSheetTab

private const val TAB_GLOBAL = 0
private const val TAB_FOLDER = 1

/**
 * Two tabs: "Global" edits the defaults, "This folder" edits the current folder. The folder tab shows
 * the effective options; the first change there creates a folder override, "Use global" removes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewOptionsSheet(
    folder: ResolvedViewOptions,
    global: ViewOptions,
    initialTab: ViewSheetTab,
    onChangeFolder: ((ViewOptions) -> ViewOptions) -> Unit,
    onChangeGlobal: ((ViewOptions) -> ViewOptions) -> Unit,
    onResetFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pagerState = rememberPagerState(initialPage = if (initialTab == ViewSheetTab.GLOBAL) TAB_GLOBAL else TAB_FOLDER) { 2 }
    val scope = rememberCoroutineScope()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        PrimaryTabRow(selectedTabIndex = pagerState.currentPage) {
            Tab(
                selected = pagerState.currentPage == TAB_GLOBAL,
                onClick = { scope.launch { pagerState.animateScrollToPage(TAB_GLOBAL) } },
                text = { Text(stringResource(R.string.view_tab_global)) },
                icon = { Icon(Icons.Outlined.Public, contentDescription = null) },
            )
            Tab(
                selected = pagerState.currentPage == TAB_FOLDER,
                onClick = { scope.launch { pagerState.animateScrollToPage(TAB_FOLDER) } },
                text = { Text(stringResource(R.string.view_tab_folder)) },
                icon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
            )
        }

        // Both pages are composed up front and the pager takes the taller page's height, so the sheet keeps
        // a constant height while swiping instead of resizing (and bouncing) when a page settles.
        val pageHeights = remember { mutableStateMapOf<Int, Int>() }
        val tallest = with(LocalDensity.current) { (pageHeights.values.maxOrNull() ?: 0).toDp() }
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            verticalAlignment = Alignment.Top,
            // A snapping pager has no use for the stretch overscroll; it made the page bounce after settling.
            overscrollEffect = null,
            modifier = Modifier.heightIn(min = tallest),
        ) { page ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { pageHeights[page] = maxOf(pageHeights[page] ?: 0, it.height) }
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
            ) {
                when (page) {
                    TAB_GLOBAL -> {
                        if (folder.isFolderOverride) {
                            InfoCard(text = stringResource(R.string.view_global_overridden_hint))
                        }
                        ViewOptionsEditor(options = global, onChange = onChangeGlobal)
                    }
                    else -> {
                        FolderStatusCard(isOverride = folder.isFolderOverride, onResetFolder = onResetFolder)
                        ViewOptionsEditor(options = folder.options, onChange = onChangeFolder)
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderStatusCard(isOverride: Boolean, onResetFolder: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isOverride) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = stringResource(if (isOverride) R.string.view_folder_custom else R.string.view_folder_follows_global),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (isOverride) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = onResetFolder) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = null)
                        Spacer(Modifier.padding(start = 8.dp))
                        Text(stringResource(R.string.view_use_global))
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCard(text: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
    }
}
