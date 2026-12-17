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
class ClipboardStoreTest {

    @Before
    fun setUp() {
        ClipboardStore.init(ApplicationProvider.getApplicationContext())
    }

    private fun texts(filter: String) = ClipboardStore.query(filter, 50).map { it.text }

    @Test
    fun neuesteEintraegeStehenOben() {
        ClipboardStore.add("zq-order-a")
        ClipboardStore.add("zq-order-b")
        assertEquals(listOf("zq-order-b", "zq-order-a"), texts("zq-order"))
    }

    @Test
    fun gleicherTextStehtNurEinmalUndRutschtNachOben() {
        ClipboardStore.add("zq-dup-a")
        ClipboardStore.add("zq-dup-b")
        ClipboardStore.add("zq-dup-a")
        assertEquals(listOf("zq-dup-a", "zq-dup-b"), texts("zq-dup"))
    }

    @Test
    fun einzelnesLoeschenEntferntNurDiesenEintrag() {
        ClipboardStore.add("zq-del-a")
        ClipboardStore.add("zq-del-b")
        val entry = ClipboardStore.query("zq-del-a", 5).single()
        ClipboardStore.delete(entry.id)
        assertEquals(listOf("zq-del-b"), texts("zq-del"))
    }

    @Test
    fun sonderzeichenInDerSucheSindWoertlich() {
        ClipboardStore.add("zq100% sicher")
        ClipboardStore.add("zq100 sicher")
        assertEquals(listOf("zq100% sicher"), texts("zq100%"))

        ClipboardStore.add("zq_b-x")
        ClipboardStore.add("zqxb-x")
        assertEquals(listOf("zq_b-x"), texts("zq_b"))
    }

    @Test
    fun suchenIstUnabhaengigVonDerPosition() {
        ClipboardStore.add("Anfang zq-mitte Ende")
        assertEquals(listOf("Anfang zq-mitte Ende"), texts("zq-mitte"))
    }

    @Test
    fun aenderungErhoehtDieVersion() {
        val before = ClipboardStore.version
        ClipboardStore.add("zq-version")
        assertTrue(ClipboardStore.version > before)
    }
}
