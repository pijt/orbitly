package app.orbitly

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

class JobTasksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var server: ServerSocket? = null

    @After
    fun stop() {
        server?.close()
    }

    private fun dir(n: String) = File(tmp.root, n).also { it.mkdirs() }
    private fun file(d: File, n: String, t: String) = File(d, n).also { it.writeText(t) }

    private fun ctx(cancelled: () -> Boolean = { false }, seen: MutableList<OpProgress> = ArrayList()) =
        JobContext(1, { seen += it }, cancelled, { System.currentTimeMillis() })

    private suspend fun exec(work: JobWork, c: JobContext = ctx()): JobOutcome = work(c)

    // ---------------------------------------------------------------- Dateioperationen

    @Test
    fun kopierenUndVerschieben() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val x = file(a, "x.txt", "eins"); val y = file(a, "y.txt", "zwei")
        val copy = exec(FileJobs.copyMove(listOf(x.path), b.path, move = false))
        assertEquals("Kopiert: 1", copy.message)
        assertTrue(x.exists() && File(b, "x.txt").readText() == "eins")
        val move = exec(FileJobs.copyMove(listOf(y.path), b.path, move = true))
        assertEquals("Verschoben: 1", move.message)
        assertFalse(y.exists())
        assertEquals("zwei", File(b, "y.txt").readText())
        assertEquals(1, (move.payload as OpResult).undo.size)
    }

    @Test
    fun konfliktImHintergrundWirdStandardmaessigNummeriert() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val x = file(a, "x.txt", "neu"); file(b, "x.txt", "alt")
        exec(FileJobs.copyMove(listOf(x.path), b.path, move = false))
        assertEquals("alt", File(b, "x.txt").readText())
        assertEquals("neu", File(b, "x (2).txt").readText())
    }

    @Test
    fun festeKonfliktEntscheidungUeberspringen() = runBlocking {
        val a = dir("a"); val b = dir("b")
        val x = file(a, "x.txt", "neu"); file(b, "x.txt", "alt")
        val o = exec(FileJobs.copyMove(listOf(x.path), b.path, false, FileJobs.fixedChoice(ConflictChoice.SKIP)))
        assertEquals("alt", File(b, "x.txt").readText())
        assertEquals(1, (o.payload as OpResult).skipped)
    }

    @Test
    fun loeschenUeberPapierkorbMitRueckgaengig() = runBlocking {
        val a = dir("a"); val trash = File(tmp.root, "trash")
        val x = file(a, "x.txt", "daten")
        val o = exec(FileJobs.trash(listOf(x.path), trash.path))
        assertEquals("In den Papierkorb: 1", o.message)
        assertFalse(x.exists())
        assertEquals(1, (o.payload as OpResult).undo.size)
    }

    @Test
    fun endgueltigLoeschenZaehltFehlerUndBrichtAb() {
        val seen = ArrayList<OpProgress>()
        val gone = ArrayList<String>()
        val r = FileJobs.deleteEach(listOf("/a/1", "/a/2", "/a/3"), ctx(seen = seen)) {
            gone += it
            if (it.endsWith("2")) "gesperrt" else null
        }
        assertEquals(2, r.done)
        assertEquals(listOf("2: gesperrt"), r.errors)
        assertEquals(3, gone.size)

        var calls = 0
        try {
            FileJobs.deleteEach(listOf("/a/1", "/a/2"), ctx(cancelled = { calls++ >= 1 })) { null }
            fail("Abbruch erwartet")
        } catch (e: CancellationException) {
            // erwartet: nach dem ersten Eintrag
        }
    }

    @Test
    fun zipErstellenUndEntpacken() = runBlocking {
        val src = dir("src"); file(src, "a.txt", "alpha"); file(File(src, "sub").also { it.mkdirs() }, "b.txt", "beta")
        val zip = File(tmp.root, "out.zip")
        val seen = ArrayList<OpProgress>()
        val made = exec(FileJobs.zip(listOf(src), zip), ctx(seen = seen))
        assertEquals("ZIP erstellt: out.zip", made.message)
        assertEquals(zip.absolutePath, made.payload)
        assertTrue(zip.length() > 0)
        val dest = dir("dest")
        val ex = exec(FileJobs.extract(zip, dest))
        assertEquals("alpha", File(dest, "src/a.txt").readText())
        assertEquals("beta", File(dest, "src/sub/b.txt").readText())
        assertTrue(ex.message.startsWith("Entpackt: out.zip"))
        assertTrue((ex.payload as List<*>).isNotEmpty())
    }

    @Test
    fun teilEntpacken() = runBlocking {
        val src = dir("src"); file(src, "a.txt", "alpha"); file(src, "b.txt", "beta")
        val zip = File(tmp.root, "out.zip")
        exec(FileJobs.zip(listOf(src), zip))
        val dest = dir("dest")
        exec(FileJobs.extract(zip, dest, names = setOf("src/a.txt")))
        assertTrue(File(dest, "src/a.txt").exists())
        assertFalse(File(dest, "src/b.txt").exists())
    }

    @Test
    fun zipAbbruchHinterlaesstKeineDatei() = runBlocking {
        val src = dir("src"); file(src, "a.txt", "alpha")
        val zip = File(tmp.root, "out.zip")
        try {
            exec(FileJobs.zip(listOf(src), zip), ctx(cancelled = { true }))
            fail("Abbruch erwartet")
        } catch (e: CancellationException) {
            // erwartet
        }
        assertFalse(zip.exists())
        assertFalse(File(tmp.root, "out.zip.part").exists())
    }

    @Test
    fun entpackenAbbruchRaeumtAufUndMeldetAbbruch() = runBlocking {
        val src = dir("src"); file(src, "a.txt", "alpha".repeat(1000))
        val zip = File(tmp.root, "out.zip")
        exec(FileJobs.zip(listOf(src), zip))
        val dest = dir("dest")
        try {
            exec(FileJobs.extract(zip, dest), ctx(cancelled = { true }))
            fail("Abbruch erwartet")
        } catch (e: CancellationException) {
            // erwartet
        }
        assertEquals(0, dest.walkTopDown().count { it.isFile })
    }

    @Test
    fun entpackenKaputteDateiGibtDeutschenFehler() = runBlocking {
        val bad = file(tmp.root, "kaputt.zip", "das ist kein zip")
        try {
            exec(FileJobs.extract(bad, dir("dest")))
            fail("Fehler erwartet")
        } catch (e: Exception) {
            assertTrue(e.message.orEmpty().contains("kaputt.zip"))
        }
    }

    // ---------------------------------------------------------------- Prüfsummen, Suchen

    @Test
    fun pruefsummenBekannteWerte() {
        val abc = { "abc".byteInputStream() }
        assertEquals("900150983cd24fb0d6963f7d28e17f72", Checksums.digest(abc(), ChecksumAlgorithm.MD5))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Checksums.digest(abc(), ChecksumAlgorithm.SHA1))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Checksums.digest(abc(), ChecksumAlgorithm.SHA256),
        )
    }

    @Test
    fun pruefsummenJobUeberDateienUndOrdner() = runBlocking {
        val d = dir("d"); file(d, "a.txt", "abc"); file(File(d, "u").also { it.mkdirs() }, "b.txt", "abc")
        val o = exec(AnalysisJobs.checksums(listOf(d.path), ChecksumAlgorithm.SHA256))
        @Suppress("UNCHECKED_CAST")
        val list = o.payload as List<ChecksumEntry>
        assertEquals(2, list.size)
        assertTrue(list.all { it.hex == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad" })
        assertEquals("SHA-256: 2 Dateien berechnet", o.message)
        assertTrue(Checksums.format(list).lines().all { it.startsWith("ba7816bf") && "  " in it })
    }

    @Test
    fun pruefsummenJobAbbruch() = runBlocking {
        val d = dir("d"); file(d, "a.txt", "abc")
        try {
            exec(AnalysisJobs.checksums(listOf(d.path), ChecksumAlgorithm.MD5), ctx(cancelled = { true }))
            fail("Abbruch erwartet")
        } catch (e: CancellationException) {
            // erwartet
        }
    }

    @Test
    fun duplikatsucheMitPruefsumme() = runBlocking {
        val d = dir("d")
        file(d, "a.txt", "gleich"); file(d, "b.txt", "gleich"); file(d, "c.txt", "anders"); file(d, "e.txt", "gleich!")
        val entry = FileItem("d", d.path, true, 0, 0)
        val o = exec(AnalysisJobs.duplicates(listOf(entry), true, DupCriteria(checksum = true)) { error("keine Metadaten nötig") })
        val res = o.payload as DuplicateJobResult
        assertEquals(4, res.fileCount)
        assertEquals(1, res.groups.size)
        assertEquals(listOf("a.txt", "b.txt"), res.groups[0].candidates.map { it.item.name })
        assertEquals("1 Gruppen gefunden (4 Dateien geprüft)", o.message)
    }

    @Test
    fun duplikatsucheLoeschtNichts() = runBlocking {
        val d = dir("d"); file(d, "a.txt", "gleich"); file(d, "b.txt", "gleich")
        exec(AnalysisJobs.duplicates(listOf(FileItem("d", d.path, true, 0, 0)), true, DupCriteria(checksum = true)))
        assertEquals(2, d.listFiles()!!.size)
    }

    @Test
    fun aehnlichkeitssucheVerlangtEinenAehnlichkeitsModus() = runBlocking {
        val o = exec(AnalysisJobs.similar(emptyList(), true, DupMode.EXACT, DupSimilarSettings()))
        assertTrue(o.failed)
    }

    // ---------------------------------------------------------------- Download

    private fun serve(path: String, status: Int, body: ByteArray): String {
        val s = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
        server = s
        Thread {
            try {
                while (!s.isClosed) {
                    val c = s.accept()
                    Thread {
                        try {
                            c.use { sock ->
                                val rd = sock.getInputStream().bufferedReader()
                                while (true) { val l = rd.readLine() ?: break; if (l.isEmpty()) break }
                                val out = sock.getOutputStream()
                                val reason = if (status == 200) "OK" else "Error"
                                val head = "HTTP/1.1 $status $reason\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                out.write(head.toByteArray()); out.write(body); out.flush()
                            }
                        } catch (_: Exception) {}
                    }.start()
                }
            } catch (_: Exception) {}
        }.also { it.isDaemon = true }.start()
        return "http://127.0.0.1:${s.localPort}$path"
    }

    @Test
    fun downloadSchreibtDateiMitFortschritt() = runBlocking {
        val data = ByteArray(300_000) { (it % 251).toByte() }
        val url = serve("/f.bin", 200, data)
        val dest = File(tmp.root, "dl")
        val seen = ArrayList<OpProgress>()
        val o = exec(DownloadJobs.download(DownloadSpec(url, dest, "f.bin")), ctx(seen = seen))
        assertFalse(o.failed)
        val f = File(dest, "f.bin")
        assertTrue(data.contentEquals(f.readBytes()))
        assertEquals(f.absolutePath, o.payload)
        assertTrue(seen.isNotEmpty())
        assertEquals(0, dest.listFiles()!!.count { it.name.endsWith(".part") })
    }

    @Test
    fun downloadNummeriertBeiVorhandenerDatei() = runBlocking {
        val url = serve("/f.bin", 200, "x".toByteArray())
        val dest = dir("dl"); file(dest, "f.bin", "alt")
        exec(DownloadJobs.download(DownloadSpec(url, dest, "f.bin")))
        assertEquals("alt", File(dest, "f.bin").readText())
        assertEquals("x", File(dest, "f (2).bin").readText())
    }

    @Test
    fun downloadServerfehler() = runBlocking {
        val url = serve("/nix", 404, ByteArray(0))
        val dest = File(tmp.root, "dl")
        val o = exec(DownloadJobs.download(DownloadSpec(url, dest, "nix.bin")))
        assertTrue(o.failed)
        assertTrue(o.message.contains("404"))
        assertFalse(File(dest, "nix.bin").exists())
        assertEquals(0, dest.listFiles()?.size ?: 0)
    }

    @Test
    fun downloadAbbruchRaeumtPartDateiAuf() = runBlocking {
        val url = serve("/f.bin", 200, ByteArray(200_000))
        val dest = File(tmp.root, "dl")
        try {
            exec(DownloadJobs.download(DownloadSpec(url, dest, "f.bin")), ctx(cancelled = { true }))
            fail("Abbruch erwartet")
        } catch (e: CancellationException) {
            // erwartet
        }
        assertEquals(0, dest.listFiles()?.size ?: 0)
    }

    @Test
    fun downloadAdressenUndNamenWerdenGeprueft() {
        assertNotNull(DownloadJobs.validate("file:///etc/passwd"))
        assertNotNull(DownloadJobs.validate("ftp://x/y"))
        assertNotNull(DownloadJobs.validate("kein url"))
        assertEquals(null, DownloadJobs.validate("https://example.org/a.zip"))
        assertEquals("passwd", DownloadJobs.safeName("../../etc/passwd"))
        assertEquals("download", DownloadJobs.safeName("..."))
        assertEquals("ab.txt", DownloadJobs.safeName("a:b*.txt"))
        assertEquals("Download: x.zip", DownloadJobs.title(DownloadSpec("https://e/x", File("/tmp"), "x.zip")))
    }

    @Test
    fun downloadNurHttpWirdAngenommen() = runBlocking {
        val o = exec(DownloadJobs.download(DownloadSpec("file:///etc/passwd", File(tmp.root, "dl"), "p")))
        assertTrue(o.failed)
    }

    // ---------------------------------------------------------------- Zusammenspiel mit dem Runner

    @Test
    fun zipUeberDenRunnerEndetFertig() = runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        try {
            val r = JobRunner(scope)
            val src = dir("src"); file(src, "a.txt", "alpha")
            val zip = File(tmp.root, "out.zip")
            val id = r.submit(JobKind.FILE, "ZIP", FileJobs.zip(listOf(src), zip))
            assertEquals(JobState.DONE, r.await(id).state)
            assertTrue(zip.exists())
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }
}
