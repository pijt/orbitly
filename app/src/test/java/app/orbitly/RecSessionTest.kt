package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RecSessionTest {
    private var now = 0L

    private fun found(i: Int, kind: RecKind = RecKind.IMAGE) = RecFound(
        "$i", null, "jpg", kind, 10, RecOrigin.CARVED, RecQuality.GOOD, RecLocation.Extents(listOf(RecExtent(i * 512L, 10))),
    )

    private fun session(source: RecSharedSource? = null, kinds: Set<RecKind> = RecKind.entries.toSet(), limit: Int = 1000) =
        RecSession("Test", null, source, kinds, clock = { now }, limit = limit)

    @Test fun fundeWerdenGebuendeltUndAmEndeVollstaendigGezeigt() {
        val s = session()
        var during = -1
        val phase = s.run(listOf(RecStep("A") { sink ->
            repeat(100) { sink.found(found(it)) }
            during = s.search.value.items.size
            now += RecSession.MIN_GAP_MS
            sink.progress(50, 100)
            assertEquals(100, s.search.value.items.size)
            assertEquals(50, s.search.value.percent)
        }), isCancelled = { false })
        assertEquals("nur die erste Meldung sofort", 1, during)
        assertEquals(RecPhase.DONE, phase)
        assertEquals(100, s.search.value.items.size)
    }

    @Test fun nachAbbruchBleibenFundeNutzbar() {
        val s = session()
        var stop = false
        val phase = s.run(listOf(
            RecStep("A") { it.found(found(1)); it.found(found(2)); stop = true; assertTrue(it.isCancelled) },
            RecStep("B") { it.found(found(3)) },
        ), isCancelled = { stop })
        assertEquals(RecPhase.CANCELLED, phase)
        assertEquals(2, s.search.value.items.size)
        s.toggleAll(s.search.value.items)
        assertEquals(2, s.selectedItems().size)
        s.toggleAll(s.search.value.items)
        assertEquals(0, s.selectedItems().size)
    }

    @Test fun gescheiterterSchrittHaeltDenNaechstenNichtAuf() {
        val s = session()
        val phase = s.run(listOf(
            RecStep("Kaputt") { throw IndexOutOfBoundsException() },
            RecStep("B") { it.found(found(3)) },
        ), isCancelled = { false })
        assertEquals(RecPhase.DONE, phase)
        assertEquals(1, s.search.value.items.size)
        assertTrue(s.search.value.notice!!.contains("Kaputt"))
        val all = session()
        assertEquals(RecPhase.FAILED, all.run(listOf(RecStep("K") { throw IOException() }), isCancelled = { false }))
    }

    @Test fun hinweisDesSchrittsErscheint() {
        val s = session()
        s.run(listOf(RecStep("A", hint = { "Offen geblieben." }) {}), isCancelled = { false })
        assertEquals("Offen geblieben.", s.search.value.notice)
        val quiet = session()
        quiet.run(listOf(RecStep("A") {}), isCancelled = { false })
        assertNull(quiet.search.value.notice)
    }

    @Test fun abgewaehlteArtenErscheinenNichtUndGrenzeHaeltAn() {
        val s = session(kinds = setOf(RecKind.VIDEO))
        s.run(listOf(RecStep("A") { it.found(found(1)); it.found(found(2, RecKind.VIDEO)) }), isCancelled = { false })
        assertEquals(RecKind.VIDEO, s.search.value.items.single().found.kind)
        val full = session(limit = 5)
        assertEquals(RecPhase.LIMIT, full.run(listOf(RecStep("A") { sink ->
            var i = 0
            while (!sink.isCancelled) sink.found(found(i++))
        }), isCancelled = { false }))
        assertEquals(5, full.search.value.items.size)
    }

    @Test fun endeWirdNichtNachtraeglichGeaendert() {
        val s = session()
        s.run(listOf(RecStep("A") {}), isCancelled = { false })
        s.finish(RecPhase.FAILED)
        assertEquals(RecPhase.DONE, s.search.value.phase)
    }

    @Test fun abgezogenerDatentraegerBeendetDieSuche() {
        val raw = RecMemorySource(ByteArray(100 * 512))
        val shared = RecSharedSource(raw, pause = {})
        val s = session(shared)
        var reads = 0
        val phase = s.run(listOf(RecStep("A") { sink ->
            val buf = ByteArray(512)
            shared.read(0, buf, 0, 512)
            raw.unplugged = true
            while (!sink.isCancelled) {
                reads++
                try { shared.read(512, buf, 0, 512) } catch (e: IOException) { sink.unreadable(512, 512) }
            }
        }), isCancelled = { false })
        assertEquals(RecPhase.LOST, phase)
        assertTrue("$reads", reads <= 3)
    }

    /** So verhält sich RecFatScanner: Er endet ohne Ausnahme und meldet nur Unlesbares. */
    @Test fun stillEndenderScannerNachAbziehenGiltNichtAlsFertig() {
        for (reports in listOf(0, 1, 500)) {
            val raw = RecMemorySource(ByteArray(100 * 512))
            val s = session(RecSharedSource(raw, pause = {}))
            var next = false
            val phase = s.run(listOf(
                RecStep("A") { sink ->
                    raw.unplugged = true
                    repeat(reports) { sink.unreadable(it * 512L, 512) }
                    if (reports >= 32) assertTrue("viele Meldungen halten die Suche an", sink.isCancelled)
                },
                RecStep("B") { next = true },
            ), isCancelled = { false })
            assertEquals(RecPhase.LOST, phase)
            assertFalse("kein weiterer Schritt", next)
            assertTrue("nicht vollständig" in RecTexts.phaseHelp(s.search.value)!!)
        }
    }

    @Test fun defekterErsterSektorAlleinIstKeinAbziehen() {
        val shared = RecSharedSource(RecMemorySource(ByteArray(100 * 512), setOf(0L)), pause = {})
        val s = session(shared)
        assertEquals(RecPhase.DONE, s.run(listOf(RecStep("A") { shared.read(5120, ByteArray(512), 0, 512) }), isCancelled = { false }))
    }

    /** Wie RecBufferedSource: Der zuletzt gelesene Block antwortet auch ohne Datenträger, bis anderes geladen wird. */
    @Test fun lesepufferTaeuschtDieKontrolleNicht() {
        val raw = RecMemorySource(ByteArray(100 * 512))
        val cached = object : RecBlockSource by raw {
            var block = -1L
            override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (offset == block) return length
                block = -1
                val n = raw.read(offset, buffer, bufferOffset, length)
                block = offset
                return n
            }
        }
        val shared = RecSharedSource(cached, pause = {})
        shared.read(0, ByteArray(512), 0, 512)
        assertTrue(shared.check())
        raw.unplugged = true
        assertFalse(shared.check())
    }

    @Test fun fortschrittInTausendstelnOhneByteAngaben() {
        val s = session()
        s.run(listOf(RecStep("A") { sink ->
            for (i in 0..5) { sink.progress(i.toLong(), 1000); now += 10_000 }
            val line = RecTexts.progressLine(s.search.value)
            assertTrue(line, "noch 2 h" in line)
            assertFalse(line, "B" in line || "/s" in line)
        }), isCancelled = { false })
    }

    @Test fun hauptordnerWirdBenannt() {
        assertTrue(RecTexts.details(found(1).copy(folder = "/")).endsWith("früher im Hauptordner"))
        assertTrue(RecTexts.details(found(1).copy(folder = "/A")).endsWith("früher in: /A"))
    }

    @Test fun einzelneSchlechteSektorenSindKeinAbziehen() {
        val shared = RecSharedSource(RecMemorySource(ByteArray(200 * 512), (10L..150L).toSet()), pause = {})
        val buf = ByteArray(512)
        shared.read(0, buf, 0, 512)
        for (i in 10L..150L) runCatching { shared.read(i * 512, buf, 0, 512) }
        assertFalse(shared.isLost)
        assertEquals(512, shared.read(160 * 512, buf, 0, 512))
    }

    @Test fun nachDemSchliessenWirdNichtMehrGelesen() {
        val raw = RecMemorySource(ByteArray(512))
        val shared = RecSharedSource(raw, pause = {})
        shared.close()
        assertTrue(raw.closed)
        assertNotNull(runCatching { shared.read(0, ByteArray(1), 0, 1) }.exceptionOrNull())
    }
}
