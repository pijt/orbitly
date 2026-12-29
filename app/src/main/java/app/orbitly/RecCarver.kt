package app.orbitly

import java.io.IOException

/**
 * Findet Dateien allein an ihrem Inhalt, ohne Dateisystem. Der Anfang wird an Sektorgrenzen erkannt, das Ende durch
 * Lesen der Struktur bestimmt. Grenzen des Verfahrens: Eine Datei muss am Stück liegen; zerstückelte Dateien werden
 * nicht zusammengesetzt, sondern höchstens als [RecQuality.PARTIAL] gemeldet.
 *
 * @param kinds nur diese Arten melden. Erkannt werden trotzdem alle, damit Teile einer heilen Datei nicht einzeln erscheinen.
 * @param skip Bereiche, in denen kein Fund beginnen darf; sie werden auch nicht gelesen.
 */
class RecCarver(
    private val kinds: Set<RecKind> = RecKind.entries.toSet(),
    skip: List<RecExtent> = emptyList(),
) : RecScanner {

    private val skipStart: LongArray
    private val skipEnd: LongArray

    init {
        val starts = ArrayList<Long>()
        val ends = ArrayList<Long>()
        for (e in skip.filter { it.length > 0 && it.offset + it.length > 0 || it.length > Long.MAX_VALUE - maxOf(0, it.offset) }
            .sortedBy { it.offset }) {
            val from = maxOf(0L, e.offset)
            val to = if (e.offset > 0 && e.length > Long.MAX_VALUE - e.offset) Long.MAX_VALUE else e.offset + e.length
            if (ends.isNotEmpty() && from <= ends.last()) {
                ends[ends.size - 1] = maxOf(ends.last(), to)
            } else {
                starts += from
                ends += to
            }
        }
        skipStart = starts.toLongArray()
        skipEnd = ends.toLongArray()
    }

    override fun scan(source: RecBlockSource, sink: RecSink) {
        val run = Run(source, sink)
        try {
            run.scan()
        } catch (stop: RecCarveStop) {
            if (stop.reason != RecCarveStop.CANCELLED) throw stop
        } finally {
            run.close()
        }
    }

    private inner class Run(source: RecBlockSource, private val sink: RecSink) {
        private val reader = RecCarveReader(source, sink)
        private val formats = RecCarveFormats(reader)
        private val hit = RecCarveHit()
        private val total = source.sizeBytes
        private var skipIndex = 0
        private var badStart = -1L
        private var badEnd = 0L
        private var badTries = 0
        private var reported = 0L

        /**
         * Guthaben für Lesen, das zu keinem heilen Fund führt. In echten Daten reicht es immer; bei absichtlich verschachtelten
         * Ketten (jeder Sektor beginnt eine, alle laufen bis zum Schluss) würde dasselbe Stück sonst millionenfach gelesen.
         */
        private var credit = FIRST_CREDIT
        private val examined = LongArray(RecCarveFormats.TAR + 1)

        fun close() = formats.close()

        fun scan() {
            val size = reader.size
            val unit = reader.unit
            var step = BLOCK
            var pos = 0L
            while (pos < size) {
                if (sink.isCancelled) {
                    flushBad()
                    return
                }
                while (skipIndex < skipEnd.size && skipEnd[skipIndex] <= pos) skipIndex++
                var length = minOf(step.toLong(), size - pos)
                if (skipIndex < skipStart.size) {
                    if (skipStart[skipIndex] <= pos) {
                        pos = nextSector(skipEnd[skipIndex])
                        continue
                    }
                    length = minOf(length, nextSector(skipStart[skipIndex] - pos))
                }
                var got = try {
                    reader.loadMain(pos, length.toInt())
                } catch (_: IOException) {
                    0
                }
                // Angebrochene Sektoren nur ganz am Schluss auswerten.
                if (pos + got < size) got -= got % SECTOR
                if (got == 0) {
                    // Halbieren, aber an Grenzen der Lesesektoren bleiben, damit nichts Lesbares als unlesbar gilt.
                    val first = unit - pos % unit
                    if (length > first) {
                        val half = length / 2
                        step = maxOf(first, half - (pos + half) % unit).toInt()
                    } else {
                        pos = skipBad(pos, size, unit)
                    }
                    continue
                }
                flushBad()
                credit += got * CREDIT_PER_BYTE
                step = minOf(BLOCK, step * 2)
                pos = scanBlock(pos, got)
                report(minOf(pos, size))
            }
            flushBad()
            if (!sink.isCancelled) sink.progress(if (total > 0) total else size, total)
        }

        /** Durchsucht den geladenen Block und gibt die Stelle zurück, an der es weitergeht. */
        private fun scanBlock(blockStart: Long, length: Int): Long {
            val data = reader.main
            var i = 0
            while (i < length) {
                val format = RecCarveFormats.preselect(data, i)
                if (format != 0) {
                    val start = blockStart + i
                    if (examine(format, start) && hit.quality == RecQuality.GOOD) {
                        val next = nextSector(hit.end)
                        if (next >= blockStart + length) return next
                        i = (next - blockStart).toInt()
                        continue
                    }
                }
                i += SECTOR
            }
            return if (length % SECTOR == 0) blockStart + length else nextSector(blockStart + length)
        }

        private fun examine(format: Int, start: Long): Boolean {
            // Guthaben verbraucht: Was dieselbe Prüfung schon durchlaufen hat, nicht noch einmal lesen.
            if (credit < 0 && start < examined[format]) return false
            val before = reader.windowBytes
            reader.reach = start
            val found = parse(format, start)
            if (!found || hit.quality != RecQuality.GOOD) {
                credit -= reader.windowBytes - before
                examined[format] = maxOf(examined[format], reader.reach)
            }
            return found
        }

        private fun parse(format: Int, start: Long): Boolean {
            hit.reset(start)
            val ok = try {
                formats.parse(format, start, hit)
            } catch (stop: RecCarveStop) {
                when (stop.reason) {
                    RecCarveStop.END -> hit.broken(reader.size)
                    RecCarveStop.UNREADABLE -> hit.broken(stop.offset)
                    else -> throw stop
                }
            }
            if (!ok) return false
            if (hit.end > reader.size) hit.partial(reader.size)
            if (hit.quality != RecQuality.GOOD && skipIndex < skipStart.size) {
                // Im übersprungenen Bereich liegt eine andere Datei; dorthin reicht ein unsicherer Fund nicht.
                if (hit.end > skipStart[skipIndex]) hit.end = skipStart[skipIndex]
            }
            if (hit.end <= start) return false
            if (hit.kind in kinds) {
                sink.found(
                    RecFound(
                        id = "carve-$start-${hit.extension}",
                        name = null,
                        extension = hit.extension,
                        kind = hit.kind,
                        sizeBytes = hit.end - start,
                        origin = RecOrigin.CARVED,
                        quality = hit.quality,
                        location = RecLocation.Extents(listOf(RecExtent(start, hit.end - start))),
                        note = hit.note ?: NOTE_LAYOUT.takeIf { hit.extension !in CONTENT_CHECKED },
                    ),
                )
            }
            return true
        }

        /**
         * Überspringt eine unlesbare Stelle. Zuerst Sektor für Sektor; reißt die Strecke nicht ab, wachsen die Sprünge,
         * damit ein abgezogener Datenträger nach wenigen Dutzend Versuchen erledigt ist.
         */
        private fun skipBad(pos: Long, size: Long, unit: Int): Long {
            if (badStart < 0) {
                badStart = pos
                badTries = 0
            }
            badTries++
            val length = pos - badStart
            val jump = when {
                badTries <= BAD_SINGLE -> unit.toLong()
                length < BAD_LONG -> length.coerceIn(unit.toLong(), BLOCK.toLong())
                else -> length
            }
            val next = pos - pos % unit + jump / unit * unit
            badEnd = minOf(size, next)
            return next
        }

        private fun flushBad() {
            if (badStart >= 0) sink.unreadable(badStart, badEnd - badStart)
            badStart = -1
        }

        private fun report(pos: Long) {
            if (pos - reported < PROGRESS_STEP) return
            reported = pos
            sink.progress(pos, total)
        }
    }

    companion object {
        const val SECTOR = 512
        internal const val BLOCK = 1024 * 1024
        private const val PROGRESS_STEP = 4L * BLOCK
        private const val FIRST_CREDIT = 512L * BLOCK
        private const val CREDIT_PER_BYTE = 4L

        /** Bei diesen Formaten wird der Inhalt selbst durchgelesen; bei allen anderen fällt ein fremdes Stück darin nicht auf. */
        private val CONTENT_CHECKED = setOf("jpg", "png", "gif", "flac", "ogg", "ogv", "opus", "mp3", "gz")
        internal const val NOTE_LAYOUT = "Geprüft ist nur der Aufbau. Lag die Datei zerstückelt, können fremde Teile darin sein."
        private const val BAD_SINGLE = 64
        private const val BAD_LONG = 64L * BLOCK

        internal fun nextSector(offset: Long): Long =
            if (offset > Long.MAX_VALUE - SECTOR) Long.MAX_VALUE else (offset + SECTOR - 1) / SECTOR * SECTOR
    }
}
