package app.orbitly

/** Schnelle Vorauswahl am ersten Byte und Verteilung auf die einzelnen Strukturprüfungen. */
internal class RecCarveFormats(reader: RecCarveReader) {
    private val inflate = RecCarveInflate(reader)
    private val image = RecCarveImage(reader)
    private val media = RecCarveMedia(reader)
    private val audio = RecCarveAudio(reader)
    private val document = RecCarveDocument(reader)
    private val archive = RecCarveArchive(reader, inflate)

    /** Bis hier gehören Funde ohne eigenen Dateianfang schon zu einem gemeldeten Bruchstück. */
    private var mp3Until = 0L
    private var tarUntil = 0L
    private var zipUntil = 0L

    fun close() = inflate.close()

    fun parse(format: Int, start: Long, hit: RecCarveHit): Boolean = when (format) {
        JPEG -> image.jpeg(start, hit)
        PNG -> image.png(start, hit)
        GIF -> image.gif(start, hit)
        BMP -> image.bmp(start, hit)
        RIFF -> media.riff(start, hit)
        BOXES -> media.boxes(start, hit)
        EBML -> media.matroska(start, hit)
        ID3 -> audio.id3(start, hit).also { if (it && hit.extension == "mp3") mp3Until = hit.end }
        MP3 -> start >= mp3Until && audio.mp3(start, start, hit, tagged = false).also { if (it) mp3Until = hit.end }
        FLAC -> audio.flac(start, start, hit)
        OGG -> audio.ogg(start, hit)
        PDF -> document.pdf(start, hit)
        SQLITE -> document.sqlite(start, hit)
        ZIP -> {
            // Ein Eintrag mitten in einem beschädigten Archiv endet an derselben Stelle wie dieses.
            val found = archive.zip(start, hit)
            if (found && hit.quality != RecQuality.GOOD && hit.end == zipUntil) {
                false
            } else {
                if (found) zipUntil = hit.end
                found
            }
        }
        SEVEN_ZIP -> archive.sevenZip(start, hit)
        RAR -> archive.rar(start, hit)
        GZIP -> archive.gzip(start, hit)
        TAR -> start >= tarUntil && archive.tar(start, hit).also { if (it) tarUntil = hit.end }
        else -> false
    }

    companion object {
        const val JPEG = 1
        const val PNG = 2
        const val GIF = 3
        const val BMP = 4
        const val RIFF = 5
        const val BOXES = 6
        const val EBML = 7
        const val ID3 = 8
        const val MP3 = 9
        const val FLAC = 10
        const val OGG = 11
        const val PDF = 12
        const val SQLITE = 13
        const val ZIP = 14
        const val SEVEN_ZIP = 15
        const val RAR = 16
        const val GZIP = 17
        const val TAR = 18

        /** Erstes Byte → es lohnt sich, genauer hinzusehen. */
        private val FIRST = BooleanArray(256).also { t ->
            for (c in "GBRIfO%SP7") t[c.code] = true
            for (v in intArrayOf(0xFF, 0x89, 0x1A, 0x1F, 0x00)) t[v] = true
        }

        /** Formatnummer oder 0. [i] zeigt auf einen Sektoranfang mit mindestens 512 Bytes dahinter. */
        fun preselect(d: ByteArray, i: Int): Int {
            if (FIRST[d[i].toInt() and 0xFF]) {
                val f = byFirst(d, i)
                if (f != 0) return f
            }
            if (d[i + 257] == 'u'.code.toByte() && d[i + 258] == 's'.code.toByte() && at(d, i + 259, "tar")) return TAR
            return 0
        }

        private fun byFirst(d: ByteArray, i: Int): Int {
            val b1 = d[i + 1].toInt() and 0xFF
            return when (d[i].toInt() and 0xFF) {
                0x00 -> when (d[i + 4].toInt()) {
                    'f'.code -> if (at(d, i + 4, "ftyp") || at(d, i + 4, "free")) BOXES else 0
                    'm'.code -> if (at(d, i + 4, "moov") || at(d, i + 4, "mdat")) BOXES else 0
                    'w'.code -> if (at(d, i + 4, "wide")) BOXES else 0
                    's'.code -> if (at(d, i + 4, "skip")) BOXES else 0
                    else -> 0
                }
                0xFF -> when {
                    b1 == 0xD8 -> if (d[i + 2].toInt() == -1) JPEG else 0
                    // Schicht III, gültige Version.
                    b1 and 0xE6 == 0xE2 && b1 and 0x18 != 0x08 -> MP3
                    else -> 0
                }
                0x89 -> if (at(d, i + 1, "PNG\r\n") && d[i + 6].toInt() == 0x1A) PNG else 0
                0x1A -> if (b1 == 0x45 && d[i + 2].toInt() and 0xFF == 0xDF && d[i + 3].toInt() and 0xFF == 0xA3) EBML else 0
                0x1F -> if (b1 == 0x8B && d[i + 2].toInt() == 8) GZIP else 0
                'G'.code -> if (at(d, i, "GIF8")) GIF else 0
                'B'.code -> if (b1 == 'M'.code && d[i + 6].toInt() == 0 && d[i + 7].toInt() == 0) BMP else 0
                'R'.code -> if (at(d, i, "RIFF")) RIFF else if (at(d, i, "Rar!\u001A\u0007")) RAR else 0
                'I'.code -> if (at(d, i, "ID3")) ID3 else 0
                'f'.code -> if (at(d, i, "fLaC")) FLAC else 0
                'O'.code -> if (at(d, i, "OggS")) OGG else 0
                '%'.code -> if (at(d, i, "%PDF-")) PDF else 0
                'S'.code -> if (at(d, i, "SQLite format 3\u0000")) SQLITE else 0
                'P'.code -> if (at(d, i, "PK\u0003\u0004")) ZIP else 0
                '7'.code -> if (at(d, i, "7z") && d[i + 2].toInt() and 0xFF == 0xBC && d[i + 3].toInt() and 0xFF == 0xAF) SEVEN_ZIP else 0
                else -> 0
            }
        }

        private fun at(d: ByteArray, i: Int, text: String): Boolean {
            for (k in text.indices) if (d[i + k].toInt() != text[k].code) return false
            return true
        }

        /** Vierbuchstabencode als Zahl, höchstes Byte zuerst. */
        fun code(text: String): Int =
            (text[0].code shl 24) or (text[1].code shl 16) or (text[2].code shl 8) or text[3].code

        fun isPrintable(code: Int): Boolean {
            for (shift in intArrayOf(24, 16, 8, 0)) if ((code ushr shift) and 0xFF !in 0x20..0x7E) return false
            return true
        }
    }
}
