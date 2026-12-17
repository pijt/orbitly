package app.orbitly

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File

/**
 * Reine Logik der Foto-Ähnlichkeit (ohne Android-Klassen).
 *
 * Kennung: dHash mit 64 Bit auf einem 9x8-Graubild (Bit = linker Nachbar dunkler als rechter Nachbar).
 * Ein pHash gibt es nicht (war nur optional).
 *
 * Schwelle: Prozent = (64 - Hamming-Abstand) / 64. Aus der Prozent-Schwelle folgt ein größter Abstand ([maxDistance]).
 *
 * Suche ohne blindes O(n²): Mehrfach-Index nach dem Schubfachprinzip. Ist der größte Abstand d, wird die Kennung in d+1
 * Bitbereiche geteilt. Zwei Kennungen mit Abstand <= d stimmen in mindestens einem Bereich vollständig überein.
 * Verglichen werden nur Bilder, die in einem Bereich dieselben Bits haben. Das ist exakt, es wird nichts verpasst
 * (keine Näherung). Ab d+1 > 16 (Schwelle unter 75 %) wären die Bereiche zu kurz, dann wird blind jedes Paar verglichen.
 */
object ImageHash {
    const val W = 9
    const val H = 8
    const val BITS = 64
    private const val MAX_CHUNKS = 16
    private const val FLAT_RANGE = 8

    /** Grauwert 0..255 aus ARGB (Alpha wird ignoriert). */
    fun gray(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (299 * r + 587 * g + 114 * b) / 1000
    }

    /** Verkleinert ein Graubild ([w] x [h], Zeile für Zeile) per Mittelwert je Zielzelle auf [tw] x [th]. */
    fun resample(gray: IntArray, w: Int, h: Int, tw: Int = W, th: Int = H): IntArray {
        require(w > 0 && h > 0 && gray.size >= w * h) { "Pixelfeld passt nicht zur Größe" }
        val out = IntArray(tw * th)
        for (ty in 0 until th) {
            val y0 = ty * h / th
            val y1 = maxOf(y0 + 1, (ty + 1) * h / th).coerceAtMost(h)
            for (tx in 0 until tw) {
                val x0 = tx * w / tw
                val x1 = maxOf(x0 + 1, (tx + 1) * w / tw).coerceAtMost(w)
                var sum = 0L
                for (y in y0 until y1) for (x in x0 until x1) sum += gray[y * w + x]
                out[ty * tw + tx] = (sum / ((y1 - y0) * (x1 - x0))).toInt()
            }
        }
        return out
    }

    /** dHash aus einem fertigen 9x8-Graubild (72 Werte). */
    fun dHash(gray9x8: IntArray): Long {
        require(gray9x8.size == W * H) { "9x8 Werte erwartet" }
        var hash = 0L
        for (y in 0 until H) for (x in 0 until W - 1) {
            if (gray9x8[y * W + x] < gray9x8[y * W + x + 1]) hash = hash or (1L shl (y * H + x))
        }
        return hash
    }

    /** dHash eines beliebig großen Graubilds. */
    fun hash(gray: IntArray, w: Int, h: Int): Long = dHash(resample(gray, w, h))

    /** Fast einfarbiges 9x8-Bild (Spanne unter 8): trägt keine Information. */
    fun isFlat(gray9x8: IntArray): Boolean = (gray9x8.maxOrNull() ?: 0) - (gray9x8.minOrNull() ?: 0) < FLAT_RANGE

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Ähnlichkeit in ganzen Prozent (abgerundet). */
    fun percentOf(distance: Int): Int = (BITS - distance) * 100 / BITS

    /** Größter Hamming-Abstand, der die Schwelle [minPercent] noch erfüllt. Abstand <= Ergebnis  <=>  Prozent >= minPercent. */
    fun maxDistance(minPercent: Int): Int = BITS * (100 - minPercent.coerceIn(0, 100)) / 100

    /** Paar-Ergebnis: Indizes in der Eingabe, Hamming-Abstand. */
    class HashPair(val a: Int, val b: Int, val distance: Int)

    /**
     * Alle Paare mit Abstand <= [maxDist]. Exakt, siehe Kopfkommentar. [isCancelled] wird regelmäßig geprüft,
     * bei Abbruch kommt die bis dahin gefundene Teilliste zurück.
     */
    fun similarPairs(hashes: LongArray, maxDist: Int, isCancelled: () -> Boolean = { false }): List<HashPair> {
        val n = hashes.size
        val out = ArrayList<HashPair>()
        val k = maxDist + 1
        if (k > MAX_CHUNKS) {
            for (i in 0 until n) {
                if (i % 64 == 0 && isCancelled()) return out
                for (j in i + 1 until n) {
                    val d = hamming(hashes[i], hashes[j])
                    if (d <= maxDist) out += HashPair(i, j, d)
                }
            }
            return out
        }
        val lo = IntArray(k) { it * BITS / k }
        val hi = IntArray(k) { (it + 1) * BITS / k }
        fun chunk(h: Long, c: Int): Long {
            val len = hi[c] - lo[c]
            val v = h ushr lo[c]
            return if (len >= 64) v else v and ((1L shl len) - 1)
        }
        var steps = 0
        for (c in 0 until k) {
            val buckets = HashMap<Long, ArrayList<Int>>()
            for (i in 0 until n) buckets.getOrPut(chunk(hashes[i], c)) { ArrayList() } += i
            for (list in buckets.values) {
                for (x in 0 until list.size) {
                    if (++steps % 256 == 0 && isCancelled()) return out
                    val i = list[x]
                    for (y in x + 1 until list.size) {
                        val j = list[y]
                        val d = hamming(hashes[i], hashes[j])
                        if (d > maxDist) continue
                        // nur im ersten gemeinsamen Bereich melden, damit kein Paar doppelt entsteht
                        var earlier = false
                        for (e in 0 until c) if (chunk(hashes[i], e) == chunk(hashes[j], e)) { earlier = true; break }
                        if (!earlier) out += HashPair(minOf(i, j), maxOf(i, j), d)
                    }
                }
            }
        }
        return out
    }
}

/**
 * Android-Teil der Foto-Ähnlichkeit: Bild speicherschonend lesen und hashen.
 * Es wird nur der Pixelinhalt gelesen, die EXIF-Drehung wird NICHT berücksichtigt (ein gedrehtes Foto mit EXIF-Drehung
 * gilt also nach seinen gespeicherten Pixeln). Transparenz wird ignoriert.
 */
object SimilarImages {
    private val cache = LruCache<String, Long>(20000)

    /** dHash der Datei oder null, wenn sie sich nicht als Bild lesen lässt. Ergebnis wird je Pfad+Größe+geändert gemerkt. */
    fun hashOf(path: String): Long? {
        val f = File(path)
        val key = "$path|${f.length()}|${f.lastModified()}"
        cache.get(key)?.let { return it }
        val h = runCatching { decodeAndHash(path) }.getOrNull() ?: return null
        cache.put(key, h)
        return h
    }

    private fun decodeAndHash(path: String): Long? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (w / (sample * 2) >= 4 * ImageHash.W * 2 && h / (sample * 2) >= 4 * ImageHash.H * 2) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
        try {
            val bw = bmp.width
            val bh = bmp.height
            val px = IntArray(bw * bh)
            bmp.getPixels(px, 0, bw, 0, 0, bw, bh)
            val gray = IntArray(px.size) { ImageHash.gray(px[it]) }
            return ImageHash.hash(gray, bw, bh)
        } finally {
            bmp.recycle()
        }
    }
}
