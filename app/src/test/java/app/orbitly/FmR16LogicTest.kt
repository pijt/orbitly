package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runde 16: Lesezeichen im Kontextmenü, Zustand des Listenbereichs, Reiter-Titel. */
class FmR16LogicTest {
    @Test fun lesezeichenUmschalten() {
        val a = FileManagerStateLogic.toggleBookmark(emptyList(), "/s/Bilder/")
        assertEquals(listOf(StorageRoot("Bilder", "/s/Bilder", RootKind.LESEZEICHEN)), a)
        assertTrue(FileManagerStateLogic.isBookmarked(a, "/s/Bilder"))
        assertFalse(FileManagerStateLogic.isBookmarked(a, "/s/Bilder/2024"))
        assertEquals(emptyList<StorageRoot>(), FileManagerStateLogic.toggleBookmark(a, "/s/Bilder"))
    }

    @Test fun lesezeichenText() {
        assertEquals("Als Lesezeichen speichern", FileManagerStateLogic.bookmarkLabel(false))
        assertEquals("Lesezeichen entfernen", FileManagerStateLogic.bookmarkLabel(true))
    }

    @Test fun listenzustand() {
        assertEquals(FmListState.LOADING, FmLogic.listState(false, true, 0, 0, false))
        assertEquals(FmListState.ERROR, FmLogic.listState(true, true, 0, 0, false))
        assertEquals(FmListState.EMPTY, FmLogic.listState(true, false, 0, 0, false))
        assertEquals(FmListState.ONLY_HIDDEN, FmLogic.listState(true, false, 2, 2, false))
        assertEquals(FmListState.CONTENT, FmLogic.listState(true, false, 2, 2, true))
        assertEquals(FmListState.CONTENT, FmLogic.listState(true, false, 3, 2, false))
    }

    @Test fun versteckteText() {
        assertEquals("1 versteckter Eintrag ausgeblendet", FmLogic.hiddenText(1))
        assertEquals("4 versteckte Einträge ausgeblendet", FmLogic.hiddenText(4))
    }

    @Test fun reiterTitel() {
        val v = listOf(StorageRoot("Interner Speicher", "/storage/emulated/0", RootKind.INTERN))
        assertEquals("Interner Speicher", FmLogic.tabTitle(FmTab(false, "/storage/emulated/0"), v))
        assertEquals("Shizuku: Interner Speicher", FmLogic.tabTitle(FmTab(true, "/storage/emulated/0/"), v))
        assertEquals("Download", FmLogic.tabTitle(FmTab(false, "/storage/emulated/0/Download"), v))
        assertEquals("Netzwerk", FmLogic.tabTitle(FmTab(false, "/", "id"), v))
        assertEquals("Netzwerk: Filme", FmLogic.tabTitle(FmTab(false, "/a/Filme", "id"), v))
        assertEquals("/", FmLogic.tabTitle(FmTab(false, "/"), v))
    }
}
