package net.lenni0451.fileexplorer.ui.settings

import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import net.lenni0451.fileexplorer.R
import java.text.Normalizer

/** A page of the settings a search result leads to. */
sealed interface SettingsPage {
    @get:StringRes val title: Int

    data class Category(val category: SettingsCategory) : SettingsPage {
        override val title get() = category.title
    }

    data object Player : SettingsPage {
        override val title get() = R.string.settings_player
    }

    data object Server : SettingsPage {
        override val title get() = R.string.server_title_short
    }

    data object ElevatedAccess : SettingsPage {
        override val title get() = R.string.elevated_title
    }

    data object Backup : SettingsPage {
        override val title get() = R.string.backup_title
    }
}

/**
 * One searchable setting: shown with [title] and [summary], found also by [keywords] (e.g. its choices), on
 * [page] under [section]. Opening it highlights the item titled [target] (a section header for settings that
 * aren't items of their own); null opens the page without highlighting (the entry stands for the page itself).
 * Settings only some devices show have the Android version ([minSdk]) or system [feature] they need.
 */
data class SettingsEntry(
    @StringRes val title: Int,
    val page: SettingsPage,
    @StringRes val summary: Int? = null,
    @StringRes val section: Int? = null,
    val keywords: List<Int> = emptyList(),
    @StringRes val target: Int? = title,
    val minSdk: Int = 0,
    val feature: String? = null,
)

/**
 * Every setting the search can find. A test checks that each settings item in the settings screens is listed
 * here, so a new setting can't be forgotten.
 */
object SettingsIndex {
    private val appearance = SettingsPage.Category(SettingsCategory.APPEARANCE)
    private val browser = SettingsPage.Category(SettingsCategory.BROWSER)
    private val operations = SettingsPage.Category(SettingsCategory.OPERATIONS)
    private val opening = SettingsPage.Category(SettingsCategory.OPENING)
    private val cache = SettingsPage.Category(SettingsCategory.CACHE)
    private val thumbnails = SettingsPage.Category(SettingsCategory.THUMBNAILS)
    private val timings = SettingsPage.Category(SettingsCategory.TIMINGS)
    private val player = SettingsPage.Player
    private val server = SettingsPage.Server
    private val elevated = SettingsPage.ElevatedAccess
    private val backup = SettingsPage.Backup
    private const val PIP = PackageManager.FEATURE_PICTURE_IN_PICTURE

