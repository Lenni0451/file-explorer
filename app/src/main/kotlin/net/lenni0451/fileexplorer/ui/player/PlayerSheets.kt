package net.lenni0451.fileexplorer.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.media3.common.MediaItem
import net.lenni0451.fileexplorer.player.MediaItems
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.player.SleepTimerState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerSheetFrame(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            content()
        }
    }
}

private val transparentItem @Composable get() = ListItemDefaults.colors(containerColor = Color.Transparent)

private class QueueRow(val key: String, val item: MediaItem)

private fun queueRows(player: Player): List<QueueRow> = (0 until player.mediaItemCount).map { i ->
    val item = player.getMediaItemAt(i)
    QueueRow(MediaItems.uidOf(item) ?: "${item.mediaId}#$i", item)
}

/** The queue: tap to play, drag the handle to reorder, remove entries. */
@Composable
fun QueueSheet(player: Player, state: PlayerUiState, onDismiss: () -> Unit) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (state.index - 2).coerceAtLeast(0))
    // Local copy so a drag moves rows at once; it follows the player whenever the queue changes.
    var rows by remember { mutableStateOf(queueRows(player)) }
    LaunchedEffect(state.timeline) { rows = queueRows(player) }
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        rows = rows.toMutableList().apply { add(to.index, removeAt(from.index)) }
        player.moveMediaItem(from.index, to.index)
    }
    val currentKey = player.currentMediaItem?.let { MediaItems.uidOf(it) }
    PlayerSheetFrame(stringResource(R.string.player_queue), onDismiss) {
        LazyColumn(state = listState) {
            itemsIndexed(rows, key = { _, row -> row.key }) { i, row ->
                ReorderableItem(reorder, key = row.key) { dragging ->
                    val current = if (currentKey != null) row.key == currentKey else i == state.index
                    val elevation by animateDpAsState(if (dragging) 6.dp else 0.dp, label = "dragElevation")
                    Surface(shadowElevation = elevation, color = if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent) {
                        ListItem(
                            headlineContent = {
                                Text(
                                    (row.item.mediaMetadata.title ?: row.item.mediaMetadata.displayTitle ?: row.item.mediaId).toString(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (current) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                )
                            },
                            leadingContent = {
                                Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                                    if (current) {
                                        Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    } else {
                                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { player.removeMediaItem(rows.indexOf(row)) }) {
                                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.player_queue_remove))
                                    }
                                    IconButton(onClick = {}, modifier = Modifier.draggableHandle()) {
                                        Icon(Icons.Outlined.DragHandle, contentDescription = stringResource(R.string.player_queue_reorder))
                                    }
                                }
                            },
                            colors = transparentItem,
                            modifier = Modifier.clickable {
                                player.seekToDefaultPosition(rows.indexOf(row))
                                player.play()
                                onDismiss()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TracksSheet(player: Player, state: PlayerUiState, onDismiss: () -> Unit) {
    val audio = state.tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val text = state.tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val textDisabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes || text.none { it.isSelected }
    PlayerSheetFrame(stringResource(R.string.player_tracks), onDismiss) {
        LazyColumn {
            if (audio.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.player_tracks_audio)) }
                trackItems(audio, player, C.TRACK_TYPE_AUDIO, onDone = onDismiss)
            }
            item { SectionLabel(stringResource(R.string.player_tracks_subtitles)) }
            item {
                TrackRow(stringResource(R.string.player_tracks_off), selected = textDisabled) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                    onDismiss()
                }
            }
            trackItems(text, player, C.TRACK_TYPE_TEXT, forceUnselected = textDisabled, onDone = onDismiss)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.trackItems(
    groups: List<Tracks.Group>,
    player: Player,
    type: Int,
    forceUnselected: Boolean = false,
    onDone: () -> Unit,
) {
    groups.forEachIndexed { groupIndex, group ->
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            item {
                TrackRow(trackLabel(group.getTrackFormat(i), groupIndex + 1), selected = !forceUnselected && group.isTrackSelected(i)) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                        .build()
                    onDone()
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun TrackRow(label: String, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = {
            // Always occupies the slot, so selected and unselected rows line up.
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
            )
        },
        colors = transparentItem,
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    )
}

/** "English · Commentary · 5.1" style label from whatever the container tells us. */
@Composable
private fun trackLabel(format: Format, number: Int): String {
    val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { Locale.forLanguageTag(it).displayName }
    val channels = when (format.channelCount) {
        Format.NO_VALUE, 0 -> null
        1 -> stringResource(R.string.player_track_mono)
        2 -> stringResource(R.string.player_track_stereo)
        6 -> "5.1"
        8 -> "7.1"
        else -> "${format.channelCount}ch"
    }
    return listOfNotNull(format.label, language, channels).distinct().joinToString(" · ")
        .ifEmpty { stringResource(R.string.player_track_number, number) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeedSheet(speed: Float, onSpeed: (Float) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableFloatStateOf(speed) }
    PlayerSheetFrame(stringResource(R.string.player_speed), onDismiss) {
        Text(
            stringResource(R.string.player_speed_value, formatSpeed(value)),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        Slider(
            value = value,
            onValueChange = { value = (it * 20).toInt() / 20f },
            onValueChangeFinished = { onSpeed(value) },
            valueRange = 0.25f..3f,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            for (preset in SPEED_PRESETS) {
                FilterChip(
                    selected = value == preset,
                    onClick = { value = preset; onSpeed(preset) },
                    label = { Text(stringResource(R.string.player_speed_value, formatSpeed(preset))) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepSheet(
    state: SleepTimerState?,
    lastMinutes: Int,
    onStart: (Int) -> Unit,
    onEndOfItem: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSheetFrame(stringResource(R.string.player_sleep_timer), onDismiss) {
        when (state) {
            is SleepTimerState.At -> {
                var remaining by remember { mutableLongStateOf(state.endsAt - System.currentTimeMillis()) }
                LaunchedEffect(state) {
                    while (true) {
                        remaining = state.endsAt - System.currentTimeMillis()
                        delay(1_000)
                    }
                }
                Text(
                    stringResource(R.string.player_sleep_remaining, formatTime(remaining)),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            SleepTimerState.EndOfItem -> Text(
                stringResource(R.string.player_sleep_end_active),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            null -> Unit
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            for (minutes in SLEEP_PRESETS) {
                FilterChip(
                    selected = state == null && minutes == lastMinutes,
                    onClick = { onStart(minutes) },
                    label = { Text(pluralStringResource(R.plurals.player_sleep_minutes, minutes, minutes)) },
                )
            }
            FilterChip(
                selected = state == SleepTimerState.EndOfItem,
                onClick = onEndOfItem,
                label = { Text(stringResource(R.string.player_sleep_end_of_item)) },
            )
        }
        if (state != null) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.player_sleep_cancel))
            }
        } else {
            TextButton(onClick = onDismiss, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}

private val SPEED_PRESETS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val SLEEP_PRESETS = listOf(15, 30, 45, 60, 90, 120)
