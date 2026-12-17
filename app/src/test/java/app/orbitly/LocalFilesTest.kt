package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun path(f: File) = f.absolutePath

    @Test
    fun ordnerStehenVorDateienUndSindSortiert() {
        tmp.newFolder("b-dir")
        tmp.newFolder("A-dir")
        File(tmp.root, "z.txt").writeText("zz")
        File(tmp.root, "a.txt").writeText("12345")
        val items = LocalFiles.list(path(tmp.root)).getOrThrow()
        assertEquals(listOf("A-dir", "b-dir", "a.txt", "z.txt"), items.map { it.name })
        assertEquals(listOf(true, true, false, false), items.map { it.isDir })
        assertEquals(5L, items.first { it.name == "a.txt" }.size)
    }

    @Test
    fun fehlenderOrdnerGibtFehler() {
        assertTrue(LocalFiles.list(path(File(tmp.root, "gibt-es-nicht"))).isFailure)
    }

    @Test
    fun umbenennen() {
        val file = File(tmp.root, "alt.txt").apply { writeText("x") }
        File(tmp.root, "vorhanden.txt").writeText("y")
        assertNull(LocalFiles.rename(path(file), "neu.txt"))
        assertTrue(File(tmp.root, "neu.txt").exists())
        assertEquals("Name existiert schon", LocalFiles.rename(path(File(tmp.root, "neu.txt")), "vorhanden.txt"))
        assertEquals("Ungültiger Name", LocalFiles.rename(path(File(tmp.root, "neu.txt")), "a/b"))
        assertEquals("Ungültiger Name", LocalFiles.rename(path(File(tmp.root, "neu.txt")), "  "))
    }

    @Test
    fun ordnerAnlegen() {
        assertNull(LocalFiles.mkdir(path(tmp.root), "neu"))
        assertTrue(File(tmp.root, "neu").isDirectory)
        assertEquals("Name existiert schon", LocalFiles.mkdir(path(tmp.root), "neu"))
    }

    @Test
    fun kopierenBehaeltOriginal() {
        val src = File(tmp.root, "a.txt").apply { writeText("inhalt") }
        val dest = tmp.newFolder("ziel")
        assertNull(LocalFiles.paste(path(src), path(dest), move = false))
        assertTrue(src.exists())
        assertEquals("inhalt", File(dest, "a.txt").readText())
    }

    @Test
    fun verschiebenEntferntOriginal() {
        val src = File(tmp.root, "a.txt").apply { writeText("inhalt") }
        val dest = tmp.newFolder("ziel")
        assertNull(LocalFiles.paste(path(src), path(dest), move = true))
        assertFalse(src.exists())
        assertEquals("inhalt", File(dest, "a.txt").readText())
    }

    @Test
    fun einfuegenUeberschreibtNie() {
        val src = File(tmp.root, "a.txt").apply { writeText("neu") }
        val dest = tmp.newFolder("ziel")
        File(dest, "a.txt").writeText("alt")
        val message = LocalFiles.paste(path(src), path(dest), move = false)
        assertTrue(message!!.startsWith("Ziel existiert schon"))
        assertEquals("alt", File(dest, "a.txt").readText())
    }

    @Test
    fun ordnerNichtInSichSelbstEinfuegen() {
        val folder = tmp.newFolder("ordner")
        val sub = File(folder, "unter").apply { mkdirs() }
        assertEquals(
            "Ein Ordner kann nicht in sich selbst eingefügt werden",
            LocalFiles.paste(path(folder), path(sub), move = false),
        )
    }

    @Test
    fun ordnerWerdenRekursivKopiert() {
        val folder = tmp.newFolder("ordner")
        File(folder, "unter").mkdirs()
        File(folder, "unter/datei.txt").writeText("tief")
        val dest = tmp.newFolder("ziel")
        assertNull(LocalFiles.paste(path(folder), path(dest), move = false))
        assertEquals("tief", File(dest, "ordner/unter/datei.txt").readText())
    }

    @Test
    fun loeschenIstRekursiv() {
        val folder = tmp.newFolder("weg")
        File(folder, "x.txt").writeText("x")
        assertNull(LocalFiles.delete(path(folder)))
        assertFalse(folder.exists())
    }
}
