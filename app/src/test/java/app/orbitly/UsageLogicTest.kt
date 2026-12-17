package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLogicTest {
    @Test fun zaehltJeSchluesselUndArtGetrennt() {
        var l = emptyList<UsageEntry>()
        l = UsageLogic.hit(l, "a", "A", "file", 1)
        l = UsageLogic.hit(l, "a", "A", "file", 2)
        l = UsageLogic.hit(l, "a", "A", "folder", 3)
        assertEquals(2, l.size)
        assertEquals(2, l.first { it.kind == "file" }.count)
        assertEquals(1, l.first { it.kind == "folder" }.count)
    }

    @Test fun topNurAbMindestzahlSortiertNachHaeufigkeitDannNeuheit() {
        var l = emptyList<UsageEntry>()
        repeat(3) { l = UsageLogic.hit(l, "x", "X", "file", 10L + it) }
        repeat(3) { l = UsageLogic.hit(l, "y", "Y", "file", 20L + it) }
        repeat(2) { l = UsageLogic.hit(l, "z", "Z", "file", 30L + it) }
        l = UsageLogic.hit(l, "einmal", "E", "file", 99)
        assertEquals(listOf("y", "x", "z"), UsageLogic.top(l, 10).map { it.key })
        assertEquals(listOf("y"), UsageLogic.top(l, 1).map { it.key })
        assertTrue(UsageLogic.top(l, 10, "folder").isEmpty())
    }

    @Test fun leeresLabelBehaeltAltesOderNimmtSchluessel() {
        var l = UsageLogic.hit(emptyList(), "k", "Name", "file", 1)
        l = UsageLogic.hit(l, "k", "", "file", 2)
        assertEquals("Name", l.single().label)
        assertEquals("neu", UsageLogic.hit(emptyList(), "neu", "", "file", 1).single().label)
    }

    @Test fun kodierenUndDekodierenRundlauf() {
        val l = listOf(UsageEntry("content://a b", "Film\tEins", "file", 4, 123L), UsageEntry("/sd/Filme", "Filme", "folder", 2, 5L))
        val back = UsageLogic.decode(UsageLogic.encode(l))
        assertEquals(2, back.size)
        assertEquals("Film Eins", back[0].label)
        assertEquals(4, back[0].count)
        assertTrue(UsageLogic.decode(null).isEmpty())
        assertTrue(UsageLogic.decode("kaputt\nzeile").isEmpty())
    }

    @Test fun listeBleibtBegrenzt() {
        var l = emptyList<UsageEntry>()
        for (i in 0 until UsageLogic.MAX_ENTRIES + 20) l = UsageLogic.hit(l, "k$i", "K$i", "file", i.toLong())
        assertEquals(UsageLogic.MAX_ENTRIES, l.size)
    }
}
