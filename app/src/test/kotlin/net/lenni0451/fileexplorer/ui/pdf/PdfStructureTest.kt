package net.lenni0451.fileexplorer.ui.pdf

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer

class PdfStructureTest {
    private fun structure(name: String): PdfStructure {
        // Absolute name: resources are never loaded relative to a class (R8 renames packages).
        val bytes = javaClass.getResourceAsStream("/pdf/$name")!!.use { it.readBytes() }
        return PdfStructure(ByteBuffer.wrap(bytes))
    }

    private fun read(name: String): List<OutlineItem> = structure(name).outline()

    private fun assertOutline(items: List<OutlineItem>) {
        assertThat(items.map { it.title }).containsExactly("Intro", "Ünïcödé chapter", "Last").inOrder()
        assertThat(items.map { it.page }).containsExactly(0, 1, 2).inOrder()
        assertThat(items[1].children.map { it.title }).containsExactly("Sub one", "Sub two").inOrder()
        assertThat(items[1].children.map { it.page }).containsExactly(1, 1)
        // Further down the page than the chapter heading above them.
        assertThat(items[1].children[0].top).isNotNull()
        assertThat(items[1].children[0].top!!).isGreaterThan(items[1].top!!)
    }

    @Test
    fun classicCrossReferenceTable() = assertOutline(read("outline-classic.pdf"))

    @Test
    fun crossReferenceStreamAndObjectStreams() = assertOutline(read("outline-objstm.pdf"))

    @Test
    fun brokenCrossReferenceFallsBackToScanning() = assertOutline(read("outline-broken.pdf"))

    @Test
    fun namedDestinationsAndNoOutline() {
        val withNames = minimalPdf(
            "1 0 obj <</Type/Catalog/Pages 2 0 R/Outlines 5 0 R/Names <</Dests 7 0 R>> >> endobj",
            "2 0 obj <</Type/Pages/Kids[3 0 R 4 0 R]/Count 2>> endobj",
            "3 0 obj <</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]>> endobj",
            "4 0 obj <</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]>> endobj",
            "5 0 obj <</Type/Outlines/First 6 0 R/Last 6 0 R/Count 1>> endobj",
            "6 0 obj <</Title(Second \\(page\\))/Parent 5 0 R/A <</S/GoTo/D(two)>> >> endobj",
            "7 0 obj <</Kids[8 0 R]>> endobj",
            "8 0 obj <</Limits[(one)(two)]/Names[(one)[3 0 R/Fit](two)[4 0 R/XYZ 0 80 0]]>> endobj",
        )
        val items = PdfStructure(ByteBuffer.wrap(withNames)).outline()
        assertThat(items).containsExactly(OutlineItem("Second (page)", page = 1, top = 20f))

        val without = minimalPdf(
            "1 0 obj <</Type/Catalog/Pages 2 0 R>> endobj",
            "2 0 obj <</Type/Pages/Kids[3 0 R]/Count 1>> endobj",
            "3 0 obj <</Type/Page/Parent 2 0 R>> endobj",
        )
        assertThat(PdfStructure(ByteBuffer.wrap(without)).outline()).isEmpty()
    }

    @Test
    fun linkToAnotherPage() {
        for (name in listOf("outline-classic.pdf", "outline-objstm.pdf", "outline-broken.pdf")) {
            val links = structure(name).links(0)
            assertThat(links).hasSize(1)
            assertThat(links[0].page).isEqualTo(1)
            assertThat(links[0].uri).isNull()
            assertThat(structure(name).links(2)).isEmpty()
        }
    }

    @Test
    fun linkRectanglesFromTheTopOfTheCropBox() {
        val pdf = minimalPdf(
            "1 0 obj <</Type/Catalog/Pages 2 0 R>> endobj",
            "2 0 obj <</Type/Pages/Kids[3 0 R]/Count 1/MediaBox[0 0 200 300]>> endobj",
            "3 0 obj <</Type/Page/Parent 2 0 R/CropBox[10 20 190 280]/Annots[4 0 R 5 0 R 6 0 R]>> endobj",
            "4 0 obj <</Type/Annot/Subtype/Link/Rect[60 250 20 230]/A <</S/URI/URI(https://example.com/a)>> >> endobj",
            "5 0 obj <</Type/Annot/Subtype/Link/Rect[20 100 60 120]/Dest[3 0 R/XYZ 0 180 0]>> endobj",
            "6 0 obj <</Type/Annot/Subtype/Text/Rect[0 0 10 10]>> endobj",
        )
        val links = PdfStructure(ByteBuffer.wrap(pdf)).links(0)
        assertThat(links).containsExactly(
            PageLink(PageRect(10f, 30f, 50f, 50f), page = null, top = null, uri = "https://example.com/a"),
            PageLink(PageRect(10f, 160f, 50f, 180f), page = 0, top = 100f, uri = null),
        ).inOrder()
    }

    @Test
    fun garbageGivesNothing() {
        assertThat(PdfStructure(ByteBuffer.wrap("not a pdf at all".toByteArray())).outline()).isEmpty()
        assertThat(PdfStructure(ByteBuffer.wrap(ByteArray(0))).links(0)).isEmpty()
    }

    /** A PDF of [objects] ("n 0 obj ... endobj") with a correct cross-reference table. */
    private fun minimalPdf(vararg objects: String): ByteArray {
        val out = StringBuilder("%PDF-1.4\n")
        val offsets = objects.map { obj -> out.length.also { out.append(obj).append('\n') } }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { out.append("%010d 00000 n \n".format(it)) }
        out.append("trailer\n<</Size ${objects.size + 1}/Root 1 0 R>>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
