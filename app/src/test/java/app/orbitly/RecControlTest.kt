package app.orbitly

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** Freigabe der Quelle und doppeltes Antippen im Ablauf der Wiederherstellung. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecControlTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val opened = AtomicInteger()
    private val closed = AtomicInteger()
    private val ready = AtomicInteger()
    private val searches = AtomicInteger()
    private val info = RecSourceInfo("test:karte", "Testkarte", RecSourceType.SD_CARD_ROOT, 0L)

    private inner class Source : RecBlockSource {
        init { opened.incrementAndGet() }
        override val name = "Test"
        override val sizeBytes = 4096L
        override val sectorSize = 512
        override fun read(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int = length
        override fun close() { closed.incrementAndGet() }
    }

    private inner class Gateway : RecDeviceGateway() {
        override fun open(context: Context, info: RecSourceInfo): RecOpenResult = RecOpenResult.Opened(Source())
        override fun volumes(source: RecBlockSource): List<RecVolume> {
            ready.incrementAndGet()
            return emptyList()
        }
        override fun contentScanner(kinds: Set<RecKind>) = object : RecScanner {
            override fun scan(source: RecBlockSource, sink: RecSink) {
                searches.incrementAndGet()
                while (!sink.isCancelled) Thread.sleep(5)
            }
        }
    }

    private fun waitUntil(what: () -> Boolean): Boolean {
        val end = System.nanoTime() + 10_000_000_000L
        while (!what() && System.nanoTime() < end) Thread.sleep(2)
        return what()
    }

    @Before fun vorbereiten() {
        RecControl.reset()
        RecControl.gateway = Gateway()
    }

    @After fun aufraeumen() = RecControl.reset()

    /** Abbrechen genau in dem Moment, in dem das Öffnen fertig wird: Der Stick darf nicht belegt bleiben. */
    @Test fun abbrechenBeimOeffnenGibtDieQuelleImmerFrei() {
        val rounds = 20_000
        repeat(rounds) { round ->
            RecControl.open(context, info)
            // Dicht um den Moment herum, in dem die geöffnete Quelle übergeben wird.
            while (ready.get() <= round) Thread.onSpinWait()
            repeat(round % 200) { Thread.onSpinWait() }
            RecControl.showStart()
        }
        assertTrue("offen geblieben: ${opened.get() - closed.get()}", waitUntil { closed.get() == rounds })
    }

    @Test fun doppeltesAntippenStartetNurEineSuche() {
        RecControl.open(context, info)
        assertTrue(waitUntil { RecControl.stage.value is RecStage.Choose })
        val choice = (RecControl.stage.value as RecStage.Choose).opened
        repeat(2) { RecControl.startSearch(context, choice, thorough = true, kinds = RecKind.entries.toSet()) }
        assertTrue(waitUntil { searches.get() > 0 })
        Thread.sleep(300)
        assertEquals(1, searches.get())
        RecControl.showStart()
        assertTrue(waitUntil { closed.get() == opened.get() })
    }
}
