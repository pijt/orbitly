package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaylistHandoffTest {
    @Before fun leeren() = PlaylistHandoff.clear()

    @Test fun schwelleFuerUebergabe() {
        assertFalse(PlaylistHandoff.needsHandoff(0))
        assertFalse(PlaylistHandoff.needsHandoff(PlaylistHandoff.MAX_INLINE))
        assertTrue(PlaylistHandoff.needsHandoff(PlaylistHandoff.MAX_INLINE + 1))
    }

    @Test fun listeUndIndexKommenUnveraendertZurueck() {
        val uris = (0 until 120).map { "content://x/$it.mp4" }
        val t = PlaylistHandoff.put(uris, 57)
        val e = PlaylistHandoff.get(t)!!
        assertEquals(uris, e.uris)
        assertEquals(57, e.index)
    }

    @Test fun mehrfachesLesenBleibtMoeglich() {
        val t = PlaylistHandoff.put(listOf("a", "b"), 1)
        assertEquals(1, PlaylistHandoff.get(t)!!.index)
        assertEquals(1, PlaylistHandoff.get(t)!!.index)
    }

    @Test fun unbekanntesOderFehlendesTokenGibtNull() {
        assertNull(PlaylistHandoff.get(null))
        assertNull(PlaylistHandoff.get("gibt-es-nicht"))
    }

    @Test fun tokenSindEindeutig() {
        assertNotEquals(PlaylistHandoff.put(listOf("a"), 0), PlaylistHandoff.put(listOf("a"), 0))
    }

    @Test fun aelteUebergabenFallenHeraus() {
        val first = PlaylistHandoff.put(listOf("a"), 0)
        val rest = (1..PlaylistHandoff.MAX_ENTRIES).map { PlaylistHandoff.put(listOf("x$it"), 0) }
        assertNull(PlaylistHandoff.get(first))
        rest.forEach { assertTrue(PlaylistHandoff.get(it) != null) }
    }

    @Test fun listeIstEineKopie() {
        val src = mutableListOf("a", "b")
        val t = PlaylistHandoff.put(src, 0)
        src.add("c")
        assertEquals(listOf("a", "b"), PlaylistHandoff.get(t)!!.uris)
    }
}
