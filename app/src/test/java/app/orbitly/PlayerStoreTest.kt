package app.orbitly

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerStoreTest {
    private val c get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun stabilerSchluessel() {
        assertEquals("s:a.mp4|100|5000", PositionKeys.stable(" a.mp4 ", 100, 5000))
        assertNull(PositionKeys.stable("", 100, 5000))
        assertNull(PositionKeys.stable("a", 0, 5000))
        assertNull(PositionKeys.stable("a", 100, -1))
    }

    @Test fun evictAeltesteZuerst() {
        val t = mapOf("a" to 3L, "b" to 1L, "c" to 2L)
        assertTrue(PositionKeys.evict(t, 3).isEmpty())
        assertEquals(listOf("b"), PositionKeys.evict(t, 2))
        assertEquals(listOf("b", "c"), PositionKeys.evict(t, 1))
    }

    @Test fun rueckfallAufAltenSchluessel() {
        val s = PlayerStore(c)
        s.savePosition("content://x/1", 30_000, 100_000)
        assertEquals(30_000L, s.resumePosition("content://x/1", 100_000, "s:n|1|100000"))
        s.savePosition("content://x/2", 40_000, 100_000, "s:n|1|100000")
        assertEquals(40_000L, s.resumePosition("content://y/other", 100_000, "s:n|1|100000"))
        s.clearPosition("content://x/2", "s:n|1|100000")
        assertEquals(0L, s.resumePosition("content://y/other", 100_000, "s:n|1|100000"))
    }

    @Test fun neuererUriEintragSchlaegtAeltereStabilePosition() {
        val s = PlayerStore(c)
        s.savePosition("content://x/9", 30_000, 100_000, "s:neu|1|100000")
        Thread.sleep(5)
        s.savePosition("content://x/9", 50_000, 100_000) // z. B. vom schwebenden Player, nur unter der Uri
        assertEquals(50_000L, s.resumePosition("content://x/9", 100_000, "s:neu|1|100000"))
    }

    @Test fun obergrenze500() {
        val s = PlayerStore(c)
        for (i in 0 until 510) s.savePosition("k$i", 30_000, 100_000)
        assertEquals(500, s.allPositions().size)
    }
}
