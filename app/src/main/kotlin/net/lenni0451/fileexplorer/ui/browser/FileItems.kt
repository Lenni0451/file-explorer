package net.lenni0451.fileexplorer.ui.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import net.lenni0451.fileexplorer.core.ui.theme.LocalDisplaySettings
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.FileThumbnail
import net.lenni0451.fileexplorer.ui.common.formatDate
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.FileEntry

data class ItemCallbacks(
    val onClick: (FileEntry) -> Unit,
    val onLongClick: (FileEntry) -> Unit,
)

@Composable
private fun Modifier.itemInteraction(entry: FileEntry, selected: Boolean, callbacks: ItemCallbacks, shapeRadius: Int = 0): Modifier {
    val haptics = LocalHapticFeedback.current
    @OptIn(ExperimentalFoundationApi::class)
    // A clip is a graphics layer of its own; square rows only need the background (and the ripple stays inside them).
    val shape = if (shapeRadius > 0) RoundedCornerShape(shapeRadius.dp) else RectangleShape
    return this
        .then(if (shapeRadius > 0) Modifier.clip(shape) else Modifier)
        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface, shape)
        .combinedClickable(
            onClick = { callbacks.onClick(entry) },
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                callbacks.onLongClick(entry)
            },
        )
}

/**
 * Hidden files (".name") are drawn faded, unless the user turned that off. Other files get no modifier at all:
 * even a fully opaque alpha costs a graphics layer, which adds up over a screen of rows built in one frame.
 */
@Composable
private fun Modifier.hiddenFade(entry: FileEntry): Modifier =
    if (LocalDisplaySettings.current.dimHidden && entry.name.startsWith(".")) alpha(HIDDEN_ALPHA) else this

private const val HIDDEN_ALPHA = 0.5f

@Composable
private fun folderSubtitle(entry: FileEntry): String =
    entry.childCount?.let { pluralStringResource(R.plurals.browser_item_count, it, it) } ?: ""

@Composable
fun ListFileItem(
    entry: FileEntry,
    thumbnails: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    callbacks: ItemCallbacks,
    subtitleOverride: String? = null,
    location: String? = null,
) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .itemInteraction(entry, selected, callbacks)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fade = Modifier.hiddenFade(entry)
        FileThumbnail(entry, thumbnails, size = 40.dp, modifier = fade)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).then(fade)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            val subtitle = subtitleOverride ?: if (entry.isDirectory) folderSubtitle(entry) else stringResource(
                R.string.browser_size_and_date,
                formatSize(entry.size),
                formatDate(context, entry.lastModified),
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (location != null) LocationLine(location)
        }
        if (selectionMode) SelectionCheckbox(selected) { callbacks.onClick(entry) }
    }
}

@Composable
fun DetailedFileItem(
    entry: FileEntry,
    thumbnails: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    callbacks: ItemCallbacks,
    location: String? = null,
) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .itemInteraction(entry, selected, callbacks)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fade = Modifier.hiddenFade(entry)
        FileThumbnail(entry, thumbnails, size = 28.dp, modifier = fade)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).then(fade)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            if (location != null) LocationLine(location)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, modifier = fade) {
            Text(
                if (entry.isDirectory) folderSubtitle(entry) else formatSize(entry.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                formatDate(context, entry.lastModified),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selectionMode) SelectionCheckbox(selected) { callbacks.onClick(entry) }
    }
}

@Composable
fun GridFileItem(
    entry: FileEntry,
    thumbnails: Boolean,
    selected: Boolean,
    callbacks: ItemCallbacks,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(4.dp)
            .itemInteraction(entry, selected, callbacks, shapeRadius = 12),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .hiddenFade(entry),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FileThumbnail(entry, thumbnails, size = 72.dp)
            Spacer(Modifier.height(6.dp))
            Text(
                entry.name,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.height(34.dp),
            )
        }
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape),
            )
        }
    }
}

/**
 * The row itself handles taps, so the checkbox only needs its visual size: with the usual 48dp touch target it
 * would make compact rows taller the moment selection starts, moving the item under the finger.
 */
@Composable
private fun SelectionCheckbox(selected: Boolean, onClick: () -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Checkbox(checked = selected, onCheckedChange = { onClick() }, modifier = Modifier.padding(start = 12.dp))
    }
}

/** The folder of a file that is shown away from it (e.g. one of several same-named files in a library category). */
@Composable
private fun LocationLine(location: String) {
    Text(
        location,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
    )
}
