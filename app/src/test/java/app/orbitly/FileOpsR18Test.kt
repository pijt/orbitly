package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Runde 18: Kopieren, Verschieben und Ersetzen verlieren auch bei Fehlern nichts. Die Shell-Tests nutzen echte Befehle. */
class FileOpsR18Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun dir(n: String) = File(tmp.root, n).also { it.mkdirs() }
    private fun file(d: File, n: String, t: String) = File(d, n).also { it.writeText(t) }
    private fun names(d: File) = d.list()!!.toSet()

    /** Führt [block] mit einem Ordner auf einem anderen Dateisystem aus; ohne ein solches entfällt der Test. */
    private fun otherFs(block: suspend (File) -> Unit) {
        val shm = File("/dev/shm")
        assumeTrue(shm.isDirectory && shm.canWrite())
        val d = Files.createTempDirectory(shm.toPath(), "fop").toFile()
        try {
            val probe = file(tmp.root, "probe", "x")
            val same = probe.renameTo(File(d, "probe"))
            probe.delete()
            assumeTrue(!same)
            runBlocking { block(d) }
        } finally {
            d.deleteRecursively()
        }
    }

    private fun sh(a: Array<String>): Pair<Int, String> {
        val p = ProcessBuilder(*a).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return Pair(p.waitFor(), out)
    }

    private val real: (Array<String>) -> Pair<Int, String> = { sh(it) }

    /** Echte Shell, aber „cp“ schreibt nur einen Teil und meldet [code]. */
    private fun halfCopy(code: Int): (Array<String>) -> Pair<Int, String> = { a ->
        if (a[0] == "cp") {
            val to = File(a.last())
            if (File(a[a.size - 2]).isDirectory) to.mkdirs() else to.writeText("ha")
            Pair(code, "cp: write: No space left on device")
        } else sh(a)
    }

    // --- Shell (Shizuku)

    @Test
    fun shellErsetzenBehaeltZielWennKopierenScheitert() = runBlocking {
        for (move in listOf(false, true)) {
            val a = dir("a$move"); val b = dir("b$move")
            val src = file(a, "x.txt", "neuer Inhalt"); file(b, "x.txt", "alt")
            // „mv“ über Speichergrenzen kopiert ebenfalls: auch das scheitern lassen
            val half = halfCopy(1)
            val ex: (Array<String>) -> Pair<Int, String> = { c ->
                if (c[0] == "mv" && c[2] == src.path) Pair(1, "mv: No space left on device") else half(c)
            }
            val r = FileOps.pasteShell(listOf(src.path), b.path, move, { ConflictChoice.REPLACE }, exec = ex)
            assertEquals(0, r.done)
            assertTrue(r.errors.toString(), "Speicherplatz" in r.errors.single())
            assertEquals("alt", File(b, "x.txt").readText())
            assertEquals("neuer Inhalt", src.readText())
            assertEquals(setOf("x.txt"), names(b))
        }
    }

    @Test
    fun shellErsetzenPrueftDieKopieAuchOhneFehlermeldung() = runBlocking {
        val a = dir("a"); val b = dir("b")
        file(a, "x.txt", "neuer Inhalt"); file(b, "x.txt", "alt")
        val r = FileOps.pasteShell(listOf("${a.path}/x.txt"), b.path, false, { ConflictChoice.REPLACE }, exec = halfCopy(0))
        assertEquals(1, r.errors.size)
        assertEquals("alt", File(b, "x.txt").readText())
        assertEquals(setOf("x.txt"), names(b))
    }

    @Test
    fun shellErsetzenGelingtOhneReste() = runBlocking {
        for (move in listOf(false, true)) {
            val a = dir("a$move"); val b = dir("b$move")
            file(a, "x.txt", "neu"); file(dir("a$move/o"), "i", "neu")
            file(b, "x.txt", "alt"); file(dir("b$move/o"), "alt", "alt")
            val r = FileOps.pasteShell(listOf("${a.path}/x.txt", "${a.path}/o"), b.path, move, { ConflictChoice.REPLACE }, exec = real)
            assertEquals(r.errors.toString(), 2, r.done)
            assertEquals("neu", File(b, "x.txt").readText())
            assertEquals(setOf("x.txt", "o"), names(b))
            assertEquals(setOf("i"), names(File(b, "o")))
            assertEquals(!move, File(a, "x.txt").exists())
        }
    }

    @Test
    fun shellTauschScheitertUndAllesBleibt() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val src = file(a, "x.txt", "neu"); val target = file(b, "x.txt", "alt")
        var refused = false
        val ex: (Array<String>) -> Pair<Int, String> = { c ->
            // Das Neue lässt sich einmal nicht an seinen Platz bringen.
            if (c[0] == "mv" && c.last() == target.path && !refused) { refused = true; Pair(1, "") } else sh(c)
        }
        val r = FileOps.pasteShell(listOf(src.path), b.path, true, { ConflictChoice.REPLACE }, exec = ex)
        assertEquals(1, r.errors.size)
        assertEquals("alt", target.readText())
        assertEquals("neu", src.readText())
        assertEquals(setOf("x.txt"), names(b))
    }

    @Test
    fun shellErsetzenDesEigenenOberordnersLoeschtNichts() = runBlocking {
        val x = dir("b/x"); val inner = dir("b/x/x")
        file(x, "wichtig", "1"); file(inner, "i", "2")
        val r = FileOps.pasteShell(listOf(inner.path), "${tmp.root.path}/b", true, { ConflictChoice.REPLACE }, exec = real)
        assertEquals(1, r.errors.size)
        assertEquals("1", File(x, "wichtig").readText())
        assertEquals("2", File(inner, "i").readText())
    }

    @Test
    fun shellGleicherOrdnerUeberLinkIstKeinKonflikt() = runBlocking {
        val a = dir("a"); file(a, "x.txt", "1")
        val link = File(tmp.root, "link")
        Files.createSymbolicLink(link.toPath(), a.toPath())
        val r = FileOps.pasteShell(listOf("${a.path}/x.txt"), link.path, true, { ConflictChoice.REPLACE }, exec = real)
        assertEquals(1, r.skipped)
        assertEquals("1", File(a, "x.txt").readText())
    }

    @Test
    fun shellVerschiebenUeberSpeichergrenzeLoeschtErstNachPruefung() = otherFs { other ->
        val o = dir("a/o"); file(o, "1", "eins"); file(o, "2", "zwei")
        val bad = FileOps.pasteShell(listOf(o.path), other.path, true, { ConflictChoice.SKIP }, exec = halfCopy(0))
        assertEquals(1, bad.errors.size)
        assertEquals(setOf("1", "2"), names(o))
        assertEquals(emptySet<String>(), names(other))
        val good = FileOps.pasteShell(listOf(o.path), other.path, true, { ConflictChoice.SKIP }, exec = real)
        assertEquals(good.errors.toString(), 1, good.done)
        assertFalse(o.exists())
        assertEquals("zwei", File(other, "o/2").readText())
        assertEquals(1, FileOps.undoShell(good.undo, real).done)
        assertEquals("eins", File(o, "1").readText())
    }

    @Test
    fun shellSonderzeichenInNamen() = runBlocking {
        val odd = listOf("-rf", "a b", "\$(touch boese)", "`id`", "x;rm -rf y", "it's \"so\"", "zwei\nzeilen", "*", "ä|ö\\n", "%s %n")
        val a = dir("a"); val b = dir("b"); val t = File(tmp.root, "t")
        for (n in odd) { file(a, n, "neu $n"); file(b, n, "alt") }
        val r = FileOps.pasteShell(odd.map { "${a.path}/$it" }, b.path, false, { ConflictChoice.REPLACE }, exec = real)
        assertEquals(r.errors.toString(), odd.size, r.done)
        assertEquals(odd.toSet(), names(b))
        for (n in odd) assertEquals("neu $n", File(b, n).readText())
        val tr = FileOps.trashShell(odd.map { "${a.path}/$it" }, t.path, exec = real)
        assertEquals(tr.errors.toString(), odd.size, tr.done)
        assertEquals(odd.map { "${a.path}/$it" }.toSet(), FileOps.listTrash(t.path).map { it.originalPath }.toSet())
        assertEquals(odd.size, FileOps.undoShell(tr.undo, real).done)
        assertEquals(odd.toSet(), names(a))
        // Als Ordnername: auch die Prüfung läuft durch die Shell
        val d = dir("c/\$(touch boese) '\""); file(d, "i", "1"); dir("e/${d.name}")
        val rd = FileOps.pasteShell(listOf(d.path), "${tmp.root.path}/e", false, { ConflictChoice.REPLACE }, exec = real)
        assertEquals(rd.errors.toString(), 1, rd.done)
        assertFalse(File("boese").exists())
    }

    @Test(timeout = 20_000)
    fun shellOhneAntwortUeberschreibtNichtsUndHaengtNicht() = runBlocking {
        val a = dir("a"); val b = dir("b")
        file(a, "x.txt", "neu"); file(b, "x.txt", "alt")
        // Die Abfrage „gibt es das Ziel?“ scheitert, danach geht es wieder
        val ex: (Array<String>) -> Pair<Int, String> = { c -> if (c[0] == "test" && c.last().startsWith(b.path)) Pair(-1, "tot") else sh(c) }
        val r = FileOps.pasteShell(listOf("${a.path}/x.txt"), b.path, false, { ConflictChoice.REPLACE }, exec = ex)
        assertEquals(1, r.errors.size)
        assertFalse(r.errors.toString(), "tot" in r.errors.single())
        assertEquals("alt", File(b, "x.txt").readText())
    }

    @Test
    fun gleicheNamenAusZweiOrdnernErsetzenSichNicht() = runBlocking {
        for (shell in listOf(false, true)) {
            val a = dir("a$shell"); val b = dir("b$shell"); val c = dir("c$shell")
            file(a, "x.txt", "A"); file(b, "x.txt", "B"); file(c, "x.txt", "alt")
            val src = listOf("${a.path}/x.txt", "${b.path}/x.txt")
            val r = if (shell) FileOps.pasteShell(src, c.path, true, { ConflictChoice.REPLACE }, exec = real)
            else FileOps.paste(src, c.path, true, { ConflictChoice.REPLACE })
            assertEquals(2, r.done)
            assertEquals(setOf("A", "B"), c.listFiles()!!.map { it.readText() }.toSet())
        }
    }

    // --- Normaler Zugriff

    @Test
    fun fremdePartDateiBleibtErhalten() = runBlocking {
        val a = dir("a"); val b = dir("b")
        file(a, "film.mkv", "film"); file(b, "film.mkv.part", "halber Download")
        FileOps.paste(listOf("${a.path}/film.mkv"), b.path, false, { ConflictChoice.SKIP })
        assertEquals("halber Download", File(b, "film.mkv.part").readText())
        assertEquals("film", File(b, "film.mkv").readText())
    }

    @Test
    fun ersetzenLaesstBisherigesBisZumSchlussAmPlatz() = runBlocking {
        val a = dir("a"); val b = dir("b")
        file(a, "x.txt", "neu"); val old = file(b, "x.txt", "alt")
        var seen = ""
        FileOps.paste(listOf("${a.path}/x.txt"), b.path, false, { ConflictChoice.REPLACE }) {
            // Würde die App jetzt beendet, wäre die alte Datei noch unter ihrem Namen da.
            if (seen.isEmpty()) seen = if (old.exists()) old.readText() else "weg"
        }
        assertEquals("alt", seen)
        assertEquals("neu", old.readText())
        assertEquals(setOf("x.txt"), names(b))
    }

    @Test
    fun abbruchUndVollerSpeicherBeimErsetzen() = otherFs { other ->
        for (error in listOf(CancellationException("Abgebrochen"), IOException("write failed: ENOSPC (No space left on device)"))) {
            for (move in listOf(false, true)) {
                val o = dir("a/o"); file(o, "1", "neu"); file(o, "2", "neu")
                val old = File(other, "o").also { it.mkdirs() }; file(old, "alt", "alt")
                var n = 0
                try {
                    val r = FileOps.paste(listOf(o.path), other.path, move, { ConflictChoice.REPLACE }) { if (++n == 2) throw error }
                    assertTrue("Speicherplatz" in r.errors.single())
                } catch (e: CancellationException) {
                    assertTrue(error is CancellationException)
                }
                assertEquals(setOf("1", "2"), names(o))
                assertEquals(setOf("o"), names(other))
                assertEquals(setOf("alt"), names(old))
            }
        }
    }

    @Test
    fun beimVerschiebenHinzugekommenesWirdNichtGeloescht() = otherFs { other ->
        val o = dir("a/o"); file(o, "1", "eins")
        var added = false
        val r = FileOps.paste(listOf(o.path), other.path, true, { ConflictChoice.SKIP }) {
            if (!added) { added = true; file(o, "neu.txt", "gerade gespeichert") }
        }
        assertEquals("eins", File(other, "o/1").readText())
        assertEquals("gerade gespeichert", File(o, "neu.txt").readText())
        assertEquals(1, r.errors.size)
    }

    @Test
    fun rueckgaengigUeberSpeichergrenze() = otherFs { other ->
        val o = dir("a/o"); file(o, "1", "eins")
        val r = FileOps.paste(listOf(o.path), other.path, true, { ConflictChoice.SKIP })
        assertEquals(1, r.done)
        val u = FileOps.undo(r.undo)
        assertEquals(u.errors.toString(), 1, u.done)
        assertEquals("eins", File(o, "1").readText())
        assertEquals(emptySet<String>(), names(other))
    }

    @Test
    fun ersetzenDesEigenenOberordnersLoeschtNichts() = runBlocking {
        val x = dir("b/x"); val inner = dir("b/x/x")
        file(x, "wichtig", "1"); file(inner, "i", "2")
        val r = FileOps.paste(listOf(inner.path), "${tmp.root.path}/b", true, { ConflictChoice.REPLACE })
        assertEquals(1, r.errors.size)
        assertEquals("1", File(x, "wichtig").readText())
        assertEquals("2", File(inner, "i").readText())
    }

    // --- Papierkorb

    @Test
    fun kaputterLinkImPapierkorbWirdNichtUeberschrieben() = runBlocking {
        val a = dir("a"); val t = dir("t")
        Files.createSymbolicLink(File(t, "x").toPath(), File("/gibt/es/nicht").toPath())
        file(a, "x", "1")
        FileOps.trash(listOf("${a.path}/x"), t.path)
        assertTrue(isSymlink(File(t, "x")))
        assertEquals("1", File(t, "x (2)").readText())
    }

    @Test
    fun langerNameBehaeltSeinenUrsprungsortImPapierkorb() = runBlocking {
        val a = dir("a"); val t = File(tmp.root, "t")
        val name = "ü".repeat(124) + ".txt" // 252 Bytes, erlaubt sind 255
        file(a, name, "1")
        assertEquals(1, FileOps.trash(listOf("${a.path}/$name"), t.path).done)
        val e = FileOps.listTrash(t.path).single()
        assertEquals("${a.path}/$name", e.originalPath)
        assertEquals(1, FileOps.restore(listOf(e)).done)
        assertEquals(setOf(name), names(a))
    }

    @Test
    fun alteDateiOhneAngabenGiltNichtAlsLaengstGeloescht() {
        val t = dir("t")
        val now = System.currentTimeMillis()
        val f = file(t, "alt.txt", "1").also { it.setLastModified(now - 400L * 86_400_000L) }
        val e = FileOps.listTrash(t.path).single()
        assertTrue(f.exists())
        assertTrue("Löschdatum ${e.deletedAt}", now - e.deletedAt < 86_400_000L)
    }

    @Test
    fun abbruchBeimDialogAendertNichts() {
        val a = dir("a"); val b = dir("b")
        file(a, "x.txt", "neu"); file(b, "x.txt", "alt")
        try {
            runBlocking { FileOps.pasteShell(listOf("${a.path}/x.txt"), b.path, true, { throw CancellationException("Abgebrochen") }, exec = real) }
            fail("Abbruch erwartet")
        } catch (e: CancellationException) {
            assertEquals("alt", File(b, "x.txt").readText())
            assertEquals("neu", File(a, "x.txt").readText())
        }
    }
}
