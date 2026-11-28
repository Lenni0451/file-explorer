package net.lenni0451.fileexplorer.ui.apps

import net.lenni0451.fileexplorer.data.SystemApps
import net.lenni0451.fileexplorer.data.RemovedApp
import net.lenni0451.fileexplorer.data.AppMessage
import net.lenni0451.fileexplorer.data.ApkInstaller
import net.lenni0451.fileexplorer.R
import kotlinx.coroutines.flow.asStateFlow
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.AppFilter
import net.lenni0451.fileexplorer.core.model.AppListSettings
import net.lenni0451.fileexplorer.core.model.AppSort
import net.lenni0451.fileexplorer.data.AppBackups
import net.lenni0451.fileexplorer.data.AppInfo
import net.lenni0451.fileexplorer.data.AppSizes
import net.lenni0451.fileexplorer.data.InstalledApps
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.text.Collator
import javax.inject.Inject

data class AppsUiState(
    /** The apps to show, filtered and sorted; null while the first list loads. */
    val apps: List<AppInfo>? = null,
    val settings: AppListSettings = AppListSettings(),
    val query: String = "",
    /** Sizes by package, once known (needs usage access). */
    val sizes: Map<String, AppSizes> = emptyMap(),
    val hasUsageAccess: Boolean = false,
    val selection: Set<String> = emptySet(),
) {
    val selectionMode: Boolean get() = selection.isNotEmpty()
    val selectedApps: List<AppInfo> get() = apps.orEmpty().filter { it.packageName in selection }

    /** What an app takes: everything with usage access, else its APKs. */
    fun sizeOf(app: AppInfo): Long = sizes[app.packageName]?.total ?: app.apkBytes
}

sealed interface AppsEvent {
    data class Saving(val count: Int, val folder: VfsPath) : AppsEvent
    data class Uninstall(val packages: List<String>) : AppsEvent
}

@HiltViewModel
class AppsViewModel @Inject constructor(
    private val installed: InstalledApps,
    private val settings: SettingsRepository,
    private val backups: AppBackups,
    private val systemApps: SystemApps,
    private val installer: ApkInstaller,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val hasExtendedAccess: StateFlow<Boolean> = systemApps.connected.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _removed = MutableStateFlow<List<RemovedApp>?>(null)

    /** The removed system apps while their list is shown, otherwise null. */
    val removed: StateFlow<List<RemovedApp>?> = _removed.asStateFlow()

    fun showRemoved() {
        viewModelScope.launch { _removed.value = systemApps.removed() }
    }

    fun hideRemoved() {
        _removed.value = null
    }

    fun restore(app: RemovedApp) {
        viewModelScope.launch {
            systemApps.restore(app)?.let {
                installer.show(AppMessage(context.getString(R.string.apps_restore_failed, app.label), it))
            }
            if (app.fromSystem) installer.show(AppMessage(app.label, context.getString(R.string.apps_restart_to_restore)))
            if (_removed.value != null) _removed.value = systemApps.removed()
        }
    }

    private val all = MutableStateFlow<List<AppInfo>?>(null)
    private val sizes = MutableStateFlow<Map<String, AppSizes>>(emptyMap())
    private val query = MutableStateFlow("")
    private val selection = MutableStateFlow<Set<String>>(emptySet())
    private val usageAccess = MutableStateFlow(installed.hasUsageAccess())

    private val _events = Channel<AppsEvent>(Channel.BUFFERED)
    val events: Flow<AppsEvent> = _events.receiveAsFlow()

    private val collator = Collator.getInstance()

    val state: StateFlow<AppsUiState> = combine(all, settings.appList, query, sizes, combine(selection, usageAccess, ::Pair)) { apps, list, q, sizeMap, (selected, access) ->
        val shown = apps?.let { filterAndSort(it, list, q, sizeMap) }
        AppsUiState(shown, list, q, sizeMap, access, selected.filterTo(mutableSetOf()) { p -> shown?.any { it.packageName == p } == true })
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, AppsUiState())

    init {
        reload()
        viewModelScope.launch { installed.changes.collect { reload() } }
    }

    private fun reload() {
        viewModelScope.launch {
            val apps = installed.list()
            all.value = apps
            loadSizes(apps)
        }
    }

    private suspend fun loadSizes(apps: List<AppInfo>) {
        if (!installed.hasUsageAccess()) return
        // A few at a time: each is a call into the system server.
        val limit = Semaphore(SIZE_PARALLEL)
        val found = coroutineScope {
            apps.map { app -> async { limit.withPermit { installed.sizes(app.packageName)?.let { app.packageName to it } } } }.awaitAll()
        }
        sizes.value = found.filterNotNull().toMap()
    }

    /** Usage access may have been allowed in the system settings meanwhile. */
    fun onResume() {
        val access = installed.hasUsageAccess()
        if (access != usageAccess.value) {
            usageAccess.value = access
            all.value?.let { apps -> viewModelScope.launch { loadSizes(apps) } }
        }
    }

    private fun filterAndSort(apps: List<AppInfo>, list: AppListSettings, q: String, sizeMap: Map<String, AppSizes>): List<AppInfo> {
        val needle = q.trim()
        val filtered = apps.filter { app ->
            when (list.filter) {
                AppFilter.USER -> !app.system
                AppFilter.SYSTEM -> app.system
                AppFilter.ALL -> true
            } && (needle.isEmpty() || app.label.contains(needle, ignoreCase = true) || app.packageName.contains(needle, ignoreCase = true))
        }
        val byName = Comparator<AppInfo> { a, b -> collator.compare(a.label, b.label) }
        val comparator: Comparator<AppInfo> = when (list.sort) {
            AppSort.NAME -> byName
            AppSort.SIZE -> compareBy<AppInfo> { sizeMap[it.packageName]?.total ?: it.apkBytes }.thenComparing(byName)
            AppSort.INSTALLED -> compareBy<AppInfo> { it.installed }.thenComparing(byName)
            AppSort.UPDATED -> compareBy<AppInfo> { it.updated }.thenComparing(byName)
        }
        return filtered.sortedWith(if (list.descending) comparator.reversed() else comparator)
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(sort: AppSort, descending: Boolean) = viewModelScope.launch { settings.setAppSort(sort, descending) }
    fun setFilter(filter: AppFilter) = viewModelScope.launch { settings.setAppFilter(filter) }
    fun setSaveFolder(folder: String) = viewModelScope.launch {
        settings.setAppSaveFolder(folder.trim().ifEmpty { AppListSettings.DEFAULT_SAVE_FOLDER })
    }

    fun toggle(packageName: String) = selection.update { if (packageName in it) it - packageName else it + packageName }
    fun selectAll() {
        selection.value = state.value.apps.orEmpty().mapTo(mutableSetOf()) { it.packageName }
    }
    fun clearSelection() {
        selection.value = emptySet()
    }

    fun saveSelected() {
        val apps = state.value.selectedApps
        if (apps.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            val folder = backups.save(apps)
            _events.send(AppsEvent.Saving(apps.size, folder))
        }
    }

    fun uninstallSelected() {
        val packages = state.value.selectedApps.filter { it.canUninstall }.map { it.packageName }
        clearSelection()
        if (packages.isNotEmpty()) viewModelScope.launch { _events.send(AppsEvent.Uninstall(packages)) }
    }

    private companion object {
        const val SIZE_PARALLEL = 8
    }
}
