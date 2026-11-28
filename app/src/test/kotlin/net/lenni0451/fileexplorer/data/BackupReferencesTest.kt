package net.lenni0451.fileexplorer.data

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import org.junit.Test

class BackupReferencesTest {
    private val references = BackupReferences(mapOf(42L to RestoredConnection("sftp", 7), 7L to RestoredConnection("smb", 19)))

    @Test
    fun remapsDatabaseIdsWithoutConfusingProtocolsOrUnmappedConnections() {
        assertThat(references.path("sftp://42/folder/file.txt")).isEqualTo("sftp://7/folder/file.txt")
        assertThat(references.path("smb://7/share")).isEqualTo("smb://19/share")
        assertThat(references.path("sftp://7/folder")).isNull()
        assertThat(references.path("ftp://99/folder")).isNull()
        assertThat(BackupReferences(emptyMap()).path("sftp://42/folder")).isNull()
    }

    @Test
    fun preservesLocalAndContentPaths() {
        for (path in listOf("file:///storage/emulated/0/Download", "content://provider/document/42", "library:///images")) {
            assertThat(references.path(path)).isEqualTo(path)
        }
    }

    @Test
    fun remapsPathsInsideNestedRemoteArchives() {
        val first = ArchivePaths.root(VfsPath.parse("sftp://42/outer.zip")).child("inner.zip")
        val nested = ArchivePaths.root(first).child("notes.txt")
        val remapped = VfsPath.parse(references.path(nested.toString())!!)
        val inner = ArchivePaths.archiveOf(remapped)
        assertThat(remapped.name).isEqualTo("notes.txt")
        assertThat(inner.name).isEqualTo("inner.zip")
        assertThat(ArchivePaths.archiveOf(inner).toString()).isEqualTo("sftp://7/outer.zip")
    }

    @Test
    fun remapsHomeLayoutAndSavedFolderSettings() {
        val layout = """{"categories":[{"id":"custom","title":"Mine","items":["conn:42","conn:7","bm:sftp://42/folder","conn:99","folder:Download","conn:add"]}],"removed":["conn:7","bm:smb://7/share","root"]}"""
        val mapped = references.settings(mapOf("home.layout" to layout, "browser.second_pane_path" to "sftp://42/folder", "server.root" to "smb://7/share", "display.binary_sizes" to true))
        assertThat(mapped["browser.second_pane_path"]).isEqualTo("sftp://7/folder")
        assertThat(mapped["server.root"]).isEqualTo("smb://19/share")
        assertThat(mapped["display.binary_sizes"]).isEqualTo(true)
        val stored = Json.parseToJsonElement(mapped["home.layout"] as String).jsonObject
        val category = stored.getValue("categories").jsonArray.single().jsonObject
        assertThat(category.getValue("title").jsonPrimitive.content).isEqualTo("Mine")
        assertThat(category.getValue("items").jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("conn:7", "conn:19", "bm:sftp://7/folder", "folder:Download", "conn:add").inOrder()
        assertThat(stored.getValue("removed").jsonArray.map { it.jsonPrimitive.content })
            .containsExactly("conn:19", "bm:smb://19/share", "root").inOrder()
    }

    @Test
    fun unresolvedLegacyReferencesDoNotBindToAnExistingId() {
        val mapped = BackupReferences(emptyMap()).settings(mapOf("browser.second_pane_path" to "sftp://7/folder", "server.root" to "", "home.layout" to "invalid"))
        assertThat(mapped).containsExactly("server.root", "")
    }
}
