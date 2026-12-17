package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionsR13Test {
    @Test fun neueAktionenBrauchenKeineBedienungshilfe() {
        assertFalse(GestureAction.FLOATING_PLAYER.needsAccessibility)
        assertFalse(GestureAction.BURST_SCREENSHOT.needsAccessibility)
    }

    @Test fun neueAktionenImFlowMenuKatalog() {
        val verfuegbar = FlowMenuModel.available(emptyList())
        assertTrue(GestureAction.FLOATING_PLAYER in verfuegbar)
        assertTrue(GestureAction.BURST_SCREENSHOT in verfuegbar)
        assertEquals(listOf(GestureAction.FLOATING_PLAYER), FlowMenuModel.add(emptyList(), GestureAction.FLOATING_PLAYER))
    }

    @Test fun neueAktionenSindEinerGruppeZugeordnet() {
        assertEquals(ActionGroup.CAPTURE, GestureAction.BURST_SCREENSHOT.group)
        assertEquals(ActionGroup.GENERAL, GestureAction.FLOATING_PLAYER.group)
        assertEquals(GestureAction.entries.size, GestureAction.grouped().sumOf { it.second.size })
    }

    @Test fun abHinweise() {
        assertEquals("A gesetzt: 0:10", AbLoopHint.text(after = AbLoop().next(10_000)))
        assertEquals("B gesetzt: 1:05", AbLoopHint.text(after = AbLoop().next(10_000).next(65_000)))
        assertEquals("Schleife aus", AbLoopHint.text(after = AbLoop().next(10_000).next(65_000).next(70_000)))
    }
}
