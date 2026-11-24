package net.lenni0451.fileexplorer.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.core.model.BackBehavior
import net.lenni0451.fileexplorer.core.model.ConflictDefault
import net.lenni0451.fileexplorer.core.model.OpenWithRanking
import net.lenni0451.fileexplorer.core.model.OpenWithSettings
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.core.model.ProgressDisplay
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewMode
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.core.model.ViewSheetTab
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val appearance: Flow<AppearanceSettings> = dataStore.data
        .map { prefs ->
            val defaults = AppearanceSettings()
            AppearanceSettings(
                themeMode = prefs[Keys.THEME_MODE].toEnum(defaults.themeMode),
                amoledBlack = prefs[Keys.AMOLED_BLACK] ?: defaults.amoledBlack,
                dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: defaults.dynamicColor,
            )
        }
        .distinctUntilChanged()

    suspend fun setThemeMode(mode: ThemeMode) = dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    suspend fun setAmoledBlack(enabled: Boolean) = dataStore.edit { it[Keys.AMOLED_BLACK] = enabled }
    suspend fun setDynamicColor(enabled: Boolean) = dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }

    // --- Browser ---

    val globalViewOptions: Flow<ViewOptions> = dataStore.data.map { it.readViewOptions() }.distinctUntilChanged()

    suspend fun updateGlobalViewOptions(transform: (ViewOptions) -> ViewOptions) {
        dataStore.edit { prefs -> prefs.writeViewOptions(transform(prefs.readViewOptions())) }
    }

    val backBehavior: Flow<BackBehavior> = dataStore.data
        .map { it[Keys.BACK_BEHAVIOR].toEnum(BackBehavior.HISTORY) }
        .distinctUntilChanged()

    suspend fun setBackBehavior(value: BackBehavior) = dataStore.edit { it[Keys.BACK_BEHAVIOR] = value.name }

    val viewSheetTab: Flow<ViewSheetTab> = dataStore.data
        .map { it[Keys.VIEW_SHEET_TAB].toEnum(ViewSheetTab.FOLDER) }
        .distinctUntilChanged()

    suspend fun setViewSheetTab(value: ViewSheetTab) = dataStore.edit { it[Keys.VIEW_SHEET_TAB] = value.name }

    // --- File operations ---

    val operations: Flow<OperationSettings> = dataStore.data.map { p ->
        val d = OperationSettings()
        OperationSettings(
            useRecycleBin = p[Keys.USE_RECYCLE_BIN] ?: d.useRecycleBin,
            confirmDelete = p[Keys.CONFIRM_DELETE] ?: d.confirmDelete,
            progressDisplay = p[Keys.PROGRESS_DISPLAY].toEnum(d.progressDisplay),
            conflictDefault = p[Keys.CONFLICT_DEFAULT].toEnum(d.conflictDefault),
        )
    }.distinctUntilChanged()

    suspend fun setUseRecycleBin(value: Boolean) = dataStore.edit { it[Keys.USE_RECYCLE_BIN] = value }
    suspend fun setConfirmDelete(value: Boolean) = dataStore.edit { it[Keys.CONFIRM_DELETE] = value }
    suspend fun setProgressDisplay(value: ProgressDisplay) = dataStore.edit { it[Keys.PROGRESS_DISPLAY] = value.name }
    suspend fun setConflictDefault(value: ConflictDefault) = dataStore.edit { it[Keys.CONFLICT_DEFAULT] = value.name }

    // --- Open with ---

    val openWith: Flow<OpenWithSettings> = dataStore.data.map { p ->
        val d = OpenWithSettings()
        OpenWithSettings(
            ranking = p[Keys.OPEN_WITH_RANKING].toEnum(d.ranking),
            useSystemChooser = p[Keys.USE_SYSTEM_CHOOSER] ?: d.useSystemChooser,
        )
    }.distinctUntilChanged()

    suspend fun setOpenWithRanking(value: OpenWithRanking) = dataStore.edit { it[Keys.OPEN_WITH_RANKING] = value.name }
    suspend fun setUseSystemChooser(value: Boolean) = dataStore.edit { it[Keys.USE_SYSTEM_CHOOSER] = value }

    private fun Preferences.readViewOptions(): ViewOptions {
        val d = ViewOptions()
        return ViewOptions(
            viewMode = this[Keys.VIEW_MODE].toEnum(d.viewMode),
            sortBy = this[Keys.SORT_BY].toEnum(d.sortBy),
            ascending = this[Keys.SORT_ASCENDING] ?: d.ascending,
            foldersFirst = this[Keys.FOLDERS_FIRST] ?: d.foldersFirst,
            showHidden = this[Keys.SHOW_HIDDEN] ?: d.showHidden,
            showThumbnails = this[Keys.SHOW_THUMBNAILS] ?: d.showThumbnails,
        )
    }

    private fun MutablePreferences.writeViewOptions(o: ViewOptions) {
        this[Keys.VIEW_MODE] = o.viewMode.name
        this[Keys.SORT_BY] = o.sortBy.name
        this[Keys.SORT_ASCENDING] = o.ascending
        this[Keys.FOLDERS_FIRST] = o.foldersFirst
        this[Keys.SHOW_HIDDEN] = o.showHidden
        this[Keys.SHOW_THUMBNAILS] = o.showThumbnails
    }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("appearance.theme_mode")
        val AMOLED_BLACK = booleanPreferencesKey("appearance.amoled_black")
        val DYNAMIC_COLOR = booleanPreferencesKey("appearance.dynamic_color")

        val VIEW_MODE = stringPreferencesKey("view.mode")
        val SORT_BY = stringPreferencesKey("view.sort_by")
        val SORT_ASCENDING = booleanPreferencesKey("view.sort_ascending")
        val FOLDERS_FIRST = booleanPreferencesKey("view.folders_first")
        val SHOW_HIDDEN = booleanPreferencesKey("view.show_hidden")
        val SHOW_THUMBNAILS = booleanPreferencesKey("view.show_thumbnails")

        val BACK_BEHAVIOR = stringPreferencesKey("browser.back_behavior")
        val VIEW_SHEET_TAB = stringPreferencesKey("browser.view_sheet_tab")

        val USE_RECYCLE_BIN = booleanPreferencesKey("ops.use_recycle_bin")
        val CONFIRM_DELETE = booleanPreferencesKey("ops.confirm_delete")
        val PROGRESS_DISPLAY = stringPreferencesKey("ops.progress_display")
        val CONFLICT_DEFAULT = stringPreferencesKey("ops.conflict_default")

        val OPEN_WITH_RANKING = stringPreferencesKey("open_with.ranking")
        val USE_SYSTEM_CHOOSER = booleanPreferencesKey("open_with.system_chooser")
    }
}

internal inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
    this?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default
