package app.orbitly

import java.io.Closeable
import java.io.IOException

/** Steueranfrage an das Gerät. Es gibt nur die drei Anfragen aus [RecUsbRequests]. */
data class RecUsbRequest(val type: Int, val request: Int, val value: Int, val index: Int, val length: Int)

object RecUsbRequests {
    fun getMaxLun(interfaceId: Int) = RecUsbRequest(0xA1, 0xFE, 0, interfaceId, 1)
    fun bulkOnlyReset(interfaceId: Int) = RecUsbRequest(0x21, 0xFF, 0, interfaceId, 0)
    fun clearHalt(endpointAddress: Int) = RecUsbRequest(0x02, 0x01, 0, endpointAddress, 0)
}

/** Schmale Schicht zum Gerät, damit der Protokollteil ohne Android prüfbar bleibt. Negativ = fehlgeschlagen. */
interface RecUsbTransport : Closeable {
    val interfaceId: Int
    val endpointIn: Int
    val endpointOut: Int

    /** false, sobald das Gerät abgezogen ist. */
    val isAttached: Boolean
    fun bulkOut(data: ByteArray, length: Int, timeoutMs: Int): Int
    fun bulkIn(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun control(request: RecUsbRequest, buffer: ByteArray?, timeoutMs: Int): Int

    /** Setzt die Paketzählung auf beiden Seiten zurück (SET_INTERFACE); Teil der Wiederherstellung. */
    fun resynchronize()
}

/** Alle erlaubten SCSI-Befehle. Alles, was hier fehlt, wird vor dem Senden abgewiesen. */
object RecUsbScsi {
    const val TEST_UNIT_READY = 0x00
    const val REQUEST_SENSE = 0x03
    const val INQUIRY = 0x12
    const val READ_CAPACITY_10 = 0x25
    const val READ_10 = 0x28
    const val READ_16 = 0x88
    const val SERVICE_ACTION_IN_16 = 0x9E
    private const val READ_CAPACITY_16_ACTION = 0x10

    /** Befehlscode und zugehörige Befehlslänge. */
    val ALLOWED: Map<Int, Int> = mapOf(
        TEST_UNIT_READY to 6,
        REQUEST_SENSE to 6,
        INQUIRY to 6,
        READ_CAPACITY_10 to 10,
        READ_10 to 10,
        READ_16 to 16,
        SERVICE_ACTION_IN_16 to 16,
    )

    fun isAllowed(cdb: ByteArray): Boolean {
        if (cdb.isEmpty()) return false
        val opcode = cdb[0].toInt() and 0xFF
        if (ALLOWED[opcode] != cdb.size) return false
        // Unter 0x9E liegen mehrere Befehle; nur READ CAPACITY 16 ist erlaubt.
        return opcode != SERVICE_ACTION_IN_16 || (cdb[1].toInt() and 0x1F) == READ_CAPACITY_16_ACTION
    }

    fun testUnitReady() = ByteArray(6)

    fun requestSense(length: Int) = ByteArray(6).also { it[0] = REQUEST_SENSE.toByte(); it[4] = length.toByte() }

    fun inquiry(length: Int) = ByteArray(6).also { it[0] = INQUIRY.toByte(); it[4] = length.toByte() }

    fun readCapacity10() = ByteArray(10).also { it[0] = READ_CAPACITY_10.toByte() }

    fun readCapacity16(length: Int) = ByteArray(16).also {
        it[0] = SERVICE_ACTION_IN_16.toByte()
        it[1] = READ_CAPACITY_16_ACTION.toByte()
        putBig(it, 10, length.toLong(), 4)
    }

    /** READ 10, solange die Adressen in 32 Bit passen, sonst READ 16 (über 2 TB bei 512-Byte-Sektoren). */
    fun read(lba: Long, count: Int): ByteArray {
        require(lba >= 0 && count in 1..0xFFFF && lba <= Long.MAX_VALUE - count) { "Ungültiger Lesebereich" }
        return if (lba + count - 1 <= 0xFFFFFFFFL) {
            ByteArray(10).also { it[0] = READ_10.toByte(); putBig(it, 2, lba, 4); putBig(it, 7, count.toLong(), 2) }
        } else {
            ByteArray(16).also { it[0] = READ_16.toByte(); putBig(it, 2, lba, 8); putBig(it, 10, count.toLong(), 4) }
        }
    }

    fun big(b: ByteArray, at: Int, bytes: Int): Long =
        (0 until bytes).fold(0L) { v, i -> (v shl 8) or (b[at + i].toLong() and 0xFF) }

