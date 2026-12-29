package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowMenuTest {
    @Test
    fun leer() {
        assertTrue(FlowMenuGeometry.layout(0, 10, 10, 100, 1000, 2000, 30).isEmpty())
    }

    @Test
    fun allePunktenImBildschirm() {
        for (count in 1..8) {
            val pts = FlowMenuGeometry.layout(count, 0, 20, 300, 1080, 2400, 40)
            assertEquals(count, pts.size)
            pts.forEach {
                assertTrue(it.x in 40..1040)
                assertTrue(it.y in 40..2360)
            }
        }
    }

    @Test
    fun faecherZeigtZurMitte() {
        val pts = FlowMenuGeometry.layout(3, 0, 1200, 200, 1000, 2400, 0)
        assertTrue(pts.all { it.x >= 0 })
        assertEquals(3, pts.map { it.x to it.y }.distinct().size)
    }

    @Test
    fun parseUndSerialisieren() {
        val list = listOf(GestureAction.HOME, GestureAction.TEXT_PICKER)
        assertEquals(list, FlowMenuModel.parseActions(FlowMenuModel.serializeActions(list)))
        assertNull(FlowMenuModel.parseActions(null))
        assertEquals(listOf(GestureAction.HOME), FlowMenuModel.parseActions("HOME,XYZ,NONE,HOME"))
    }

    @Test
    fun standardEintraege() {
        val e = FlowMenuModel.entries()
        assertTrue(e.isNotEmpty() && e.size <= FlowMenuModel.MAX_ENTRIES)
        assertEquals(e.size, e.map { it.id }.distinct().size)
    }
}

class FlowMenuEditTest {
    private val A = GestureAction.HOME
    private val B = GestureAction.BACK
    private val C = GestureAction.TEXT_PICKER

    @Test
    fun hinzufuegen() {
        assertEquals(listOf(A, B), FlowMenuModel.add(listOf(A), B))
        assertEquals(listOf(A), FlowMenuModel.add(listOf(A), A))
        assertEquals(listOf(A), FlowMenuModel.add(listOf(A), GestureAction.NONE))
        val full = FlowMenuModel.available(emptyList()).take(FlowMenuModel.MAX_ENTRIES)
        assertEquals(full, FlowMenuModel.add(full, FlowMenuModel.available(full).first()))
    }

    @Test
    fun entfernenUndVerschieben() {
        assertEquals(listOf(A, C), FlowMenuModel.remove(listOf(A, B, C), 1))
        assertEquals(listOf(A, B), FlowMenuModel.remove(listOf(A, B), 5))
        assertEquals(listOf(B, A, C), FlowMenuModel.move(listOf(A, B, C), 1, -1))
        assertEquals(listOf(A, C, B), FlowMenuModel.move(listOf(A, B, C), 1, 1))
        assertEquals(listOf(A, B), FlowMenuModel.move(listOf(A, B), 0, -1))
        assertEquals(listOf(A, B), FlowMenuModel.move(listOf(A, B), 1, 1))
    }

    @Test
    fun verfuegbar() {
        val av = FlowMenuModel.available(listOf(A))
        assertTrue(A !in av && GestureAction.NONE !in av && B in av)
    }

    @Test
    fun layoutModus() {
        assertEquals(FlowLayoutMode.AUTO, FlowLayoutMode.parse(null))
        assertEquals(FlowLayoutMode.CIRCLE, FlowLayoutMode.parse("CIRCLE"))
        val auto = FlowMenuGeometry.layout(4, 500, 1000, 200, 1000, 2000, 0)
        assertEquals(auto, FlowMenuGeometry.layout(4, 500, 1000, 200, 1000, 2000, 0, FlowLayoutMode.FAN))
        assertTrue(auto != FlowMenuGeometry.layout(4, 500, 1000, 200, 1000, 2000, 0, FlowLayoutMode.CIRCLE))
        val circle = FlowMenuGeometry.layout(4, 500, 1000, 200, 1000, 2000, 0, FlowLayoutMode.CIRCLE)
        assertEquals(4, circle.size)
    }

