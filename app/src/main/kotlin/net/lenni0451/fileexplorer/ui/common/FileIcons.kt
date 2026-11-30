package net.lenni0451.fileexplorer.ui.common

import net.lenni0451.fileexplorer.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import net.lenni0451.fileexplorer.core.model.ThumbnailType
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.toFile

fun FileKind.icon(): ImageVector = when (this) {
    FileKind.FOLDER -> Icons.Filled.Folder
    FileKind.IMAGE -> Icons.Outlined.Image
    FileKind.VIDEO -> Icons.Outlined.VideoFile
    FileKind.AUDIO -> Icons.Outlined.AudioFile
    FileKind.ARCHIVE -> Icons.Outlined.FolderZip
    FileKind.APK -> Icons.Outlined.Android
    FileKind.PDF -> Icons.Outlined.PictureAsPdf
    FileKind.TEXT -> Icons.AutoMirrored.Outlined.TextSnippet
    FileKind.DOCUMENT -> Icons.Outlined.Description
    FileKind.SPREADSHEET -> Icons.Outlined.TableChart
    FileKind.PRESENTATION -> Icons.Outlined.Slideshow
    FileKind.CODE -> Icons.Outlined.Code
    FileKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

/** Fixed accent per kind; readable on both light and dark surfaces. */
fun FileKind.tint(): Color = when (this) {
    FileKind.FOLDER -> Color(0xFFE0A526)
    FileKind.IMAGE -> Color(0xFF2E9E5B)
    FileKind.VIDEO -> Color(0xFFD9534F)
    FileKind.AUDIO -> Color(0xFF9C5BD6)
    FileKind.ARCHIVE -> Color(0xFF8D6E63)
    FileKind.APK -> Color(0xFF4CAF50)
    FileKind.PDF -> Color(0xFFE53935)
    FileKind.DOCUMENT -> Color(0xFF3D7BD9)
    FileKind.SPREADSHEET -> Color(0xFF2E9E5B)
    FileKind.PRESENTATION -> Color(0xFFF08A24)
    FileKind.TEXT, FileKind.CODE, FileKind.OTHER -> Color(0xFF78909C)
}

/** Bumped to reload thumbnails that may have failed before (e.g. until an archive password was entered). */
val LocalThumbnailGeneration = compositionLocalOf { 0 }

/**
 * What to load as [entry]'s thumbnail (read from [source]), or null for its icon: images from anywhere, the
 * other kinds only from local files (they need a seekable file, and on a network share each one would mean
 * downloading the whole file). Each kind can be turned off in the settings ([ThumbnailTypes]).
 */
private fun thumbnailModel(entry: FileEntry, source: VfsPath, off: Set<ThumbnailType>): Any? {
    val local = source.scheme == VfsPath.SCHEME_FILE
    fun on(type: ThumbnailType) = type !in off
    return when (entry.kind) {
        FileKind.FOLDER -> if (on(ThumbnailType.APP_FOLDER)) appFolderPackage(source)?.let { AppIcon(it, updated = 0) } else null
        FileKind.IMAGE -> if (on(ThumbnailType.IMAGE)) imageModel(source) else null
        FileKind.VIDEO -> if (local && on(ThumbnailType.VIDEO)) imageModel(source) else null
        FileKind.AUDIO -> if (local && on(ThumbnailType.AUDIO)) AudioCover(source.toFile()) else null
        FileKind.PDF -> if (local && on(ThumbnailType.PDF)) PdfPage(source.toFile()) else null
        FileKind.APK -> if (local && source.extension == "apk" && on(ThumbnailType.APK)) ApkIcon(source.toFile()) else null
        else -> if (local && source.extension.lowercase() in DocumentCovers.extensions && on(ThumbnailType.DOCUMENT)) {
            DocumentCover(source.toFile())
        } else {
            null
        }
    }
}

/**
 * Icon for a file, or its thumbnail (photo, video frame, song cover, first PDF page, document preview, app icon,
 * the icon of the app an app folder belongs to)
 * when [thumbnails] is enabled. Thumbnails fall back to the icon while loading and on errors.
 */
@Composable
fun FileThumbnail(
    entry: FileEntry,
    thumbnails: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    /** Where the content is read from, if not [entry]'s own path (e.g. a file in the recycle bin). */
    source: VfsPath = entry.path,
) {
    val kind = entry.kind
    val model = if (thumbnails) thumbnailModel(entry, source, ThumbnailTypes.off) else null
    val shape = RoundedCornerShape(size / 8)
    // Only pictures need clipping (a graphics layer); icons just draw a rounded background.
    if (model is AppIcon) {
        AppFolderIcon(model, entry.isSymlink, size, shape, modifier)
        return
    }
    Box(modifier.size(size).then(if (model != null) Modifier.clip(shape) else Modifier), contentAlignment = Alignment.Center) {
        if (model != null) key(LocalThumbnailGeneration.current) {
            SubcomposeAsyncImage(
                model = model,
                contentDescription = null,
                // App icons keep their shape; pictures fill the tile.
                contentScale = if (model is ApkIcon) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { KindIcon(kind, size, shape) },
                error = { KindIcon(kind, size, shape) },
            )
        } else {
            KindIcon(kind, size, shape)
        }
        if (entry.isSymlink) LinkBadge(size, Modifier.align(Alignment.BottomStart))
    }
}

/**
 * An app's own folder: still a folder, with the app's icon as a badge in the corner, so a list of them doesn't
 * look like a list of apps. No badge while loading or for apps that aren't installed.
 */
@Composable
private fun AppFolderIcon(icon: AppIcon, isSymlink: Boolean, size: Dp, shape: Shape, modifier: Modifier) {
    Box(modifier.size(size)) {
        KindIcon(FileKind.FOLDER, size, shape)
        AsyncImage(
            model = icon,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(size * 0.5f),
        )
        if (isSymlink) LinkBadge(size, Modifier.align(Alignment.BottomStart))
    }
}

/** The small arrow that marks a symbolic link, like on a desktop's shortcuts. */
@Composable
private fun LinkBadge(size: Dp, modifier: Modifier) {
    Icon(
        imageVector = Icons.Outlined.NorthEast,
        contentDescription = stringResource(R.string.file_link),
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .size((size * 0.4f).coerceIn(12.dp, 24.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(3.dp))
            .padding(1.dp),
    )
}

@Composable
private fun KindIcon(kind: FileKind, size: Dp, shape: Shape) {
    val isFolder = kind == FileKind.FOLDER
    Box(
        Modifier
            .fillMaxSize()
            .then(if (isFolder) Modifier else Modifier.background(kind.tint().copy(alpha = 0.14f), shape)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = kind.icon(),
            contentDescription = null,
            tint = kind.tint(),
            modifier = Modifier
                .padding(if (isFolder) size / 24 else size / 6)
                .fillMaxSize(),
        )
    }
}

/** What Coil loads for a file: local files directly, everything else through the VFS. */
fun imageModel(path: VfsPath): Any = if (path.scheme == VfsPath.SCHEME_FILE) path.toFile() else path
