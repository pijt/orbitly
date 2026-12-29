package app.orbitly

import java.util.zip.CRC32

/**
 * Bereich mit einem Dateisystem. Bei [supported] = false gibt es keine Namenssuche, aber [offset] und [sizeBytes]
 * stimmen und die Suche am Inhalt bleibt möglich.
 */
data class RecVolume(
    val index: Int,
    val label: String,
    val fileSystem: String,
    val offset: Long,
    val sizeBytes: Long,
    val supported: Boolean,
)

/** Findet Partitionen (MBR, GPT) und Dateisysteme. Liefert für jede nicht leere Quelle mindestens einen Eintrag. */
object RecVolumes {
    private const val UNKNOWN = "Unbekannt"
    private const val MAX_PARTITIONS = 128

    private class Part(val offset: Long, val size: Long, val name: String = "")
    private class Found(val fileSystem: String, val label: String, val size: Long, val supported: Boolean)

    fun list(source: RecBlockSource): List<RecVolume> {
        val io = RecFatIo(source)
        if (io.size <= 0) return emptyList()
        // Ein Dateisystem ganz am Anfang schließt eine Partitionstabelle aus. ext4 und f2fs dagegen beginnen erst nach
        // 1 KB und können dort als Rest einer früheren Formatierung stehen: Sie zählen erst, wenn es keine Tabelle gibt.
        val whole = Part(0, io.size)
        boot(io, whole)?.let { return listOf(volume(0, whole, it, "Datenträger")) }
        val parts = partitions(io)
        if (parts.isEmpty()) {
            return listOf(volume(0, whole, superblock(io, whole) ?: Found(UNKNOWN, "", io.size, false), "Datenträger"))
        }
        return parts.mapIndexed { index, part ->
            val found = boot(io, part) ?: superblock(io, part) ?: Found(UNKNOWN, "", part.size, false)
            volume(index, part, found, "Partition ${index + 1}")
        }
    }

    private fun volume(index: Int, part: Part, found: Found, fallback: String) = RecVolume(
        index = index,
        label = listOf(found.label, part.name).map { tidy(it) }.firstOrNull { it.isNotEmpty() } ?: fallback,
        fileSystem = found.fileSystem,
        offset = part.offset,
        sizeBytes = if (found.size > 0) minOf(found.size, part.size) else part.size,
        supported = found.supported,
    )

    private fun tidy(text: String): String {
        val value = text.substringBefore('\u0000').trim()
        return if (value.isEmpty() || value == "NO NAME") "" else RecFatNames.clean(value)
    }

    private fun boot(io: RecFatIo, part: Part): Found? {
        val head = io.bytes(part.offset, 512) ?: return null
        if (head.recAscii(3, 8) == "NTFS    ") return Found("NTFS", "", part.size, false)
        val geo = RecFatGeometry.read(io, part.offset, part.size)
        if (geo != null) return Found(geo.type.label, label(io, geo), geo.sizeBytes, true)
        // exFAT erkannt, aber beschädigt: nennen, ohne eine Namenssuche zu versprechen.
        return if (head.recAscii(3, 8) == "EXFAT   ") Found("exFAT", "", part.size, false) else null
    }

    private fun superblock(io: RecFatIo, part: Part): Found? {
        if (part.size < 2048) return null
        val block = io.bytes(part.offset + 1024, 512) ?: return null
        if (block.recU32(0) == 0xF2F52010L) return Found("f2fs", "", part.size, false)
        if (block.recU16(0x38) != 0xEF53) return null
        val extents = block.recU32(0x60) and 0x40 != 0L
        val journal = block.recU32(0x5C) and 0x04 != 0L
        val label = String(block, 0x78, 16, Charsets.UTF_8)
        return Found(if (extents) "ext4" else if (journal) "ext3" else "ext2", label, part.size, false)
    }

    /** Name aus dem Hauptordner, sonst der aus dem Startsektor. */
    private fun label(io: RecFatIo, geo: RecFatGeometry): String {
        val fixed = geo.type == RecFatType.FAT12 || geo.type == RecFatType.FAT16
        val offset = if (fixed) geo.rootOffset else geo.offsetOf(geo.rootCluster)
        val count = minOf(if (fixed) geo.rootEntries else geo.clusterBytes / 32, 2048)
        for (i in 0 until count) {
            val slot = io.bytes(offset + i * 32L, 32) ?: continue
            val type = slot.recU8(0)
            if (type == 0) break
            if (geo.type == RecFatType.EXFAT) {
                val length = slot.recU8(1)
                if (type == 0x83 && length in 1..11) return String(slot, 2, length * 2, Charsets.UTF_16LE)
            } else if (type != 0xE5 && slot.recU8(11) and 0x3F == 0x08) {
                return (0 until 11).map { RecFatNames.oem(slot.recU8(it)) }.joinToString("")
            }
        }
        return geo.bootLabel
    }

    private fun partitions(io: RecFatIo): List<Part> {
        // Abbilder von Datenträgern mit 4096er-Sektoren melden oft 512, deshalb beide Größen probieren.
        val units = listOf(io.sector, 512, 4096).distinct()
        for (unit in units) gpt(io, unit)?.let { return it }
        val tables = units.map { mbr(io, it) }
        return tables.maxByOrNull { list -> list.count { boot(io, it) != null } } ?: emptyList()
    }

