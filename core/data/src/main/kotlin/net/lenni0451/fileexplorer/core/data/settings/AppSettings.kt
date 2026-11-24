package net.lenni0451.fileexplorer.core.data.settings

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** App-wide appearance settings. All values are persisted in DataStore. */
data class AppearanceSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoledBlack: Boolean = false,
    val dynamicColor: Boolean = true,
)