    val entries: List<SettingsEntry> = buildList {
        // The pages themselves.
        SettingsCategory.entries.forEach { add(SettingsEntry(it.title, SettingsPage.Category(it), it.summary, target = null)) }
        add(SettingsEntry(R.string.settings_player, player, R.string.settings_player_summary, target = null))
        add(SettingsEntry(R.string.server_title_short, server, R.string.settings_server_summary, target = null))
        add(SettingsEntry(R.string.elevated_title, elevated, R.string.elevated_summary, target = null))
        add(SettingsEntry(R.string.backup_title, backup, R.string.backup_summary, target = null))

        // Appearance
        add(
            SettingsEntry(
                R.string.settings_theme, appearance,
                keywords = listOf(R.string.settings_theme_system, R.string.settings_theme_light, R.string.settings_theme_dark),
            ),
        )
        add(SettingsEntry(R.string.settings_amoled, appearance, R.string.settings_amoled_summary))
        add(SettingsEntry(R.string.settings_dynamic_color, appearance, R.string.settings_dynamic_color_summary, minSdk = Build.VERSION_CODES.S))
        add(SettingsEntry(R.string.settings_size_units, appearance))
        add(SettingsEntry(R.string.settings_language, appearance, R.string.settings_language_summary, minSdk = Build.VERSION_CODES.TIRAMISU))

        // Browser
        var section = R.string.settings_section_view
        add(SettingsEntry(R.string.settings_default_view, browser, R.string.settings_default_view_summary, section))
        add(SettingsEntry(R.string.settings_folder_overrides, browser, section = section))
        add(SettingsEntry(R.string.settings_view_sheet_tab, browser, section = section))
        add(SettingsEntry(R.string.settings_dim_hidden, browser, R.string.settings_dim_hidden_summary, section))
        add(SettingsEntry(R.string.settings_network_folder_counts, browser, R.string.settings_network_folder_counts_summary, section))
        // Only shown while item counts are on; the search still finds it, leading to the switch above.
        add(
            SettingsEntry(
                R.string.settings_network_folder_count_limit, browser, section = section,
                target = R.string.settings_network_folder_counts,
            ),
        )
        section = R.string.settings_section_navigation
        add(SettingsEntry(R.string.settings_back_behavior, browser, section = section))
        add(SettingsEntry(R.string.settings_two_panes, browser, R.string.settings_two_panes_summary, section))

        // Thumbnails
        add(SettingsEntry(R.string.settings_thumbnails_show, thumbnails, R.string.settings_thumbnails_show_summary))
        section = R.string.settings_section_thumbnail_types
        add(SettingsEntry(R.string.settings_thumbnails_images, thumbnails, R.string.settings_thumbnails_images_summary, section))
        add(SettingsEntry(R.string.settings_thumbnails_videos, thumbnails, R.string.settings_thumbnails_videos_summary, section))
        add(SettingsEntry(R.string.settings_thumbnails_audio, thumbnails, R.string.settings_thumbnails_audio_summary, section))
        add(SettingsEntry(R.string.settings_thumbnails_pdf, thumbnails, R.string.settings_thumbnails_pdf_summary, section))
        add(SettingsEntry(R.string.settings_thumbnails_documents, thumbnails, R.string.settings_thumbnails_documents_summary, section))
        add(SettingsEntry(R.string.settings_thumbnails_apk, thumbnails, R.string.settings_thumbnails_apk_summary, section))
        add(SettingsEntry(R.string.settings_thumbnails_app_folders, thumbnails, R.string.settings_thumbnails_app_folders_summary, section))
        add(SettingsEntry(R.string.settings_viewer_network_thumbnails, thumbnails, R.string.settings_viewer_network_thumbnails_summary, section))

        // Operations
        section = R.string.settings_section_deleting
        add(SettingsEntry(R.string.settings_use_recycle_bin, operations, R.string.settings_use_recycle_bin_summary, section))
        add(SettingsEntry(R.string.settings_trash_max_age, operations, section = section))
        add(SettingsEntry(R.string.settings_trash_max_size, operations, section = section))
        add(SettingsEntry(R.string.settings_confirm_delete, operations, section = section))
        section = R.string.settings_section_copy_move
        add(SettingsEntry(R.string.settings_conflict_default, operations, section = section))
        add(SettingsEntry(R.string.settings_progress_display, operations, section = section))
        section = R.string.settings_section_compress
        add(SettingsEntry(R.string.settings_compress_format, operations, section = section))
        add(SettingsEntry(R.string.settings_compress_level, operations, section = section))

        // Opening files
        section = R.string.settings_section_viewers
        add(SettingsEntry(R.string.settings_viewer_images, opening, R.string.settings_viewer_images_summary, section))
        add(SettingsEntry(R.string.settings_viewer_gif_controls, opening, R.string.settings_viewer_gif_controls_summary, section))
        add(SettingsEntry(R.string.settings_viewer_player, opening, R.string.settings_viewer_player_summary, section))
        add(SettingsEntry(R.string.settings_viewer_text, opening, R.string.settings_viewer_text_summary, section))
        add(SettingsEntry(R.string.settings_viewer_pdf, opening, R.string.settings_viewer_pdf_summary, section))
        add(SettingsEntry(R.string.settings_viewer_pdf_position, opening, R.string.settings_viewer_pdf_position_summary, section))
        add(SettingsEntry(R.string.settings_viewer_pdf_lock_axis, opening, R.string.settings_viewer_pdf_lock_axis_summary, section))
        add(SettingsEntry(R.string.settings_viewer_archives, opening, R.string.settings_viewer_archives_summary, section))
        add(SettingsEntry(R.string.settings_viewer_apk, opening, section = section))
        add(
            SettingsEntry(
                R.string.settings_section_system_viewers, opening, R.string.settings_system_viewers_summary,
                target = R.string.settings_section_system_viewers,
            ),
        )
        section = R.string.settings_section_open_with
        add(SettingsEntry(R.string.settings_system_chooser, opening, R.string.settings_system_chooser_summary, section))
        add(SettingsEntry(R.string.settings_open_with_ranking, opening, section = section))
        add(SettingsEntry(R.string.settings_default_apps, opening, section = section))

        // Cache
        add(SettingsEntry(R.string.settings_cache_usage, cache, keywords = listOf(R.string.settings_cache_clear)))
        section = R.string.settings_section_cache_cleanup
        add(SettingsEntry(R.string.settings_cache_max_age, cache, section = section))
        add(SettingsEntry(R.string.settings_cache_max_size, cache, section = section))

        // Timeouts and delays
        section = R.string.settings_timings_section_network
        add(SettingsEntry(R.string.settings_timing_network_connect, timings, R.string.settings_timing_network_connect_summary, section))
        add(SettingsEntry(R.string.settings_timing_network_response, timings, R.string.settings_timing_network_response_summary, section))
        add(SettingsEntry(R.string.settings_timing_network_idle, timings, R.string.settings_timing_network_idle_summary, section))
        add(SettingsEntry(R.string.settings_timing_scan_probe, timings, R.string.settings_timing_scan_probe_summary, section))
        add(SettingsEntry(R.string.settings_timing_scan_listen, timings, R.string.settings_timing_scan_listen_summary, section))
        section = R.string.settings_timings_section_player
        add(SettingsEntry(R.string.settings_timing_controls_hide, timings, R.string.settings_timing_controls_hide_summary, section))
        add(SettingsEntry(R.string.settings_timing_sleep_fade, timings, R.string.settings_timing_sleep_fade_summary, section))
        add(SettingsEntry(R.string.settings_timing_resume_min, timings, R.string.settings_timing_resume_min_summary, section))
        add(SettingsEntry(R.string.settings_timing_resume_end, timings, R.string.settings_timing_resume_end_summary, section))

        // Player
        section = R.string.settings_player_section_playback
        add(SettingsEntry(R.string.settings_player_mode, player, section = section))
        add(SettingsEntry(R.string.settings_player_close_finished, player, R.string.settings_player_close_finished_summary, section))
        add(SettingsEntry(R.string.settings_player_shuffle, player, section = section))
        add(
            SettingsEntry(
                R.string.settings_player_queue, player, section = section,
                keywords = listOf(R.string.settings_player_queue_same, R.string.settings_player_queue_all, R.string.settings_player_queue_none),
            ),
        )
        add(SettingsEntry(R.string.settings_player_resume, player, section = section))
        add(SettingsEntry(R.string.settings_player_seek_step, player, section = section))
        add(SettingsEntry(R.string.settings_player_open_for_audio, player, R.string.settings_player_open_for_audio_summary, section))
        add(SettingsEntry(R.string.settings_player_pause_disconnect, player, R.string.settings_player_pause_disconnect_summary, section))
        section = R.string.settings_player_section_video
        add(SettingsEntry(R.string.settings_player_background_video, player, R.string.settings_player_background_video_summary, section))
        add(SettingsEntry(R.string.settings_player_keep_video_decoding, player, R.string.settings_player_keep_video_decoding_summary, section))
        add(SettingsEntry(R.string.settings_player_auto_pip, player, R.string.settings_player_auto_pip_summary, section, feature = PIP))
        add(SettingsEntry(R.string.settings_player_pip_sound_only, player, R.string.settings_player_pip_sound_only_summary, section, feature = PIP))
        add(SettingsEntry(R.string.settings_player_back_action, player, section = section))
        add(SettingsEntry(R.string.settings_player_gestures, player, R.string.settings_player_gestures_summary, section))
        add(SettingsEntry(R.string.settings_player_controls_on_open, player, R.string.settings_player_controls_on_open_summary, section))
        section = R.string.settings_player_section_data
        add(SettingsEntry(R.string.settings_player_clear_positions, player, R.string.settings_player_clear_positions_summary, section))

        // PC access
        section = R.string.server_section_servers
        add(SettingsEntry(R.string.server_ftp, server, R.string.server_ftp_summary, section))
        add(SettingsEntry(R.string.server_ftp_port, server, section = section))
        add(SettingsEntry(R.string.server_http, server, R.string.server_http_summary, section))
        add(SettingsEntry(R.string.server_http_port, server, section = section))
        section = R.string.server_section_access
        add(SettingsEntry(R.string.server_root, server, section = section))
        add(SettingsEntry(R.string.server_read_only, server, R.string.server_read_only_summary, section))
        add(SettingsEntry(R.string.server_show_hidden, server, section = section))
        add(SettingsEntry(R.string.server_follow_links, server, R.string.server_follow_links_summary, section))
        add(SettingsEntry(R.string.server_anonymous, server, R.string.server_anonymous_summary, section))
        add(SettingsEntry(R.string.server_username, server, section = section))
        add(SettingsEntry(R.string.server_password, server, section = section))
        section = R.string.server_section_behavior
        add(SettingsEntry(R.string.server_recycle_bin, server, R.string.server_recycle_bin_summary, section))
        add(SettingsEntry(R.string.server_view_in_browser, server, R.string.server_view_in_browser_summary, section))
        add(SettingsEntry(R.string.server_stay_awake, server, R.string.server_stay_awake_summary, section))

        // Extended access: the modes are radio buttons under their header.
        section = R.string.elevated_mode
        add(SettingsEntry(R.string.elevated_mode_off, elevated, R.string.elevated_mode_off_summary, section, target = section))
        add(SettingsEntry(R.string.elevated_mode_shizuku, elevated, R.string.elevated_mode_shizuku_summary, section, target = section))
        add(SettingsEntry(R.string.elevated_mode_root, elevated, R.string.elevated_mode_root_summary, section, target = section))
        section = R.string.elevated_install
        add(SettingsEntry(R.string.elevated_install_silent, elevated, R.string.elevated_install_silent_summary, section))
        add(SettingsEntry(R.string.elevated_install_downgrade, elevated, R.string.elevated_install_downgrade_summary, section))
        add(SettingsEntry(R.string.elevated_install_test, elevated, R.string.elevated_install_test_summary, section))
        add(SettingsEntry(R.string.elevated_install_permissions, elevated, R.string.elevated_install_permissions_summary, section))
        add(
            SettingsEntry(
                R.string.elevated_install_old, elevated, R.string.elevated_install_old_summary, section,
                minSdk = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            ),
        )

        // Backup
        add(SettingsEntry(R.string.backup_save, backup, R.string.backup_save_summary))
        add(SettingsEntry(R.string.backup_restore, backup, R.string.backup_restore_summary))
    }
}

