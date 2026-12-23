package net.lenni0451.fileexplorer.core.model

/** The kinds of files that can show a thumbnail instead of their icon; each can be turned off. */
enum class ThumbnailType {
    /** Photos and pictures (SVG included). */
    IMAGE,

    /** A frame of a video. */
    VIDEO,

    /** The cover embedded in a song, or the album's cover picture in its folder. */
    AUDIO,

    /** The first page of a PDF. */
    PDF,

    /** E-book covers and the previews office documents carry. */
    DOCUMENT,

    /** The icon of the app in an APK file. */
    APK,

    /** The icon of the app a folder belongs to (`Android/data/<package>`, `/data/data/<package>`, ...). */
    APP_FOLDER,
}

/** Which files the app opens itself instead of handing them to other apps. */
data class ViewerSettings(
    val builtInImageViewer: Boolean = true,
    /** Show playback controls (play/pause, skip, timeline scrubber) for animated GIFs in the image viewer. */
    val gifControls: Boolean = false,
    val builtInPlayer: Boolean = true,
    /** Tapping a zip/7z/tar/rar shows its content in the browser. */
    val browseArchives: Boolean = true,
    val apkAction: ApkAction = ApkAction.DETAILS,
    /** Image previews in folders on network shares (each one downloads the image). */
    val networkThumbnails: Boolean = true,
    /**
     * Folders on network shares show how many items they hold. Each folder shown is listed once more, which can
     * take long on slow servers, so each count gives up after [networkFolderCountMillis].
     */
    val networkFolderCounts: Boolean = false,
    val networkFolderCountMillis: Long = 1_000,
    /** Kinds of files shown with their icon instead of a thumbnail. Stored as the ones turned off, so new kinds start on. */
    val thumbnailsOff: Set<ThumbnailType> = emptySet(),
    /** Tapping a text file opens the built-in text editor instead of the "Open with" chooser. */
    val builtInTextEditor: Boolean = true,
    /** Tapping a PDF opens the built-in viewer instead of the "Open with" chooser. */
    val builtInPdfViewer: Boolean = true,
    /** A PDF opens again where it was left (page, zoom). */
    val pdfRememberPosition: Boolean = true,
    /** Lock each swipe on a zoomed PDF to either horizontal or vertical scrolling. */
    val pdfLockScrollAxis: Boolean = false,
)

/** The built-in text editor. [fontSize] in sp. */
data class EditorSettings(
    val wordWrap: Boolean = true,
    val lineNumbers: Boolean = true,
    val fontSize: Int = 14,
    /** Lock each swipe to either horizontal or vertical scrolling when word wrap is off. */
    val lockScrollAxis: Boolean = false,
    /** Open writable files read-only so taps don't move the cursor or open the keyboard. */
    val readOnly: Boolean = false,
) {
    companion object {
        const val MIN_FONT_SIZE = 8
        const val MAX_FONT_SIZE = 32
    }
}

/** What happens when the current item ends. Shuffle is separate and combines with every mode. */
enum class PlayMode {
    /** Play the started item, then stop. */
    PLAY_ONE,

    /** Play the queue from the current item to the end, then stop. */
    PLAY_QUEUE,
    REPEAT_ONE,
    REPEAT_QUEUE,
    ;

    fun next(): PlayMode = entries[(ordinal + 1) % entries.size]
}

/** Which files of the folder end up in the queue. */
enum class QueueScope {
    /** Audio queues the folder's audio files, video its videos. */
    SAME_TYPE,
    ALL_MEDIA,

    /** Only the opened file; more can still be added by hand. */
    NONE,
}

enum class ResumeMode { OFF, VIDEOS, ALL }

/** Pressing back in the video player. */
enum class VideoBackAction {
    STOP,

    /** Keep playing in a Picture-in-Picture window. */
    POPUP,

    /** Keep playing the sound only; the mini player brings the video back. */
    AUDIO,
}

data class PlayerSettings(
    val playMode: PlayMode = PlayMode.PLAY_QUEUE,
    val shuffle: Boolean = false,
    val speed: Float = 1f,
    val queueScope: QueueScope = QueueScope.SAME_TYPE,
    val resume: ResumeMode = ResumeMode.VIDEOS,
    /** Leaving the app (Home, recents) during a video switches to Picture-in-Picture. */
    val autoPip: Boolean = true,
    /**
     * The Picture-in-Picture window shows a button that closes it and keeps playing the sound only. Custom buttons
     * replace the ones the system derives from the media session, so the window then brings its own play/pause.
     */
    val pipSoundOnly: Boolean = true,
    /** Video keeps playing (sound only) with the screen off or the app in the background. */
    val backgroundVideo: Boolean = true,
    /**
     * A video playing without being seen keeps decoding its picture instead of turning the video track off.
     * Coming back then doesn't stutter (turning the track on again reloads), at the cost of battery.
     */
    val keepVideoDecoding: Boolean = false,
    val videoBackAction: VideoBackAction = VideoBackAction.STOP,
    /** Opening an audio file also opens the full player (otherwise only the mini player appears). */
    val openPlayerForAudio: Boolean = true,
    val pauseOnDisconnect: Boolean = true,
    /** When playback stops at the end ("play one" / "play queue"), end it completely instead of staying paused. */
    val closeWhenFinished: Boolean = true,
    val seekStepSeconds: Int = 10,
    /** Swipe gestures in the video player: brightness (left half), volume (right half), seeking (horizontal). */
    val gestures: Boolean = true,
    /** Show the controls when a video opens; otherwise it starts with only the picture and a tap brings them. */
    val controlsOnOpen: Boolean = false,
    /** Last chosen sleep timer duration, preselected next time. */
    val sleepTimerMinutes: Int = 30,
)
