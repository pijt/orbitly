package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class AspectSortTest {
    private fun f(name: String) = FileItem(name = name, path = "/x/$name", isDir = false, size = 1, modified = 0)

    @Test fun aspektWerte() {
        assertEquals(17777L, FmLogic.aspect(1920, 1080))
        assertEquals(10000L, FmLogic.aspect(500, 500))
        assertEquals(5625L, FmLogic.aspect(1080, 1920))
        assertEquals(0L, FmLogic.aspect(100, 0))
    }

    @Test fun sortiertAufsteigendOhneWertAmEnde() {
        val dims = mapOf("quer" to (1920 to 1080), "hoch" to (1080 to 1920), "quadrat" to (500 to 500))
        val metric: (FileItem) -> Long? = { i -> dims[i.name]?.let { FmLogic.aspect(it.first, it.second) } }
        val list = listOf(f("quer"), f("unbekannt"), f("hoch"), f("quadrat"))
        val asc = FmLogic.sort(list, FmSort(FmSortKey.ASPECT, true), metric).map { it.name }
        assertEquals(listOf("hoch", "quadrat", "quer", "unbekannt"), asc)
        val desc = FmLogic.sort(list, FmSort(FmSortKey.ASPECT, false), metric).map { it.name }
        assertEquals(listOf("quer", "quadrat", "hoch", "unbekannt"), desc)
    }

    @Test fun beschriftung() {
        assertEquals("Seitenverhältnis", FmSortKey.ASPECT.label)
    }
}
