package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileHomeLogicTest {
    @Test fun unbekannterModusIstLast() {
        assertEquals(FmStartMode.LAST, FileHomeLogic.parseMode(null))
        assertEquals(FmStartMode.LAST, FileHomeLogic.parseMode("quatsch"))
        assertEquals(FmStartMode.HOME, FileHomeLogic.parseMode("HOME"))
    }

    @Test fun gespeicherteTabsNurNichtBeimStartOrdner() {
        assertTrue(FileHomeLogic.useSavedTabs(FmStartMode.LAST))
        assertTrue(FileHomeLogic.useSavedTabs(FmStartMode.HOME))
        assertFalse(FileHomeLogic.useSavedTabs(FmStartMode.FOLDER))
    }

    @Test fun nurHomeOeffnetStartseite() {
        assertTrue(FileHomeLogic.opensHome(FmStartMode.HOME))
        assertFalse(FileHomeLogic.opensHome(FmStartMode.LAST))
    }

    @Test fun recentRowsBegrenztUndZerlegtPfad() {
        val rows = FileHomeLogic.recentRows(listOf("/a/b/c.txt", "", "/x.txt"), limit = 5)
        assertEquals(listOf(FmHomeRecent("/a/b/c.txt", "c.txt", "/a/b"), FmHomeRecent("/x.txt", "x.txt", "/")), rows)
        assertEquals(2, FileHomeLogic.recentRows(listOf("/a", "/b", "/c"), limit = 2).size)
    }
}
