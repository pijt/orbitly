package app.orbitly

import app.orbitly.UndoHistory.Snap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {
    @Test fun tippenInEinemSchritt() {
        val h = UndoHistory(coalesceMs = 1000)
        h.record(Snap("", 0), 0)
        h.record(Snap("a", 1), 200)
        h.record(Snap("ab", 2), 400)
        assertEquals(Snap("", 0), h.undo(Snap("abc", 3)))
        assertFalse(h.canUndo)
        assertTrue(h.canRedo)
    }

    @Test fun pauseBildetNeuenSchritt() {
        val h = UndoHistory(coalesceMs = 1000)
        h.record(Snap("", 0), 0)
        h.record(Snap("a", 1), 5000)
        assertEquals(Snap("a", 1), h.undo(Snap("ab", 2)))
        assertEquals(Snap("", 0), h.undo(Snap("a", 1)))
        assertNull(h.undo(Snap("", 0)))
    }

    @Test fun wiederholen() {
        val h = UndoHistory()
        h.record(Snap("a", 1), 0)
        val back = h.undo(Snap("ab", 2))!!
        assertEquals("a", back.text)
        assertEquals(Snap("ab", 2), h.redo(back))
        assertFalse(h.canRedo)
        assertTrue(h.canUndo)
    }

    @Test fun neueAenderungLoeschtWiederholen() {
        val h = UndoHistory()
        h.record(Snap("a", 1), 0)
        h.undo(Snap("ab", 2))
        h.record(Snap("a", 1), 10_000)
        assertFalse(h.canRedo)
    }

    @Test fun forceUndGrenzen() {
        val h = UndoHistory(maxEntries = 2, coalesceMs = 1000)
        h.record(Snap("1", 0), 0, force = true)
        h.record(Snap("2", 0), 10, force = true)
        h.record(Snap("3", 0), 20, force = true)
        assertEquals(Snap("3", 0), h.undo(Snap("4", 0)))
        assertEquals(Snap("2", 0), h.undo(Snap("3", 0)))
        assertNull(h.undo(Snap("2", 0)))
    }

    @Test fun zeichenGrenze() {
        val h = UndoHistory(maxChars = 10)
        h.record(Snap("aaaaaaaa", 0), 0, force = true)
        h.record(Snap("bbbbbbbb", 0), 10, force = true)
        assertEquals(Snap("bbbbbbbb", 0), h.undo(Snap("x", 0)))
        assertNull(h.undo(Snap("y", 0)))
    }
}
