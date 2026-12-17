package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileManagerStateLogicTest {
    @Test fun tabRoundTrip() {
        val t = FmTab(true, "/sdcard/A b", null)
        assertEquals(t, FileManagerStateLogic.decodeTab(FileManagerStateLogic.encodeTab(t)))
        val n = FmTab(false, "/x", "id1")
        assertEquals(n, FileManagerStateLogic.decodeTab(FileManagerStateLogic.encodeTab(n)))
    }

    @Test fun decodeRejectsGarbage() {
        assertNull(FileManagerStateLogic.decodeTab("abc"))
        assertNull(FileManagerStateLogic.decodeTab("2\t\t/x"))
        assertNull(FileManagerStateLogic.decodeTab("0\t\t"))
    }

    @Test fun restorableDropsNetwork() {
        val l = listOf(FmTab(false, "/a"), FmTab(false, "/", "n"))
        assertEquals(listOf(FmTab(false, "/a")), FileManagerStateLogic.restorable(l))
    }

    @Test fun parentOfPath() {
        val r = "/storage/emulated/0"
        assertEquals("/storage/emulated/0/A", FileManagerStateLogic.parent(r, "/storage/emulated/0/A/B"))
        assertNull(FileManagerStateLogic.parent(r, r))
        assertNull(FileManagerStateLogic.parent(r, "/storage/emulated/0/"))
        assertNull(FileManagerStateLogic.parent("/", "/"))
        assertEquals("/", FileManagerStateLogic.parent("/", "/x"))
    }

    @Test fun currentAfterClose() {
        assertEquals(1, FileManagerStateLogic.currentAfterClose(2, 0, 3))
        assertEquals(1, FileManagerStateLogic.currentAfterClose(2, 2, 3))
        assertEquals(0, FileManagerStateLogic.currentAfterClose(0, 0, 2))
    }

    @Test fun joinRemote() {
        assertEquals("/a/b", FileManagerStateLogic.joinRemote("/a", "b"))
        assertEquals("/b", FileManagerStateLogic.joinRemote("/", "b"))
    }

    @Test fun extractFolderName() {
        assertEquals("a", FileManagerStateLogic.extractFolderName("a.tar.gz"))
        assertEquals("b", FileManagerStateLogic.extractFolderName("b.zip"))
        assertEquals("c", FileManagerStateLogic.extractFolderName("c"))
        assertEquals(".zip", FileManagerStateLogic.extractFolderName(".zip"))
    }

    @Test fun moveBookmark() {
        val l = listOf("/a", "/b", "/c").map { StorageRoot(it, it, RootKind.LESEZEICHEN) }
        assertEquals(listOf("/b", "/a", "/c"), FileManagerStateLogic.moveBookmark(l, "/b", -1).map { it.path })
        assertEquals(l, FileManagerStateLogic.moveBookmark(l, "/a", -1))
        assertEquals(l, FileManagerStateLogic.moveBookmark(l, "/c", 1))
        assertEquals(l, FileManagerStateLogic.moveBookmark(l, "/x", 1))
    }
}
