package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsLogicTest {
    @Test fun playlistDuration() {
        assertEquals("", PlayerHudLogic.playlistDurationLabel(null))
        assertEquals("", PlayerHudLogic.playlistDurationLabel(0))
        assertEquals("", PlayerHudLogic.playlistDurationLabel(Long.MIN_VALUE + 1))
        assertEquals("01:05", PlayerHudLogic.playlistDurationLabel(65_000))
    }

    @Test fun removeOnlyWithRemainder() {
        assertFalse(PlayerHudLogic.canRemoveFromPlaylist(1))
        assertTrue(PlayerHudLogic.canRemoveFromPlaylist(2))
    }

    @Test fun bubbleAndState() {
        assertEquals("+00:10 (01:10)", PlayerHudLogic.seekBubble(60_000, 70_000))
        assertEquals("-00:05 (00:55)", PlayerHudLogic.seekBubble(60_000, 55_000))
        assertEquals("01:00 von 10:00", PlayerHudLogic.seekStateDescription(60_000, 600_000))
        assertEquals("01:00", PlayerHudLogic.seekStateDescription(60_000, 0))
    }

    @Test fun decoderTexts() {
        DecoderMode.entries.forEach {
            assertTrue(PlayerHudLogic.decoderLabel(it).isNotBlank())
            assertTrue(PlayerHudLogic.decoderHint(it).isNotBlank())
        }
        assertTrue(PlayerHudLogic.decoderHint(DecoderMode.SW).contains("DTS"))
    }
}
