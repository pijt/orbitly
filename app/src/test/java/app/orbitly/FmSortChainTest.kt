package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FmSortChainTest {
    private fun f(name: String, size: Long = 1, dir: Boolean = false) =
        FileItem(name = name, path = "/x/$name", isDir = dir, size = size, modified = 0)

    private fun names(l: List<FileItem>) = l.map { it.name }

    @Test fun serialisierung() {
        val c = listOf(FmCrit(FmSortKey.SIZE, false), FmCrit(FmSortKey.DURATION, true), FmCrit(FmSortKey.ASPECT, true))
        assertEquals("SIZE:D,DURATION:A,ASPECT:A", FmSortChain.serialize(c))
        assertEquals(c, FmSortChain.parse("SIZE:D,DURATION:A,ASPECT:A"))
    }

    @Test fun parseIgnoriertMuellUndDuplikate() {
        assertEquals(emptyList<FmCrit>(), FmSortChain.parse(null))
        assertEquals(emptyList<FmCrit>(), FmSortChain.parse(""))
        val c = FmSortChain.parse("SIZE:D,GIBTS_NICHT:A,SIZE:A,DURATION,BITRATE:X,BITRATE:A")
        assertEquals(listOf(FmCrit(FmSortKey.SIZE, false), FmCrit(FmSortKey.BITRATE, true)), c)
    }

    @Test fun nurAbZweiGliedernAktiv() {
        assertFalse(FmSortChain.isActive(emptyList()))
        assertFalse(FmSortChain.isActive(listOf(FmCrit(FmSortKey.SIZE))))
        assertTrue(FmSortChain.isActive(listOf(FmCrit(FmSortKey.SIZE), FmCrit(FmSortKey.NAME))))
    }

    @Test fun duplikatverbotUndVerfuegbare() {
        val c = FmSortChain.add(emptyList(), FmSortKey.SIZE)
        assertEquals(c, FmSortChain.add(c, FmSortKey.SIZE, false))
        assertFalse(FmSortKey.SIZE in FmSortChain.available(c))
        assertEquals(FmSortKey.values().size - 1, FmSortChain.available(c).size)
    }

    @Test fun prioritaetAendern() {
        val c = listOf(FmCrit(FmSortKey.SIZE), FmCrit(FmSortKey.DURATION), FmCrit(FmSortKey.ASPECT))
        assertEquals(listOf(FmSortKey.DURATION, FmSortKey.SIZE, FmSortKey.ASPECT), FmSortChain.keys(FmSortChain.move(c, 1, -1)))
        assertEquals(listOf(FmSortKey.SIZE, FmSortKey.ASPECT, FmSortKey.DURATION), FmSortChain.keys(FmSortChain.move(c, 1, 1)))
        assertEquals(c, FmSortChain.move(c, 0, -1))
        assertEquals(c, FmSortChain.move(c, 2, 1))
        assertEquals(listOf(FmSortKey.SIZE, FmSortKey.ASPECT), FmSortChain.keys(FmSortChain.remove(c, 1)))
        assertFalse(FmSortChain.toggle(c, 0)[0].ascending)
    }

    @Test fun anzeigeText() {
        val c = listOf(FmCrit(FmSortKey.SIZE, false), FmCrit(FmSortKey.DURATION), FmCrit(FmSortKey.ASPECT))
        assertEquals("Größe ↓ › Dauer ↑ › Seitenverhältnis ↑", FmSortChain.label(c))
    }

    @Test fun ketteGroesseDannDauerDannName() {
        val dur = mapOf("/x/a" to 5000L, "/x/b" to 3000L, "/x/c" to 3000L)
        val data = FmSortData(meta = { p -> dur[p]?.let { FmMetaVals(durationMs = it) } })
        val list = listOf(f("c", 10), f("a", 10), f("z", 10), f("b", 10), f("g", 20))
        val chain = listOf(FmCrit(FmSortKey.SIZE, false), FmCrit(FmSortKey.DURATION, true))
        // Größe absteigend: g zuerst; dann Dauer aufsteigend (b=c=3000 nach Name, a=5000), ohne Dauer (z) zuletzt
        assertEquals(listOf("g", "b", "c", "a", "z"), names(FmSortChain.sort(list, chain, data)))
    }

    @Test fun ohneWertHintenAuchBeiAbsteigend() {
        val dur = mapOf("/x/a" to 1L, "/x/b" to 2L)
        val data = FmSortData(meta = { p -> dur[p]?.let { FmMetaVals(durationMs = it) } })
        val chain = listOf(FmCrit(FmSortKey.DURATION, false), FmCrit(FmSortKey.NAME))
        assertEquals(listOf("b", "a", "z"), names(FmSortChain.sort(listOf(f("z"), f("a"), f("b")), chain, data)))
    }

    @Test fun ordnerZuerstUndViaFmLogic() {
        val chain = listOf(FmCrit(FmSortKey.SIZE), FmCrit(FmSortKey.NAME, false))
        val r = FmLogic.sort(listOf(f("b", 1), f("ordner", dir = true), f("a", 1)), FmSort(), chain = chain)
        assertEquals(listOf("ordner", "b", "a"), names(r))
        // Kette mit einem Glied: einfache Sortierung
        val one = FmLogic.sort(listOf(f("b"), f("a")), FmSort(FmSortKey.NAME, true), chain = listOf(FmCrit(FmSortKey.SIZE, false)))
        assertEquals(listOf("a", "b"), names(one))
    }

    @Test fun ketteMitAehnlichkeitUndPruefsumme() {
        val data = FmSortData(scores = mapOf("/x/a" to 50, "/x/b" to 90), checksums = mapOf("/x/a" to "h", "/x/b" to "h"))
        val chain = listOf(FmCrit(FmSortKey.CHECKSUM), FmCrit(FmSortKey.SIMILARITY, false))
        assertEquals(listOf("b", "a", "c"), names(FmSortChain.sort(listOf(f("a"), f("c"), f("b")), chain, data)))
    }
}
