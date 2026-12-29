package app.orbitly

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecFatVolumesTest {
    private val mb = 1024L * 1024

    @Test
    fun ohneTabelleWirdDasDateisystemErkannt() {
        for ((bits, clusters, name) in listOf(Triple(12, 2000, "FAT12"), Triple(16, 5000, "FAT16"), Triple(32, 70_000, "FAT32"))) {
            val disk = RecFatDisk(64 * mb)
            RecFatBuilder(disk, bits, clusters)
            val volume = RecVolumes.list(disk).single()
            assertEquals(name, volume.fileSystem)
            assertEquals("TESTLABEL", volume.label)
            assertTrue(volume.supported)
            assertEquals(0L, volume.offset)
        }
        val disk = RecFatDisk(8 * mb)
        RecExfatBuilder(disk, 4000)
        assertEquals("exFAT" to "STICK", RecVolumes.list(disk).single().let { it.fileSystem to it.label })
    }

    @Test
    fun mbrMitErweiterterPartition() {
        val disk = RecFatDisk(40 * mb)
        RecFatTables.mbrRow(disk, 0, 0, 0x06, 2048, 8000)
        RecFatTables.mbrRow(disk, 0, 1, 0x0F, 20_000, 40_000)
        RecFatTables.mbrRow(disk, 20_000 * 512L, 0, 0x07, 2048, 12_000)
        RecFatTables.mbrRow(disk, 20_000 * 512L, 1, 0x05, 16_000, 20_000)
        RecFatTables.mbrRow(disk, 36_000 * 512L, 0, 0x83, 2048, 10_000)
        val fat = RecFatBuilder(disk, 16, 5000, base = 2048 * 512L)
        val exfat = RecExfatBuilder(disk, 3000, base = 22_048 * 512L)
        disk.number(38_048 * 512L + 1024 + 0x38, 2, 0xEF53)
        disk.number(38_048 * 512L + 1024 + 0x60, 4, 0x40)
        val a = recFatJpeg(3000, 1)
        val b = recFatJpeg(4000, 2)
        fat.delete(fat.file("eins.jpg", a))
        exfat.delete(exfat.file("zwei.jpg", b))

        val list = RecVolumes.list(disk)
        assertEquals(listOf("FAT16", "exFAT", "ext4"), list.map { it.fileSystem })
        assertEquals(listOf(true, true, false), list.map { it.supported })
        assertEquals(listOf(2048 * 512L, 22_048 * 512L, 38_048 * 512L), list.map { it.offset })
        // Fundstellen zählen ab Anfang der Quelle.
        assertArrayEquals(a, disk.content(recFatScan(disk, list[0]).single()))
        assertArrayEquals(b, disk.content(recFatScan(disk, list[1]).single()))
        assertTrue(recFatScan(disk, list[2]).isEmpty())
    }

    @Test
    fun gptWirdGeprueftUndNotfallsAusDerSicherungGelesen() {
        for (unit in listOf(512, 4096)) {
            val disk = RecFatDisk(32 * mb, unit)
            val sectors = 32 * mb / unit
            val start = mb / unit
            val parts = listOf(Triple("Fotos", start, sectors / 2), Triple("Musik", sectors / 2 + 1, sectors - 100))
            RecFatTables.gpt(disk, unit, parts)
            RecFatTables.gpt(disk, unit, parts, position = sectors - 1, list = sectors - 40)
            disk.put((sectors / 2 + 1) * unit + 3, "NTFS    ".toByteArray())
            RecFatBuilder(disk, 16, 5000, base = mb)
            val expected = listOf("FAT16", "NTFS")
            assertEquals(expected, RecVolumes.list(disk).map { it.fileSystem })
            assertEquals("Musik", RecVolumes.list(disk)[1].label)
            // Kaputter Kopf, dann kaputte Liste: beide Male springt die Sicherung ein.
            disk.number(unit + 40L, 1, 99)
            assertEquals(expected, RecVolumes.list(disk).map { it.fileSystem })
            RecFatTables.gpt(disk, unit, parts)
            disk.number(2L * unit + 5, 1, 99)
            assertEquals(expected, RecVolumes.list(disk).map { it.fileSystem })
            // Auch die Sicherung kaputt: ehrlich "Unbekannt", die ganze Quelle bleibt durchsuchbar.
            disk.number((sectors - 40) * unit + 5, 1, 99)
            val rest = RecVolumes.list(disk).single()
            assertFalse(rest.supported)
            assertEquals(32 * mb, rest.sizeBytes)
        }
    }

    @Test
    fun abbildEines4096erDatentraegersMitGemeldeten512() {
        val disk = RecFatDisk(80 * mb, 512)
        RecFatTables.mbrRow(disk, 0, 0, 0x0C, 256, 12_000)
        val fat = RecFatBuilder(disk, 32, 9000, base = 256 * 4096L, sector = 4096)
        val data = recFatJpeg(9000, 3)
        fat.delete(fat.file("gross.jpg", data))
        val volume = RecVolumes.list(disk).single()
        assertEquals(mb, volume.offset)
        assertArrayEquals(data, disk.content(recFatScan(disk, volume).single()))
    }

    @Test
    fun fremdeDateisystemeUndLeereQuellen() {
        val f2fs = RecFatDisk(mb).also { it.number(1024, 4, 0xF2F52010L) }
        assertEquals("f2fs", RecVolumes.list(f2fs).single().fileSystem)
        assertEquals("Unbekannt", RecVolumes.list(RecFatDisk(mb)).single().fileSystem)
        assertEquals("Unbekannt", RecVolumes.list(RecFatDisk(mb).also { it.dead = true }).single().fileSystem)
        assertEquals("Unbekannt", RecVolumes.list(RecFatDisk(100)).single().fileSystem)
        assertTrue(RecVolumes.list(RecFatDisk(0)).isEmpty())
    }

    @Test(timeout = 20_000)
    fun erweitertePartitionImKreisEndet() {
        val disk = RecFatDisk(4 * mb)
        RecFatTables.mbrRow(disk, 0, 0, 0x05, 100, 5000)
        RecFatTables.mbrRow(disk, 100 * 512L, 0, 0x06, 10, 100)
        RecFatTables.mbrRow(disk, 100 * 512L, 1, 0x05, 200, 100)
        RecFatTables.mbrRow(disk, 300 * 512L, 0, 0x06, 10, 0xFFFFFFFFL)
        RecFatTables.mbrRow(disk, 300 * 512L, 1, 0x05, 200, 100)
        val list = RecVolumes.list(disk)
        assertEquals(2, list.size)
        assertTrue(list.all { it.offset + it.sizeBytes <= disk.sizeBytes })
    }
}
