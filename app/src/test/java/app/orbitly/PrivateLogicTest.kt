package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateLogicTest {
    @Test fun ordnerUndUnterordnerGeltenAlsDrin() {
        assertTrue(PrivateLogic.inside("/sd/DCIM/Privat", "/sd/DCIM/Privat"))
        assertTrue(PrivateLogic.inside("/sd/DCIM/Privat/a/b.jpg", "/sd/DCIM/Privat/"))
        assertFalse(PrivateLogic.inside("/sd/DCIM/PrivatKopie", "/sd/DCIM/Privat"))
        assertFalse(PrivateLogic.inside("/sd/DCIM", "/sd/DCIM/Privat"))
    }

    @Test fun hinzufuegenOhneDopplungUndEntfernen() {
        var l = PrivateLogic.add(emptyList(), "/sd/B/")
        l = PrivateLogic.add(l, "/sd/A")
        l = PrivateLogic.add(l, "/sd/B")
        assertEquals(listOf("/sd/A", "/sd/B"), l)
        assertEquals(listOf("/sd/A"), PrivateLogic.remove(l, "/sd/B/"))
        assertEquals(l, PrivateLogic.add(l, "/"))
    }

    @Test fun kodierenRundlauf() {
        val l = listOf("/sd/A", "/sd/B C")
        assertEquals(l, PrivateLogic.decode(PrivateLogic.encode(l)))
        assertTrue(PrivateLogic.decode(null).isEmpty())
    }

    @Test fun ordnerauswahlWirdZuPfad() {
        assertEquals("/storage/emulated/0/DCIM/Privat", PrivateLogic.fromTreeDocId("primary:DCIM/Privat", "/storage/emulated/0"))
        assertEquals("/storage/1234-ABCD/Filme", PrivateLogic.fromTreeDocId("1234-ABCD:Filme/", "/storage/emulated/0"))
        assertEquals("/storage/emulated/0", PrivateLogic.fromTreeDocId("primary:", "/storage/emulated/0"))
        assertNull(PrivateLogic.fromTreeDocId("keinDoppelpunkt", "/storage/emulated/0"))
    }

    @Test fun mediaStoreSchluessel() {
        assertEquals("DCIM/Privat/", PrivateLogic.relativeKey("/storage/emulated/0/DCIM/Privat", "/storage/emulated/0"))
        assertNull(PrivateLogic.relativeKey("/storage/emulated/0", "/storage/emulated/0"))
        assertNull(PrivateLogic.relativeKey("/storage/1234-ABCD/Filme", "/storage/emulated/0"))
        assertTrue(PrivateLogic.hiddenByKey("DCIM/Privat/Urlaub/", listOf("DCIM/Privat/")))
        assertFalse(PrivateLogic.hiddenByKey("DCIM/PrivatKopie/", listOf("DCIM/Privat/")))
        assertTrue(PrivateLogic.hiddenByKey("dcim/privat/", listOf("DCIM/Privat/")))
    }

    @Test fun privatModusTrenntSchluessel() {
        PrivateMode.leave()
        assertEquals("recent", PrivateMode.scopedKey("recent"))
        PrivateMode.enter()
        try {
            assertEquals("recent_priv", PrivateMode.scopedKey("recent"))
        } finally {
            PrivateMode.leave()
        }
    }
}
