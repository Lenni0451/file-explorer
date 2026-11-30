package net.lenni0451.fileexplorer.ui.common

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DocumentCoversTest {
    @get:Rule val temp = TemporaryFolder()

    private val picture = byteArrayOf(1, 2, 3, 4)

    private fun zip(vararg entries: Pair<String, ByteArray>): File = temp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, bytes) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
    }

    private fun cover(file: File) = ZipFile(file).use(DocumentCovers::find)

    private val container = """<?xml version="1.0"?>
        <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
          <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
        </container>""".toByteArray()

    @Test
    fun epub3CoverImageProperty() {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><manifest>
            <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
            <item id="img" href="images/My%20Cover.jpg" media-type="image/jpeg" properties="cover-image"/>
            </manifest></package>""".toByteArray()
        val file = zip("META-INF/container.xml" to container, "OEBPS/content.opf" to opf, "OEBPS/images/My Cover.jpg" to picture)
        assertThat(cover(file)).isEqualTo(picture)
    }

    @Test
    fun epub2CoverMeta() {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf" version="2.0">
            <metadata><meta name="cover" content="c"/></metadata>
            <manifest><item id="c" href="../cover.png" media-type="image/png"/></manifest></package>""".toByteArray()
        val file = zip("META-INF/container.xml" to container, "OEBPS/content.opf" to opf, "cover.png" to picture)
        assertThat(cover(file)).isEqualTo(picture)
    }

    @Test
    fun epubImageNamedCover() {
        val opf = """<package xmlns="http://www.idpf.org/2007/opf" version="2.0"><manifest>
            <item id="x1" href="img/front-cover.jpeg" media-type="image/jpeg"/></manifest></package>""".toByteArray()
        val file = zip("META-INF/container.xml" to container, "OEBPS/content.opf" to opf, "OEBPS/img/front-cover.jpeg" to picture)
        assertThat(cover(file)).isEqualTo(picture)
    }

    @Test
    fun openDocumentAndOfficePreviews() {
        assertThat(cover(zip("content.xml" to byteArrayOf(0), "Thumbnails/thumbnail.png" to picture))).isEqualTo(picture)
        assertThat(cover(zip("word/document.xml" to byteArrayOf(0), "docProps/thumbnail.jpeg" to picture))).isEqualTo(picture)
    }

    @Test
    fun nothingWithoutACover() {
        assertThat(cover(zip("word/document.xml" to byteArrayOf(0)))).isNull()
        val opf = """<package xmlns="http://www.idpf.org/2007/opf"><manifest>
            <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest></package>""".toByteArray()
        assertThat(cover(zip("META-INF/container.xml" to container, "OEBPS/content.opf" to opf))).isNull()
        // Broken XML doesn't throw.
        assertThat(cover(zip("META-INF/container.xml" to "<container".toByteArray()))).isNull()
    }

    @Test
    fun noExternalEntities() {
        val secret = temp.newFile("secret.txt").apply { writeText("OEBPS/content.opf") }
        val hostile = """<?xml version="1.0"?><!DOCTYPE c [<!ENTITY x SYSTEM "${secret.toURI()}">]>
            <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="&x;"/></rootfiles></container>"""
        val opf = """<package xmlns="http://www.idpf.org/2007/opf"><manifest>
            <item id="c" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/></manifest></package>""".toByteArray()
        val file = zip("META-INF/container.xml" to hostile.toByteArray(), "OEBPS/content.opf" to opf, "OEBPS/cover.jpg" to picture)
        assertThat(cover(file)).isNull()
    }
}
