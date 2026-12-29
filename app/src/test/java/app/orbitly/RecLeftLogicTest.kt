package app.orbitly

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecLeftLogicTest {
    private val vol = "/storage/emulated/0"

    @Test fun trashedNameGivesOriginalAndExpiry() {
        assertEquals(RecLeftTrashedName("Mein-Bild.jpg", 1_700_000_000_000), RecLeftLogic.parseTrashed(".trashed-1700000000-Mein-Bild.jpg"))
        assertEquals("a.txt", RecLeftLogic.parseTrashed(".TRASHED-1-a.txt")?.original)
    }

    @Test fun otherNamesAreNotTrashed() {
        for (n in listOf("trashed-1-a.jpg", ".trashed-a.jpg", ".trashed-1-", ".trashed-x-a.jpg", ".pending-1-a.jpg", "")) {
            assertNull(n, RecLeftLogic.parseTrashed(n))
        }
    }

    @Test fun absurdExpiryKeepsNameOnly() {
        assertEquals(RecLeftTrashedName("a", null), RecLeftLogic.parseTrashed(".trashed-99999999999999999999999-a"))
        assertEquals(RecLeftTrashedName("a", null), RecLeftLogic.parseTrashed(".trashed-9223372036854775807-a"))
    }

    @Test fun trashFoldersByName() {
        for (n in listOf(".Trash", ".trash", ".Trash-1000", ".Trashes", ".recycle", ".RecycleBin", ".recycle_bin", ".globalTrash", ".trashBin", "\$RECYCLE.BIN", ".Orbitly-Papierkorb")) {
            assertTrue(n, RecLeftLogic.isTrashDir(n))
        }
        for (n in listOf("Trash", "trash", ".trashcan-spiel", "Recycle", ".thumbnails", ".", "", "\$", ".Trash-abc")) assertFalse(n, RecLeftLogic.isTrashDir(n))
        assertEquals(RecLeftDirKind.THUMBNAILS, RecLeftLogic.dirKind(".thumbnails"))
    }

    @Test fun bookkeepingIsIgnored() {
        assertTrue(RecLeftLogic.isTrashBookkeeping("\$IABC123.jpg", "\$RECYCLE.BIN"))
        assertFalse(RecLeftLogic.isTrashBookkeeping("\$IABC123.jpg", ".Trash"))
        assertFalse(RecLeftLogic.isTrashBookkeeping("\$RABC123.jpg", "\$RECYCLE.BIN"))
        assertTrue(RecLeftLogic.isTrashBookkeeping(".a.jpg.trashinfo", ".Orbitly-Papierkorb"))
    }

    private fun windowsInfo(version: Long, path: String, chars: Int = path.length + 1): ByteArray {
        val text = (path + "\u0000").toByteArray(Charsets.UTF_16LE)
        val b = ByteBuffer.allocate(if (version == 1L) 544 else 28 + text.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putLong(version).putLong(123).putLong(0)
        if (version == 2L) b.putInt(chars)
        b.put(text)
        return b.array()
    }

    @Test fun windowsInfoBothVersions() {
        assertEquals("\\DCIM\\Übung.jpg", RecLeftLogic.parseWindowsInfo(windowsInfo(1, "E:\\DCIM\\Übung.jpg")))
        assertEquals("\\DCIM\\Übung.jpg", RecLeftLogic.parseWindowsInfo(windowsInfo(2, "E:\\DCIM\\Übung.jpg")))
    }

    @Test fun brokenWindowsInfoIsRejected() {
        assertNull(RecLeftLogic.parseWindowsInfo(ByteArray(10)))
        assertNull(RecLeftLogic.parseWindowsInfo(windowsInfo(3, "E:\\a")))
        for (c in listOf(-1, 0, 1_000_000, Int.MAX_VALUE)) assertNull(RecLeftLogic.parseWindowsInfo(windowsInfo(2, "E:\\a", c)))
    }

    @Test fun originalFromOrbitlyTrash() {
        val t = "$vol/.Orbitly-Papierkorb"
        val files = mapOf(
            "$t/.a (1).jpg.trashinfo" to TrashInfo.format("$vol/DCIM/a.jpg", 5),
            "$t/.Ordner.trashinfo" to TrashInfo.format("$vol/Alt/Ordner", 5),
        )
        val read = { p: String -> files[p]?.toByteArray() }
        assertEquals(RecLeftOriginal("a.jpg", "$vol/DCIM/a.jpg", "DCIM"), RecLeftLogic.originalOf(vol, t, "$t/a (1).jpg", read))
        assertEquals(RecLeftOriginal("x.txt", "$vol/Alt/Ordner/u/x.txt", "Alt/Ordner/u"), RecLeftLogic.originalOf(vol, t, "$t/Ordner/u/x.txt", read))
        assertNull(RecLeftLogic.originalOf(vol, t, "$t/ohne.txt", read))
    }

    @Test fun originalFromLinuxAndWindowsTrash() {
        val l = "/storage/AB12-CD34/.Trash-1000"
        val w = "/storage/AB12-CD34/\$RECYCLE.BIN"
        val files = mapOf(
            "$l/info/b.jpg.trashinfo" to "[Trash Info]\nPath=Urlaub/%C3%9C%20b.jpg\nDeletionDate=2024-01-01T00:00:00\n".toByteArray(),
            "$w/S-1/\$IAAA.jpg" to windowsInfo(2, "E:\\Fotos\\c.jpg"),
        )
        assertEquals(
            RecLeftOriginal("Ü b.jpg", "/storage/AB12-CD34/Urlaub/Ü b.jpg", "Urlaub"),
            RecLeftLogic.originalOf("/storage/AB12-CD34", l, "$l/files/b.jpg", files::get),
        )
        assertEquals(
            RecLeftOriginal("c.jpg", "/storage/AB12-CD34/Fotos/c.jpg", "Fotos"),
            RecLeftLogic.originalOf("/storage/AB12-CD34", w, "$w/S-1/\$RAAA.jpg", files::get),
        )
    }

    @Test fun foreignPathsAreCleaned() {
        assertEquals(listOf("etc", "x.txt"), RecLeftLogic.safeParts("../../etc/./x\u0000.txt"))
        assertEquals("b", RecLeftLogic.safeName("a\\..\\b"))
        assertNull(RecLeftLogic.safeName("../.."))
    }

    @Test fun thumbKeyDependsOnFolderAndName() {
        assertEquals(RecLeftThumbKey.MediaId(42), RecLeftLogic.thumbKey(vol, "$vol/Pictures/.thumbnails/42.jpg"))
        assertEquals(RecLeftThumbKey.MediaId(42), RecLeftLogic.thumbKey(vol, "$vol/DCIM/.thumbnails/42.jpg"))
        assertEquals(RecLeftThumbKey.Unknown, RecLeftLogic.thumbKey(vol, "$vol/DCIM/.thumbnails/1400000000000.jpg"))
        assertEquals(RecLeftThumbKey.Unknown, RecLeftLogic.thumbKey(vol, "$vol/App/.thumbnails/42.jpg"))
        assertEquals(RecLeftThumbKey.Unknown, RecLeftLogic.thumbKey(vol, "$vol/App/.thumbnails/0123456789abcdef0123456789abcdef.png"))
        assertEquals(RecLeftThumbKey.FileName("Bild.jpg"), RecLeftLogic.thumbKey(vol, "$vol/App/.thumbnails/Bild.jpg"))
        assertEquals(listOf("Film.mp4.jpg", "Film.mp4"), RecLeftLogic.originalNames("Film.mp4.jpg"))
        assertEquals(listOf("Bild.jpg"), RecLeftLogic.originalNames("Bild.jpg"))
    }

    @Test fun hiddenDeepChecksParentsToo() {
        val hidden = { p: String -> HideRulesLogic.matchesPath(p, emptyList(), listOf("geheim")) }
        assertTrue(RecLeftLogic.hiddenDeep("$vol/Geheim/a/b.jpg", vol, hidden))
        assertFalse(RecLeftLogic.hiddenDeep("$vol/offen/a/b.jpg", vol, hidden))
        assertTrue(RecLeftLogic.hiddenDeep("/x/geheim/b.jpg", vol, hidden))
    }

    @Test fun notesAndKinds() {
        assertTrue(RecLeftLogic.systemTrashNote(1_700_000_000_000, 0).contains("2023"))
        assertTrue(RecLeftLogic.systemTrashNote(1, 2).contains("abgelaufen"))
        assertTrue(RecLeftLogic.thumbNote(video = false, verified = true).startsWith("Nur eine kleine Vorschau"))
        assertEquals("jpg", RecLeftLogic.extensionOf("A.JPG"))
        assertEquals("", RecLeftLogic.extensionOf(".nomedia"))
        assertEquals(RecKind.IMAGE, RecLeftLogic.kindOf("jpg"))
        assertEquals("pdf", RecLeftLogic.sniff("%PDF-1.7".toByteArray()))
        assertEquals("", RecLeftLogic.sniff(ByteArray(0)))
    }
}
