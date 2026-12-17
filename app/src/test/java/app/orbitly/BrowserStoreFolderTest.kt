package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserStoreFolderTest {

    @Before
    fun setUp() {
        BrowserStore.init(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun ordnerUmbenennenUndVorschlaege() {
        val url = "https://zq-fo-1.example"
        BrowserStore.addBookmarkIn("Alt", url, "Zq-Ordner")
        val e = BrowserStore.bookmarks("zq-fo-1").single()
        assertEquals("Zq-Ordner", e.folder)
        assertTrue(BrowserStore.bookmarkFolders().contains("Zq-Ordner"))
        BrowserStore.renameBookmark(e.id, "Neu")
        assertEquals("Neu", BrowserStore.bookmarks("zq-fo-1").single().title)
        BrowserStore.setBookmarkFolder(e.id, "")
        assertEquals("", BrowserStore.bookmarks("zq-fo-1").single().folder)
        BrowserStore.addHistory("Verlauf", url)
        assertEquals(1, BrowserStore.suggestions("zq-fo-1").size)
        BrowserStore.removeBookmark(url)
    }

    @Test
    fun htmlImportUeberspringtVorhandene() {
        val html = BookmarkHtml.build(listOf(Triple("A", "https://zq-fo-imp.example", "F")))
        assertEquals(1, BrowserStore.importBookmarksHtml(html))
        assertEquals(0, BrowserStore.importBookmarksHtml(html))
        assertTrue(BrowserStore.exportBookmarksHtml().contains("zq-fo-imp.example"))
        BrowserStore.removeBookmark("https://zq-fo-imp.example")
    }
}
