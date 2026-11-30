package net.lenni0451.fileexplorer.ui.settings

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.R
import org.junit.Test
import java.io.File

class SettingsSearchTest {
    private fun item(title: String, summary: String? = null, location: String = "Page", keywords: List<String> = emptyList()) =
        SettingsSearchItem(SettingsEntry(0, SettingsPage.Player), title, summary, location, keywords)

    private val theme = item("Theme", keywords = listOf("System", "Light", "Dark"), location = "Appearance")
    private val amoled = item("Pure black", "Dark theme with a black background", location = "Appearance")
    private val recycle = item("Use the recycle bin", "Deleted files can be restored", location = "Operations › Deleting")
    private val items = listOf(recycle, amoled, theme)

    @Test
    fun everyWordHasToMatchSomewhere() {
        assertThat(SettingsSearch.search(items, "recycle restored")).containsExactly(recycle)
        assertThat(SettingsSearch.search(items, "recycle black")).isEmpty()
        assertThat(SettingsSearch.search(items, "deleting")).containsExactly(recycle)
    }

    @Test
    fun ignoresCaseAccentsAndExtraSpaces() {
        assertThat(SettingsSearch.search(listOf(item("Größe der Einträge")), "  grosse   EINTRAGE ")).hasSize(1)
        assertThat(SettingsSearch.search(listOf(item("Café")), "cafe")).hasSize(1)
    }

    @Test
    fun titlesComeBeforeOtherMatches() {
        // "dark": Pure black only mentions it in its summary, Theme has it as a choice; titles starting with it first.
        val dark = item("Dark mode schedule")
        assertThat(SettingsSearch.search(items + dark, "dark")).containsExactly(dark, amoled, theme).inOrder()
    }

    @Test
    fun nothingForAnEmptyQuery() {
        assertThat(SettingsSearch.search(items, "   ")).isEmpty()
    }

    // --- The index covers the settings screens ---

    private val names: Map<Int, String> = R.string::class.java.fields.associate { it.getInt(null) to it.name }

    private val screens = listOf(
        "src/main/kotlin/net/lenni0451/fileexplorer/ui/settings/SettingsScreen.kt",
        "src/main/kotlin/net/lenni0451/fileexplorer/ui/settings/PlayerSettingsScreen.kt",
        "src/main/kotlin/net/lenni0451/fileexplorer/ui/settings/ElevatedAccessScreen.kt",
        "src/main/kotlin/net/lenni0451/fileexplorer/ui/settings/BackupScreen.kt",
        "src/main/kotlin/net/lenni0451/fileexplorer/ui/server/ServerScreen.kt",
    ).map { File(it).readText() }

    @Test
    fun everySettingOnTheSettingsPagesIsSearchable() {
        // Items written out, and the ones built from a list (title right after the enum constant they set).
        val titled = Regex("""title = stringResource\(R\.string\.(\w+)\)|(?:Triple|timingItem)\(\w+\.\w+, R\.string\.(\w+)""")
        val onPages = screens.flatMap { source -> titled.findAll(source).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList() }.toSet()
        assertThat(onPages).isNotEmpty()
        val indexed = SettingsIndex.entries.map { names.getValue(it.title) }.toSet()
        assertThat(onPages - indexed).isEmpty()
    }

    @Test
    fun everyHighlightTargetIsOnTheSettingsPages() {
        val all = screens.joinToString("\n")
        for (entry in SettingsIndex.entries) {
            val target = entry.target ?: continue
            assertThat(all).containsMatch("""R\.string\.${names.getValue(target)}\b""")
        }
    }

    @Test
    fun noSettingIsListedTwice() {
        val keys = SettingsIndex.entries.map { it.page to it.title }
        assertThat(keys).containsNoDuplicates()
    }
}
