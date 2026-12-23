package net.lenni0451.fileexplorer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.AppearanceSettings
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.data.settings.ThemeMode
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsRepository
import net.lenni0451.fileexplorer.core.data.db.OpenWithDefaultEntity
import net.lenni0451.fileexplorer.core.model.ThumbnailType
import net.lenni0451.fileexplorer.core.model.BackBehavior
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.core.model.ConflictDefault
import net.lenni0451.fileexplorer.core.model.OpenWithRanking
import net.lenni0451.fileexplorer.core.model.OpenWithSettings
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.core.model.ProgressDisplay
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.data.OpenWithRepository
import net.lenni0451.fileexplorer.core.model.CacheSettings
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.core.model.TimingSettings
import net.lenni0451.fileexplorer.core.model.ViewSheetTab
import net.lenni0451.fileexplorer.core.model.ViewerSettings
import net.lenni0451.fileexplorer.core.data.settings.DisplaySettings
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val viewOptions: ViewOptionsRepository,
    private val openWithRepository: OpenWithRepository,
    private val copies: LocalCopies,
    private val systemViewers: net.lenni0451.fileexplorer.ui.external.SystemViewers,
) : ViewModel() {
    /** Built-in viewers other apps can open files with. */
    val systemViewersEnabled = systemViewers.enabled

    fun setSystemViewer(viewer: net.lenni0451.fileexplorer.ui.open.InternalViewer, enabled: Boolean) =
        systemViewers.setEnabled(viewer, enabled)

    val timings: StateFlow<TimingSettings> = settings.timings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TimingSettings())

    fun setTiming(timing: Timing, millis: Long) = viewModelScope.launch { settings.setTiming(timing, millis) }

    val cache: StateFlow<CacheSettings> = settings.cache
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CacheSettings())

    /** Bytes the cached copies take up; null until measured. */
    val cacheUsage: StateFlow<Long?> = copies.changes
        .map { copies.usage() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setCacheMaxAgeHours(value: Int) = viewModelScope.launch { settings.setCacheMaxAgeHours(value) }
    fun setCacheMaxSizeBytes(value: Long) = viewModelScope.launch { settings.setCacheMaxSizeBytes(value) }
    /** Set while the user is asked whether clearing the cache may delete this many unsaved edits. */
    val unsavedEdits = MutableStateFlow<Int?>(null)

    fun clearCache() = viewModelScope.launch {
        val unsaved = copies.unsavedEdits()
        if (unsaved > 0) unsavedEdits.value = unsaved else copies.clear()
    }

    /** The answer to [unsavedEdits]; null cancels. */
    fun confirmClearCache(includeUnsaved: Boolean?) {
        unsavedEdits.value = null
        if (includeUnsaved != null) viewModelScope.launch { copies.clear(includeUnsaved) }
    }

    val operations: StateFlow<OperationSettings> = settings.operations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OperationSettings())
    val openWith: StateFlow<OpenWithSettings> = settings.openWith
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OpenWithSettings())
    val defaultApps: StateFlow<List<OpenWithDefaultEntity>> = openWithRepository.defaults
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setUseRecycleBin(value: Boolean) = viewModelScope.launch { settings.setUseRecycleBin(value) }
    fun setTrashMaxAgeDays(value: Int) = viewModelScope.launch { settings.setTrashMaxAgeDays(value) }
    fun setTrashMaxSizeBytes(value: Long) = viewModelScope.launch { settings.setTrashMaxSizeBytes(value) }
    fun setConfirmDelete(value: Boolean) = viewModelScope.launch { settings.setConfirmDelete(value) }
    fun setProgressDisplay(value: ProgressDisplay) = viewModelScope.launch { settings.setProgressDisplay(value) }
    fun setConflictDefault(value: ConflictDefault) = viewModelScope.launch { settings.setConflictDefault(value) }
    fun setCompressFormat(value: CompressFormat) = viewModelScope.launch { settings.setCompressFormat(value) }
    fun setCompressLevel(value: CompressLevel) = viewModelScope.launch { settings.setCompressLevel(value) }
    fun setOpenWithRanking(value: OpenWithRanking) = viewModelScope.launch { settings.setOpenWithRanking(value) }
    fun setUseSystemChooser(value: Boolean) = viewModelScope.launch { settings.setUseSystemChooser(value) }
    fun clearDefaultApp(key: String) = viewModelScope.launch { openWithRepository.clearDefault(key) }

    val viewers: StateFlow<ViewerSettings> = settings.viewers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ViewerSettings())

    fun setBuiltInImageViewer(value: Boolean) = viewModelScope.launch { settings.setBuiltInImageViewer(value) }
    fun setGifControls(value: Boolean) = viewModelScope.launch { settings.setGifControls(value) }
    fun setBuiltInPlayer(value: Boolean) = viewModelScope.launch { settings.setBuiltInPlayer(value) }
    fun setBuiltInTextEditor(value: Boolean) = viewModelScope.launch { settings.setBuiltInTextEditor(value) }
    fun setBrowseArchives(value: Boolean) = viewModelScope.launch { settings.setBrowseArchives(value) }
    fun setBuiltInPdfViewer(value: Boolean) = viewModelScope.launch { settings.setBuiltInPdfViewer(value) }
    fun setPdfRememberPosition(value: Boolean) = viewModelScope.launch { settings.setPdfRememberPosition(value) }
    fun setPdfLockScrollAxis(value: Boolean) = viewModelScope.launch { settings.setPdfLockScrollAxis(value) }
    fun setApkAction(value: net.lenni0451.fileexplorer.core.model.ApkAction) = viewModelScope.launch { settings.setApkAction(value) }
    fun setNetworkThumbnails(value: Boolean) = viewModelScope.launch { settings.setNetworkThumbnails(value) }
    fun setNetworkFolderCounts(value: Boolean) = viewModelScope.launch { settings.setNetworkFolderCounts(value) }
    fun setNetworkFolderCountMillis(value: Long) = viewModelScope.launch { settings.setNetworkFolderCountMillis(value) }
    fun setThumbnails(type: ThumbnailType, enabled: Boolean) = viewModelScope.launch { settings.setThumbnails(type, enabled) }

    val appearance: StateFlow<AppearanceSettings> = settings.appearance
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppearanceSettings())
    val globalViewOptions: StateFlow<ViewOptions> = viewOptions.global
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ViewOptions())
    val overrideCount: StateFlow<Int> = viewOptions.overrides.map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val backBehavior: StateFlow<BackBehavior> = settings.backBehavior
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BackBehavior.HISTORY)
    val viewSheetTab: StateFlow<ViewSheetTab> = settings.viewSheetTab
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ViewSheetTab.FOLDER)

    val display: StateFlow<DisplaySettings> = settings.display
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DisplaySettings())

    fun setBinarySizes(value: Boolean) = viewModelScope.launch { settings.setBinarySizes(value) }
    fun setDimHidden(value: Boolean) = viewModelScope.launch { settings.setDimHidden(value) }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settings.setThemeMode(mode) }
    fun setAmoledBlack(enabled: Boolean) = viewModelScope.launch { settings.setAmoledBlack(enabled) }
    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { settings.setDynamicColor(enabled) }
    fun updateGlobalViewOptions(transform: (ViewOptions) -> ViewOptions) =
        viewModelScope.launch { viewOptions.updateGlobal(transform) }
    fun setBackBehavior(value: BackBehavior) = viewModelScope.launch { settings.setBackBehavior(value) }
    val twoPanes: StateFlow<Boolean> = settings.twoPanes.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setTwoPanes(value: Boolean) = viewModelScope.launch { settings.setTwoPanes(value) }
    fun setViewSheetTab(value: ViewSheetTab) = viewModelScope.launch { settings.setViewSheetTab(value) }
}
