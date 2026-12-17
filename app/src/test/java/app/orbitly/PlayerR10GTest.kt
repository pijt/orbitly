package app.orbitly

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerR10GTest {
    private val c get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val ch = listOf(PlayerChapter(0, "Intro"), PlayerChapter(60_000, "Teil 1"), PlayerChapter(120_000, ""))

    @Test fun kapitelNormalisieren() {
        val n = ChapterLogic.normalize(listOf(PlayerChapter(5, "b"), PlayerChapter(-1, "x"), PlayerChapter(1, "a"), PlayerChapter(5, "dup")))
        assertEquals(listOf(PlayerChapter(1, "a"), PlayerChapter(5, "b")), n)
    }

    @Test fun kapitelIndexUndSprung() {
        assertEquals(-1, ChapterLogic.currentIndex(emptyList(), 10))
        assertEquals(0, ChapterLogic.currentIndex(ch, 59_999))
        assertEquals(1, ChapterLogic.currentIndex(ch, 60_000))
        assertEquals(60_000L, ChapterLogic.nextStart(ch, 10))
        assertNull(ChapterLogic.nextStart(ch, 130_000))
    }

    @Test fun kapitelVorherigesKurzNachAnfang() {
        assertEquals(60_000L, ChapterLogic.previousStart(ch, 70_000))   // >= 3 s: Anfang des laufenden
        assertEquals(0L, ChapterLogic.previousStart(ch, 61_000))        // < 3 s: das davor
        assertEquals(0L, ChapterLogic.previousStart(ch, 1_000))         // erstes Kapitel: sein Anfang
        assertNull(ChapterLogic.previousStart(listOf(PlayerChapter(10_000, "a")), 5_000))
    }

    @Test fun kapitelBeschriftung() {
        assertEquals("1. Intro (00:00)", ChapterLogic.label(0, ch[0]))
        assertEquals("3. Kapitel 3 (02:00)", ChapterLogic.label(2, ch[2]))
    }

    @Test fun kapitelAusId3() {
        val md = Metadata(ChapterFrame("c1", 2_000, 9_000, -1L, -1L, emptyArray()))
        assertEquals(listOf(PlayerChapter(2_000, "")), ChapterSource.fromMetadata(md))
        assertTrue(ChapterSource.fromMetadata(null).isEmpty())
        assertTrue(ChapterSource.fromMetadata(Metadata()).isEmpty())
    }

    @Test fun schnellEinstellungenDurchschalten() {
        assertEquals(EndBehavior.LOOP_ALL, PlayerHudLogic.cycle(EndBehavior.entries, EndBehavior.NEXT))
        assertEquals(EndBehavior.NEXT, PlayerHudLogic.cycle(EndBehavior.entries, EndBehavior.STOP))
        assertEquals(15, PlayerHudLogic.cycle(PlayerSettingsLogic.SEEK_STEPS_S, 10))
        assertEquals(5, PlayerHudLogic.cycle(PlayerSettingsLogic.SEEK_STEPS_S, 60))
        assertEquals(5, PlayerHudLogic.cycle(PlayerSettingsLogic.SEEK_STEPS_S, 7)) // unbekannt -> erster
    }

    @Test fun schnellEinstellungenSchreibenInDieselbenSchluessel() {
        val st = PlayerStore(c)
        st.resumeEnabled = false
        assertFalse(PlayerSettings.resumeEnabled(c))
        st.backgroundAudio = true
        assertTrue(PlayerSettings.backgroundPlayback(c))
        PlayerSettings.setEndBehavior(c, EndBehavior.STOP)
        assertEquals(EndBehavior.STOP, PlayerCoreConfig.load(c).endBehavior)
        PlayerSettings.setSeekStepSeconds(c, 30)
        assertEquals(30_000L, PlayerSettings.seekStepMs(c))
    }

    @Test fun fortsetzenJeDateiUndAbLoopBleibenIntakt() {
        val st = PlayerStore(c)
        st.savePosition("a", 20_000, 100_000)
        st.savePosition("b", 40_000, 100_000)
        assertEquals(20_000L, st.resumePosition("a", 100_000))
        assertEquals(40_000L, st.resumePosition("b", 100_000))
        val l = AbLoop().next(1_000).next(5_000)
        assertTrue(l.active)
        assertEquals(1_000L, l.seekTarget(5_000))
    }
}
