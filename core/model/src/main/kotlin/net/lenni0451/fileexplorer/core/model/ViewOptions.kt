package net.lenni0451.fileexplorer.core.model

enum class ViewMode { LIST, GRID, DETAILED }

enum class SortBy { NAME, DATE, SIZE, TYPE }

/**
 * How a folder's content is displayed. Used both as the global default and as a per-folder override.
 * A folder override always stores a complete set of options (never a partial one).
 */
data class ViewOptions(
    val viewMode: ViewMode = ViewMode.LIST,
    val sortBy: SortBy = SortBy.NAME,
    val ascending: Boolean = true,
    val foldersFirst: Boolean = true,
    val showHidden: Boolean = false,
    val showThumbnails: Boolean = true,
)

/** The options that apply to one folder, plus whether they come from a folder override. */
data class ResolvedViewOptions(
    val options: ViewOptions,
    val isFolderOverride: Boolean,
)

/** What the system back button does inside the file browser. */
enum class BackBehavior {
    /** Go back to the previously visited folder, like a web browser. */
    HISTORY,

    /** Always go to the parent folder. */
    PARENT,
}

/** Which tab the view options sheet shows first. */
enum class ViewSheetTab { FOLDER, GLOBAL }
