package net.lenni0451.fileexplorer.core.data.db

import androidx.room.TypeConverter
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewMode

/** Enums are stored by name so reordering enum constants never corrupts stored data. */
class Converters {
    @TypeConverter fun viewModeToString(value: ViewMode): String = value.name
    @TypeConverter fun stringToViewMode(value: String): ViewMode =
        ViewMode.entries.firstOrNull { it.name == value } ?: ViewMode.LIST

    @TypeConverter fun sortByToString(value: SortBy): String = value.name
    @TypeConverter fun stringToSortBy(value: String): SortBy =
        SortBy.entries.firstOrNull { it.name == value } ?: SortBy.NAME
}
