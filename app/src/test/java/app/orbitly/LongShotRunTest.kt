package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ablauf des langen Screenshots mit gespielter Zeit. Ein Bild ist hier nur eine Zahl. */
class LongShotRunTest {

    private class Fake(
        var pageFrames: Int = 100,
        var scrollAnswer: Boolean? = true,
        var fresh: Boolean = true,
    ) : LongShotPorts<Int> {
        private class Job(val at: Long, val order: Int, val block: () -> Unit)

        private val jobs = mutableListOf<Job>()
        private var order = 0
        var now = 0L
        var barVisible = true
        var alive = true
        var position = 0
        var grabs = 0
        var failGrabAt = -1
        var throwInScroll = false
        var rotateAt = -1
        var onScroll: () -> Unit = {}
        val progress = mutableListOf<Int>()
        val released = mutableListOf<Int>()
        val results = mutableListOf<Pair<List<Int>, LongShotEnd>>()

        fun runAll() {
            var guard = 0
            while (jobs.isNotEmpty()) {
                check(guard++ < 10_000) { "Ablauf endet nicht" }
                val job = jobs.minWith(compareBy({ it.at }, { it.order }))
                jobs.remove(job)
                now = job.at
                job.block()
            }
        }

        override fun post(delayMs: Long, block: () -> Unit) {
            jobs += Job(now + delayMs, order++, block)
        }

        override fun scroll(onDone: (Boolean) -> Unit) {
            if (throwInScroll) error("Bedienungshilfe weg")
            onScroll()
            val answer = scrollAnswer ?: return
            if (position < pageFrames - 1) position++
            post(450) { onDone(answer) }
        }

        override fun hideBar() { barVisible = false }
        override fun showBar(frames: Int) { barVisible = true; progress += frames }
        override fun frameIsFresh() = fresh
        override fun alive() = alive
        override fun grab(): Int? {
            assertFalse("Anzeige darf nicht im Bild sein", barVisible)
            return if (grabs++ == failGrabAt) null else position
        }
        override fun release(frame: Int) { released += frame }
        override fun fits(first: Int, next: Int) = next != rotateAt
        override fun same(last: Int, next: Int) = last == next
        override fun finished(frames: List<Int>, end: LongShotEnd) { results += frames to end }
    }

    private fun run(fake: Fake): Pair<List<Int>, LongShotEnd> {
        LongShotRun(fake).start()
        fake.runAll()
        assertEquals("genau ein Ende", 1, fake.results.size)
        return fake.results.single()
    }

    @Test
    fun endeDerSeite() {
        val fake = Fake(pageFrames = 4)
        assertEquals(listOf(0, 1, 2, 3) to LongShotEnd.PAGE_END, run(fake))
        assertEquals(listOf(1, 2, 3, 4), fake.progress)
        assertEquals("doppeltes Bild freigegeben", listOf(3), fake.released)
    }

    @Test
    fun obergrenzeDerBilder() {
        val (frames, end) = run(Fake())
        assertEquals(LongShotRun.MAX_FRAMES, frames.size)
        assertEquals(LongShotEnd.FRAME_LIMIT, end)
    }

    @Test
    fun stoppNachDreiBildernBehaeltDreiBilder() {
        val fake = Fake()
        val run = LongShotRun(fake)
        fake.onScroll = { if (fake.progress.lastOrNull() == 3) run.stop() }
        run.start()
        fake.runAll()
        assertEquals(listOf(listOf(0, 1, 2) to LongShotEnd.STOPPED), fake.results)
    }

    @Test
    fun stoppWaehrendDerAnkuendigungNimmtNichtsAuf() {
        val fake = Fake()
        val run = LongShotRun(fake)
        run.start()
        run.stop()
        run.stop()
        fake.runAll()
        assertEquals(listOf(emptyList<Int>() to LongShotEnd.STOPPED), fake.results)
        assertEquals(0, fake.grabs)
    }

    @Test
    fun beruehrungBrichtWischenAbStoppGewinnt() {
        val fake = Fake(scrollAnswer = false)
        val run = LongShotRun(fake)
        // Der Finger bricht das Wischen ab, das Loslassen auf „Stopp“ folgt 100 ms später.
        fake.onScroll = { fake.post(550) { run.stop() } }
        run.start()
        fake.runAll()
        assertEquals(listOf(listOf(0) to LongShotEnd.STOPPED), fake.results)
    }

    @Test
    fun jederFehlerEndetGenauEinmal() {
        assertEquals(listOf(0) to LongShotEnd.INTERRUPTED, run(Fake(scrollAnswer = false)))
        assertEquals("keine Antwort", listOf(0) to LongShotEnd.INTERRUPTED, run(Fake(scrollAnswer = null)))
        assertEquals(listOf(0) to LongShotEnd.FAILED, run(Fake().apply { throwInScroll = true }))
        assertEquals(emptyList<Int>() to LongShotEnd.CAPTURE_LOST, run(Fake().apply { failGrabAt = 0 }))
        assertEquals(listOf(0, 1) to LongShotEnd.CAPTURE_LOST, run(Fake().apply { failGrabAt = 2 }))
        assertEquals(listOf(0, 1) to LongShotEnd.ROTATED, run(Fake().apply { rotateAt = 2 }))
        assertEquals(emptyList<Int>() to LongShotEnd.FAILED, run(Fake().apply { alive = false }))
    }

    @Test
    fun ohneNeuesBildWirdKeinsMitAnzeigeGenommen() {
        val fake = Fake(fresh = false)
        assertEquals(emptyList<Int>() to LongShotEnd.CAPTURE_LOST, run(fake))
        assertEquals(0, fake.grabs)
    }

    private fun saved(end: LongShotEnd, frames: Int = 5, unsure: Int = 0, cut: Boolean = false) =
        LongShotText.saved(end, frames, unsure, cut, 16000)

    @Test
    fun meldungenSindEhrlich() {
        assertEquals(1, saved(LongShotEnd.PAGE_END).size)
        assertTrue(saved(LongShotEnd.PAGE_END, frames = 1).last().contains("nichts scrollen"))
        assertTrue(saved(LongShotEnd.STOPPED).first().startsWith("Gestoppt"))
        assertTrue(saved(LongShotEnd.FRAME_LIMIT).last().contains("12 Bildern"))
        assertTrue(saved(LongShotEnd.FRAME_LIMIT, cut = true).last().contains("16000 Pixel"))
        assertTrue(saved(LongShotEnd.PAGE_END, unsure = 1).last().contains("geschätzt"))
        val both = saved(LongShotEnd.FRAME_LIMIT, unsure = 2)
        assertEquals(3, both.size)
        assertTrue(both[1].startsWith("2 Übergänge"))
        assertTrue(LongShotText.nothing(LongShotEnd.STOPPED).contains("nichts gespeichert"))
    }
}
