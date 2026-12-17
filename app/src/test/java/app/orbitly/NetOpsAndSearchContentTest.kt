package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetOpsAndSearchContentTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---- Netz: Namen, Pfade, Ziel-URL
    @Test fun namePruefung() {
        assertNull(NetFileSources.validateRemoteName("Ordner 1"))
        assertNotNull(NetFileSources.validateRemoteName(""))
        assertNotNull(NetFileSources.validateRemoteName(".."))
        assertNotNull(NetFileSources.validateRemoteName("a/b"))
        assertNotNull(NetFileSources.validateRemoteName("a\r\nDELE x"))
        assertNotNull(NetFileSources.validateRemoteName("x".repeat(256)))
    }

    @Test fun pfadSicherheit() {
        assertTrue(NetFileSources.isSafeRemotePath("/a/b"))
        assertFalse(NetFileSources.isSafeRemotePath("/a\r\nQUIT"))
        assertFalse(NetFileSources.isSafeRemotePath(""))
        assertEquals("/a/b", NetFileSources.childPath("/a", "b"))
        assertEquals("/a/b", NetFileSources.childPath("/a/", "b"))
    }

    @Test fun webDavZiel() {
        assertEquals("https://h/a%20b/c", NetFileSources.webDavDestination(true, "h", 443, "/a b/c"))
        assertEquals("http://h:8080/x", NetFileSources.webDavDestination(false, "h", 8080, "x"))
    }

    @Test fun unsichereNetzOperationenScheitern() {
        val c = NetConnection(name = "t", type = NetType.FTP, host = "127.0.0.1", port = 1)
        assertTrue(NetFileSources.mkdir(c, "/a\r\nQUIT").isFailure)
        assertTrue(NetFileSources.rename(c, "/a", "/b\n").isFailure)
        assertTrue(NetFileSources.delete(c, "/").isFailure)
    }

    @Test fun passwortZustand() {
        assertEquals(PasswordState.NONE, passwordStateOf(null) { "x" })
        assertEquals(PasswordState.OK, passwordStateOf("s") { "x" })
        assertEquals(PasswordState.LOST, passwordStateOf("s") { null })
        assertNull(netPasswordLostMessage(PasswordState.OK))
        assertNotNull(netPasswordLostMessage(PasswordState.LOST))
    }

    // ---- Archiv: Teil-Entpacken
    private fun zip(vararg e: Pair<String, String>): File {
        val f = tmp.newFile("t${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, c) in e) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return f
    }

    @Test fun auswahlLogik() {
        assertTrue(ArchiveTools.entrySelected("d/a.txt", setOf("d")))
        assertTrue(ArchiveTools.entrySelected("d/a.txt", setOf("d/")))
        assertTrue(ArchiveTools.entrySelected("./a.txt", setOf("a.txt")))
        assertFalse(ArchiveTools.entrySelected("dd/a.txt", setOf("d")))
        assertFalse(ArchiveTools.entrySelected("a.txt", setOf("")))
    }

    @Test fun zipTeilEntpacken() {
        val z = zip("a.txt" to "1", "d/b.txt" to "2", "d/e/c.txt" to "3", "x.txt" to "4")
        val dest = File(tmp.root, "o")
        ArchiveTools.extractSelected(z, dest, setOf("a.txt", "d"))
        assertTrue(File(dest, "a.txt").isFile)
        assertTrue(File(dest, "d/e/c.txt").isFile)
        assertFalse(File(dest, "x.txt").exists())
    }

    @Test fun teilEntpackenBleibtSicher() {
        val z = zip("../evil.txt" to "x")
        val dest = File(tmp.root, "o2")
        try {
            ArchiveTools.extractSelected(z, dest, setOf("../evil.txt"))
            org.junit.Assert.fail()
        } catch (e: ArchiveException) { /* erwartet */ }
        assertFalse(File(tmp.root, "evil.txt").exists())
    }

    // ---- Inhaltssuche
    @Test fun textTreffer() {
        val r = FileSearchContent.findInText("eins\nZwei Hallo\nhallo drei", "hallo")
        assertEquals(listOf(2, 3), r.map { it.first })
        assertEquals(1, FileSearchContent.findInText("eins\nZwei Hallo\nhallo", "hallo", caseSensitive = true).size)
        assertTrue(FileSearchContent.findInText("a", "").isEmpty())
        assertEquals(2, FileSearchContent.findInText("a\na\na", "a", maxMatches = 2).size)
    }

    @Test fun binaerUndGrosseDateienUebersprungen() {
        val dir = tmp.newFolder("s")
        File(dir, "t.txt").writeText("suche mich\nnicht")
        File(dir, "b.dat").writeBytes(byteArrayOf(0, 1, 2) + "suche mich".toByteArray())
        File(dir, "big.txt").writeText("suche mich" + " ".repeat(2 * 1024 * 1024 + 10))
        val sub = File(dir, "sub").also { it.mkdir() }
        File(sub, "u.log").writeText("x\nSuche Mich hier")
        val m = FileSearch.searchContentBlocking(LocalFiles, dir.absolutePath, "suche mich")
        assertEquals(setOf("t.txt", "u.log"), m.map { it.item.name }.toSet())
        assertEquals(sub.absolutePath, m.first { it.item.name == "u.log" }.folder)
        assertEquals(2, m.first { it.item.name == "u.log" }.lineNumber)
    }

    @Test fun ordnerVon() {
        assertEquals("/a/b", FileSearchContent.parentFolder("/a/b/c.txt"))
        assertEquals("/", FileSearchContent.parentFolder("/c.txt"))
    }

    // ---- Papierkorb-Aufbewahrung
    @Test fun aufbewahrung() {
        val day = 86_400_000L
        assertFalse(FileSettingsLogic.isTrashExpired(0, 30, 100 * day))
        assertFalse(FileSettingsLogic.isTrashExpired(1 * day, 0, 100 * day))
        assertTrue(FileSettingsLogic.isTrashExpired(1 * day, 30, 100 * day))
        assertFalse(FileSettingsLogic.isTrashExpired(90 * day, 30, 100 * day))
        assertEquals(0, FileSettingsLogic.clampRetentionDays(-5))
        assertEquals("Aus", FileSettingsLogic.trashRetentionLabel(0))
    }
}
