package net.lenni0451.fileexplorer.core.data.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.core.data.db.FolderViewOverrideDao
import net.lenni0451.fileexplorer.core.data.db.FolderViewOverrideEntity
import net.lenni0451.fileexplorer.core.model.ResolvedViewOptions
import net.lenni0451.fileexplorer.core.model.ViewOptions
import javax.inject.Inject
import javax.inject.Singleton

data class FolderViewOverride(val path: String, val options: ViewOptions, val updatedAt: Long)

/** Global options plus every folder override, so resolving a folder needs no database round trip. */
data class ViewOptionsSnapshot(val global: ViewOptions, val overrides: Map<String, ViewOptions>) {
    fun resolve(folderPath: String): ResolvedViewOptions =
        overrides[folderPath]?.let { ResolvedViewOptions(it, isFolderOverride = true) }
            ?: ResolvedViewOptions(global, isFolderOverride = false)
}

/**
 * Global view options plus per-folder overrides. A folder without an override follows the global
 * options live; changing any option for a folder snapshots the full option set as its override.
 */
@Singleton
class ViewOptionsRepository @Inject constructor(
    private val settings: SettingsRepository,
    private val dao: FolderViewOverrideDao,
) {
    val global: Flow<ViewOptions> = settings.globalViewOptions

    fun resolved(folderPath: String): Flow<ResolvedViewOptions> =
        combine(settings.globalViewOptions, dao.observe(folderPath)) { global, override ->
            if (override != null) ResolvedViewOptions(override.toOptions(), isFolderOverride = true)
            else ResolvedViewOptions(global, isFolderOverride = false)
        }.distinctUntilChanged()

    val snapshot: Flow<ViewOptionsSnapshot> =
        combine(settings.globalViewOptions, dao.observeAll()) { global, overrides ->
            ViewOptionsSnapshot(global, overrides.associate { it.path to it.toOptions() })
        }.distinctUntilChanged()

    val overrides: Flow<List<FolderViewOverride>> = dao.observeAll().map { list ->
        list.map { FolderViewOverride(it.path, it.toOptions(), it.updatedAt) }
    }

    suspend fun updateGlobal(transform: (ViewOptions) -> ViewOptions) = settings.updateGlobalViewOptions(transform)

    /** Changes options for one folder, creating its override from the currently effective options if needed. */
    suspend fun updateFolder(folderPath: String, transform: (ViewOptions) -> ViewOptions) {
        val current = resolved(folderPath).first().options
        dao.upsert(FolderViewOverrideEntity.from(folderPath, transform(current), System.currentTimeMillis()))
    }

    /** "Use global": removes the folder's override. */
    suspend fun resetFolder(folderPath: String) = dao.delete(folderPath)

    suspend fun resetAllFolders() = dao.deleteAll()
}