    private fun mbr(io: RecFatIo, unit: Int): List<Part> {
        val first = table(io, 0) ?: return emptyList()
        val list = ArrayList<Part>()
        for (entry in first) {
            if (!entry.extended) {
                part(io, entry.start, entry.count, unit)?.let { list += it }
                continue
            }
            // Erweiterte Partition: verkettete Tabellen, deren Zeiger ab dem Anfang der erweiterten Partition zählen.
            val seen = HashSet<Long>()
            var at = entry.start
            while (seen.add(at) && seen.size <= MAX_PARTITIONS && list.size < MAX_PARTITIONS) {
                val inner = table(io, at * unit) ?: break
                inner.firstOrNull { !it.extended }
                    ?.let { part(io, at + it.start, it.count, unit) }?.let { list += it }
                at = entry.start + (inner.firstOrNull { it.extended }?.start ?: break)
            }
        }
        return list
    }

    private class Row(val type: Int, val start: Long, val count: Long) {
        val extended: Boolean get() = type == 0x05 || type == 0x0F || type == 0x85
    }

    private fun table(io: RecFatIo, offset: Long): List<Row>? {
        val sector = io.bytes(offset, 512) ?: return null
        if (sector.recU16(510) != 0xAA55) return null
        val rows = (0..3).map { 446 + it * 16 }
        if (rows.any { sector.recU8(it) and 0x7F != 0 }) return null
        return rows.map { Row(sector.recU8(it + 4), sector.recU32(it + 8), sector.recU32(it + 12)) }
            .filter { it.type != 0 && it.type != 0xEE && it.start > 0 && it.count > 0 }
    }

    private fun part(io: RecFatIo, start: Long, count: Long, unit: Int, name: String = ""): Part? {
        if (start <= 0 || count <= 0 || start > (io.size - 1) / unit) return null
        val offset = start * unit
        val room = io.size - offset
        return Part(offset, if (count > room / unit) room else count * unit, name)
    }

    private fun gpt(io: RecFatIo, unit: Int): List<Part>? {
        gptHeader(io, unit, 1)?.let { return it }
        // Hauptkopie beschädigt: Die Sicherung steht im letzten Sektor.
        return gptHeader(io, unit, io.size / unit - 1)
    }

    private fun gptHeader(io: RecFatIo, unit: Int, position: Long): List<Part>? {
        if (position < 1) return null
        val header = io.bytes(position * unit, unit) ?: return null
        val length = header.recU32(12)
        if (header.recAscii(0, 8) != "EFI PART" || length !in 92..unit.toLong()) return null
        val expected = header.recU32(16)
        for (i in 16..19) header[i] = 0
        if (crc(header, length.toInt()) != expected || header.recU64(24) != position) return null
        val start = header.recU64(72)
        val count = header.recU32(80)
        val size = header.recU32(84)
        if (start < 1 || start > io.size / unit || count !in 1..1024 || size !in 128..4096 || size % 8 != 0L) return null
        val rows = io.bytes(start * unit, (count * size).toInt()) ?: return null
        if (crc(rows, rows.size) != header.recU32(88)) return null
        val list = ArrayList<Part>()
        for (i in 0 until count.toInt()) {
            val at = i * size.toInt()
            if ((at until at + 16).all { rows[it].toInt() == 0 } || list.size >= MAX_PARTITIONS) continue
            val from = rows.recU64(at + 32)
            val to = rows.recU64(at + 40)
            if (from < 1 || to < from || to == Long.MAX_VALUE) continue
            part(io, from, to - from + 1, unit, String(rows, at + 56, 72, Charsets.UTF_16LE))?.let { list += it }
        }
        return list
    }

    private fun crc(data: ByteArray, length: Int): Long = CRC32().apply { update(data, 0, length) }.value
}

/**
 * Findet gelöschte Dateien über ihre Verzeichniseinträge (FAT12, FAT16, FAT32, exFAT). Fundstellen zählen ab Anfang der
 * Quelle. Der Fortschritt läuft von 0 bis 1000, unabhängig von der Größe des Datenträgers.
 */
class RecFatScanner(private val volume: RecVolume) : RecScanner {
    override fun scan(source: RecBlockSource, sink: RecSink) {
        if (!volume.supported) return
        try {
            scan(RecFatIo(source, sink), sink)
        } catch (_: RecFatCancelled) {
            // Bisherige Funde sind bereits gemeldet.
        }
    }

    private fun scan(io: RecFatIo, sink: RecSink) {
        var shown = -1L
        fun phase(from: Int, to: Int): (Double) -> Unit = { part ->
            val value = from + ((to - from) * part.coerceIn(0.0, 1.0)).toLong()
            if (value > shown) {
                shown = value
                sink.progress(value, TOTAL)
            }
        }
        io.checkCancel()
        val geo = RecFatGeometry.read(io, volume.offset, volume.sizeBytes) ?: return
        val table = RecFatTable(io, geo)
        val findings = RecFatFindings()
        val probe = RecFatProbe(io, geo, table)
        if (geo.type == RecFatType.EXFAT) {
            val tree = RecExfatTree(io, geo, table, findings, phase(300, 700))
            tree.loadUsed(phase(0, 300))
            tree.walk()
        } else {
            table.loadFromTable(phase(0, 300))
            RecFatTree(io, geo, table, findings, probe, phase(300, 700)).walk()
        }
        findings.finish()
        RecFatResolver(io, geo, table, findings, probe, "fat").resolve(sink, phase(700, 1000))
        sink.progress(TOTAL, TOTAL)
    }

    private companion object {
        const val TOTAL = 1000L
    }
}
