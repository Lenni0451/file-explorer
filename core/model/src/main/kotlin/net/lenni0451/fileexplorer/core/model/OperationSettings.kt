package net.lenni0451.fileexplorer.core.model

/** How a started file operation is shown. */
enum class ProgressDisplay {
    /** Small progress indicator; browsing continues immediately. */
    MINIMIZED,

    /** The operations panel opens right away. */
    DIALOG,
}

/** Default answer when a target already exists. Mirrors the engine's policy. */
enum class ConflictDefault { ASK, SKIP, OVERWRITE, KEEP_BOTH }

/** Order of apps in the "Open with" chooser. */
enum class OpenWithRanking { MOST_USED, LAST_USED, ALPHABETICAL }

data class OperationSettings(
    val useRecycleBin: Boolean = true,
    val confirmDelete: Boolean = true,
    val progressDisplay: ProgressDisplay = ProgressDisplay.MINIMIZED,
    val conflictDefault: ConflictDefault = ConflictDefault.ASK,
    /** Items older than this many days leave the recycle bin for good; 0 keeps them forever. */
    val trashMaxAgeDays: Int = 30,
    /** The oldest items leave the recycle bin while it holds more than this many bytes; 0 means no limit. */
    val trashMaxSizeBytes: Long = 0,
    /** Preselected in the compress dialog. */
    val compressFormat: CompressFormat = CompressFormat.ZIP,
    val compressLevel: CompressLevel = CompressLevel.NORMAL,
    /** The batch rename dialog's last used options. */
    val renameRegex: Boolean = false,
    val renameMatchCase: Boolean = false,
    val renameIncludeExtension: Boolean = false,
)

data class OpenWithSettings(
    val ranking: OpenWithRanking = OpenWithRanking.MOST_USED,
    val useSystemChooser: Boolean = false,
)
