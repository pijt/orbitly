package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Test

class BackLogicTest {
    private fun n(
        cv: Boolean = false, link: Boolean = false, sheet: Int = 0, panel: Boolean = false,
        find: Boolean = false, back: Boolean = false, tabs: Int = 1,
    ) = BackLogic.next(cv, link, sheet, panel, find, back, tabs)

    @Test fun reihenfolge() {
        assertEquals(BackStep.CUSTOM_VIEW, n(cv = true, link = true, sheet = 1, panel = true, find = true, back = true, tabs = 3))
        assertEquals(BackStep.LINK_MENU, n(link = true, sheet = 1))
        assertEquals(BackStep.SHEET, n(sheet = 2, panel = true))
        assertEquals(BackStep.PANEL, n(panel = true, find = true))
        assertEquals(BackStep.FIND, n(find = true, back = true))
        assertEquals(BackStep.WEB_BACK, n(back = true, tabs = 2))
        assertEquals(BackStep.CLOSE_TAB, n(tabs = 2))
        assertEquals(BackStep.NONE, n())
    }
}
