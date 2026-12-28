package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.TimeZone

class BatchRenameTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private val utc = TimeZone.getTimeZone("UTC")

    @Test
    fun zaehlerMitStellenUndEndung() {
        val r = RenameRule(pattern = "Foto_{n:3}", counterStart = 5, counterStep = 5)
        assertEquals("Foto_005.jpg", BatchRename.newName("a.jpg", 0, 0, r))
        assertEquals("Foto_010.jpg", BatchRename.newName("b.jpg", 1, 0, r))
    }

    @Test
    fun datumUndName() {
        val r = RenameRule(pattern = "{date:yyyyMMdd}_{name}")
        assertEquals("19700102_x.txt", BatchRename.newName("x.txt", 0, 86_400_000L, r, utc))
        assertEquals("1970-01-01_x", BatchRename.newName("x", 0, 0, RenameRule("{date}_{name}"), utc))
    }

    @Test
    fun suchenErsetzen() {
        assertEquals("a-b-c.txt", BatchRename.newName("a b c.txt", 0, 0, RenameRule(search = " ", replace = "-")))
        assertEquals("XbX.txt", BatchRename.newName("aba.txt", 0, 0, RenameRule(search = "A", replace = "X", ignoreCase = true)))
        assertEquals("IMG-12.png", BatchRename.newName("IMG_12.png", 0, 0, RenameRule(search = "_(\\d+)", replace = "-$1", useRegex = true)))
    }

    @Test
    fun grossKlein() {
        assertEquals("abc.TXT", BatchRename.newName("AbC.TXT", 0, 0, RenameRule(caseMode = CaseMode.LOWER)))
        assertEquals("ABC.txt", BatchRename.newName("abc.txt", 0, 0, RenameRule(caseMode = CaseMode.UPPER)))
        assertEquals("Mein Bild.jpg", BatchRename.newName("mEIN bILD.jpg", 0, 0, RenameRule(caseMode = CaseMode.CAPITALIZE)))
    }

    @Test
    fun versteckteDateiBehaeltPunktname() {
        assertEquals(".bashrc", BatchRename.newName(".bashrc", 0, 0, RenameRule()))
    }

    @Test
    fun vorschauKonflikte() {
        val p = BatchRename.preview(listOf("a.txt", "b.txt"), RenameRule(pattern = "x"))
        assertEquals("Doppelter neuer Name", p[0].problem)
        val q = BatchRename.preview(listOf("a.txt"), RenameRule(pattern = "b"), otherNames = listOf("b.txt"))
        assertEquals("Name existiert bereits", q[0].problem)
        val ok = BatchRename.preview(listOf("a.txt"), RenameRule(pattern = "c"))
        assertNull(ok[0].problem)
        assertTrue(ok[0].changed)
    }

    @Test
    fun vorschauLeerUndRegexFehler() {
        assertEquals("Name ist leer", BatchRename.preview(listOf("a"), RenameRule(pattern = ""))[0].problem)
        val bad = BatchRename.preview(listOf("a"), RenameRule(search = "(", replace = "", useRegex = true))
        assertEquals("Ungültiger regulärer Ausdruck", bad[0].problem)
    }

    @Test
    fun zusammenfassungSagtWasPassiertOderFehlt() {
        val names = listOf("a.txt", "b.txt")
        assertTrue("Noch keine" in BatchRename.summary(BatchRename.preview(names, RenameRule())))
        assertEquals("2 von 2 werden umbenannt.", BatchRename.summary(BatchRename.preview(names, RenameRule(pattern = "x{n}"))))
        assertTrue(BatchRename.summary(BatchRename.preview(names, RenameRule(pattern = "x"))).startsWith("2 Namen"))
        assertTrue("ungültig" in BatchRename.summary(BatchRename.preview(names, RenameRule(search = "(", useRegex = true))))
    }

    @Test
    fun anwendenMitTausch() {
        val dir = tmp.newFolder("d")
        File(dir, "a.txt").writeText("A")
        File(dir, "b.txt").writeText("B")
        val previews = listOf(
            RenamePreview("a.txt", "b.txt", null),
            RenamePreview("b.txt", "a.txt", null),
        )
        assertEquals(2, BatchRename.apply(dir, previews))
        assertEquals("B", File(dir, "a.txt").readText())
        assertEquals("A", File(dir, "b.txt").readText())
    }

    @Test
    fun anwendenUeberspringtProbleme() {
        val dir = tmp.newFolder("e")
        File(dir, "a.txt").writeText("A")
        assertEquals(0, BatchRename.apply(dir, listOf(RenamePreview("a.txt", "z.txt", "Fehler"))))
        assertTrue(File(dir, "a.txt").exists())
    }
}
