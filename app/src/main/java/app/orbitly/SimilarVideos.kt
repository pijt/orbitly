package app.orbitly

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import java.io.File

/**
 * Reine Logik der Video-Ähnlichkeit (ohne Android-Klassen).
 *
 * Je Video eine Liste von Bild-Kennungen (dHash, siehe [ImageHash]). Ein Bild gilt als passend, wenn seine Kennung
 * mindestens [FRAME_PERCENT] Prozent mit dem Gegenstück übereinstimmt. Einfarbige Bilder (z. B. schwarz) liefern keine
 * Kennung (null) und zählen nie als passend.
 *
 * Ähnlichkeit zweier Videos = Anteil passender Bilder an den vergleichbaren Bildern (beide Kennungen vorhanden).
 * Damit ein einzelnes passendes Bild nicht genügt, müssen mindestens die Hälfte der verglichenen Positionen
 * vergleichbar sein, sonst gibt es kein Ergebnis.
 */
object VideoHash {
    const val FRAME_PERCENT = 90
    const val MINUTE_STEP_SEC = 60
    const val MAX_MINUTE_FRAMES = 60
    const val FIXED_COUNT = 5

    /** Zeitpunkte (ms) im Modus FEST: ca. 1 s, 25 %, 50 %, 75 %, Ende minus 1 s. Immer 5 Stellen (Dauer <= 0: keine). */
    fun fixedPositionsMs(durationMs: Long): LongArray {
        if (durationMs <= 0) return LongArray(0)
        val last = durationMs - 1
        return longArrayOf(
            1000L.coerceAtMost(last),
            durationMs / 4,
            durationMs / 2,
            durationMs * 3 / 4,
            (durationMs - 1000).coerceIn(0, last),
        )
    }

    /** Zeitpunkte (ms) im Modus MINUTEN: 0, 60 s, 120 s, ... unterhalb der Dauer, höchstens [MAX_MINUTE_FRAMES]. */
    fun minutePositionsMs(durationMs: Long): LongArray {
        if (durationMs <= 0) return LongArray(0)
        val n = ((durationMs - 1) / (MINUTE_STEP_SEC * 1000L) + 1).coerceAtMost(MAX_MINUTE_FRAMES.toLong()).toInt()
        return LongArray(n) { it * MINUTE_STEP_SEC * 1000L }
    }

    /** Kennung eines 9x8-Graubilds oder null, wenn das Bild fast einfarbig ist. */
    fun frameHash(gray9x8: IntArray): Long? = if (ImageHash.isFlat(gray9x8)) null else ImageHash.dHash(gray9x8)

    /** Ergebnis eines Vergleichs: ganze Prozent und Startindex der kürzeren Liste in der längeren (bei gleicher Ausrichtung 0). */
    class Score(val percent: Int, val offsetIndex: Int)

    private fun score(short: List<Long?>, long: List<Long?>, start: Int, maxDist: Int): Int? {
        val m = short.size
        if (m == 0) return null
        var comparable = 0
        var matches = 0
        for (i in 0 until m) {
            val a = short[i]
            val b = long[start + i]
            if (a == null || b == null) continue
            comparable++
            if (ImageHash.hamming(a, b) <= maxDist) matches++
        }
        if (comparable == 0 || comparable * 2 < m) return null
        return matches * 100 / comparable
    }

    /** Gleiche Position gegen gleiche Position, über die kürzere der beiden Listen. null = nicht vergleichbar. */
    fun aligned(a: List<Long?>, b: List<Long?>): Int? {
        val n = minOf(a.size, b.size)
        return score(a.subList(0, n), b.subList(0, n), 0, ImageHash.maxDistance(FRAME_PERCENT))
    }

    /**
     * Ausschnitt: die kürzere Liste wird über alle Positionen der längeren geschoben, bester Versatz gewinnt
     * (Gleichstand: kleinster Versatz). Bei gleich langen Listen gibt es nur Versatz 0.
     */
    fun slide(a: List<Long?>, b: List<Long?>): Score? {
        val short = if (a.size <= b.size) a else b
        val long = if (a.size <= b.size) b else a
        val maxDist = ImageHash.maxDistance(FRAME_PERCENT)
        var best: Score? = null
        for (k in 0..(long.size - short.size)) {
            val p = score(short, long, k, maxDist) ?: continue
            if (best == null || p > best.percent) best = Score(p, k)
        }
        return best
    }
}

/**
 * Android-Teil der Video-Ähnlichkeit: Einzelbilder per MediaMetadataRetriever holen und hashen.
 * Speicher: Hash-Listen je Datei in einem LruCache (Schlüssel Pfad+Größe+geändert+Art).
 */
object SimilarVideos {
    /** Bild-Kennungen eines Videos. [hashes] kann null-Einträge haben (Bild nicht lesbar oder einfarbig). */
    class Frames(val durationSec: Int, val hashes: List<Long?>)

    private val cache = LruCache<String, Frames>(5000)
    private const val FW = 72
    private const val FH = 64

    /** [minutes] = true: Stellen alle 60 s, sonst die 5 festen Stellen. null = Datei nicht lesbar. */
    fun framesOf(path: String, minutes: Boolean, isCancelled: () -> Boolean): Frames? {
        val f = File(path)
        val key = "$path|${f.length()}|${f.lastModified()}|${if (minutes) "M" else "F"}"
        cache.get(key)?.let { return it }
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(path)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            val positions = if (minutes) VideoHash.minutePositionsMs(durMs) else VideoHash.fixedPositionsMs(durMs)
            if (positions.isEmpty()) return null
            val hashes = ArrayList<Long?>(positions.size)
            for (ms in positions) {
                if (isCancelled()) return null
                hashes += frameHashAt(mmr, ms)
            }
            val result = Frames((durMs / 1000).toInt(), hashes)
            cache.put(key, result)
            return result
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun frameHashAt(mmr: MediaMetadataRetriever, ms: Long): Long? {
        val bmp: Bitmap = runCatching {
            mmr.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, FW, FH)
        }.getOrNull() ?: return null
        try {
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return null
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            val gray = ImageHash.resample(IntArray(px.size) { ImageHash.gray(px[it]) }, w, h)
            return VideoHash.frameHash(gray)
        } finally {
            bmp.recycle()
        }
    }
}