    private fun putBig(b: ByteArray, at: Int, value: Long, bytes: Int) {
        for (i in 0 until bytes) b[at + i] = (value ushr (8 * (bytes - 1 - i))).toByte()
    }
}

/** Fehlergrund, den das Gerät nach einem abgelehnten Befehl nennt. */
data class RecUsbSense(val key: Int, val asc: Int, val ascq: Int) {
    val noMedium get() = asc == 0x3A
    val mediumChanged get() = key == 6 && asc == 0x28
    val becomingReady get() = key == 2 && asc == 0x04 && ascq != 0x02 && ascq != 0x03

    companion object {
        val UNKNOWN = RecUsbSense(0, 0, 0)

        fun parse(b: ByteArray, length: Int): RecUsbSense {
            fun at(i: Int) = if (i < length) b[i].toInt() and 0xFF else 0
            return when (at(0) and 0x7F) {
                0x70, 0x71 -> RecUsbSense(at(2) and 0x0F, at(12), at(13))
                0x72, 0x73 -> RecUsbSense(at(1) and 0x0F, at(2), at(3))
                else -> UNKNOWN
            }
        }
    }
}

/** Übertragung ist gescheitert, das Gerät wurde aber wieder in einen sauberen Zustand gebracht. */
class RecUsbTransferException(message: String) : IOException(message)

/** Bulk-Only-Protokoll: ein Befehl, Daten zum Host, Status. */
class RecUsbBulkOnly(private val transport: RecUsbTransport) : Closeable {
    class Result(val ok: Boolean, val received: Int)

    private var tag = 0
    private var ignoreResidue = false
    private var failures = 0
    private val status = ByteArray(512)

    fun maxLun(): Int {
        val buffer = ByteArray(1)
        // Geräte mit nur einem Fach dürfen die Anfrage ablehnen.
        val n = transport.control(RecUsbRequests.getMaxLun(transport.interfaceId), buffer, CONTROL_TIMEOUT_MS)
        if (n < 0) ensureAttached()
        return if (n == 1) (buffer[0].toInt() and 0xFF).takeIf { it <= 15 } ?: 0 else 0
    }

    /** Wiederholt einmal, wenn nur die Übertragung hakte. Ein vom Gerät gemeldeter Fehler ist `ok = false`. */
    fun command(lun: Int, cdb: ByteArray, data: ByteArray = EMPTY, offset: Int = 0, length: Int = 0): Result {
        // Vor allem anderen: Kein Befehl außerhalb der Leseliste verlässt die App.
        require(RecUsbScsi.isAllowed(cdb)) { "Nur lesende Befehle sind erlaubt" }
        require(lun in 0..15 && offset >= 0 && length >= 0 && length <= data.size - offset) { "Ungültiger Bereich" }
        if (failures >= MAX_FAILURES) throw RecSourceGoneException(RecUsbTexts.NOT_RESPONDING)
        var attempt = 0
        while (true) {
            ensureAttached()
            try {
                return once(lun, cdb, data, offset, length).also { failures = 0 }
            } catch (e: RecUsbTransferException) {
                ensureAttached()
                recover()
                ensureAttached()
                if (++attempt >= 2) {
                    if (++failures >= MAX_FAILURES) throw RecSourceGoneException(RecUsbTexts.NOT_RESPONDING)
                    throw e
                }
            }
        }
    }

    private fun once(lun: Int, cdb: ByteArray, data: ByteArray, offset: Int, length: Int): Result {
        val currentTag = ++tag
        val cbw = ByteArray(CBW_SIZE)
        putLittle(cbw, 0, CBW_SIGNATURE)
        putLittle(cbw, 4, currentTag)
        putLittle(cbw, 8, length)
        cbw[12] = 0x80.toByte() // Richtung immer zum Host
        cbw[13] = lun.toByte()
        cbw[14] = cdb.size.toByte()
        cdb.copyInto(cbw, 15)
        if (transport.bulkOut(cbw, CBW_SIZE, COMMAND_TIMEOUT_MS) != CBW_SIZE) fail("Befehl nicht angenommen")

        var received = 0
        var early = false
        while (received < length) {
            val chunk = minOf(MAX_TRANSFER, length - received)
            val n = transport.bulkIn(data, offset + received, chunk, DATA_TIMEOUT_MS)
            if (n < 0) {
                ensureAttached()
                clearHalt(transport.endpointIn)
                break
            }
            if (n > chunk) fail("Zu viele Daten")
            // Manche Geräte lassen bei einem Fehler die Daten weg und schicken gleich den Status.
            if (received == 0 && n == CSW_SIZE && little(data, offset) == CSW_SIGNATURE &&
                little(data, offset + 4) == currentTag
            ) {
                data.copyInto(status, 0, offset, offset + CSW_SIZE)
                early = true
                break
            }
            received += n
            if (n < chunk) break
        }
        if (!early) readStatus()

        if (little(status, 0) != CSW_SIGNATURE) fail("Status ungültig")
        if (little(status, 4) != currentTag) fail("Status gehört zu einem anderen Befehl")
        val residue = little(status, 8).toLong() and 0xFFFFFFFFL
        return when (status[12].toInt() and 0xFF) {
            0 -> {
                if (residue != 0L && received == length &&
                    ((cdb[0].toInt() == RecUsbScsi.INQUIRY && length == INQUIRY_SIZE) ||
                        cdb[0].toInt() == RecUsbScsi.READ_CAPACITY_10)
                ) {
                    // Vollständige Antwort, aber angeblich Rest: Das Gerät zählt falsch, der Wert ist wertlos.
                    ignoreResidue = true
                }
                val valid = if (ignoreResidue) received.toLong() else (length - residue).coerceIn(0L, received.toLong())
                Result(true, valid.toInt())
            }
            1 -> Result(false, received)
            else -> fail("Ablauf gestört")
        }
    }

