package app.orbitly

import kotlinx.coroutines.runBlocking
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
class FileOpsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun dir(n: String) = File(tmp.root, n).also { it.mkdirs() }
    private fun file(d: File, n: String, t: String) = File(d, n).also { it.writeText(t) }

    @Test
    fun nummerierung() {
        assertEquals("a (2).txt", FileNaming.numbered("a.txt", 2))
        assertEquals("ordner (3)", FileNaming.numbered("ordner", 3))
        assertEquals(".hidden (2)", FileNaming.numbered(".hidden", 2))
        val belegt = setOf("a.txt", "a (2).txt")
        assertEquals("a (3).txt", FileNaming.unique("a.txt") { it in belegt })
        assertEquals("b.txt", FileNaming.unique("b.txt") { it in belegt })
    }

    @Test
    fun namenValidierung() {
        assertNull(FileNaming.validate("ok.txt"))
        assertEquals("Ungültiger Name", FileNaming.validate("  "))
        assertEquals("Ungültiger Name", FileNaming.validate("a/b"))
        assertEquals("Ungültiger Name", FileNaming.validate(".."))
    }

    @Test
    fun konflikteWerdenGefunden() {
        val a = dir("a"); val b = dir("b")
        val f = file(a, "x.txt", "1"); file(a, "y.txt", "2"); file(b, "x.txt", "alt")
        val c = FileOps.findConflicts(listOf(f.path, File(a, "y.txt").path), b.path)
        assertEquals(1, c.size)
        assertEquals(File(b, "x.txt").absolutePath, c[0].target)
    }

    @Test
    fun kopierenMitKonfliktAuswahl() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val x = file(a, "x.txt", "neu"); val y = file(a, "y.txt", "neu"); val z = file(a, "z.txt", "neu")
        file(b, "x.txt", "alt"); file(b, "y.txt", "alt"); file(b, "z.txt", "alt")
        val r = FileOps.paste(listOf(x.path, y.path, z.path), b.path, move = false, resolve = {
            when (File(it.source).name) {
                "x.txt" -> ConflictChoice.SKIP
                "y.txt" -> ConflictChoice.REPLACE
                else -> ConflictChoice.RENAME
            }
        })
        assertEquals(2, r.done); assertEquals(1, r.skipped); assertTrue(r.errors.isEmpty())
        assertEquals("alt", File(b, "x.txt").readText())
        assertEquals("neu", File(b, "y.txt").readText())
        assertEquals("alt", File(b, "z.txt").readText())
        assertEquals("neu", File(b, "z (2).txt").readText())
        assertTrue(x.exists())
    }

    @Test
    fun verschiebenUndRueckgaengig() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val sub = dir("a/sub"); file(sub, "i.txt", "inhalt"); val f = file(a, "f.txt", "f")
        val r = FileOps.paste(listOf(sub.path, f.path), b.path, move = true, resolve = { ConflictChoice.SKIP })
        assertEquals(2, r.done)
        assertFalse(f.exists()); assertEquals("inhalt", File(b, "sub/i.txt").readText())
        val u = FileOps.undo(r.undo)
        assertEquals(2, u.done)
        assertTrue(f.exists()); assertEquals("inhalt", File(a, "sub/i.txt").readText())
        assertFalse(File(b, "f.txt").exists())
    }

    @Test
    fun ordnerNichtInSichSelbst() = runBlocking {
        val a = dir("a"); val s = dir("a/s")
        val r = FileOps.paste(listOf(a.path), s.path, move = false, resolve = { ConflictChoice.SKIP })
        assertEquals(0, r.done); assertEquals(1, r.errors.size)
    }

    @Test
    fun kopierenInGleichenOrdnerNummeriert() = runBlocking {
        val a = dir("a"); val f = file(a, "f.txt", "f")
        val r = FileOps.paste(listOf(f.path), a.path, move = false, resolve = { ConflictChoice.SKIP })
        assertEquals(1, r.done)
        assertTrue(File(a, "f (2).txt").exists())
    }

    @Test
    fun papierkorbUndWiederherstellen() = runBlocking {
        val a = dir("a"); val t = File(tmp.root, "trash")
        val f = file(a, "f.txt", "f"); file(a, "g.txt", "g")
        val r = FileOps.trash(listOf(f.path), t.path)
        assertEquals(1, r.done); assertFalse(f.exists()); assertTrue(File(t, "f.txt").exists())
        // gleicher Name nochmal -> nummeriert im Papierkorb
        val f2 = file(a, "f.txt", "zwei")
        val r2 = FileOps.trash(listOf(f2.path), t.path)
        assertTrue(File(t, "f (2).txt").exists())
        FileOps.undo(r2.undo)
        assertEquals("zwei", f2.readText())
        FileOps.undo(r.undo)
        assertTrue(File(a, "f (2).txt").exists()) // Original war belegt
    }

    @Test
    fun neuUndUmbenennen() {
        val a = dir("a")
        assertNull(FileOps.newFolder(a.path, "neu"))
        assertEquals("Name existiert schon", FileOps.newFolder(a.path, "neu"))
        assertNull(FileOps.newFile(a.path, "t.txt"))
        assertEquals("Name existiert schon", FileOps.newFile(a.path, "t.txt"))
        assertNull(FileOps.rename(File(a, "t.txt").path, "u.txt"))
        assertTrue(File(a, "u.txt").exists())
        assertEquals("Ungültiger Name", FileOps.rename(File(a, "u.txt").path, "x/y"))
    }

    @Test
    fun fortschrittWirdGemeldet() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val f = File(a, "gross.bin").also { it.writeBytes(ByteArray(200_000)) }
        var last: OpProgress? = null
        FileOps.paste(listOf(f.path), b.path, move = false, resolve = { ConflictChoice.SKIP }, onProgress = { last = it })
        assertEquals(200_000L, last!!.doneBytes)
        assertEquals(1f, last!!.fraction, 0.001f)
    }
}
