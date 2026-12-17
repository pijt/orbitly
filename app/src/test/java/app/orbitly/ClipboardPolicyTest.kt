package app.orbitly

import android.os.PersistableBundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.StringReader

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardPolicyTest {

    @Test
    fun sensibelUeberRohSchluessel() {
        val b = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        assertTrue(ClipboardPolicy.isSensitive(b))
        assertFalse(ClipboardPolicy.isSensitive(PersistableBundle()))
        assertFalse(ClipboardPolicy.isSensitive(null))
    }

    @Test
    fun aufbewahrungsGrenze() {
        assertNull(ClipboardPolicy.cutoff(1_000_000_000L, 0))
        assertEquals(1_000_000_000L - 7 * 86_400_000L, ClipboardPolicy.cutoff(1_000_000_000L, 7))
    }

    @Test
    fun paketlisteUndAusnahme() {
        val set = ClipboardPolicy.parsePackages("a.b\n c.d, e.f;; ")
        assertEquals(setOf("a.b", "c.d", "e.f"), set)
        assertTrue(ClipboardPolicy.isExempt("c.d", set))
        assertFalse(ClipboardPolicy.isExempt(null, set))
    }

    @Test
    fun stempelVergleichUeberJahreswechsel() {
        assertTrue(ClipboardLogParser.isNewer("01-01 00:00:01.000", "12-31 23:59:59.000"))
        assertFalse(ClipboardLogParser.isNewer("05-01 10:00:00.000", "05-01 10:00:00.000"))
        assertTrue(ClipboardLogParser.isNewer("05-01 10:00:00.001", "05-01 10:00:00.000"))
        assertTrue(ClipboardLogParser.isNewer("05-01 10:00:00.000", null))
    }

    @Test
    fun stromLiestNurNeueSperrZeilen() {
        val l1 = "05-01 10:00:00.100  1000  500  600 E ClipboardService: Denying clipboard access to com.x.app, application is not in focus"
        val l2 = "05-01 10:00:05.200  1000  500  600 E ClipboardService: Denying clipboard access to com.y.app, application is not in focus"
        val text = "$l1\nunsinn\n$l1\n$l2\n"
        val got = mutableListOf<String>()
        val last = ClipboardLogParser.consume(
            BufferedReader(StringReader(text)),
            since = "05-01 10:00:00.000",
            stopped = { false },
        ) { got.add(it.pkg) }
        assertEquals(listOf("com.x.app", "com.y.app"), got)
        assertEquals("05-01 10:00:05.200", last)
    }

    @Test
    fun anheftenUeberlebtErneutesKopierenUndLoeschenAlles() {
        ClipboardStore.init(ApplicationProvider.getApplicationContext())
        ClipboardStore.add("zq-pin-a")
        ClipboardStore.add("zq-pin-b")
        val a = ClipboardStore.query("zq-pin-a", 5).single()
        ClipboardStore.setPinned(a.id, true)
        ClipboardStore.add("zq-pin-a")
        assertTrue(ClipboardStore.query("zq-pin-a", 5).single().pinned)
        ClipboardStore.clearAll()
        assertEquals(listOf("zq-pin-a"), ClipboardStore.query("zq-pin", 5).map { it.text })
        ClipboardStore.setPinned(ClipboardStore.query("zq-pin-a", 5).single().id, false)
        ClipboardStore.clearAll()
        assertTrue(ClipboardStore.query("zq-pin", 5).isEmpty())
    }
}
