package net.lenni0451.fileexplorer.ui.openwith

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import net.lenni0451.fileexplorer.ui.open.InternalViewer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.data.AppChoice
import javax.inject.Inject

@HiltViewModel
class OpenWithViewModel @Inject constructor(val controller: OpenWithController) : ViewModel()

/** App-wide host for the "Open with" chooser. */
@Composable
fun OpenWithHost(viewModel: OpenWithViewModel = hiltViewModel()) {
    val request by viewModel.controller.request.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.controller.noAppFound.collect {
            Toast.makeText(context, R.string.browser_no_app, Toast.LENGTH_SHORT).show()
        }
    }
    request?.let { OpenWithSheet(it, viewModel.controller) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenWithSheet(request: OpenRequest, controller: OpenWithController) {
    val apps by produceState<List<AppChoice>?>(null, request) { value = controller.appsFor(request) }
    var always by rememberSaveable(request.key) { mutableStateOf(false) }

    // Opened as high as its content: half open, the apps at the end of a short list sat under the navigation bar.
    ModalBottomSheet(onDismissRequest = controller::dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.open_with_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                request.entry.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            // "Open as" picks a type explicitly; remembering a default only makes sense for the file's own type.
            if (request.mimeOverride == null) {
                SettingsSwitchItem(
                    title = stringResource(R.string.open_with_always, keyLabel(request.key)),
                    checked = always,
                    onCheckedChange = { always = it },
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            } else {
                Spacer(Modifier.height(12.dp))
            }
            val builtIn = request.viewers
            if (builtIn.isNotEmpty()) {
                Text(
                    stringResource(R.string.open_with_built_in),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp),
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    builtIn.forEach { viewer ->
                        ViewerTile(viewer) { controller.choose(request, viewer, always) }
                    }
                }
                Text(
                    stringResource(R.string.open_with_other_apps),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp),
                )
            }
            val list = apps
            when {
                list == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                list.isEmpty() -> Text(
                    stringResource(R.string.open_with_no_apps),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 88.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                ) {
                    items(list, key = { it.component }) { app ->
                        AppTile(app) { controller.choose(request, app, always) }
                    }
                }
            }
        }
    }
}

private fun keyLabel(key: String) = if ('/' in key) key else ".$key"

@Composable
private fun ViewerTile(viewer: InternalViewer, onClick: () -> Unit) {
    Column(
        Modifier
            .width(88.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(viewer.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(viewer.label),
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppTile(app: AppChoice, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, app.component) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val component = android.content.ComponentName.unflattenFromString(app.component)!!
                context.packageManager.getActivityIcon(component).toBitmap(144, 144).asImageBitmap()
            }.getOrNull()
        }
    }
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(48.dp)) {
            icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(48.dp)) }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            app.label,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

