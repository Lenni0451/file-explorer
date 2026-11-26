package net.lenni0451.fileexplorer.core.data.settings

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** App-wide appearance settings. All values are persisted in DataStore. */
data class AppearanceSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoledBlack: Boolean = false,
    val dynamicColor: Boolean = true,
)

/** How files and sizes are shown everywhere in the app. */
data class DisplaySettings(
    /** KiB/MiB/GiB (powers of 1024) instead of kB/MB/GB (powers of 1000). */
    val binarySizes: Boolean = true,
    /** Hidden files (names starting with a dot) are drawn faded, so they stand out from the others. */
    val dimHidden: Boolean = true,
)
