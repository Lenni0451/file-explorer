package net.lenni0451.fileexplorer.core.data.settings

import net.lenni0451.fileexplorer.core.model.ApkInstallOptions
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.core.model.ApkAction
import net.lenni0451.fileexplorer.core.model.AppFilter
import net.lenni0451.fileexplorer.core.model.AppListSettings
import net.lenni0451.fileexplorer.core.model.AppSort
import net.lenni0451.fileexplorer.core.model.CacheSettings
import net.lenni0451.fileexplorer.core.model.StorageToolSettings
import net.lenni0451.fileexplorer.core.model.BackBehavior
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.core.model.ConflictDefault
import net.lenni0451.fileexplorer.core.model.ElevatedMode
import net.lenni0451.fileexplorer.core.model.HomeLayout
import net.lenni0451.fileexplorer.core.model.HomeSection
import net.lenni0451.fileexplorer.core.model.OpenWithRanking
import net.lenni0451.fileexplorer.core.model.OpenWithSettings
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.core.model.PlayMode
import net.lenni0451.fileexplorer.core.model.PlayerSettings
import net.lenni0451.fileexplorer.core.model.QueueScope
import net.lenni0451.fileexplorer.core.model.ServerSettings
import net.lenni0451.fileexplorer.core.data.security.CredentialVault
import java.security.SecureRandom
import net.lenni0451.fileexplorer.core.model.ResumeMode
import net.lenni0451.fileexplorer.core.model.VideoBackAction
import net.lenni0451.fileexplorer.core.model.EditorSettings
import net.lenni0451.fileexplorer.core.model.ThumbnailType
import net.lenni0451.fileexplorer.core.model.ViewerSettings
import net.lenni0451.fileexplorer.core.model.ProgressDisplay
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewMode
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.core.model.ViewSheetTab
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.core.model.TimingSettings
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val vault: CredentialVault,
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

    val display: Flow<DisplaySettings> = dataStore.data
        .map { p ->
            val d = DisplaySettings()
            DisplaySettings(
                binarySizes = p[Keys.BINARY_SIZES] ?: d.binarySizes,
                dimHidden = p[Keys.DIM_HIDDEN] ?: d.dimHidden,
            )
        }
        .distinctUntilChanged()

    suspend fun setBinarySizes(value: Boolean) = dataStore.edit { it[Keys.BINARY_SIZES] = value }
    suspend fun setDimHidden(value: Boolean) = dataStore.edit { it[Keys.DIM_HIDDEN] = value }

    val elevatedMode: Flow<ElevatedMode> = dataStore.data
        .map { it[Keys.ELEVATED_MODE].toEnum(ElevatedMode.OFF) }
        .distinctUntilChanged()

    suspend fun setElevatedMode(value: ElevatedMode) = dataStore.edit { it[Keys.ELEVATED_MODE] = value.name }

    val apkInstall: Flow<ApkInstallOptions> = dataStore.data
        .map { p ->
            val d = ApkInstallOptions()
            ApkInstallOptions(
                withoutAsking = p[Keys.INSTALL_WITHOUT_ASKING] ?: d.withoutAsking,
                allowDowngrade = p[Keys.INSTALL_DOWNGRADE] ?: d.allowDowngrade,
                allowTestOnly = p[Keys.INSTALL_TEST_ONLY] ?: d.allowTestOnly,
                grantPermissions = p[Keys.INSTALL_GRANT_PERMISSIONS] ?: d.grantPermissions,
                allowOldTarget = p[Keys.INSTALL_OLD_TARGET] ?: d.allowOldTarget,
            )
        }
        .distinctUntilChanged()

    suspend fun setApkInstall(options: ApkInstallOptions) = dataStore.edit {
        it[Keys.INSTALL_WITHOUT_ASKING] = options.withoutAsking
        it[Keys.INSTALL_DOWNGRADE] = options.allowDowngrade
        it[Keys.INSTALL_TEST_ONLY] = options.allowTestOnly
        it[Keys.INSTALL_GRANT_PERMISSIONS] = options.grantPermissions
        it[Keys.INSTALL_OLD_TARGET] = options.allowOldTarget
    }

    // --- Browser ---

    val globalViewOptions: Flow<ViewOptions> = dataStore.data.map { it.readViewOptions() }.distinctUntilChanged()

    suspend fun updateGlobalViewOptions(transform: (ViewOptions) -> ViewOptions) {
        dataStore.edit { prefs -> prefs.writeViewOptions(transform(prefs.readViewOptions())) }
    }

    val backBehavior: Flow<BackBehavior> = dataStore.data
        .map { it[Keys.BACK_BEHAVIOR].toEnum(BackBehavior.HISTORY) }
        .distinctUntilChanged()

    suspend fun setBackBehavior(value: BackBehavior) = dataStore.edit { it[Keys.BACK_BEHAVIOR] = value.name }

    /** Two folders side by side when the window is wide enough (tablets, foldables, phones in landscape). */
    val twoPanes: Flow<Boolean> = dataStore.data.map { it[Keys.TWO_PANES] ?: true }.distinctUntilChanged()
    suspend fun setTwoPanes(value: Boolean) = dataStore.edit { it[Keys.TWO_PANES] = value }

    /** The folder the second pane showed last (a VfsPath string), where it opens next time. */
    val secondPanePath: Flow<String?> = dataStore.data.map { it[Keys.SECOND_PANE_PATH] }.distinctUntilChanged()
    suspend fun setSecondPanePath(value: String) = dataStore.edit { it[Keys.SECOND_PANE_PATH] = value }

    val viewSheetTab: Flow<ViewSheetTab> = dataStore.data
        .map { it[Keys.VIEW_SHEET_TAB].toEnum(ViewSheetTab.FOLDER) }
        .distinctUntilChanged()

    suspend fun setViewSheetTab(value: ViewSheetTab) = dataStore.edit { it[Keys.VIEW_SHEET_TAB] = value.name }

    // --- Timings ---

    val timings: Flow<TimingSettings> = dataStore.data.map { p ->
        TimingSettings(Timing.entries.mapNotNull { t -> p[timingKey(t)]?.let { t to it } }.toMap())
    }.distinctUntilChanged()

    suspend fun setTiming(timing: Timing, millis: Long) = dataStore.edit { it[timingKey(timing)] = millis.coerceIn(timing.range) }

    private fun timingKey(timing: Timing) = longPreferencesKey("timing.${timing.name.lowercase()}")

    // --- Backup ---

    /**
     * All settings for a backup, by key name, except secrets: those are encrypted with a key of this device
     * (useless anywhere else) and go into a backup separately, if at all.
     */
    suspend fun exportSettings(): Map<String, Any> =
        dataStore.data.first().asMap().filterKeys { it.name !in SECRET_KEYS }.mapKeys { it.key.name }

    /**
     * Replaces all settings (but the secrets) with [values] from a backup. Values are Boolean, Int, Long, Float,
     * Double, String or Set<String>; others are skipped.
     */
    suspend fun importSettings(values: Map<String, Any>) = dataStore.edit { p ->
        p.asMap().keys.filter { it.name !in SECRET_KEYS }.forEach { p.remove(it) }
        for ((name, value) in values) {
            if (name in SECRET_KEYS) continue
            @Suppress("UNCHECKED_CAST")
            when (value) {
                is Boolean -> p[booleanPreferencesKey(name)] = value
                is Int -> p[intPreferencesKey(name)] = value
                is Long -> p[longPreferencesKey(name)] = value
                is Float -> p[floatPreferencesKey(name)] = value
                is Double -> p[doublePreferencesKey(name)] = value
                is String -> p[stringPreferencesKey(name)] = value
                is Set<*> -> p[stringSetPreferencesKey(name)] = value.filterIsInstance<String>().toSet()
            }
        }
    }

    /** The PC access password in plain text (for a backup that includes passwords). */
    suspend fun serverPasswordForBackup(): String? = dataStore.data.first()[Keys.SERVER_PASSWORD]?.let(vault::decrypt)

    /** Whether search looks inside files (instead of at their names). */
    val searchContents: Flow<Boolean> = dataStore.data.map { it[Keys.SEARCH_CONTENTS] ?: false }.distinctUntilChanged()

    suspend fun setSearchContents(value: Boolean) = dataStore.edit { it[Keys.SEARCH_CONTENTS] = value }

    // --- Home screen ---

    val homeLayout: Flow<HomeLayout> = dataStore.data.map { p ->
        p[Keys.HOME_LAYOUT]?.let(HomeLayoutCodec::decode) ?: HomeLayout()
    }.distinctUntilChanged()

    /** Changes the stored layout in one step, so quick edits in a row all count. */
    suspend fun updateHomeLayout(transform: (HomeLayout) -> HomeLayout) = dataStore.edit { p ->
        val current = p[Keys.HOME_LAYOUT]?.let(HomeLayoutCodec::decode) ?: HomeLayout()
        p[Keys.HOME_LAYOUT] = HomeLayoutCodec.encode(transform(current))
    }

    /** Back to the default layout. */
    suspend fun resetHomeLayout() = dataStore.edit { it.remove(Keys.HOME_LAYOUT) }

    // --- File operations ---

    val operations: Flow<OperationSettings> = dataStore.data.map { p ->
        val d = OperationSettings()
        OperationSettings(
            useRecycleBin = p[Keys.USE_RECYCLE_BIN] ?: d.useRecycleBin,
            confirmDelete = p[Keys.CONFIRM_DELETE] ?: d.confirmDelete,
            progressDisplay = p[Keys.PROGRESS_DISPLAY].toEnum(d.progressDisplay),
            conflictDefault = p[Keys.CONFLICT_DEFAULT].toEnum(d.conflictDefault),
            trashMaxAgeDays = p[Keys.TRASH_MAX_AGE_DAYS] ?: d.trashMaxAgeDays,
            trashMaxSizeBytes = p[Keys.TRASH_MAX_SIZE] ?: d.trashMaxSizeBytes,
            compressFormat = p[Keys.COMPRESS_FORMAT].toEnum(d.compressFormat),
            compressLevel = p[Keys.COMPRESS_LEVEL].toEnum(d.compressLevel),
            renameRegex = p[Keys.RENAME_REGEX] ?: d.renameRegex,
            renameMatchCase = p[Keys.RENAME_MATCH_CASE] ?: d.renameMatchCase,
            renameIncludeExtension = p[Keys.RENAME_INCLUDE_EXTENSION] ?: d.renameIncludeExtension,
        )
    }.distinctUntilChanged()

    suspend fun setUseRecycleBin(value: Boolean) = dataStore.edit { it[Keys.USE_RECYCLE_BIN] = value }
    suspend fun setConfirmDelete(value: Boolean) = dataStore.edit { it[Keys.CONFIRM_DELETE] = value }
    suspend fun setTrashMaxAgeDays(value: Int) = dataStore.edit { it[Keys.TRASH_MAX_AGE_DAYS] = value }
    suspend fun setTrashMaxSizeBytes(value: Long) = dataStore.edit { it[Keys.TRASH_MAX_SIZE] = value.coerceAtLeast(0) }
    suspend fun setProgressDisplay(value: ProgressDisplay) = dataStore.edit { it[Keys.PROGRESS_DISPLAY] = value.name }
    suspend fun setConflictDefault(value: ConflictDefault) = dataStore.edit { it[Keys.CONFLICT_DEFAULT] = value.name }
    suspend fun setCompressFormat(value: CompressFormat) = dataStore.edit { it[Keys.COMPRESS_FORMAT] = value.name }
    suspend fun setCompressLevel(value: CompressLevel) = dataStore.edit { it[Keys.COMPRESS_LEVEL] = value.name }
    suspend fun setRenameOptions(regex: Boolean, matchCase: Boolean, includeExtension: Boolean) = dataStore.edit {
        it[Keys.RENAME_REGEX] = regex
        it[Keys.RENAME_MATCH_CASE] = matchCase
        it[Keys.RENAME_INCLUDE_EXTENSION] = includeExtension
    }

    // --- Cache ---

    val cache: Flow<CacheSettings> = dataStore.data.map { p ->
        val d = CacheSettings()
        CacheSettings(
            maxAgeHours = p[Keys.CACHE_MAX_AGE_HOURS] ?: d.maxAgeHours,
            maxSizeBytes = p[Keys.CACHE_MAX_SIZE] ?: d.maxSizeBytes,
        )
    }.distinctUntilChanged()

    suspend fun setCacheMaxAgeHours(value: Int) = dataStore.edit { it[Keys.CACHE_MAX_AGE_HOURS] = value.coerceAtLeast(0) }
    suspend fun setCacheMaxSizeBytes(value: Long) = dataStore.edit { it[Keys.CACHE_MAX_SIZE] = value.coerceAtLeast(0) }

    // --- Storage tools ---

    val storageTools: Flow<StorageToolSettings> = dataStore.data.map { p ->
        val d = StorageToolSettings()
        StorageToolSettings(
            showChart = p[Keys.STORAGE_SHOW_CHART] ?: d.showChart,
            largeFilesCount = p[Keys.STORAGE_LARGE_FILES_COUNT] ?: d.largeFilesCount,
            duplicatesMinSize = p[Keys.STORAGE_DUPLICATES_MIN_SIZE] ?: d.duplicatesMinSize,
        )
    }.distinctUntilChanged()

    suspend fun setStorageShowChart(value: Boolean) = dataStore.edit { it[Keys.STORAGE_SHOW_CHART] = value }
    suspend fun setStorageDuplicatesMinSize(value: Long) = dataStore.edit { it[Keys.STORAGE_DUPLICATES_MIN_SIZE] = value.coerceAtLeast(0) }
    suspend fun setStorageLargeFilesCount(value: Int) = dataStore.edit { it[Keys.STORAGE_LARGE_FILES_COUNT] = value.coerceIn(1, 10_000) }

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

    // --- Viewers ---

    val viewers: Flow<ViewerSettings> = dataStore.data.map { p ->
        val d = ViewerSettings()
        ViewerSettings(
            builtInImageViewer = p[Keys.BUILT_IN_IMAGES] ?: d.builtInImageViewer,
            gifControls = p[Keys.GIF_CONTROLS] ?: d.gifControls,
            builtInPlayer = p[Keys.BUILT_IN_PLAYER] ?: d.builtInPlayer,
            browseArchives = p[Keys.BROWSE_ARCHIVES] ?: d.browseArchives,
            apkAction = p[Keys.APK_ACTION].toEnum(d.apkAction),
            networkThumbnails = p[Keys.NETWORK_THUMBNAILS] ?: d.networkThumbnails,
            networkFolderCounts = p[Keys.NETWORK_FOLDER_COUNTS] ?: d.networkFolderCounts,
            networkFolderCountMillis = p[Keys.NETWORK_FOLDER_COUNT_MILLIS] ?: d.networkFolderCountMillis,
            builtInTextEditor = p[Keys.BUILT_IN_TEXT] ?: d.builtInTextEditor,
            builtInPdfViewer = p[Keys.BUILT_IN_PDF] ?: d.builtInPdfViewer,
            pdfRememberPosition = p[Keys.PDF_REMEMBER_POSITION] ?: d.pdfRememberPosition,
            pdfLockScrollAxis = p[Keys.PDF_LOCK_SCROLL_AXIS] ?: d.pdfLockScrollAxis,
            thumbnailsOff = p[Keys.THUMBNAILS_OFF].orEmpty().mapNotNullTo(HashSet()) { name ->
                ThumbnailType.entries.firstOrNull { it.name == name }
            },
        )
    }.distinctUntilChanged()

    suspend fun setBuiltInTextEditor(value: Boolean) = dataStore.edit { it[Keys.BUILT_IN_TEXT] = value }
    suspend fun setBuiltInPdfViewer(value: Boolean) = dataStore.edit { it[Keys.BUILT_IN_PDF] = value }
    suspend fun setPdfRememberPosition(value: Boolean) = dataStore.edit { it[Keys.PDF_REMEMBER_POSITION] = value }
    suspend fun setPdfLockScrollAxis(value: Boolean) = dataStore.edit { it[Keys.PDF_LOCK_SCROLL_AXIS] = value }
    suspend fun setThumbnails(type: ThumbnailType, enabled: Boolean) = dataStore.edit {
        val off = it[Keys.THUMBNAILS_OFF].orEmpty()
        it[Keys.THUMBNAILS_OFF] = if (enabled) off - type.name else off + type.name
    }

    // --- Text editor ---

    val editor: Flow<EditorSettings> = dataStore.data.map { p ->
        val d = EditorSettings()
        EditorSettings(
            wordWrap = p[Keys.EDITOR_WORD_WRAP] ?: d.wordWrap,
            lineNumbers = p[Keys.EDITOR_LINE_NUMBERS] ?: d.lineNumbers,
            fontSize = p[Keys.EDITOR_FONT_SIZE] ?: d.fontSize,
            lockScrollAxis = p[Keys.EDITOR_LOCK_SCROLL_AXIS] ?: d.lockScrollAxis,
            readOnly = p[Keys.EDITOR_READ_ONLY] ?: d.readOnly,
        )
    }.distinctUntilChanged()

    suspend fun setEditorWordWrap(value: Boolean) = dataStore.edit { it[Keys.EDITOR_WORD_WRAP] = value }
    suspend fun setEditorLineNumbers(value: Boolean) = dataStore.edit { it[Keys.EDITOR_LINE_NUMBERS] = value }
    suspend fun setEditorFontSize(value: Int) = dataStore.edit {
        it[Keys.EDITOR_FONT_SIZE] = value.coerceIn(EditorSettings.MIN_FONT_SIZE, EditorSettings.MAX_FONT_SIZE)
    }
    suspend fun setEditorLockScrollAxis(value: Boolean) = dataStore.edit { it[Keys.EDITOR_LOCK_SCROLL_AXIS] = value }
    suspend fun setEditorReadOnly(value: Boolean) = dataStore.edit { it[Keys.EDITOR_READ_ONLY] = value }

    suspend fun setBuiltInImageViewer(value: Boolean) = dataStore.edit { it[Keys.BUILT_IN_IMAGES] = value }
    suspend fun setGifControls(value: Boolean) = dataStore.edit { it[Keys.GIF_CONTROLS] = value }
    suspend fun setBuiltInPlayer(value: Boolean) = dataStore.edit { it[Keys.BUILT_IN_PLAYER] = value }
    suspend fun setBrowseArchives(value: Boolean) = dataStore.edit { it[Keys.BROWSE_ARCHIVES] = value }
    suspend fun setApkAction(value: ApkAction) = dataStore.edit { it[Keys.APK_ACTION] = value.name }

    // --- Installed apps ---

    val appList: Flow<AppListSettings> = dataStore.data.map { p ->
        val d = AppListSettings()
        AppListSettings(
            sort = p[Keys.APPS_SORT].toEnum(d.sort),
            descending = p[Keys.APPS_DESCENDING] ?: d.descending,
            filter = p[Keys.APPS_FILTER].toEnum(d.filter),
            saveFolder = p[Keys.APPS_SAVE_FOLDER] ?: d.saveFolder,
        )
    }.distinctUntilChanged()

    suspend fun setAppSort(sort: AppSort, descending: Boolean) = dataStore.edit {
        it[Keys.APPS_SORT] = sort.name
        it[Keys.APPS_DESCENDING] = descending
    }
    suspend fun setAppFilter(value: AppFilter) = dataStore.edit { it[Keys.APPS_FILTER] = value.name }
    suspend fun setAppSaveFolder(value: String) = dataStore.edit { it[Keys.APPS_SAVE_FOLDER] = value }
    suspend fun setNetworkThumbnails(value: Boolean) = dataStore.edit { it[Keys.NETWORK_THUMBNAILS] = value }
    suspend fun setNetworkFolderCounts(value: Boolean) = dataStore.edit { it[Keys.NETWORK_FOLDER_COUNTS] = value }
    suspend fun setNetworkFolderCountMillis(value: Long) = dataStore.edit { it[Keys.NETWORK_FOLDER_COUNT_MILLIS] = value }

    // --- Player ---

    val player: Flow<PlayerSettings> = dataStore.data.map { p ->
        val d = PlayerSettings()
        PlayerSettings(
            // Before the queue became editable these were called PLAY_FOLDER / REPEAT_FOLDER.
            playMode = p[Keys.PLAY_MODE]?.replace("_FOLDER", "_QUEUE").toEnum(d.playMode),
            shuffle = p[Keys.SHUFFLE] ?: d.shuffle,
            speed = p[Keys.SPEED] ?: d.speed,
            queueScope = p[Keys.QUEUE_SCOPE].toEnum(d.queueScope),
            resume = p[Keys.RESUME].toEnum(d.resume),
            autoPip = p[Keys.AUTO_PIP] ?: d.autoPip,
            pipSoundOnly = p[Keys.PIP_SOUND_ONLY] ?: d.pipSoundOnly,
            backgroundVideo = p[Keys.BACKGROUND_VIDEO] ?: d.backgroundVideo,
            keepVideoDecoding = p[Keys.KEEP_VIDEO_DECODING] ?: d.keepVideoDecoding,
            videoBackAction = p[Keys.VIDEO_BACK_ACTION].toEnum(d.videoBackAction),
            openPlayerForAudio = p[Keys.OPEN_PLAYER_FOR_AUDIO] ?: d.openPlayerForAudio,
            pauseOnDisconnect = p[Keys.PAUSE_ON_DISCONNECT] ?: d.pauseOnDisconnect,
            closeWhenFinished = p[Keys.CLOSE_WHEN_FINISHED] ?: d.closeWhenFinished,
            seekStepSeconds = p[Keys.SEEK_STEP] ?: d.seekStepSeconds,
            gestures = p[Keys.GESTURES] ?: d.gestures,
            controlsOnOpen = p[Keys.CONTROLS_ON_OPEN] ?: d.controlsOnOpen,
            sleepTimerMinutes = p[Keys.SLEEP_MINUTES] ?: d.sleepTimerMinutes,
        )
    }.distinctUntilChanged()

    suspend fun setPlayMode(value: PlayMode) = dataStore.edit { it[Keys.PLAY_MODE] = value.name }
    suspend fun setShuffle(value: Boolean) = dataStore.edit { it[Keys.SHUFFLE] = value }
    suspend fun setSpeed(value: Float) = dataStore.edit { it[Keys.SPEED] = value }
    suspend fun setQueueScope(value: QueueScope) = dataStore.edit { it[Keys.QUEUE_SCOPE] = value.name }
    suspend fun setResumeMode(value: ResumeMode) = dataStore.edit { it[Keys.RESUME] = value.name }
    suspend fun setAutoPip(value: Boolean) = dataStore.edit { it[Keys.AUTO_PIP] = value }
    suspend fun setPipSoundOnly(value: Boolean) = dataStore.edit { it[Keys.PIP_SOUND_ONLY] = value }
    suspend fun setBackgroundVideo(value: Boolean) = dataStore.edit { it[Keys.BACKGROUND_VIDEO] = value }
    suspend fun setKeepVideoDecoding(value: Boolean) = dataStore.edit { it[Keys.KEEP_VIDEO_DECODING] = value }
    suspend fun setVideoBackAction(value: VideoBackAction) = dataStore.edit { it[Keys.VIDEO_BACK_ACTION] = value.name }
    suspend fun setOpenPlayerForAudio(value: Boolean) = dataStore.edit { it[Keys.OPEN_PLAYER_FOR_AUDIO] = value }
    suspend fun setPauseOnDisconnect(value: Boolean) = dataStore.edit { it[Keys.PAUSE_ON_DISCONNECT] = value }
    suspend fun setCloseWhenFinished(value: Boolean) = dataStore.edit { it[Keys.CLOSE_WHEN_FINISHED] = value }
    suspend fun setSeekStep(seconds: Int) = dataStore.edit { it[Keys.SEEK_STEP] = seconds }
    suspend fun setGestures(value: Boolean) = dataStore.edit { it[Keys.GESTURES] = value }
    suspend fun setControlsOnOpen(value: Boolean) = dataStore.edit { it[Keys.CONTROLS_ON_OPEN] = value }
    suspend fun setSleepTimerMinutes(value: Int) = dataStore.edit { it[Keys.SLEEP_MINUTES] = value }

    // --- Network access (servers) ---

    val server: Flow<ServerSettings> = dataStore.data.map { p ->
        val d = ServerSettings()
        ServerSettings(
            ftpEnabled = p[Keys.SERVER_FTP] ?: d.ftpEnabled,
            httpEnabled = p[Keys.SERVER_HTTP] ?: d.httpEnabled,
            ftpPort = p[Keys.SERVER_FTP_PORT] ?: d.ftpPort,
            httpPort = p[Keys.SERVER_HTTP_PORT] ?: d.httpPort,
            anonymous = p[Keys.SERVER_ANONYMOUS] ?: d.anonymous,
            username = p[Keys.SERVER_USERNAME] ?: d.username,
            // Unreadable (e.g. restored on another phone without its keystore key): a new one gets generated.
            password = p[Keys.SERVER_PASSWORD]?.let(vault::decrypt) ?: d.password,
            readOnly = p[Keys.SERVER_READ_ONLY] ?: d.readOnly,
            showHidden = p[Keys.SERVER_SHOW_HIDDEN] ?: d.showHidden,
            followLinks = p[Keys.SERVER_FOLLOW_LINKS] ?: d.followLinks,
            root = p[Keys.SERVER_ROOT] ?: d.root,
            stayAwake = p[Keys.SERVER_STAY_AWAKE] ?: d.stayAwake,
            recycleBin = p[Keys.SERVER_RECYCLE_BIN] ?: d.recycleBin,
            viewInBrowser = p[Keys.SERVER_VIEW_IN_BROWSER] ?: d.viewInBrowser,
        )
    }.distinctUntilChanged()

    suspend fun setServerFtp(enabled: Boolean) = dataStore.edit { it[Keys.SERVER_FTP] = enabled }
    suspend fun setServerHttp(enabled: Boolean) = dataStore.edit { it[Keys.SERVER_HTTP] = enabled }
    suspend fun setServerFtpPort(port: Int) = dataStore.edit { it[Keys.SERVER_FTP_PORT] = port }
    suspend fun setServerHttpPort(port: Int) = dataStore.edit { it[Keys.SERVER_HTTP_PORT] = port }
    suspend fun setServerAnonymous(value: Boolean) = dataStore.edit { it[Keys.SERVER_ANONYMOUS] = value }
    suspend fun setServerUsername(value: String) = dataStore.edit { it[Keys.SERVER_USERNAME] = value }
    suspend fun setServerPassword(value: String) = dataStore.edit { it[Keys.SERVER_PASSWORD] = vault.encrypt(value) }
    suspend fun setServerReadOnly(value: Boolean) = dataStore.edit { it[Keys.SERVER_READ_ONLY] = value }
    suspend fun setServerShowHidden(value: Boolean) = dataStore.edit { it[Keys.SERVER_SHOW_HIDDEN] = value }
    suspend fun setServerFollowLinks(value: Boolean) = dataStore.edit { it[Keys.SERVER_FOLLOW_LINKS] = value }
    suspend fun setServerRoot(value: String) = dataStore.edit { it[Keys.SERVER_ROOT] = value }
    suspend fun setServerStayAwake(value: Boolean) = dataStore.edit { it[Keys.SERVER_STAY_AWAKE] = value }
    suspend fun setServerRecycleBin(value: Boolean) = dataStore.edit { it[Keys.SERVER_RECYCLE_BIN] = value }
    suspend fun setServerViewInBrowser(value: Boolean) = dataStore.edit { it[Keys.SERVER_VIEW_IN_BROWSER] = value }

    /** Stores a random password unless there is a (readable) one already. */
    suspend fun ensureServerPassword() = dataStore.edit { p ->
        if (p[Keys.SERVER_PASSWORD]?.let(vault::decrypt).isNullOrEmpty()) p[Keys.SERVER_PASSWORD] = vault.encrypt(randomPassword())
    }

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

    private val SECRET_KEYS = setOf("server.password")

    private object Keys {
        val THEME_MODE = stringPreferencesKey("appearance.theme_mode")
        val AMOLED_BLACK = booleanPreferencesKey("appearance.amoled_black")
        val DYNAMIC_COLOR = booleanPreferencesKey("appearance.dynamic_color")

        val ELEVATED_MODE = stringPreferencesKey("elevated.mode")
        val INSTALL_WITHOUT_ASKING = booleanPreferencesKey("install.without_asking")
        val INSTALL_DOWNGRADE = booleanPreferencesKey("install.downgrade")
        val INSTALL_TEST_ONLY = booleanPreferencesKey("install.test_only")
        val INSTALL_GRANT_PERMISSIONS = booleanPreferencesKey("install.grant_permissions")
        val INSTALL_OLD_TARGET = booleanPreferencesKey("install.old_target")
        val BINARY_SIZES = booleanPreferencesKey("display.binary_sizes")
        val DIM_HIDDEN = booleanPreferencesKey("display.dim_hidden")

        val VIEW_MODE = stringPreferencesKey("view.mode")
        val SORT_BY = stringPreferencesKey("view.sort_by")
        val SORT_ASCENDING = booleanPreferencesKey("view.sort_ascending")
        val FOLDERS_FIRST = booleanPreferencesKey("view.folders_first")
        val SHOW_HIDDEN = booleanPreferencesKey("view.show_hidden")
        val SHOW_THUMBNAILS = booleanPreferencesKey("view.show_thumbnails")

        val HOME_LAYOUT = stringPreferencesKey("home.layout")

        val BACK_BEHAVIOR = stringPreferencesKey("browser.back_behavior")
        val TWO_PANES = booleanPreferencesKey("browser.two_panes")
        val SECOND_PANE_PATH = stringPreferencesKey("browser.second_pane_path")
        val VIEW_SHEET_TAB = stringPreferencesKey("browser.view_sheet_tab")
        val SEARCH_CONTENTS = booleanPreferencesKey("search.contents")

        val USE_RECYCLE_BIN = booleanPreferencesKey("ops.use_recycle_bin")
        val TRASH_MAX_AGE_DAYS = intPreferencesKey("ops.trash_max_age_days")
        val TRASH_MAX_SIZE = longPreferencesKey("ops.trash_max_size_bytes")
        val CACHE_MAX_AGE_HOURS = intPreferencesKey("cache.max_age_hours")
        val CACHE_MAX_SIZE = longPreferencesKey("cache.max_size_bytes")
        val STORAGE_SHOW_CHART = booleanPreferencesKey("storage.show_chart")
        val STORAGE_LARGE_FILES_COUNT = intPreferencesKey("storage.large_files_count")
        val STORAGE_DUPLICATES_MIN_SIZE = longPreferencesKey("storage.duplicates_min_size")
        val CONFIRM_DELETE = booleanPreferencesKey("ops.confirm_delete")
        val PROGRESS_DISPLAY = stringPreferencesKey("ops.progress_display")
        val CONFLICT_DEFAULT = stringPreferencesKey("ops.conflict_default")
        val COMPRESS_FORMAT = stringPreferencesKey("ops.compress_format")
        val COMPRESS_LEVEL = stringPreferencesKey("ops.compress_level")
        val RENAME_REGEX = booleanPreferencesKey("ops.rename_regex")
        val RENAME_MATCH_CASE = booleanPreferencesKey("ops.rename_match_case")
        val RENAME_INCLUDE_EXTENSION = booleanPreferencesKey("ops.rename_include_extension")

        val OPEN_WITH_RANKING = stringPreferencesKey("open_with.ranking")
        val USE_SYSTEM_CHOOSER = booleanPreferencesKey("open_with.system_chooser")

        val BUILT_IN_IMAGES = booleanPreferencesKey("viewer.images")
        val GIF_CONTROLS = booleanPreferencesKey("viewer.gif_controls")
        val BUILT_IN_PLAYER = booleanPreferencesKey("viewer.player")
        val BUILT_IN_TEXT = booleanPreferencesKey("viewer.text")
        val BUILT_IN_PDF = booleanPreferencesKey("viewer.pdf")
        val PDF_REMEMBER_POSITION = booleanPreferencesKey("viewer.pdf_remember_position")
        val PDF_LOCK_SCROLL_AXIS = booleanPreferencesKey("viewer.pdf_lock_scroll_axis")
        val THUMBNAILS_OFF = stringSetPreferencesKey("viewer.thumbnails_off")
        val EDITOR_WORD_WRAP = booleanPreferencesKey("editor.word_wrap")
        val EDITOR_LINE_NUMBERS = booleanPreferencesKey("editor.line_numbers")
        val EDITOR_FONT_SIZE = intPreferencesKey("editor.font_size")
        val EDITOR_LOCK_SCROLL_AXIS = booleanPreferencesKey("editor.lock_scroll_axis")
        val EDITOR_READ_ONLY = booleanPreferencesKey("editor.read_only")
        val BROWSE_ARCHIVES = booleanPreferencesKey("viewer.archives")
        val APK_ACTION = stringPreferencesKey("viewer.apk_action")
        val APPS_SORT = stringPreferencesKey("apps.sort")
        val APPS_DESCENDING = booleanPreferencesKey("apps.descending")
        val APPS_FILTER = stringPreferencesKey("apps.filter")
        val APPS_SAVE_FOLDER = stringPreferencesKey("apps.save_folder")
        val NETWORK_THUMBNAILS = booleanPreferencesKey("viewer.network_thumbnails")
        val NETWORK_FOLDER_COUNTS = booleanPreferencesKey("viewer.network_folder_counts")
        val NETWORK_FOLDER_COUNT_MILLIS = longPreferencesKey("viewer.network_folder_count_millis")

        val PLAY_MODE = stringPreferencesKey("player.play_mode")
        val SHUFFLE = booleanPreferencesKey("player.shuffle")
        val SPEED = floatPreferencesKey("player.speed")
        val QUEUE_SCOPE = stringPreferencesKey("player.queue_scope")
        val RESUME = stringPreferencesKey("player.resume")
        val AUTO_PIP = booleanPreferencesKey("player.auto_pip")
        val PIP_SOUND_ONLY = booleanPreferencesKey("player.pip_sound_only")
        val BACKGROUND_VIDEO = booleanPreferencesKey("player.background_video")
        val KEEP_VIDEO_DECODING = booleanPreferencesKey("player.keep_video_decoding")
        val VIDEO_BACK_ACTION = stringPreferencesKey("player.video_back_action")
        val OPEN_PLAYER_FOR_AUDIO = booleanPreferencesKey("player.open_for_audio")
        val PAUSE_ON_DISCONNECT = booleanPreferencesKey("player.pause_on_disconnect")
        val CLOSE_WHEN_FINISHED = booleanPreferencesKey("player.close_when_finished")
        val SEEK_STEP = intPreferencesKey("player.seek_step")
        val GESTURES = booleanPreferencesKey("player.gestures")
        val CONTROLS_ON_OPEN = booleanPreferencesKey("player.controls_on_open")
        val SLEEP_MINUTES = intPreferencesKey("player.sleep_minutes")

        val SERVER_FTP = booleanPreferencesKey("server.ftp")
        val SERVER_HTTP = booleanPreferencesKey("server.http")
        val SERVER_FTP_PORT = intPreferencesKey("server.ftp_port")
        val SERVER_HTTP_PORT = intPreferencesKey("server.http_port")
        val SERVER_ANONYMOUS = booleanPreferencesKey("server.anonymous")
        val SERVER_USERNAME = stringPreferencesKey("server.username")
        val SERVER_PASSWORD = stringPreferencesKey("server.password")
        val SERVER_READ_ONLY = booleanPreferencesKey("server.read_only")
        val SERVER_SHOW_HIDDEN = booleanPreferencesKey("server.show_hidden")
        val SERVER_ROOT = stringPreferencesKey("server.root")
        val SERVER_STAY_AWAKE = booleanPreferencesKey("server.stay_awake")
        val SERVER_FOLLOW_LINKS = booleanPreferencesKey("server.follow_links")
        val SERVER_RECYCLE_BIN = booleanPreferencesKey("server.recycle_bin")
        val SERVER_VIEW_IN_BROWSER = booleanPreferencesKey("server.view_in_browser")
    }
}

/** Joins stored lists; can't appear in paths or ids typed by people. */
private const val SEPARATOR = "\u001F"


internal inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
    this?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

/** Letters and digits that can't be confused with each other when typed from the screen. */
fun randomPassword(length: Int = 10): String {
    val alphabet = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val random = SecureRandom()
    return String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
}
