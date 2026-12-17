package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserStoreTest {

    @Before
    fun setUp() {
        BrowserStore.init(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun lesezeichenSetzenPruefenEntfernen() {
        val url = "https://zq-bm-1.example"
        assertFalse(BrowserStore.isBookmarked(url))
        BrowserStore.addBookmark("Titel", url)
        assertTrue(BrowserStore.isBookmarked(url))
        BrowserStore.addBookmark("Titel neu", url)
        assertEquals(1, BrowserStore.bookmarks("zq-bm-1").size)
        assertEquals("Titel neu", BrowserStore.bookmarks("zq-bm-1").single().title)
        BrowserStore.removeBookmark(url)
        assertFalse(BrowserStore.isBookmarked(url))
    }

    @Test
    fun leereAdresseIstKeinLesezeichen() {
        assertFalse(BrowserStore.isBookmarked(""))
    }

    @Test
    fun verlaufFasstAufeinanderfolgendeGleicheSeitenZusammen() {
        val one = "https://zq-h-one.example"
        val two = "https://zq-h-two.example"
        BrowserStore.addHistory("A", one)
        BrowserStore.addHistory("A2", one)
        BrowserStore.addHistory("B", two)
        BrowserStore.addHistory("A3", one)
        val entries = BrowserStore.history("zq-h-", 10)
        assertEquals(3, entries.size)
        assertEquals(listOf("A3", "B", "A2"), entries.map { it.title })
    }

    @Test
    fun verlaufEintragLoeschen() {
        BrowserStore.addHistory("X", "https://zq-h-del.example")
        val entry = BrowserStore.history("zq-h-del", 5).single()
        BrowserStore.deleteHistory(entry.id)
        assertTrue(BrowserStore.history("zq-h-del", 5).isEmpty())
    }
}
