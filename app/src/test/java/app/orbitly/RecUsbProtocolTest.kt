package app.orbitly

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RecUsbProtocolTest {

    /** Nachbau eines Datenträgers. Inhalt ist aus der Position berechnet, deshalb gehen auch riesige Größen. */
    private class FakeStick(
        val lastLba: Long = 1999,
        val sector: Int = 512,
        val maxLun: Int = 0,
        val emptyLuns: Set<Int> = emptySet(),
    ) : RecUsbTransport {
        override val interfaceId = 0
        override val endpointIn = 0x81
        override val endpointOut = 0x02
        override var isAttached = true
        val opcodes = mutableListOf<Int>()
        val controls = mutableListOf<RecUsbRequest>()
        var resyncs = 0
        var closed = false

        /** Eingriffe, jeweils für die nächsten Lesebefehle. */
        var stallData = 0
        var phaseErrors = 0
        var wrongTags = 0
        var silent = false
        var residue = 0
        var badSectors = emptySet<Long>()
        var badSense = RecUsbSense(3, 0x11, 0)
        var detachAfterReads = Int.MAX_VALUE
        var statusInsteadOfData = false
        var becomingReady = 0
        var bogusResidue = false

        private var sense = RecUsbSense(0, 0, 0)
        private var data = ByteArray(0)
        private var at = 0
        private var stalled = false
        private var pendingStall = false
        private var csw: ByteArray? = null
        private var reads = 0

        fun byteAt(pos: Long): Byte = (pos * 31 + pos / 512 * 7).toByte()

        override fun bulkOut(data: ByteArray, length: Int, timeoutMs: Int): Int {
            if (!isAttached || silent) return -1
            assertEquals(31, length)
            assertEquals("Richtung immer zum Host", 0x80, data[12].toInt() and 0xFF)
            fun little(p: Int) = (0 until 4).fold(0) { v, i -> v or ((data[p + i].toInt() and 0xFF) shl (8 * i)) }
            assertEquals(0x43425355, little(0))
            val tag = little(4)
            val cdb = data.copyOfRange(15, 15 + data[14])
            run(tag, data[13].toInt(), cdb, little(8))
            return length
        }

        private fun run(tag: Int, lun: Int, cdb: ByteArray, wanted: Int) {
            val op = cdb[0].toInt() and 0xFF
            opcodes += op
            var status = 0
            var answer = ByteArray(0)
            fun reject(s: RecUsbSense) { status = 1; sense = s }
            when (op) {
                0x12 -> answer = ByteArray(36).also { "ACME    Stick           ".toByteArray().copyInto(it, 8) }
                0x03 -> {
                    answer = ByteArray(18)
                    answer[0] = 0x70
                    answer[2] = sense.key.toByte()
                    answer[12] = sense.asc.toByte()
                    answer[13] = sense.ascq.toByte()
                }
                0x00 -> when {
                    lun in emptyLuns -> reject(RecUsbSense(2, 0x3A, 0))
                    becomingReady > 0 -> { becomingReady--; reject(RecUsbSense(2, 4, 1)) }
                }
                0x25 -> answer = big(minOf(lastLba, 0xFFFFFFFFL), 4) + big(sector.toLong(), 4)
                0x9E -> answer = big(lastLba, 8) + big(sector.toLong(), 4) + ByteArray(20)
                0x28, 0x88 -> {
                    if (++reads > detachAfterReads) { isAttached = false; return }
                    val lba = if (op == 0x28) RecUsbScsi.big(cdb, 2, 4) else RecUsbScsi.big(cdb, 2, 8)
                    val count = (if (op == 0x28) RecUsbScsi.big(cdb, 7, 2) else RecUsbScsi.big(cdb, 10, 4)).toInt()
                    assertTrue("nie hinter dem Ende", lba + count - 1 <= lastLba)
                    assertEquals(wanted, count * sector)
                    if ((lba until lba + count).any { it in badSectors }) reject(badSense)
                    else answer = ByteArray(wanted) { byteAt(lba * sector + it) }
                }
                else -> throw AssertionError("Unerwarteter Befehl $op")
            }
            val read = op == 0x28 || op == 0x88
            data = answer.copyOf(minOf(answer.size, wanted))
            at = 0
            pendingStall = false
            if (read && stallData > 0) {
                stallData--
                data = ByteArray(0)
                pendingStall = true
                status = 1
                sense = RecUsbSense(0x0B, 0, 0)
            }
            if (read && phaseErrors > 0) { phaseErrors--; status = 2 }
            var answerTag = tag
            if (read && wrongTags > 0) { wrongTags--; answerTag = tag + 77 }
            val rest = if (bogusResidue) wanted else if (read) residue else wanted - data.size
            val packet = little(0x53425355) + little(answerTag) + little(rest) + byteArrayOf(status.toByte())
            if (status == 1 && data.isEmpty() && wanted > 0 && !pendingStall && !statusInsteadOfData) pendingStall = true
            if (statusInsteadOfData && status == 1) pendingStall = false
            else if (data.isEmpty() && wanted > 0) pendingStall = true
            csw = packet
        }

        override fun bulkIn(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            if (!isAttached || silent || stalled) return -1
            if (pendingStall) { pendingStall = false; stalled = true; return -1 }
            if (at < data.size) {
                val n = minOf(length, data.size - at)
                data.copyInto(buffer, offset, at, at + n)
                at += n
                return n
            }
            val packet = csw ?: return -1
            csw = null
            packet.copyInto(buffer, offset)
            return packet.size
        }

        override fun control(request: RecUsbRequest, buffer: ByteArray?, timeoutMs: Int): Int {
            controls += request
            if (!isAttached) return -1
            return when (request.request) {
                0xFE -> if (maxLun == 0) -1 else { buffer!![0] = maxLun.toByte(); 1 }
                0x01 -> { if (request.index == endpointIn) stalled = false; 0 }
                0xFF -> { data = ByteArray(0); csw = null; 0 }
                else -> throw AssertionError("Unerwartete Anfrage")
            }
        }

        override fun resynchronize() { resyncs++ }
        override fun close() { closed = true }

        private fun big(v: Long, n: Int) = ByteArray(n) { (v ushr (8 * (n - 1 - it))).toByte() }
        private fun little(v: Int) = ByteArray(4) { (v ushr (8 * it)).toByte() }
    }

    private fun device(stick: FakeStick) = RecUsbScsiDevice(RecUsbBulkOnly(stick), sleep = {})

    private fun open(stick: FakeStick): RecBufferedSource {
        val device = device(stick)
        return RecBufferedSource("Test", device.reader(device.slots().single() as RecUsbSlot.Ready))
    }

    private fun FakeStick.expected(offset: Long, n: Int) = ByteArray(n) { byteAt(offset + it) }

    private fun readAll(source: RecBlockSource, offset: Long, n: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(n)
        while (out.size() < n) {
            val got = source.read(offset + out.size(), b, 0, n - out.size())
            if (got < 0) break
            out.write(b, 0, got)
        }
        return out.toByteArray()
    }

    // ---- Verbotsliste ----

    @Test fun nurDieFesteListeLesenderBefehleIstErlaubt() {
        assertEquals(setOf(0x00, 0x03, 0x12, 0x25, 0x28, 0x88, 0x9E), RecUsbScsi.ALLOWED.keys)
        val lengths = listOf(6, 10, 12, 16)
        for (op in 0..255) for (n in lengths) for (action in 0..31) {
            val cdb = ByteArray(n).also { it[0] = op.toByte(); it[1] = action.toByte() }
            val expected = when (op) {
                0x00, 0x03, 0x12 -> n == 6
                0x25, 0x28 -> n == 10
                0x88 -> n == 16
                0x9E -> n == 16 && action == 0x10
                else -> false
            }
            assertEquals("Befehl ${op.toString(16)}/$action, Länge $n", expected, RecUsbScsi.isAllowed(cdb))
        }
        assertFalse(RecUsbScsi.isAllowed(ByteArray(0)))
    }

    @Test fun schreibendeBefehleErreichenDasGeraetNie() {
        // FORMAT, WRITE 6/10/12/16, WRITE+VERIFY, UNMAP, WRITE SAME, MODE SELECT, SANITIZE, START STOP, SYNC, Firmware
        val writing = listOf(
            0x04 to 6, 0x0A to 6, 0x2A to 10, 0xAA to 12, 0x8A to 16, 0x2E to 10, 0x8E to 16, 0x42 to 10, 0x41 to 10,
            0x93 to 16, 0x15 to 6, 0x55 to 10, 0x48 to 10, 0x1B to 6, 0x35 to 10, 0x3B to 10, 0x9F to 16, 0x7F to 16,
        )
        val stick = FakeStick()
        val bulk = RecUsbBulkOnly(stick)
        for ((op, size) in writing) {
            try {
                bulk.command(0, ByteArray(size).also { it[0] = op.toByte() })
                fail("Befehl ${op.toString(16)} wurde angenommen")
            } catch (e: IllegalArgumentException) {
                // richtig
            }
        }
        assertTrue(stick.opcodes.isEmpty())
        assertTrue(stick.controls.isEmpty())
    }

    @Test fun gebauteBefehleStehenAlleAufDerListe() {
        val built = listOf(
            RecUsbScsi.testUnitReady(), RecUsbScsi.requestSense(18), RecUsbScsi.inquiry(36), RecUsbScsi.readCapacity10(),
            RecUsbScsi.readCapacity16(32), RecUsbScsi.read(0, 1), RecUsbScsi.read(0x1_0000_0000L, 8),
        )
        assertTrue(built.all(RecUsbScsi::isAllowed))
    }

    // ---- Lesen ----

    @Test fun kapazitaetUndName() {
        val slot = device(FakeStick(lastLba = 1999)).slots().single() as RecUsbSlot.Ready
        assertEquals(2000L * 512, slot.sizeBytes)
        assertEquals("ACME Stick", slot.name)
    }

    @Test fun lesenUeberSektorUndBlockgrenzen() {
        val stick = FakeStick(lastLba = 1999)
        val source = open(stick)
        for ((offset, n) in listOf(0L to 1, 511L to 2, 1000L to 300_000, 262_143L to 2, 1_023_990L to 10)) {
            assertArrayEquals(stick.expected(offset, n), readAll(source, offset, n))
        }
        assertEquals(10, source.read(1_023_990, ByteArray(100), 0, 100))
        assertEquals(-1, source.read(1_024_000, ByteArray(1), 0, 1))
        assertEquals(-1, source.read(Long.MAX_VALUE, ByteArray(1), 0, 1))
    }

    @Test fun grosseSektoren() {
        val stick = FakeStick(lastLba = 99, sector = 4096)
        assertArrayEquals(stick.expected(4000, 200_000), readAll(open(stick), 4000, 200_000))
    }

    @Test fun ueberZweiTerabyte() {
        val last = 0x1_0000_0000L + 5000
        val stick = FakeStick(lastLba = last)
        val source = open(stick)
        assertEquals((last + 1) * 512, source.sizeBytes)
        val edge = 0x1_0000_0000L * 512
        assertArrayEquals(stick.expected(edge - 700, 1400), readAll(source, edge - 700, 1400))
        assertArrayEquals(stick.expected(source.sizeBytes - 100, 100), readAll(source, source.sizeBytes - 100, 100))
        assertTrue(0x9E in stick.opcodes && 0x88 in stick.opcodes)
    }

    @Test fun lesebefehlWechseltGenauAnDer32BitGrenze() {
        assertEquals(10, RecUsbScsi.read(0xFFFFFFFFL, 1).size)
        assertEquals(16, RecUsbScsi.read(0xFFFFFFFFL, 2).size)
    }

    // ---- Störungen ----

    @Test fun stallWirdAufgehobenUndWiederholt() {
        val stick = FakeStick()
        val source = open(stick)
        stick.controls.clear()
        stick.stallData = 1
        assertArrayEquals(stick.expected(0, 5000), readAll(source, 0, 5000))
        assertTrue(RecUsbRequests.clearHalt(0x81) in stick.controls)
        assertEquals("kein voller Neustart nötig", 0, stick.resyncs)
    }

    @Test fun phaseErrorLoestResetAus() {
        val stick = FakeStick()
        val source = open(stick)
        stick.controls.clear()
        stick.phaseErrors = 1
        assertArrayEquals(stick.expected(0, 5000), readAll(source, 0, 5000))
        assertEquals(
            listOf(RecUsbRequests.bulkOnlyReset(0), RecUsbRequests.clearHalt(0x81), RecUsbRequests.clearHalt(0x02)),
            stick.controls,
        )
        assertEquals(1, stick.resyncs)
    }

    @Test fun falschesTagWirdNieAlsErfolgGewertet() {
        val stick = FakeStick()
        val source = open(stick)
        stick.wrongTags = 1
        assertArrayEquals(stick.expected(0, 5000), readAll(source, 0, 5000))
        assertEquals(1, stick.resyncs)
    }

    @Test fun dauerhaftGestoertesGeraetGibtAuf() {
        val stick = FakeStick()
        val source = open(stick)
        stick.silent = true
        try {
            source.read(0, ByteArray(512), 0, 512)
            fail()
        } catch (e: RecSourceGoneException) {
            assertEquals(RecUsbTexts.NOT_RESPONDING, e.message)
        }
    }

    @Test fun abgezogenBeimLesen() {
        val stick = FakeStick()
        val source = open(stick)
        stick.detachAfterReads = 1
        val b = ByteArray(1_024_000)
        // Vor dem Abziehen Gelesenes kommt nur aus vollständigen Blöcken; danach scheitert jedes Lesen sofort.
        repeat(3) {
            try {
                source.read(0, b, 0, b.size)
                fail()
            } catch (e: RecSourceGoneException) {
                assertEquals(RecUsbTexts.DETACHED, e.message)
            }
        }
        val before = stick.opcodes.size
        runCatching { source.read(700_000, b, 0, 10) }
        assertEquals(before, stick.opcodes.size)
    }

    @Test fun defekterSektorWirdEingegrenzt() {
        val stick = FakeStick()
        val source = open(stick)
        stick.badSectors = setOf(100L)
        val b = ByteArray(200 * 512)
        var pos = 0L
        while (pos < 100 * 512) {
            val n = source.read(pos, b, pos.toInt(), b.size - pos.toInt())
            assertTrue(n > 0)
            pos += n
        }
        assertEquals("endet genau vor dem defekten Sektor", 100L * 512, pos)
        assertArrayEquals(stick.expected(0, 51200), b.copyOf(51200))
        try {
            source.read(51200, b, 0, 1)
            fail()
        } catch (e: RecSourceGoneException) {
            fail("nur ein Lesefehler")
        } catch (e: IOException) {
            // richtig
        }
        assertArrayEquals(stick.expected(101 * 512, 5000), readAll(source, 101 * 512, 5000))
    }

    @Test fun statusStattDatenWirdErkannt() {
        val stick = FakeStick()
        val source = open(stick)
        stick.statusInsteadOfData = true
        stick.badSectors = setOf(0L)
        assertTrue(runCatching { source.read(0, ByteArray(512), 0, 512) }.exceptionOrNull() is IOException)
        assertEquals("Ablauf blieb sauber", 0, stick.resyncs)
    }

    @Test fun gewechselteOderEntnommeneKarteBrichtAb() {
        for ((sense, text) in listOf(
            RecUsbSense(6, 0x28, 0) to RecUsbTexts.CARD_CHANGED,
            RecUsbSense(2, 0x3A, 0) to RecUsbTexts.CARD_REMOVED,
        )) {
            val stick = FakeStick()
            val source = open(stick)
            stick.badSectors = setOf(0L)
            stick.badSense = sense
            val e = runCatching { source.read(0, ByteArray(512), 0, 512) }.exceptionOrNull()
            assertTrue(e is RecSourceGoneException)
            assertEquals(text, e!!.message)
        }
    }

    @Test fun zuWenigeGueltigeDatenSindEinFehler() {
        val stick = FakeStick()
        val source = open(stick)
        stick.residue = 100
        assertTrue(runCatching { source.read(0, ByteArray(512), 0, 512) }.exceptionOrNull() is IOException)
    }

    @Test fun falschZaehlendesGeraetBleibtLesbar() {
        val stick = FakeStick()
        stick.bogusResidue = true
        assertArrayEquals(stick.expected(0, 5000), readAll(open(stick), 0, 5000))
    }

    // ---- Fächer ----

    @Test fun kartenleserMitLeeremFach() {
        val slots = device(FakeStick(maxLun = 3, emptyLuns = setOf(0, 1, 3))).slots()
        assertEquals(4, slots.size)
        assertEquals(listOf(2), slots.filterIsInstance<RecUsbSlot.Ready>().map { it.lun })
        assertEquals(listOf(0, 1, 3), slots.filterIsInstance<RecUsbSlot.Empty>().map { it.lun })
    }

    @Test fun wartetAufLangsamesGeraetAberNichtEwig() {
        assertTrue(device(FakeStick().apply { becomingReady = 3 }).slots().single() is RecUsbSlot.Ready)
        val never = device(FakeStick().apply { becomingReady = Int.MAX_VALUE }).slots().single()
        assertEquals(RecUsbSlot.Unusable(0, RecUsbTexts.NOT_READY), never)
    }

    @Test fun unsinnigeSektorgroesseWirdAbgelehnt() {
        for (size in listOf(0, 256, 513, 1 shl 20)) {
            assertTrue(device(FakeStick(sector = size)).slots().single() is RecUsbSlot.Unusable)
        }
        assertTrue(device(FakeStick(lastLba = Long.MAX_VALUE)).slots().single() is RecUsbSlot.Unusable)
    }

    @Test fun schliessenGibtDasGeraetFrei() {
        val stick = FakeStick()
        val source = open(stick)
        source.close()
        assertTrue(stick.closed)
        assertTrue(runCatching { source.read(0, ByteArray(1), 0, 1) }.exceptionOrNull() is IOException)
    }

    // ---- Schnittstellenwahl ----

    @Test fun bulkOnlyVorUas() {
        fun intf(i: Int, id: Int, protocol: Int) = RecUsbInterfaceInfo(i, id, 8, 6, protocol, true)
        assertEquals(RecUsbChoice.BulkOnly(0, true), RecUsbChoice.of(listOf(intf(0, 0, 0x50), intf(1, 0, 0x62))))
        assertEquals(RecUsbChoice.BulkOnly(1, false), RecUsbChoice.of(listOf(intf(0, 0, 0x62), intf(1, 1, 0x50))))
        assertEquals(RecUsbChoice.UasOnly, RecUsbChoice.of(listOf(intf(0, 0, 0x62))))
        assertEquals(RecUsbChoice.None, RecUsbChoice.of(listOf(RecUsbInterfaceInfo(0, 0, 3, 1, 1, false))))
    }
}
