package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Flache Steuerleiste im Querformat: was in die eine Knopfzeile passt und was in „Mehr“ steht. */
class PlayerBarR18Test {
    private val all = PlayerBarItem.entries.toSet()
    private val single = all - PlayerBarItem.PREVIOUS - PlayerBarItem.NEXT - PlayerBarItem.AB_LOOP

    private fun widthOf(items: Set<PlayerBarItem>, scale: Float, min: Float): Float =
        items.sumOf { PlayerBarLogic.itemWidth(it, scale, min).toDouble() }.toFloat()

    @Test fun nurQuerformatIstFlach() {
        assertTrue(PlayerBarLogic.flat(screenWidthDp = 640, screenHeightDp = 320))
        assertFalse(PlayerBarLogic.flat(screenWidthDp = 320, screenHeightDp = 640))
        assertFalse(PlayerBarLogic.flat(screenWidthDp = 600, screenHeightDp = 600))
    }

    @Test fun zeileLaeuftNieUeber() {
        for (scale in listOf(0.85f, 1f, 1.3f, 2f)) for (min in listOf(48f, 56f)) {
            for (width in listOf(0f, 100f, 260f, 330f, 470f, 700f, 1100f)) {
                val shown = PlayerBarLogic.visible(width, all, scale, min)
                assertTrue("$width dp, Schrift $scale", widthOf(shown, scale, min) <= width)
                shown.forEach { assertTrue(PlayerBarLogic.itemWidth(it, scale, min) >= min) }
            }
        }
    }

    @Test fun breiteZeileZeigtAlles() {
        assertEquals(all, PlayerBarLogic.visible(1100f, all, 1f, 48f))
    }

    @Test fun nurAngebotenesErscheint() {
        assertEquals(single, PlayerBarLogic.visible(1100f, single, 1f, 48f))
    }

    @Test fun grosseSchriftAufKleinemGeraetBehaeltDasWichtigste() {
        // 568 dp breit, Schrift 200 %: nach Zurück, Wiedergabe und „Mehr“ bleiben gut 320 dp.
        val shown = PlayerBarLogic.visible(320f, single + PlayerBarItem.PREVIOUS + PlayerBarItem.NEXT, 2f, 48f)
        assertTrue(PlayerBarItem.SEEK_BACK in shown)
        assertFalse(PlayerBarItem.ROTATE in shown)
    }

    @Test fun paareErscheinenNurGemeinsam() {
        var width = 0f
        while (width < 1100f) {
            val shown = PlayerBarLogic.visible(width, all, 1f, 48f)
            assertEquals(PlayerBarItem.SEEK_BACK in shown, PlayerBarItem.SEEK_FORWARD in shown)
            assertEquals(PlayerBarItem.PREVIOUS in shown, PlayerBarItem.NEXT in shown)
            width += 10f
        }
    }

    @Test fun begonneneSchleifeHatVorrang() {
        assertEquals(setOf(PlayerBarItem.AB_LOOP), PlayerBarLogic.visible(70f, all, 1f, 48f))
    }

    @Test fun titelNurBeiGenugPlatz() {
        assertEquals(0f, PlayerBarLogic.titleWidth(80f, emptySet(), 1f, 48f), 0f)
        assertEquals(200f, PlayerBarLogic.titleWidth(200f, emptySet(), 1f, 48f), 0f)
    }

    @Test fun gemerkteListeOhneAusgeblendetes() {
        val items = listOf("a", "x1", "b", "x2", "c")
        val hidden = { s: String -> s.startsWith("x") }
        assertEquals(listOf("a", "b", "c") to 1, FloatingPlayerLogic.visibleList(items, 2, hidden))
        assertEquals("ausgeblendeter Titel: der nächste sichtbare", listOf("a", "b", "c") to 2, FloatingPlayerLogic.visibleList(items, 3, hidden))
        assertEquals(emptyList<String>() to 0, FloatingPlayerLogic.visibleList(listOf("x1"), 0, hidden))
        assertEquals(items to 4, FloatingPlayerLogic.visibleList(items, 99) { false })
    }
}
