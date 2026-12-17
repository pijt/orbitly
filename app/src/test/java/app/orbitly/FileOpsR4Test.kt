package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileOpsR4Test {
    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun aufraeumen() { FileClipboard.clear() }

    // --- Geschwindigkeit / Restzeit ---

    @Test
    fun geschwindigkeitUndRestzeit() {
        var t = 0L
        val m = SpeedMeter { t }
        assertEquals(0L, m.update(0))
        t = 1000
        assertEquals(1000L, m.update(1000))
        assertEquals(9L, m.eta(9000, 1000))
        assertEquals(10L, m.eta(9001, 1000))
        assertEquals(-1L, m.eta(100, 0))
    }

    @Test
    fun geschwindigkeitNurLetztesFenster() {
        var t = 0L
        val m = SpeedMeter { t }
        for (k in 0..6) { t = k * 1000L; m.update(k * 1000L) } // 1000 B/s
        t = 7000
        // Fenster 5 s ab t=2000 (2000 B): 104000 B in 5 s; der Gesamtschnitt läge bei 15142
        assertEquals(20800L, m.update(106_000L))
    }

    @Test
    fun zuKurzeZeitLiefertKeineGeschwindigkeit() {
        var t = 0L
        val m = SpeedMeter { t }
        m.update(0)
        t = 100
        assertEquals(0L, m.update(5000))
    }

    @Test
    fun formate() {
        assertEquals("512 B", ProgressFormat.bytes(512))
        assertEquals("1,5 KB", ProgressFormat.bytes(1536))
        assertEquals("12,3 MB/s", ProgressFormat.speed((12.3 * 1024 * 1024).toLong()))
        assertEquals("", ProgressFormat.speed(0))
        assertEquals("noch 5 s", ProgressFormat.eta(5))
        assertEquals("noch 1 min 5 s", ProgressFormat.eta(65))
        assertEquals("noch 2 h 1 min", ProgressFormat.eta(7260))
        assertEquals("", ProgressFormat.eta(-1))
        assertEquals("1,0 MB/s · noch 3 s", OpProgress(0, 10, "", 0, 1, 1024 * 1024, 3).detailLabel)
        assertEquals("", OpProgress(0, 10, "", 0, 1).detailLabel)
    }

    @Test
    fun fortschrittOhneBytesZaehltElemente() {
        assertEquals(0.5f, OpProgress(0, 0, "", 1, 2).fraction, 0.001f)
        assertEquals(0.25f, OpProgress(1, 4, "", 1, 2).fraction, 0.001f)
    }

    @Test
    fun kopierenMeldetBytesUndGeschwindigkeitsfelder() = runBlocking<Unit> {
        val src = File(tmp.root, "a.bin").apply { writeBytes(ByteArray(200_000)) }
        val dst = File(tmp.root, "d").apply { mkdirs() }
        var last: OpProgress? = null
        FileOps.paste(listOf(src.absolutePath), dst.absolutePath, false, { ConflictChoice.SKIP }) { last = it }
        assertEquals(200_000L, last!!.doneBytes)
        assertEquals(200_000L, last!!.totalBytes)
        assertTrue(last!!.etaSeconds >= -1)
    }

    // --- sizeOf folgt keinen Verzeichnis-Links ---

    @Test
    fun groessenzaehlungFolgtKeinemVerzeichnisLink() {
        val real = File(tmp.root, "real").apply { mkdirs() }
        File(real, "f").writeBytes(ByteArray(1000))
        val d = File(tmp.root, "d").apply { mkdirs() }
        File(d, "g").writeBytes(ByteArray(10))
        try {
            Files.createSymbolicLink(File(d, "link").toPath(), real.toPath())
            Files.createSymbolicLink(File(real, "zyklus").toPath(), tmp.root.toPath()) // Zyklus
        } catch (e: Exception) { return } // Dateisystem ohne Links
        assertEquals(10L, FileOps.totalSize(listOf(d.absolutePath)))
        assertEquals(1000L, FileOps.totalSize(listOf(real.absolutePath)))
    }

    // --- Shizuku: Bytes statt Einträge ---

    @Test
    fun shellKopierenZaehltBytes() = runBlocking<Unit> {
        val sizes = mapOf("/q/a" to 10L, "/q/b" to 30L)
        val exec: (Array<String>) -> Pair<Int, String> = { a ->
            when (a[0]) {
                "du" -> Pair(0, "${sizes[a.last()]!! / 1024 + (if (a.last() == "/q/a") 10 else 30)}\t${a.last()}\n")
                "test" -> if (a.contains("!")) Pair(0, "") else if (a[1] == "-d") Pair(1, "") else if (a.last().startsWith("/z/")) Pair(1, "") else Pair(0, "")
                "cp" -> Pair(0, "")
                else -> Pair(127, "")
            }
        }
        val seen = mutableListOf<OpProgress>()
        val r = FileOps.pasteShell(listOf("/q/a", "/q/b"), "/z", false, { ConflictChoice.SKIP }, { seen += it }, exec)
        assertEquals(2, r.done)
        // du liefert 10 bzw. 30 KB
        assertEquals(40L * 1024, seen.last().totalBytes)
        assertEquals(40L * 1024, seen.last().doneBytes)
        assertTrue(seen.any { it.doneBytes == 10L * 1024 })
    }

    @Test
    fun shellOhneGroessenFaelltAufEintraegeZurueck() = runBlocking<Unit> {
        val exec: (Array<String>) -> Pair<Int, String> = { a ->
            when (a[0]) {
                "test" -> if (a.contains("!")) Pair(0, "") else if (a[1] == "-d") Pair(1, "") else if (a.last().startsWith("/z/")) Pair(1, "") else Pair(0, "")
                "cp" -> Pair(0, "")
                else -> Pair(127, "")
            }
        }
        var last: OpProgress? = null
        FileOps.pasteShell(listOf("/q/a", "/q/b"), "/z", false, { ConflictChoice.SKIP }, { last = it }, exec)
        assertEquals(0L, last!!.totalBytes)
        assertEquals(1f, last!!.fraction, 0.001f)
    }

    // --- Zwischenablage übersteht Prozess-Tod ---

    @Test
    fun zwischenablageWirdGespeichertUndGeladen() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        FileClipboard.clear()
        FileClipboard.init(ctx)
        FileClipboard.set(listOf("/a b/ü\n.txt", "/c"), cut = true)
        val p = ctx.getSharedPreferences("file_clipboard", Context.MODE_PRIVATE)
        assertEquals(listOf("/a b/ü\n.txt", "/c"), FileClipboard.decode(p.getString("paths", null)))
        assertTrue(p.getBoolean("cut", false))
        // Prozess-Tod: Speicher ist leer, Prefs bleiben -> init lädt
        p.edit().putString("paths", FileClipboard.encode(listOf("/x", "/y"))).putBoolean("cut", true).commit()
        FileClipboard.clear()
        p.edit().putString("paths", FileClipboard.encode(listOf("/x", "/y"))).putBoolean("cut", true).commit()
        FileClipboard.init(ctx)
        assertEquals(listOf("/x", "/y"), FileClipboard.items)
        assertTrue(FileClipboard.cut)
    }

    @Test
    fun zwischenablageCodecBegrenztUndIstRobust() {
        val many = (1..700).map { "/p/$it" }
        assertEquals(500, FileClipboard.decode(FileClipboard.encode(many)).size)
        assertTrue(FileClipboard.decode(null).isEmpty())
        assertTrue(FileClipboard.decode("kaputt[").isEmpty())
        assertEquals(listOf("/a"), FileClipboard.decode("""["/a","","/a"]"""))
    }

    @Test
    fun zwischenablageLeerenLeertAuchDenSpeicher() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        FileClipboard.init(ctx)
        FileClipboard.set(listOf("/a"), cut = false)
        FileClipboard.clear()
        val p = ctx.getSharedPreferences("file_clipboard", Context.MODE_PRIVATE)
        assertTrue(FileClipboard.decode(p.getString("paths", null)).isEmpty())
        assertFalse(p.getBoolean("cut", true))
    }

    // --- BatchRename: Undo und Sicherheit ---

    private fun previews(dir: File, vararg pairs: Pair<String, String>) =
        pairs.map { RenamePreview(it.first, it.second, null) }.also { _ -> dir.exists() }

    @Test
    fun umbenennenLiefertUndoUndKetteFunktioniert() {
        val dir = tmp.newFolder("r")
        File(dir, "a").writeText("A")
        File(dir, "b").writeText("B")
        val undo = BatchRename.applyWithUndo(dir, previews(dir, "a" to "b", "b" to "c"))
        assertEquals("A", File(dir, "b").readText())
        assertEquals("B", File(dir, "c").readText())
        assertFalse(File(dir, "a").exists())
        val r = FileOps.undo(undo)
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertEquals("A", File(dir, "a").readText())
        assertEquals("B", File(dir, "b").readText())
        assertFalse(File(dir, "c").exists())
        assertEquals(setOf("a", "b"), dir.list()!!.toSet())
    }

    @Test
    fun applyZaehltWeiterUmbenannte() {
        val dir = tmp.newFolder("r2")
        File(dir, "x").writeText("1")
        assertEquals(1, BatchRename.apply(dir, previews(dir, "x" to "y")))
        assertTrue(File(dir, "y").exists())
    }

    @Test
    fun umbenennenUeberschreibtNieUndRolltZurueck() {
        val dir = tmp.newFolder("r3")
        File(dir, "a").writeText("A")
        File(dir, "b").writeText("B")
        File(dir, "z").writeText("Z") // Ziel existiert, obwohl die Vorschau es nicht wusste
        try {
            BatchRename.apply(dir, previews(dir, "a" to "a2", "b" to "z"))
            org.junit.Assert.fail("Ausnahme erwartet")
        } catch (e: java.io.IOException) {
            assertNotNull(e.message)
        }
        assertEquals("A", File(dir, "a").readText())
        assertEquals("B", File(dir, "b").readText())
        assertEquals("Z", File(dir, "z").readText())
        assertEquals(setOf("a", "b", "z"), dir.list()!!.toSet())
    }

    // --- Tracker (Dienstzustand) ---

    @Test
    fun trackerLaeuftUndMeldetErgebnis() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Default)
        val gate = CompletableDeferred<Unit>()
        val done = CompletableDeferred<OpResult?>()
        val ok = FileOpTracker.start(scope, "Kopieren", { report ->
            report(OpProgress(5, 10, "x", 0, 1))
            gate.await()
            OpResult(1, 0, emptyList(), emptyList())
        }, onDone = { done.complete(it) })
        assertTrue(ok)
        assertTrue(FileOpTracker.running)
        assertEquals("Kopieren", FileOpTracker.title)
        // zweite Operation wird abgelehnt
        assertFalse(FileOpTracker.start(scope, "zweite", { OpResult(0, 0, emptyList(), emptyList()) }))
        gate.complete(Unit)
        val res = withTimeout(5000) { done.await() }
        assertEquals(1, res!!.done)
        assertFalse(FileOpTracker.running)
        assertNull(FileOpTracker.progress)
        assertEquals(1, FileOpTracker.lastResult!!.done)
    }

    @Test
    fun trackerAbbruchLiefertNullUndGibtFrei() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val done = CompletableDeferred<OpResult?>()
        assertTrue(FileOpTracker.start(scope, "Löschen", {
            started.complete(Unit)
            awaitCancellation()
        }, onDone = { done.complete(it) }))
        withTimeout(5000) { started.await() }
        FileOpTracker.cancel()
        assertNull(withTimeout(5000) { done.await() })
        assertFalse(FileOpTracker.running)
        // danach ist eine neue Operation möglich
        val again = CompletableDeferred<OpResult?>()
        assertTrue(FileOpTracker.start(scope, "neu", { OpResult(0, 0, emptyList(), emptyList()) }, onDone = { again.complete(it) }))
        withTimeout(5000) { again.await() }
    }

    @Test
    fun trackerFangtAusnahmenAlsFehler() = runBlocking<Unit> {
        val scope = CoroutineScope(Dispatchers.Default)
        val done = CompletableDeferred<OpResult?>()
        FileOpTracker.start(scope, "x", { throw IllegalStateException("kaputt") }, onDone = { done.complete(it) })
        val r = withTimeout(5000) { done.await() }
        assertEquals(listOf("kaputt"), r!!.errors)
        assertFalse(FileOpTracker.running)
    }
}
