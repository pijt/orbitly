package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNavLogicTest {
    @Test fun historyBackForward() {
        var h = FileNavHistory.start("/a")
        assertFalse(h.canBack)
        h = h.visit("/a/b").visit("/a/b/c")
        assertEquals("/a/b/c", h.current)
        assertEquals("/a/b", h.backTarget)
        h = h.back()
        assertEquals("/a/b", h.current)
        assertTrue(h.canForward)
        assertEquals("/a/b/c", h.forwardTarget)
        h = h.forward()
        assertEquals("/a/b/c", h.current)
        assertFalse(h.canForward)
    }

    @Test fun visitAfterBackDropsForward() {
        val h = FileNavHistory.start("/a").visit("/b").visit("/c").back().back().visit("/d")
        assertEquals(listOf("/a", "/d"), h.entries)
        assertFalse(h.canForward)
    }

    @Test fun visitSamePathKeepsHistory() {
        val h = FileNavHistory.start("/a").visit("/b")
        assertEquals(h, h.visit("/b"))
        assertEquals(h, h.visit("/b/"))
    }

    @Test fun backAtStartAndForwardAtEndDoNothing() {
        val h = FileNavHistory.start("/a")
        assertEquals(h, h.back())
        assertEquals(h, h.forward())
    }

    @Test fun historyIsLimited() {
        var h = FileNavHistory.start("/0")
        for (i in 1..80) h = h.visit("/$i")
        assertEquals(FileNavHistory.MAX, h.entries.size)
        assertEquals("/80", h.current)
        assertEquals("/31", h.entries.first())
    }

    @Test fun overviewSentinelWorks() {
        val h = FileNavHistory.start("/storage/emulated/0").visit("")
        assertEquals("", h.current)
        assertEquals("/storage/emulated/0", h.backTarget)
    }

    @Test fun scrollMemorySavesAndRestores() {
        val m = FileNavScrollMemory()
        m.save("/a/b/", 12, 30)
        assertEquals(12 to 30, m.get("/a/b"))
        assertNull(m.get("/a"))
        m.save("/a/b", 0, 0)
        assertNull(m.get("/a/b"))
    }

    @Test fun scrollMemoryIsLimited() {
        val m = FileNavScrollMemory(max = 3)
        for (i in 1..5) m.save("/p$i", i, 0)
        assertEquals(3, m.size)
        assertNull(m.get("/p1"))
        assertEquals(5 to 0, m.get("/p5"))
    }

    @Test fun parentOf() {
        assertEquals("/a", FileNavLogic.parent("/a/b"))
        assertEquals("/", FileNavLogic.parent("/a"))
        assertNull(FileNavLogic.parent("/"))
        assertNull(FileNavLogic.parent(""))
        assertNull(FileNavLogic.parent("/a/b", root = "/a/b/"))
    }

    @Test fun resolveTypedPaths() {
        val cur = "/storage/emulated/0/DCIM"
        assertEquals("/storage/emulated/0", FileNavLogic.resolveTyped("~", cur))
        assertEquals("/storage/emulated/0/Music", FileNavLogic.resolveTyped("~/Music", cur))
        assertEquals("/storage/emulated/0/DCIM/Camera", FileNavLogic.resolveTyped("Camera", cur))
        assertEquals("/storage/emulated/0", FileNavLogic.resolveTyped("..", cur))
        assertEquals("/storage/emulated/0/Download", FileNavLogic.resolveTyped("/sdcard/Download/", cur))
        assertEquals("/x", FileNavLogic.resolveTyped("x", "/"))
        assertNull(FileNavLogic.resolveTyped("   ", cur))
    }

    @Test fun recentFoldersOrderAndLimit() {
        var l = emptyList<String>()
        l = FileNavLogic.pushRecent(l, "/a")
        l = FileNavLogic.pushRecent(l, "/b/")
        l = FileNavLogic.pushRecent(l, "/a")
        assertEquals(listOf("/a", "/b"), l)
        for (i in 1..20) l = FileNavLogic.pushRecent(l, "/x$i")
        assertEquals(FileNavLogic.RECENT_MAX, l.size)
        assertEquals("/x20", l.first())
        assertEquals(l, FileNavLogic.pushRecent(l, ""))
    }

    @Test fun encodeDecodeRecent() {
        val l = listOf("/a", "/b c")
        assertEquals(l, FileNavLogic.decode(FileNavLogic.encode(l)))
        assertEquals(listOf("/ok"), FileNavLogic.decode(FileNavLogic.encode(listOf("/ok", "/bad\nx"))))
        assertEquals(emptyList<String>(), FileNavLogic.decode(null))
    }

    @Test fun recentJumpsSkipCurrentAndPlaces() {
        val places = listOf(FmPlace("Downloads", "/s/Download"))
        val out = FileNavLogic.recentJumps(listOf("/s/Download", "/s/Pics", "/s/Cur", "/s/Pics/"), "/s/Cur", places)
        assertEquals(listOf(FmPlace("Pics", "/s/Pics")), out)
    }

    @Test fun historiesShiftAfterClose() {
        val m = mapOf(0 to FileNavHistory.start("/0"), 1 to FileNavHistory.start("/1"), 2 to FileNavHistory.start("/2"))
        val r = FileNavLogic.histories(m, 1)
        assertEquals(setOf(0, 1), r.keys)
        assertEquals("/0", r[0]?.current)
        assertEquals("/2", r[1]?.current)
    }

    @Test fun crumbsFromRoot() {
        val c = FileNavLogic.crumbs("/storage/emulated/0", "/storage/emulated/0/DCIM/Camera", "Interner Speicher")
        assertEquals(listOf("Interner Speicher", "DCIM", "Camera"), c.map { it.label })
        assertEquals("/storage/emulated/0/DCIM", c[1].path)
    }
}
