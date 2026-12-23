package net.lenni0451.fileexplorer.ui.image

import androidx.compose.ui.platform.LocalResources
import net.lenni0451.fileexplorer.vfs.FileEntry
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import android.widget.Toast
import android.content.Intent
import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.request.ImageRequest
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.browser.DeleteDialog
import net.lenni0451.fileexplorer.ui.common.AnimatedImages.allowAnimated
import net.lenni0451.fileexplorer.ui.common.FileShare
import net.lenni0451.fileexplorer.ui.common.imageModel
import net.lenni0451.fileexplorer.ui.properties.PropertiesSheet
import net.lenni0451.fileexplorer.vfs.VfsPath

@Composable
fun ImageViewerScreen(onBack: () -> Unit, viewModel: ImageViewerViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val generation by viewModel.generation.collectAsStateWithLifecycle()
    val gifControls by viewModel.gifControls.collectAsStateWithLifecycle()
    val images = state.images
    var chrome by rememberSaveable { mutableStateOf(true) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var properties by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { Toast.makeText(context, resources.getString(it.message, it.reason), Toast.LENGTH_LONG).show() }
    }

    LaunchedEffect(state.loaded, images.isEmpty()) { if (state.loaded && images.isEmpty()) onBack() }
    HideSystemBars(hidden = !chrome)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!state.loaded) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@Box
        }
        val pager = rememberPagerState(initialPage = state.startIndex) { images.size }
        val gifControllers = remember { mutableStateMapOf<VfsPath, GifPlaybackController>() }
        LaunchedEffect(pager.currentPage, images) { images.getOrNull(pager.currentPage)?.let { viewModel.onPageShown(it.path) } }
        HorizontalPager(state = pager, beyondViewportPageCount = 1, key = { images[it].path.toString() }, modifier = Modifier.fillMaxSize()) { page ->
            val entry = images[page]
            val revision = state.revisions[entry.path]
            val isGifCandidate = gifControls && (entry.mimeType == "image/gif" || entry.path.extension.equals("gif", ignoreCase = true))
            key(generation, revision) {
                var gifLoadDone by remember(isGifCandidate) { mutableStateOf(!isGifCandidate) }
                var gifController by remember(isGifCandidate) { mutableStateOf<GifPlaybackController?>(null) }
                if (isGifCandidate) {
                    LaunchedEffect(entry.path, generation, revision) {
                        gifController = viewModel.loadGif(entry.path)?.let(::GifPlaybackController)
                        gifLoadDone = true
                    }
                    DisposableEffect(entry.path, gifController) {
                        val ctrl = gifController
                        if (ctrl != null) gifControllers[entry.path] = ctrl
                        onDispose { if (ctrl != null && gifControllers[entry.path] === ctrl) gifControllers.remove(entry.path) }
                    }
                }
                val ctrl = gifController
                when {
                    ctrl != null -> SeekableGifPage(
                        controller = ctrl,
                        isCurrentPage = pager.currentPage == page,
                        onTap = { chrome = !chrome },
                        modifier = Modifier.fillMaxSize(),
                    )
                    !gifLoadDone -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White)
                    }
                    else -> {
                        val request = remember(entry.path, generation, revision) {
                            ImageRequest.Builder(context)
                                .data(imageModel(entry.path))
                                .allowAnimated()
                                .build()
                        }
                        ZoomableAsyncImage(
                            model = request,
                            contentDescription = entry.name,
                            state = rememberZoomableImageState(),
                            onClick = { chrome = !chrome },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        val current = images.getOrNull(pager.currentPage)
        val activeGif = current?.let { gifControllers[it.path] }

        CompositionLocalProvider(LocalContentColor provides Color.White) {
            AnimatedVisibility(chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                        .statusBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(current?.name.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(R.string.image_position, pager.currentPage + 1, images.size),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (state.rotating != null) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (current != null && viewModel.canRotate(current)) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.image_rotate_left)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.RotateLeft, null) },
                                    onClick = { menu = false; viewModel.rotate(current, clockwise = false) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.image_rotate_right)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.RotateRight, null) },
                                    onClick = { menu = false; viewModel.rotate(current, clockwise = true) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.image_set_as)) },
                                leadingIcon = { Icon(Icons.Outlined.Wallpaper, null) },
                                onClick = {
                                    menu = false
                                    current?.let { entry -> viewModel.withLocalCopy(entry) { setAs(context, it) } }
                                },
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(chrome, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .navigationBarsPadding(),
                ) {
                    if (activeGif != null) {
                        GifControls(activeGif)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        IconButton(onClick = { current?.let { entry -> viewModel.withLocalCopy(entry) { FileShare.share(context, listOf(it)) } } }) {
                            Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.action_share))
                        }
                        IconButton(onClick = { current?.let(viewModel::openWith) }) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = stringResource(R.string.action_open_with))
                        }
                        IconButton(onClick = { current?.let { properties = it.path.toString() } }) {
                            Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.action_properties))
                        }
                        IconButton(onClick = {
                            if (current == null) return@IconButton
                            if (state.confirmDelete) confirmDelete = true else viewModel.delete(current, permanently = !state.trashByDefault)
                        }) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete))
                        }
                    }
                }
            }
        }

        if (confirmDelete && current != null) {
            DeleteDialog(
                count = 1,
                canTrash = state.canTrash,
                trashByDefault = state.trashByDefault,
                onConfirm = { permanently -> viewModel.delete(current, permanently); confirmDelete = false },
                onDismiss = { confirmDelete = false },
            )
        }
    }

    properties?.let { PropertiesSheet(paths = listOf(VfsPath.parse(it)), onDismiss = { properties = null }) }
}

@Composable
private fun HideSystemBars(hidden: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(hidden) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        // Light bar icons on the black viewer, whatever the app theme is.
        val lightStatus = controller.isAppearanceLightStatusBars
        val lightNavigation = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = lightStatus
            controller.isAppearanceLightNavigationBars = lightNavigation
        }
    }
}

/** "Set as": the system's choice of wallpaper, contact photo and the like for the picture. */
private fun setAs(context: Context, local: FileEntry) {
    val uri = FileShare.contentUri(context, local.path)
    val intent = Intent(Intent.ACTION_ATTACH_DATA)
        .setDataAndType(uri, local.mimeType)
        .putExtra("mimeType", local.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(Intent.createChooser(intent, context.getString(R.string.image_set_as)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
}
