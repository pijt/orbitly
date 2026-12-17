package app.orbitly

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class PaketRTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sizeVerdict() {
        assertEquals(TextEditorLogic.SizeVerdict.OK, TextEditorLogic.sizeVerdict(-1))
        assertEquals(TextEditorLogic.SizeVerdict.OK, TextEditorLogic.sizeVerdict(1L * 1024 * 1024 - 1))
        assertEquals(TextEditorLogic.SizeVerdict.WARN, TextEditorLogic.sizeVerdict(1L * 1024 * 1024))
        assertEquals(TextEditorLogic.SizeVerdict.WARN, TextEditorLogic.sizeVerdict(5L * 1024 * 1024 - 1))
        assertEquals(TextEditorLogic.SizeVerdict.REJECT, TextEditorLogic.sizeVerdict(5L * 1024 * 1024))
    }

    @Test fun readLimited() {
        assertArrayEquals(byteArrayOf(1, 2, 3), TextEditorLogic.readLimited(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 10))
        assertNull(TextEditorLogic.readLimited(ByteArrayInputStream(ByteArray(20)), 10))
    }

    @Test fun saveToFileReplacesAndLeavesNoPart() {
        val f = tmp.newFile("a.txt"); f.writeText("alt")
        TextEditorLogic.saveToFile(f, "neu".toByteArray())
        assertEquals("neu", f.readText())
        assertFalse(File(f.path + ".part").exists())
    }

    @Test fun errorMessages() {
        assertTrue(TextEditorLogic.saveErrorMessage(IOException("open failed: EACCES (Permission denied)")).contains("Schreibrechte"))
        assertTrue(TextEditorLogic.saveErrorMessage(IOException("EROFS (Read-only file system)")).contains("schreibgeschützt"))
        assertTrue(TextEditorLogic.saveErrorMessage(IOException("write failed: ENOSPC (No space left on device)")).contains("Speicher voll"))
        assertTrue(TextEditorLogic.saveErrorMessage(SecurityException("x")).contains("Schreibrechte"))
    }

    @Test fun downloadHint() {
        assertTrue(OpenType.needsDownloadHint("https", OpenType.Kind.PDF))
        assertTrue(OpenType.needsDownloadHint("HTTP", OpenType.Kind.IMAGE))
        assertFalse(OpenType.needsDownloadHint("https", OpenType.Kind.VIDEO))
        assertFalse(OpenType.needsDownloadHint("content", OpenType.Kind.PDF))
        assertFalse(OpenType.needsDownloadHint(null, OpenType.Kind.TEXT))
    }

    @Test fun pdfCappedSize() {
        assertEquals(1000 to 1400, PdfLogic.cappedSize(1000, 100, 140))
        val (w, h) = PdfLogic.cappedSize(8000, 100, 140)
        assertTrue(w.toLong() * h * 4 <= PdfLogic.MAX_PAGE_BYTES)
        assertTrue(h > w)
    }
}
