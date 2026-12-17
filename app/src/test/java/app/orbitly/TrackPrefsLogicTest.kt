package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackPrefsLogicTest {
    private fun t(gi: Int, lang: String?, codec: String?, ok: Boolean = true) =
        TrackOption("x", 1, gi, 0, false, lang, codec, ok)

    @Test fun encodeDecodeRoundTrip() {
        val s = SavedTrack("de", "AC-3", 2)
        assertEquals(s, TrackPrefsLogic.decode(TrackPrefsLogic.encode(s)))
        val n = SavedTrack(null, null, 0)
        assertEquals(n, TrackPrefsLogic.decode(TrackPrefsLogic.encode(n)))
        assertNull(TrackPrefsLogic.decode("kaputt"))
        assertNull(TrackPrefsLogic.decode(null))
    }

    @Test fun pickPrefersLanguageAndCodecThenOrdinal() {
        val l = listOf(t(0, "en", "AAC"), t(1, "de", "AC-3"), t(2, "de", "AAC"), t(3, "de", "AAC"))
        assertEquals(3, TrackPrefsLogic.pick(l, SavedTrack("de", "AAC", 1))?.groupIndex)
        assertEquals(2, TrackPrefsLogic.pick(l, SavedTrack("de", "AAC", 0))?.groupIndex)
        assertEquals(1, TrackPrefsLogic.pick(l, SavedTrack("de", "DTS", 0))?.groupIndex)
        assertNull(TrackPrefsLogic.pick(l, SavedTrack("fr", "AAC", 0)))
    }

    @Test fun pickSkipsUnsupported() {
        val l = listOf(t(0, "de", "DTS", false), t(1, "de", "AAC"))
        assertEquals(1, TrackPrefsLogic.pick(l, SavedTrack("de", "DTS", 0))?.groupIndex)
    }

    @Test fun describeCountsAmongSame() {
        val l = listOf(t(0, "de", "AAC"), t(1, "de", "AAC"))
        assertEquals(1, TrackPrefsLogic.describe(l, l[1]).ordinal)
    }

    @Test fun touchTrimsOldest() {
        val (o, drop) = TrackPrefsLogic.touch(listOf("a", "b", "c"), "a", 3)
        assertEquals(listOf("b", "c", "a"), o)
        assertEquals(emptyList<String>(), drop)
        val (o2, d2) = TrackPrefsLogic.touch(listOf("a", "b", "c"), "d", 3)
        assertEquals(listOf("b", "c", "d"), o2)
        assertEquals(listOf("a"), d2)
    }
}
