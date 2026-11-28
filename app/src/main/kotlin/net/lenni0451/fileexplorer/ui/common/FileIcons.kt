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
import coil3.compose.SubcomposeAsyncImage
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
 * Icon for a file, or its thumbnail for images/videos when [thumbnails] is enabled. Thumbnails fall
 * back to the icon while loading and on errors.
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
    // Video frames need a seekable local file; images load from anywhere.
    val local = source.scheme == VfsPath.SCHEME_FILE
    val isApk = kind == FileKind.APK && source.extension == "apk"
    val canThumb = thumbnails && (kind == FileKind.IMAGE || ((kind == FileKind.VIDEO || isApk) && local))
    val shape = RoundedCornerShape(size / 8)
    // Only pictures need clipping (a graphics layer); icons just draw a rounded background.
    Box(modifier.size(size).then(if (canThumb) Modifier.clip(shape) else Modifier), contentAlignment = Alignment.Center) {
        if (canThumb) key(LocalThumbnailGeneration.current) {
            SubcomposeAsyncImage(
                model = if (isApk) ApkIcon(source.toFile()) else imageModel(source),
                contentDescription = null,
                // App icons keep their shape; pictures fill the tile.
                contentScale = if (isApk) ContentScale.Fit else ContentScale.Crop,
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