    private fun readStatus() {
        var n = transport.bulkIn(status, 0, status.size, STATUS_TIMEOUT_MS)
        if (n == 0) n = transport.bulkIn(status, 0, status.size, STATUS_TIMEOUT_MS)
        if (n < 0) {
            ensureAttached()
            clearHalt(transport.endpointIn)
            n = transport.bulkIn(status, 0, status.size, STATUS_TIMEOUT_MS)
        }
        if (n != CSW_SIZE) fail("Kein gültiger Status")
    }

    private fun recover() {
        transport.control(RecUsbRequests.bulkOnlyReset(transport.interfaceId), null, CONTROL_TIMEOUT_MS)
        clearHalt(transport.endpointIn)
        clearHalt(transport.endpointOut)
        transport.resynchronize()
    }

    private fun clearHalt(endpoint: Int) {
        transport.control(RecUsbRequests.clearHalt(endpoint), null, CONTROL_TIMEOUT_MS)
    }

    private fun ensureAttached() {
        if (!transport.isAttached) throw RecSourceGoneException(RecUsbTexts.DETACHED)
    }

    private fun fail(message: String): Nothing = throw RecUsbTransferException(message)

    override fun close() = transport.close()

    companion object {
        const val INQUIRY_SIZE = 36
        const val MAX_TRANSFER = 16 * 1024
        private const val CBW_SIZE = 31
        private const val CSW_SIZE = 13
        private const val CBW_SIGNATURE = 0x43425355
        private const val CSW_SIGNATURE = 0x53425355
        private const val COMMAND_TIMEOUT_MS = 5_000
        private const val DATA_TIMEOUT_MS = 10_000
        private const val STATUS_TIMEOUT_MS = 5_000
        private const val CONTROL_TIMEOUT_MS = 2_000
        private const val MAX_FAILURES = 3
        private val EMPTY = ByteArray(0)

        private fun putLittle(b: ByteArray, at: Int, v: Int) {
            for (i in 0 until 4) b[at + i] = (v ushr (8 * i)).toByte()
        }

        private fun little(b: ByteArray, at: Int): Int =
            (0 until 4).fold(0) { v, i -> v or ((b[at + i].toInt() and 0xFF) shl (8 * i)) }
    }
}

/** Ein Fach des Geräts. Ein einfacher Stick hat genau eines, ein Kartenleser oft mehrere. */
sealed interface RecUsbSlot {
    val lun: Int

    data class Ready(override val lun: Int, val name: String, val sectorSize: Int, val sectors: Long) : RecUsbSlot {
        val sizeBytes get() = sectors * sectorSize
    }

