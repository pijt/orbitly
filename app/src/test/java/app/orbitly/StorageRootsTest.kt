package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageRootsTest {
    @Test
    fun normalisieren() {
        assertEquals("/a/b", StorageLogic.normalize(" /a//b/ "))
        assertEquals("/", StorageLogic.normalize("/"))
    }

    @Test
    fun stammAusAppOrdner() {
        assertEquals("/storage/1234-ABCD", StorageLogic.rootFromAppDir("/storage/1234-ABCD/Android/data/app.x/files"))
        assertNull(StorageLogic.rootFromAppDir("/data/user/0/app.x"))
    }

    @Test
    fun datentraegerArt() {
        assertEquals(RootKind.INTERN, StorageLogic.classify(true, false, "x"))
        assertEquals(RootKind.USB, StorageLogic.classify(false, true, "USB-Laufwerk"))
        assertEquals(RootKind.SD_KARTE, StorageLogic.classify(false, true, "SD-Karte"))
    }

    @Test
    fun papierkorbUndVolumeZuordnung() {
        val roots = listOf("/storage/emulated/0", "/storage/1234-ABCD")
        assertEquals("/storage/1234-ABCD", StorageLogic.volumeFor("/storage/1234-ABCD/DCIM/a.jpg", roots))
        assertNull(StorageLogic.volumeFor("/data/x", roots))
        val trash = StorageLogic.trashDir("/storage/emulated/0/")
        assertEquals("/storage/emulated/0/.Orbitly-Papierkorb", trash)
        assertTrue(StorageLogic.isInTrash("$trash/a.txt"))
        assertFalse(StorageLogic.isInTrash("/storage/emulated/0/a.txt"))
    }

    @Test
    fun shizukuPfade() {
        assertTrue(StorageLogic.needsShizuku("/storage/emulated/0/Android/data"))
        assertTrue(StorageLogic.needsShizuku("/storage/emulated/0/Android/obb/com.x"))
        assertTrue(StorageLogic.needsShizuku("/sdcard/Android/data/com.x/"))
        assertFalse(StorageLogic.needsShizuku("/storage/emulated/0/Android/media"))
        assertFalse(StorageLogic.needsShizuku("/storage/emulated/0/Download"))
    }

    @Test
    fun schnellzugriffeNurVorhandene() {
        val have = setOf("/storage/emulated/0/Download", "/storage/emulated/0/DCIM")
        val list = StorageLogic.quickAccess("/storage/emulated/0/") { it in have }
        assertEquals(listOf("Downloads", "DCIM"), list.map { it.label })
        assertTrue(list.all { it.kind == RootKind.SCHNELLZUGRIFF })
    }

    @Test
    fun lesezeichen() {
        var l = StorageLogic.addBookmark(emptyList(), "/storage/emulated/0/Foto/")
        assertEquals("Foto", l.single().label)
        assertEquals(1, StorageLogic.addBookmark(l, "/storage/emulated/0/Foto").size)
        l = StorageLogic.addBookmark(l, "/x/y", "Mein Ordner")
        l = StorageLogic.renameBookmark(l, "/x/y", "Neu")
        assertEquals(listOf("Foto", "Neu"), l.map { it.label })
        val back = StorageLogic.parseBookmarks(StorageLogic.serializeBookmarks(l))
        assertEquals(l, back)
        assertEquals(listOf("Foto"), StorageLogic.removeBookmark(back, "/x/y").map { it.label })
        assertTrue(StorageLogic.parseBookmarks(null).isEmpty())
        assertTrue(StorageLogic.parseBookmarks("kaputt").isEmpty())
    }
}
