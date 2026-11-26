package net.lenni0451.fileexplorer.core.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.lenni0451.fileexplorer.core.data.settings.DisplaySettings

/**
 * The current [DisplaySettings], kept up to date by the application. Code outside of Compose (notifications)
 * reads [current]; composables read [LocalDisplaySettings] so they redraw when a setting changes.
 */
object DisplayFormat {
    private val _settings = MutableStateFlow(DisplaySettings())
    val settings: StateFlow<DisplaySettings> = _settings.asStateFlow()
    val current: DisplaySettings get() = _settings.value

    fun update(settings: DisplaySettings) {
        _settings.value = settings
    }
}

val LocalDisplaySettings = staticCompositionLocalOf { DisplaySettings() }

@Composable
internal fun ProvideDisplaySettings(content: @Composable () -> Unit) {
    val settings by DisplayFormat.settings.collectAsState()
    CompositionLocalProvider(LocalDisplaySettings provides settings, content = content)
}