    data class Empty(override val lun: Int) : RecUsbSlot
    data class Unusable(override val lun: Int, val message: String) : RecUsbSlot
}

/** Fächer untersuchen und Sektoren lesen. */
class RecUsbScsiDevice(
    private val bulk: RecUsbBulkOnly,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) : Closeable {

    fun slots(): List<RecUsbSlot> = (0..bulk.maxLun()).map { lun ->
        try {
            slot(lun)
        } catch (e: RecSourceGoneException) {
            throw e
        } catch (e: IOException) {
            RecUsbSlot.Unusable(lun, RecUsbTexts.UNREADABLE)
        }
    }

    private fun slot(lun: Int): RecUsbSlot {
        val inquiry = ByteArray(RecUsbBulkOnly.INQUIRY_SIZE)
        val answer = bulk.command(lun, RecUsbScsi.inquiry(inquiry.size), inquiry, 0, inquiry.size)
        if (!answer.ok) sense(lun)
        val type = inquiry[0].toInt() and 0xFF
        // Nur Datenträger mit freiem Zugriff: keine eingebauten CD-Laufwerke, keine leeren Plätze.
        if (answer.ok && answer.received > 0 && type != 0x00 && type != 0x0E) {
            return RecUsbSlot.Unusable(lun, RecUsbTexts.NOT_A_DISK)
        }
        val name = if (answer.ok && answer.received >= 32) cleanName(inquiry) else ""
        waitReady(lun)?.let { return it }
        return capacity(lun, name)
    }

    /** null = bereit. */
    private fun waitReady(lun: Int): RecUsbSlot? {
        repeat(READY_ATTEMPTS) {
            if (bulk.command(lun, RecUsbScsi.testUnitReady()).ok) return null
            val sense = sense(lun)
            when {
                sense.noMedium -> return RecUsbSlot.Empty(lun)
                sense.becomingReady -> sleep(READY_PAUSE_MS)
                sense.key == 6 || sense.key == 0 -> Unit // Einmalige Meldung nach dem Einstecken
                else -> return RecUsbSlot.Unusable(lun, RecUsbTexts.UNREADABLE)
            }
        }
        return RecUsbSlot.Unusable(lun, RecUsbTexts.NOT_READY)
    }

    private fun capacity(lun: Int, name: String): RecUsbSlot {
        val small = ByteArray(8)
        query(lun, RecUsbScsi.readCapacity10(), small, 8)
        var last = RecUsbScsi.big(small, 0, 4)
        var size = RecUsbScsi.big(small, 4, 4)
        if (last == 0xFFFFFFFFL) {
            val large = ByteArray(32)
            query(lun, RecUsbScsi.readCapacity16(large.size), large, 12)
            last = RecUsbScsi.big(large, 0, 8)
            size = RecUsbScsi.big(large, 8, 4)
        }
        val sizeOk = size in 512L..RecBufferedSource.MAX_SECTOR.toLong() && size and (size - 1) == 0L
        if (!sizeOk || last < 0 || last >= Long.MAX_VALUE / size) {
            return RecUsbSlot.Unusable(lun, RecUsbTexts.UNREADABLE)
        }
        return RecUsbSlot.Ready(lun, name, size.toInt(), last + 1)
    }

    private fun query(lun: Int, cdb: ByteArray, target: ByteArray, needed: Int) {
        repeat(3) {
            val answer = bulk.command(lun, cdb, target, 0, target.size)
            if (answer.ok && answer.received >= needed) return
            if (!answer.ok) sense(lun)
        }
        throw IOException("Größe nicht lesbar")
    }

    private fun sense(lun: Int): RecUsbSense {
        val b = ByteArray(18)
        val answer = bulk.command(lun, RecUsbScsi.requestSense(b.size), b, 0, b.size)
        return if (answer.ok) RecUsbSense.parse(b, answer.received) else RecUsbSense.UNKNOWN
    }

    fun readSectors(slot: RecUsbSlot.Ready, lba: Long, count: Int, buffer: ByteArray, offset: Int) {
        require(lba >= 0 && count > 0 && lba <= slot.sectors - count) { "Außerhalb des Datenträgers" }
        val length = count * slot.sectorSize
        var last = RecUsbSense.UNKNOWN
        repeat(2) {
            val answer = bulk.command(slot.lun, RecUsbScsi.read(lba, count), buffer, offset, length)
            if (answer.ok) {
                if (answer.received == length) return
                throw IOException("Weniger Daten als angefordert ab Sektor $lba")
            }
            last = sense(slot.lun)
            when {
                last.noMedium -> throw RecSourceGoneException(RecUsbTexts.CARD_REMOVED)
                // Vielleicht steckt jetzt eine andere Karte: Daten zweier Karten nie mischen.
                last.mediumChanged -> throw RecSourceGoneException(RecUsbTexts.CARD_CHANGED)
                last.key == 1 && answer.received == length -> return // vom Gerät selbst korrigiert
                last.key == 6 || last.key == 0 || last.key == 0x0B -> Unit // noch einmal
                else -> throw IOException("Sektor $lba nicht lesbar (${last.key}/${last.asc}/${last.ascq})")
            }
        }
        throw IOException("Sektor $lba nicht lesbar (${last.key}/${last.asc}/${last.ascq})")
    }

    fun reader(slot: RecUsbSlot.Ready): RecRawReader = object : RecRawReader {
        override val sizeBytes = slot.sizeBytes
        override val sectorSize = slot.sectorSize

        override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int) {
            require(offset % sectorSize == 0L && length % sectorSize == 0) { "Nicht an Sektoren ausgerichtet" }
            val step = maxOf(MAX_COMMAND_BYTES / sectorSize, 1)
            val total = length / sectorSize
            var done = 0
            while (done < total) {
                val n = minOf(step, total - done)
                readSectors(slot, offset / sectorSize + done, n, buffer, bufferOffset + done * sectorSize)
                done += n
            }
        }

        override fun close() = this@RecUsbScsiDevice.close()
    }

