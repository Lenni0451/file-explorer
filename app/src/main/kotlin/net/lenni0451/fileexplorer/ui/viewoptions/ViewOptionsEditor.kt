package net.lenni0451.fileexplorer.ui.viewoptions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.ViewHeadline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewMode
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem

fun ViewMode.icon(): ImageVector = when (this) {
    ViewMode.LIST -> Icons.AutoMirrored.Outlined.ViewList
    ViewMode.GRID -> Icons.Outlined.GridView
    ViewMode.DETAILED -> Icons.Outlined.ViewHeadline
}

fun ViewMode.label(): Int = when (this) {
    ViewMode.LIST -> R.string.view_layout_list
    ViewMode.GRID -> R.string.view_layout_grid
    ViewMode.DETAILED -> R.string.view_layout_detailed
}

fun SortBy.label(): Int = when (this) {
    SortBy.NAME -> R.string.view_sort_name
    SortBy.DATE -> R.string.view_sort_date
    SortBy.SIZE -> R.string.view_sort_size
    SortBy.TYPE -> R.string.view_sort_type
}

/** Editor for one complete [ViewOptions] set; used for global defaults and folder overrides alike. */
@Composable
fun ViewOptionsEditor(
    options: ViewOptions,
    onChange: ((ViewOptions) -> ViewOptions) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Label(stringResource(R.string.view_layout))
        Segmented(
            values = ViewMode.entries,
            selected = options.viewMode,
            label = { stringResource(it.label()) },
            icon = { it.icon() },
            onSelect = { mode -> onChange { it.copy(viewMode = mode) } },
        )

        Label(stringResource(R.string.view_sort_by))
        Segmented(
            values = SortBy.entries,
            selected = options.sortBy,
            label = { stringResource(it.label()) },
            onSelect = { sort -> onChange { it.copy(sortBy = sort) } },
        )

        Label(stringResource(R.string.view_order))
        Segmented(
            values = listOf(true, false),
            selected = options.ascending,
            label = { stringResource(if (it) R.string.view_order_ascending else R.string.view_order_descending) },
            onSelect = { asc -> onChange { it.copy(ascending = asc) } },
        )

        SettingsSwitchItem(
            title = stringResource(R.string.view_folders_first),
            checked = options.foldersFirst,
            onCheckedChange = { v -> onChange { it.copy(foldersFirst = v) } },
        )
        SettingsSwitchItem(
            title = stringResource(R.string.view_show_hidden),
            checked = options.showHidden,
            onCheckedChange = { v -> onChange { it.copy(showHidden = v) } },
        )
        SettingsSwitchItem(
            title = stringResource(R.string.view_show_thumbnails),
            checked = options.showThumbnails,
            onCheckedChange = { v -> onChange { it.copy(showThumbnails = v) } },
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segmented(
    values: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    icon: ((T) -> ImageVector)? = null,
) {
    SingleChoiceSegmentedButtonRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        values.forEachIndexed { index, value ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, values.size),
                icon = {
                    if (icon != null) {
                        SegmentedButtonDefaults.Icon(active = value == selected) {
                            Icon(icon(value), contentDescription = null, modifier = Modifier.padding(0.dp))
                        }
                    } else {
                        SegmentedButtonDefaults.Icon(active = value == selected)
                    }
                },
            ) {
                Text(label(value), maxLines = 1)
            }
        }
    }
}
