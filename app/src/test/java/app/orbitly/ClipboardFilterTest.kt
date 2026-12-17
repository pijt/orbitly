package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardFilterTest {

    @Test
    fun begriffeSindKleingeschriebenUndGetrennt() {
        assertEquals(listOf("hallo", "welt"), ClipboardSearch.terms("  Hallo   WELT "))
        assertTrue(ClipboardSearch.terms("   ").isEmpty())
    }

    @Test
    fun alleBegriffeMuessenVorkommenAuchMitUmlauten() {
        val t = ClipboardSearch.terms("ÄPFEL birnen")
        assertTrue(ClipboardSearch.matches("Äpfel und Birnen", t))
        assertTrue(ClipboardSearch.matches("birnen, äpfel", t))
        assertFalse(ClipboardSearch.matches("nur Äpfel", t))
        assertTrue(ClipboardSearch.matches("egal", emptyList()))
    }

    @Test
    fun zeitgrenzen() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = 1_700_000_000_000L // 2023-11-14 22:13:20 UTC
        assertEquals(1_699_920_000_000L, ClipboardSearch.since(ClipFilterMode.TODAY, now, utc))
        assertEquals(now - 7 * 86_400_000L, ClipboardSearch.since(ClipFilterMode.WEEK, now, utc))
        assertNull(ClipboardSearch.since(ClipFilterMode.ALL, now, utc))
        assertNull(ClipboardSearch.since(ClipFilterMode.PINNED, now, utc))
    }

    @Test
    fun storeFiltertNachModusUndMehrerenWoertern() {
        ClipboardStore.init(ApplicationProvider.getApplicationContext())
        ClipboardStore.clearAll()
        ClipboardStore.add("zq-flt Rote Äpfel")
        ClipboardStore.add("zq-flt grüne Birnen")
        ClipboardStore.add("zq-flt Äpfel und Birnen")
        val pinned = ClipboardStore.query("zq-flt grüne", 10).single()
        ClipboardStore.setPinned(pinned.id, true)

        assertEquals(2, ClipboardStore.query("zq-flt äpfel", 10, ClipFilterMode.ALL).size)
        assertEquals(listOf("zq-flt Äpfel und Birnen"), ClipboardStore.query("zq-flt ÄPFEL birnen", 10, ClipFilterMode.ALL).map { it.text })
        assertEquals(listOf("zq-flt grüne Birnen"), ClipboardStore.query("zq-flt", 10, ClipFilterMode.PINNED).map { it.text })
        assertEquals(3, ClipboardStore.query("zq-flt", 10, ClipFilterMode.TODAY).size)
        assertEquals(1, ClipboardStore.query("zq-flt", 1, ClipFilterMode.WEEK).size)
        assertEquals(1, ClipboardStore.pinnedCount())
        // Angeheftete stehen oben
        assertEquals("zq-flt grüne Birnen", ClipboardStore.query("zq-flt", 10, ClipFilterMode.ALL).first().text)

        ClipboardStore.setPinned(pinned.id, false)
        ClipboardStore.clearAll()
        assertTrue(ClipboardStore.query("zq-flt", 10, ClipFilterMode.ALL).isEmpty())
    }
}
