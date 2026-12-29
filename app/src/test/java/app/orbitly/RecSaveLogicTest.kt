package app.orbitly

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecSaveLogicTest {
    private fun found(
        id: String,
        start: Long = 0,
        size: Long = 100,
        ext: String = "jpg",
        origin: RecOrigin = RecOrigin.CARVED,
        quality: RecQuality = RecQuality.GOOD,
        name: String? = null,
    ) = RecFound(id, name, ext, RecKind.IMAGE, size, origin, quality, RecLocation.Extents(listOf(RecExtent(start, size))))

    private fun entry(id: String, start: Long, size: Long = 100, quality: RecQuality = RecQuality.GOOD, ext: String = "jpg") =
        found(id, start, size, ext, RecOrigin.DELETED_ENTRY, quality, "urlaub.$ext")

    @Test fun namenVerlierenPfadeUndSteuerzeichen() {
        assertEquals("_.._etc_passwd.txt", RecNames.safe("/../etc/passwd.txt", "txt", "x"))
        assertEquals("a_b_c.jpg", RecNames.safe("a\\b:c.jpg", "jpg", "x"))
        assertEquals("a_b.jpg", RecNames.safe("a\u0000b.jpg", "jpg", "x"))
        // Umkehrzeichen könnte „exe“ als „jpg“ tarnen
        assertEquals("foto_gpj.exe", RecNames.safe("foto\u202Egpj.exe", "exe", "x"))
        assertEquals("nomedia.txt", RecNames.safe(".nomedia", "txt", "x"))
    }

    @Test fun unbrauchbareNamenBekommenErsatz() {
        for (raw in listOf(null, "", "  ", ".", "..", "...", "///")) {
            assertEquals("Ersatz.jpg", RecNames.safe(raw, "jpg", "Ersatz"))
        }
        assertEquals("Bild_00012.jpg", RecNames.of(RecEntry(12, found("a"))))
        assertEquals("Ersatz", RecNames.safe(null, "../", "Ersatz"))
    }

    @Test fun langeNamenBleibenInByteGrenzeUndBehaltenEndung() {
        val n = RecNames.safe("ä".repeat(400) + ".jpeg", "jpeg", "x")
        assertTrue(n.toByteArray().size <= RecNames.MAX_BYTES)
        assertTrue(n.endsWith("ä.jpeg"))
        val emoji = RecNames.safe("\uD83D\uDE00".repeat(100) + "\uD83D", "png", "x")
        assertTrue(emoji.toByteArray().size <= RecNames.MAX_BYTES)
        assertFalse("halbes Zeichen", '?' in String(emoji.toByteArray()))
    }

    @Test fun ordnerNameOhneDoppelpunkt() {
        assertTrue(Regex("\\d{4}-\\d\\d-\\d\\d \\d\\d-\\d\\d").matches(RecNames.folder(1_700_000_000_000)))
    }

    @Test fun gleicheDateiAusBeidenSuchenErscheintEinmalMitNamen() {
        val c = RecCollector()
        c.add(0, entry("e", 4096, quality = RecQuality.UNKNOWN))
        c.add(1, found("c", 4096))
        val only = c.snapshot().single()
        assertEquals("urlaub.jpg", only.found.name)
        assertEquals("am Inhalt bestätigt", RecQuality.GOOD, only.found.quality)
    }

    @Test fun reihenfolgeIstEgalUndSchluesselBleibt() {
        val c = RecCollector()
        c.add(0, found("c", 4096))
        val key = c.snapshot().single().key
        c.add(1, entry("e", 4096))
        val only = c.snapshot().single()
        assertEquals(key, only.key)
        assertEquals(RecOrigin.DELETED_ENTRY, only.found.origin)
    }

    @Test fun ueberschriebenerEintragVerdecktDenEchtenInhaltNicht() {
        val otherType = RecCollector()
        otherType.add(0, entry("e", 4096, ext = "txt"))
        otherType.add(1, found("c", 4096))
        assertEquals(2, otherType.size)
        val otherSize = RecCollector()
        otherSize.add(0, entry("e", 4096, size = 100, quality = RecQuality.PARTIAL))
        otherSize.add(1, found("c", 4096, size = 5000))
        assertEquals(2, otherSize.size)
    }

    @Test fun verwandteEndungenGeltenAlsGleich() {
        val c = RecCollector()
        c.add(0, entry("e", 0, ext = "docx"))
        c.add(1, found("c", 0, ext = "zip"))
        assertEquals(1, c.size)
    }

    @Test fun gleicheKennungAusZweiSchrittenGibtVerschiedeneSchluessel() {
        val c = RecCollector()
        assertTrue(c.add(0, entry("1", 0)))
        assertTrue(c.add(1, entry("1", 512)))
        assertFalse("Wiederholung", c.add(1, entry("1", 512)))
        assertEquals(2, c.snapshot().map { it.key }.toSet().size)
    }

    @Test fun listeHatEineObergrenze() {
        val c = RecCollector(limit = 3)
        repeat(10) { c.add(0, found("$it", it * 512L)) }
        assertEquals(3, c.size)
        assertTrue(c.isFull)
    }

    @Test fun filterNachArtUndEinschaetzung() {
        val list = listOf(
            RecEntry(1, found("a")),
            RecEntry(2, found("b", quality = RecQuality.PARTIAL)),
            RecEntry(3, found("c").copy(kind = RecKind.VIDEO)),
        )
        assertEquals(3, RecFilter().apply(list).size)
        assertEquals(listOf(1L), RecFilter(setOf(RecKind.IMAGE), setOf(RecQuality.GOOD)).apply(list).map { it.key })
    }

    @Test fun resteUnbekannterHerkunftBleibenBeiPrivatenRegelnWeg() {
        fun left(folder: String?, location: RecLocation) =
            RecFound("x", "a.jpg", "jpg", RecKind.IMAGE, 1, RecOrigin.LEFTOVER, RecQuality.GOOD, location, folder)
        val unknown = listOf(
            left(null, RecLocation.FilePath("/s/DCIM/.thumbnails/17.jpg")),
            left(null, RecLocation.ShellPath("/s/Android/data/x/.trash/a.jpg")),
            left(" ", RecLocation.ContentUri("content://media/1")),
        )
        val known = listOf(
            left("DCIM/Urlaub", RecLocation.FilePath("/s/.trash/a.jpg")),
            left(null, RecLocation.FilePath("/s/.trashed-1700000000-a.jpg")),
        )
        for (u in unknown) {
            assertFalse(RecPrivacy.mayShow(u, hasRules = true, privateActive = false))
            assertTrue(RecPrivacy.mayShow(u, hasRules = true, privateActive = true))
            assertTrue(RecPrivacy.mayShow(u, hasRules = false, privateActive = false))
        }
        for (k in known) assertTrue(RecPrivacy.mayShow(k, hasRules = true, privateActive = false))
    }

    @Test fun platzMitReserveUndOhneUeberlauf() {
        assertEquals(8192L, RecSpace.needed(listOf(1, 4096, -5)))
        assertEquals(Long.MAX_VALUE, RecSpace.needed(listOf(Long.MAX_VALUE, Long.MAX_VALUE)))
        assertEquals(0L, RecSpace.missing(1000, RecSpace.RESERVE + 1000))
        assertEquals(1L, RecSpace.missing(1001, RecSpace.RESERVE + 1000))
        assertEquals(1000L, RecSpace.missing(1000, 10))
    }

    @Test fun zielAufDerQuelleWirdErkannt() {
        val usb = RecSourceInfo("usb:1", "Stick", RecSourceType.USB_STORAGE, 1)
        assertEquals(RecTargetVerdict.SAME_SOURCE, RecTargetCheck.check(usb, "usb:1"))
        assertEquals(RecTargetVerdict.OK, RecTargetCheck.check(usb, "internal"))
        assertEquals(RecTargetVerdict.UNKNOWN, RecTargetCheck.check(usb, null))
        assertEquals(RecTargetVerdict.OK, RecTargetCheck.check(usb.copy(type = RecSourceType.IMAGE_FILE), null))
        assertEquals(RecTargetVerdict.OK, RecTargetCheck.check(null, null))
    }
}
