package net.lenni0451.fileexplorer.core.model

/** What tapping an APK file does. */
enum class ApkAction {
    /** Show what the APK is (name, version, what is installed) with Install and other actions. */
    DETAILS,

    /** Straight to the system installer. */
    INSTALL,

    /** The "Open with" chooser, like any other file. */
    OPEN_WITH,
}

enum class AppSort { NAME, SIZE, INSTALLED, UPDATED }

/** Which installed apps the app list shows. */
enum class AppFilter { USER, SYSTEM, ALL }

/**
 * The installed apps list. [saveFolder] is where "Save APK" puts files, relative to the internal storage
 * (a path starting with `/` is taken as it is).
 */
data class AppListSettings(
    val sort: AppSort = AppSort.NAME,
    val descending: Boolean = false,
    val filter: AppFilter = AppFilter.USER,
    val saveFolder: String = DEFAULT_SAVE_FOLDER,
) {
    companion object {
        const val DEFAULT_SAVE_FOLDER = "Download/APKs"
    }
}
