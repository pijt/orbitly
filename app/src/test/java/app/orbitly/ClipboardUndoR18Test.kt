package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Gelöschten Eintrag der Zwischenablage zurückholen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardUndoR18Test {
    @Before fun setUp() = ClipboardStore.init(ApplicationProvider.getApplicationContext())

    private fun only(text: String) = ClipboardStore.query(text, 5).single()

    @Test fun zurueckMitAnheftungZeitUndNummer() {
        ClipboardStore.add("zr18-pin")
        ClipboardStore.setPinned(only("zr18-pin").id, true)
        val before = only("zr18-pin")
        val deleted = ClipboardStore.delete(before.id)
        assertEquals(before, deleted)
        assertTrue(ClipboardStore.query("zr18-pin", 5).isEmpty())
        ClipboardStore.restore(deleted!!)
        assertEquals(before, only("zr18-pin"))
    }

    @Test fun inzwischenNeuKopiertesBleibtEinmalUndWirdAngeheftet() {
        ClipboardStore.add("zr18-neu")
        ClipboardStore.setPinned(only("zr18-neu").id, true)
        val deleted = ClipboardStore.delete(only("zr18-neu").id)!!
        ClipboardStore.add("zr18-neu")
        val again = only("zr18-neu")
        ClipboardStore.restore(deleted)
        assertEquals(again.copy(pinned = true), only("zr18-neu"))
    }

    @Test fun unbekannterEintragLiefertNichts() = assertNull(ClipboardStore.delete(-1L))
}