    override fun close() = bulk.close()

    private companion object {
        const val MAX_COMMAND_BYTES = 64 * 1024
        const val READY_ATTEMPTS = 20
        const val READY_PAUSE_MS = 500L

        /** Hersteller und Modell, nur druckbare Zeichen. */
        fun cleanName(inquiry: ByteArray): String = String(inquiry, 8, 24, Charsets.US_ASCII)
            .map { if (it in ' '..'~') it else ' ' }.joinToString("").trim().replace(Regex(" +"), " ")
    }
}

/** Beschreibung einer USB-Schnittstelle ohne Android-Typen. */
data class RecUsbInterfaceInfo(
    val index: Int,
    val id: Int,
    val cls: Int,
    val subclass: Int,
    val protocol: Int,
    val hasBulkPair: Boolean,
)

sealed interface RecUsbChoice {
    /** [selectVariant]: Es gibt mehrere Varianten derselben Schnittstelle, die richtige muss gewählt werden. */
    data class BulkOnly(val index: Int, val selectVariant: Boolean) : RecUsbChoice
    data object UasOnly : RecUsbChoice
    data object None : RecUsbChoice

    companion object {
        fun of(all: List<RecUsbInterfaceInfo>): RecUsbChoice {
            val disks = all.filter { it.cls == 8 && it.subclass == 6 }
            val bulk = disks.firstOrNull { it.protocol == 0x50 && it.hasBulkPair }
            return when {
                bulk != null -> BulkOnly(bulk.index, all.count { it.id == bulk.id } > 1)
                disks.any { it.protocol == 0x62 } -> UasOnly
                else -> None
            }
        }
    }
}

/** Texte für die Oberfläche. */
object RecUsbTexts {
    /** Vor dem Öffnen zeigen. */
    const val BEFORE_OPEN =
        "Wirf den USB-Speicher zuerst in den Android-Einstellungen unter „Speicher“ aus und lass ihn eingesteckt. " +
            "Sonst können Daten verloren gehen, die Android gerade noch schreibt."

    /** Vor dem Öffnen und nach der Suche zeigen. */
    const val AFTER_CLOSE =
        "Andere Apps sehen den USB-Speicher erst wieder, wenn du ihn abziehst und neu einsteckst."

    const val UAS_ONLY =
        "Dieser USB-Speicher nutzt nur eine Übertragungsart, die die App nicht lesen kann. " +
            "Versuche einen anderen USB-Adapter oder erstelle am Computer eine Abbilddatei."
    const val PERMISSION_DENIED = "Der Zugriff auf den USB-Speicher wurde nicht erlaubt. Tippe ihn erneut an und erlaube ihn."
    const val DETACHED = "Der USB-Speicher wurde abgezogen. Stecke ihn wieder ein und starte neu."
    const val NOT_RESPONDING = "Der USB-Speicher antwortet nicht mehr. Ziehe ihn ab, stecke ihn neu ein und versuche es noch einmal."
    const val CARD_REMOVED = "Die Speicherkarte wurde entnommen. Stecke sie wieder ein und starte neu."
    const val CARD_CHANGED = "Die Speicherkarte wurde gewechselt. Starte die Suche neu."
    const val NO_CARD = "Im Kartenleser steckt keine Speicherkarte. Stecke eine ein und versuche es erneut."
    const val SEVERAL_CARDS = "Im Kartenleser stecken mehrere Karten. Aktualisiere die Liste und wähle eine Karte aus."
    const val CLAIM_FAILED = "Der USB-Speicher ist gerade belegt. Ziehe ihn ab, stecke ihn neu ein und versuche es noch einmal."
    const val UNREADABLE = "Der Datenträger lässt sich nicht lesen. Versuche einen anderen Anschluss oder Adapter."
    const val NOT_READY = "Der Datenträger ist noch nicht bereit. Warte einen Moment und versuche es erneut."
    const val NOT_A_DISK = "Dieses Gerät ist kein USB-Stick und keine Speicherkarte."
}
