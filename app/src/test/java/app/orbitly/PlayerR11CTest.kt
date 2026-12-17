package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerR11CTest {
    private val ch = listOf(PlayerChapter(0, "Intro"), PlayerChapter(60_000, "Teil 1"), PlayerChapter(120_000, "Teil 2"))

    @Test fun strichePositionen() {
        assertEquals(listOf(0.25f, 0.5f), ChapterLogic.tickFractions(ch, 240_000))
    }

    @Test fun striche_ohneDauerOderAusserhalb() {
        assertTrue(ChapterLogic.tickFractions(ch, 0).isEmpty())
        assertTrue(ChapterLogic.tickFractions(ch, 60_000).isEmpty())
        assertTrue(ChapterLogic.tickFractions(emptyList(), 1000).isEmpty())
    }

    @Test fun kapitelTastenLogik() {
        assertEquals(60_000L, ChapterLogic.nextStart(ch, 10))
        assertEquals(null, ChapterLogic.nextStart(ch, 130_000))
        assertEquals(60_000L, ChapterLogic.previousStart(ch, 70_000))
        assertEquals(0L, ChapterLogic.previousStart(ch, 61_000))
    }
}
