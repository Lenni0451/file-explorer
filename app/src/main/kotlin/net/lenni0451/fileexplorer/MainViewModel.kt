package net.lenni0451.fileexplorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import net.lenni0451.fileexplorer.core.data.settings.AppearanceSettings
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    settings: SettingsRepository,
) : ViewModel() {
    /** Null until the first DataStore read, so we never flash the wrong theme. */
    val appearance: StateFlow<AppearanceSettings?> = settings.appearance
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}