/** A [SettingsEntry] with its texts looked up, ready to be matched and shown. */
data class SettingsSearchItem(
    val entry: SettingsEntry,
    val title: String,
    val summary: String?,
    /** Where it is: page, or page › section. */
    val location: String,
    val keywords: List<String>,
)

object SettingsSearch {
    /**
     * The items matching [query]: every word of it must appear somewhere (title, summary, location, keywords),
     * ignoring case and accents. Titles starting with the query come first, then titles containing every word,
     * then the rest, each in index order.
     */
    fun search(items: List<SettingsSearchItem>, query: String): List<SettingsSearchItem> {
        val words = normalize(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val whole = words.joinToString(" ")
        return items.mapNotNull { item ->
            val title = normalize(item.title)
            val text = listOfNotNull(title, item.summary?.let(::normalize), normalize(item.location))
                .plus(item.keywords.map(::normalize)).joinToString("\n")
            if (!words.all { it in text }) return@mapNotNull null
            val rank = when {
                title.startsWith(whole) -> 0
                words.all { it in title } -> 1
                else -> 2
            }
            rank to item
        }.sortedBy { it.first }.map { it.second }
    }

    private val marks = Regex("\\p{M}+")

    /** Lower case without accents; "ß" matches "ss", as people type it either way. */
    internal fun normalize(text: String): String =
        marks.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD), "").replace("ß", "ss")
}
