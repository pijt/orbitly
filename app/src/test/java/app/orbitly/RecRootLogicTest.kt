package app.orbitly

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecRootLogicTest {
    @get:Rule val folder = TemporaryFolder()

    private val content = ByteArray(1_500 * 1024) { (it * 7 + it / 512).toByte() }

    /** Liefert vorbereitete Texte; `dd` läuft wirklich, nur auf einer Testdatei statt auf dem Blockgerät. */
    private inner class FakeRunner(val texts: Map<String, String>, val disk: File?) : RecRootRunner {
        val calls = mutableListOf<String>()
        override fun capture(command: RecRootCommand): Pair<Int, String> {
            calls += command.shellLine()
            return texts[command.shellLine()]?.let { 0 to it } ?: (1 to "Permission denied")
        }

        override fun start(command: RecRootCommand): Process {
            calls += command.shellLine()
            assertEquals("dd", command.args.first())
            val source = disk?.path ?: "/nicht/vorhanden"
            return ProcessBuilder(command.args.map { if (it.startsWith("if=")) "if=$source" else it })
                .redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
        }
    }

    private fun texts(vararg more: Pair<String, String>) = mapOf(
        "id -u" to "0\n",
        "cat /proc/partitions" to "major minor  #blocks  name\n\n 179 0 61071360 mmcblk0\n 179 1 1000 mmcblk0p1\n" +
            " 179 64 1500 mmcblk1\n 179 65 1499 mmcblk1p1\n 8 0 9999 sda\n",
        "ls /sys/block" to "loop0\nmmcblk0\nmmcblk1\nsda\n",
        "cat /proc/1/mounts" to "/dev/block/mmcblk0p1 /data ext4 rw 0 0\n" +
            "/dev/block/vold/public:179,65 /mnt/media_rw/1A2B-3C4D vfat rw 0 0\n",
        "cat /sys/block/mmcblk0/device/type" to "MMC\n",
        "cat /sys/block/mmcblk1/device/type" to "SD\n",
        "cat /sys/block/mmcblk1/size" to "3000\n",
        "cat /sys/block/mmcblk1/queue/logical_block_size" to "512\n",
    ) + more

    private fun image() = folder.newFile().apply { writeBytes(content) }
    private val card = RecRootDisk("mmcblk1", 3000L * 512, 512)

    @Test fun nurKartenlaufwerkeSindErlaubteNamen() {
        assertTrue(RecRootCommand.isDiskName("mmcblk1"))
        val bad = listOf(
            "", "mmcblk", "mmcblk1p1", "mmcblk0boot0", "sda", "dm-0", "../mmcblk1", "mmcblk1/../sda", "mmcblk1;reboot",
            "mmcblk1 of=/dev/block/sda", "mmcblk1\n", "\$(id)", "mmcblk1`id`", "mmcblk123",
        )
        for (name in bad) {
            assertFalse(name, RecRootCommand.isDiskName(name))
            for (build in listOf<() -> Any>(
                { RecRootCommand.stream(name, 0) }, { RecRootCommand.sectors(name, 512, 0, 1) },
                { RecRootCommand.diskType(name) }, { RecRootCommand.diskSize(name) }, { RecRootCommand.sectorSize(name) },
            )) assertTrue(name, runCatching(build).exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { RecRootCommand.sectors("mmcblk1", 512, -1, 1) }.isFailure)
        assertTrue(runCatching { RecRootCommand.stream("mmcblk1", -1) }.isFailure)
    }

    @Test fun befehleSchreibenNieUndEnthaltenKeineShellZeichen() {
        val all = listOf(
            RecRootCommand.userId(), RecRootCommand.partitions(), RecRootCommand.blockDevices(), RecRootCommand.mounts(),
            RecRootCommand.ownMounts(), RecRootCommand.diskType("mmcblk1"), RecRootCommand.diskSize("mmcblk1"),
            RecRootCommand.sectorSize("mmcblk1"), RecRootCommand.stream("mmcblk1", Long.MAX_VALUE),
            RecRootCommand.sectors("mmcblk1", 512, 7, 3),
        )
        for (c in all) {
            assertTrue(c.args.first() in setOf("id", "cat", "ls", "dd"))
            assertTrue(c.args.none { it.startsWith("of=") })
            assertTrue(c.shellLine(), Regex("[A-Za-z0-9_./= -]+").matches(c.shellLine()))
        }
        assertEquals("dd if=/dev/block/mmcblk1 bs=512 skip=7 count=3", all.last().shellLine())
    }

    @Test fun findetKarteUeberKennungUndNieInternenSpeicher() {
        assertEquals(card, RecRootLogic.findCard(FakeRunner(texts(), null), "1a2b-3c4d"))
        assertEquals(card, RecRootLogic.findCard(FakeRunner(texts(), null), null))
        val internal = texts("cat /proc/1/mounts" to "/dev/block/vold/public:179,1 /mnt/media_rw/1A2B-3C4D vfat rw 0 0\n")
        assertNull(RecRootLogic.findCard(FakeRunner(internal, null), "1A2B-3C4D"))
        val onlyInternal = texts("cat /sys/block/mmcblk1/device/type" to "MMC\n")
        assertNull(RecRootLogic.findCard(FakeRunner(onlyInternal, null), null))
    }

    @Test fun ohneRechteZaehltNurDieEinbindungVonAndroid() {
        val partitions = "cat /proc/partitions"
        val mounts = "/dev/block/vold/public:179,65 /mnt/media_rw/1A2B-3C4D vfat rw 0 0\n"
        val limited = mapOf(partitions to texts().getValue(partitions), "cat /proc/mounts" to mounts)
        assertEquals(card, RecRootLogic.findCard(FakeRunner(limited, null), "1A2B-3C4D"))
        assertNull("ohne Kennung nicht raten", RecRootLogic.findCard(FakeRunner(limited, null), null))
    }

    // ---- Shizuku vor su ----

    @Test fun shizukuLiestErfolgreichDannBleibtSuUnberuehrt() {
        val shizuku = FakeRunner(texts("id -u" to "2000\n"), image())
        val su = FakeRunner(texts(), image())
        val access = RecRootLogic.access("1A2B-3C4D", shizuku, su)
        assertTrue(access is RecRootLogic.Access.Open && access.runner === shizuku)
        assertTrue("es wurde wirklich gelesen", shizuku.calls.any { it.startsWith("dd ") })
        assertFalse("die Benutzerkennung entscheidet nicht", "id -u" in shizuku.calls)
        assertTrue(su.calls.isEmpty())
    }

    @Test fun suErstNachGescheitertemShizukuVersuch() {
        val order = mutableListOf<String>()
        class Tracked(val label: String, val inner: RecRootRunner) : RecRootRunner {
            override fun capture(command: RecRootCommand) = inner.capture(command).also { order += label }
            override fun start(command: RecRootCommand) = inner.start(command).also { order += "$label-dd" }
        }
        val access = RecRootLogic.access(
            "1A2B-3C4D", Tracked("shizuku", FakeRunner(texts(), null)), Tracked("su", FakeRunner(texts(), image())),
        )
        assertTrue(access is RecRootLogic.Access.Open)
        assertTrue("shizuku-dd" in order && "su-dd" in order)
        assertTrue(order.lastIndexOf("shizuku-dd") < order.indexOf("su"))
    }

    @Test fun auswegeOhneErfolg() {
        val blocked = FakeRunner(texts(), null)
        assertEquals(RecRootLogic.Access.ShizukuFailed, RecRootLogic.access("1A2B-3C4D", blocked, null))
        assertEquals(RecRootLogic.Access.NoWay, RecRootLogic.access("1A2B-3C4D", null, null))
        val denied = FakeRunner(emptyMap(), null)
        assertEquals(RecRootLogic.Access.RootDenied, RecRootLogic.access("1A2B-3C4D", null, denied))
        assertEquals(listOf("id -u"), denied.calls)
        assertEquals(RecRootLogic.Access.NotReadable, RecRootLogic.access("1A2B-3C4D", null, FakeRunner(texts(), null)))
    }

    @Test fun textNenntBeideAlternativen() {
        for (text in listOf(RecRootTexts.SHIZUKU_FAILED, RecRootTexts.NO_ACCESS)) {
            assertTrue("USB-Kartenleser" in text && "Root" in text && "Shizuku" in text)
        }
    }

    // ---- Lesen ----

    @Test fun fortlaufendesLesenNutztEinenProzess() {
        val runner = FakeRunner(texts(), image())
        val source = RecBufferedSource("Karte", RecRootReader(runner, card))
        val out = ByteArray(content.size)
        var pos = 0
        while (pos < out.size) pos += source.read(pos.toLong(), out, pos, minOf(100_000, out.size - pos))
        assertArrayEquals(content, out)
        assertEquals(1, runner.calls.count { it.startsWith("dd") && "bs=65536" in it })
        val b = ByteArray(3000)
        assertEquals(3000, source.read(70_001, b, 0, 3000)) // Sprung zurück
        assertArrayEquals(content.copyOfRange(70_001, 73_001), b)
        source.close()
    }

    @Test fun zuKurzeKarteIstLesefehlerUndEntnommeneKarteEnde() {
        val short = folder.newFile().apply { writeBytes(content.copyOf(512 * 10)) }
        val reader = RecRootReader(FakeRunner(texts(), short), card)
        val e = runCatching { reader.readAt(512 * 20, ByteArray(512), 0, 512) }.exceptionOrNull()
        assertTrue(e is IOException && e !is RecSourceGoneException)
        val gone = RecRootReader(FakeRunner(texts("cat /proc/partitions" to "179 0 61071360 mmcblk0\n"), null), card)
        assertTrue(runCatching { gone.readAt(0, ByteArray(512), 0, 512) }.exceptionOrNull() is RecSourceGoneException)
    }

    @Test(timeout = 10_000) fun haengenderProzessWirdBeendet() {
        val hanging = object : RecRootRunner {
            override fun capture(command: RecRootCommand) = 1 to ""
            override fun start(command: RecRootCommand): Process = ProcessBuilder("sleep", "60").start()
        }
        val reader = RecRootReader(hanging, card, timeoutMs = 200)
        assertTrue(runCatching { reader.readAt(0, ByteArray(512), 0, 512) }.exceptionOrNull() is IOException)
        reader.close()
    }
}