    @Test
    fun kurzbeschriftung() {
        assertEquals("Bild ganz", FlowMenuModel.shortLabel(GestureAction.SCREENSHOT_FULL))
        assertEquals("Bereich", FlowMenuModel.shortLabel(GestureAction.SCREENSHOT_CROP))
        assertEquals("Langes Bild", FlowMenuModel.shortLabel(GestureAction.SCREENSHOT_LONG))
        assertEquals("Übersicht", FlowMenuModel.shortLabel(GestureAction.RECENTS))
    }
}

class FlowMenuR3Test {
    @Test
    fun flowMenuNichtWaehlbar() {
        assertTrue(GestureAction.FLOW_MENU !in FlowMenuModel.available(emptyList()))
        assertEquals(listOf(GestureAction.HOME), FlowMenuModel.add(listOf(GestureAction.HOME), GestureAction.FLOW_MENU))
    }

    @Test
    fun gespeichertesFlowMenuWirdBereinigt() {
        assertEquals(
            listOf(GestureAction.HOME),
            FlowMenuModel.parseActions("FLOW_MENU,HOME"),
        )
        assertEquals(emptyList<GestureAction>(), FlowMenuModel.sanitize(listOf(GestureAction.FLOW_MENU)))
    }

    @Test
    fun beschriftungNieLeer() {
        for (a in GestureAction.entries.filter { it != GestureAction.NONE }) {
            assertTrue(FlowMenuModel.bubbleText(a, true).isNotEmpty())
            assertTrue(FlowMenuModel.bubbleText(a, false).isNotEmpty())
            assertEquals(2, FlowMenuModel.bubbleText(a, false).length)
        }
        assertEquals("Bg", FlowMenuModel.bubbleText(GestureAction.SCREENSHOT_FULL, false))
        assertEquals("Bild ganz", FlowMenuModel.bubbleText(GestureAction.SCREENSHOT_FULL, true))
    }

    @Test
    fun alleNamenUndKuerzelSindEindeutig() {
        // Ohne Rücksicht auf Groß- und Kleinschreibung, sonst wären zwei Kugeln kaum zu unterscheiden.
        for (labels in listOf(true, false)) {
            val doppelt = GestureAction.entries
                .groupBy { FlowMenuModel.bubbleText(it, labels).lowercase() }
                .filterValues { it.size > 1 }
            assertTrue("Beschriftung $labels, doppelt: $doppelt", doppelt.isEmpty())
        }
        assertTrue(GestureAction.entries.all { FlowMenuModel.shortLabel(it).length <= 18 })
    }

    @Test
    fun gespeicherteMenuesBleibenGueltig() {
        val alt = "TEXT_PICKER,SCREENSHOT_FULL,SCREENSHOT_CROP,OPEN_CLIPBOARD,TOGGLE_WINDOW,HOME"
        assertEquals(FlowMenuModel.defaults, FlowMenuModel.parseActions(alt))
        assertEquals(alt, FlowMenuModel.serializeActions(FlowMenuModel.defaults))
    }

    @Test
    fun treffer() {
        val pts = listOf(FlowPoint(100, 100), FlowPoint(300, 100))
        assertEquals(0, FlowMenuGeometry.hitIndex(pts, 80, 110f, 90f))
        assertEquals(1, FlowMenuGeometry.hitIndex(pts, 80, 300f, 139f))
        assertEquals(-1, FlowMenuGeometry.hitIndex(pts, 80, 200f, 100f))
        assertEquals(-1, FlowMenuGeometry.hitIndex(emptyList(), 80, 0f, 0f))
    }
}

class FlowMenuEditorR11Test {
    @Test
    fun hinweiseNichtLeer() {
        assertTrue(FlowMenuModel.editorHints.isNotEmpty() && FlowMenuModel.editorHints.all { it.isNotBlank() })
    }

    @Test
    fun verschiebenErhaeltInhalt() {
        val l = FlowMenuModel.defaults
        val m = FlowMenuModel.move(l, 0, 1)
        assertEquals(l.toSet(), m.toSet())
        assertEquals(l[0], m[1])
        assertEquals(l, FlowMenuModel.move(m, 1, -1))
        assertEquals(l, FlowMenuModel.move(l, 0, -1))
    }
}
