package app.orbitly

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Ein Punkt einer gezeichneten Spur (Bildschirmkoordinaten, y nach unten). */
data class HwPoint(val x: Float, val y: Float)

/**
 * Ein Zeichen (Kreis, Haken, Buchstabe ...) mit einer oder mehreren Vorlagen.
 * [key] ist stabil und dient als Schlüssel für die Aktionszuordnung.
 * Die Vorlagen sind bereits normalisiert ([HandwritingRecognizer.normalize]).
 */
data class HwGlyph(val key: String, val name: String, val builtin: Boolean, val variants: List<List<HwPoint>>)

/** Erkennung nach dem $1-Verfahren (Template-Vergleich), ohne Abhängigkeiten. Reine Rechenlogik. */
object HandwritingRecognizer {
    const val RESAMPLE_N = 64
    const val SIZE = 250.0

    /** Spur ist "gerade" (dann ist es ein normales Wischen), wenn Weg <= Faktor * Abstand Anfang-Ende. */
    const val STRAIGHT_RATIO = 1.25

    /** Winkelspielraum beim Vergleich in Grad (Zeichen bleiben richtungsgebunden, kein Drehen wie beim Original-$1). */
    private const val ANGLE_RANGE = 15.0
    private const val ANGLE_PRECISION = 2.0
    private val PHI = 0.5 * (-1.0 + sqrt(5.0))

    fun pathLength(p: List<HwPoint>): Double {
        var d = 0.0
        for (i in 1 until p.size) d += hypot((p[i].x - p[i - 1].x).toDouble(), (p[i].y - p[i - 1].y).toDouble())
        return d
    }

    /** Gerade genug für ein normales Wischen? */
    fun isStraight(p: List<HwPoint>): Boolean {
        if (p.size < 2) return true
        val end = hypot((p.last().x - p.first().x).toDouble(), (p.last().y - p.first().y).toDouble())
        val len = pathLength(p)
        if (len <= 0.0) return true
        return end > 0.0 && len <= STRAIGHT_RATIO * end
    }

    fun resample(points: List<HwPoint>, n: Int = RESAMPLE_N): List<HwPoint> {
        val interval = pathLength(points) / (n - 1)
        val pts = points.toMutableList()
        val out = mutableListOf(pts[0])
        var acc = 0.0
        var i = 1
        while (i < pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val d = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())
            if (d > 0.0 && acc + d >= interval) {
                val t = ((interval - acc) / d).toFloat()
                val q = HwPoint(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))
                out.add(q)
                pts.add(i, q)
                acc = 0.0
            } else {
                acc += d
            }
            i++
        }
        while (out.size < n) out.add(pts.last())
        return out.take(n)
    }

    /**
     * Spur vergleichbar machen: auf [RESAMPLE_N] Punkte gleichmäßig verteilt, auf Kantenlänge [SIZE]
     * skaliert (Seitenverhältnis bleibt), Schwerpunkt im Ursprung. Null bei unbrauchbarer Spur.
     */
    fun normalize(points: List<HwPoint>): List<HwPoint>? {
        if (points.size < 2 || pathLength(points) < 1e-3) return null
        val r = resample(points)
        val minX = r.minOf { it.x }; val maxX = r.maxOf { it.x }
        val minY = r.minOf { it.y }; val maxY = r.maxOf { it.y }
        val side = max(maxX - minX, maxY - minY)
        if (side < 1e-3f) return null
        val k = (SIZE / side).toFloat()
        val s = r.map { HwPoint(it.x * k, it.y * k) }
        val cx = s.sumOf { it.x.toDouble() } / s.size
        val cy = s.sumOf { it.y.toDouble() } / s.size
        return s.map { HwPoint((it.x - cx).toFloat(), (it.y - cy).toFloat()) }
    }

    private fun pathDistance(a: List<HwPoint>, b: List<HwPoint>): Double {
        var d = 0.0
        for (i in a.indices) d += hypot((a[i].x - b[i].x).toDouble(), (a[i].y - b[i].y).toDouble())
        return d / a.size
    }

    private fun rotate(p: List<HwPoint>, rad: Double): List<HwPoint> {
        val c = cos(rad); val s = sin(rad)
        return p.map { HwPoint((it.x * c - it.y * s).toFloat(), (it.x * s + it.y * c).toFloat()) }
    }

    private fun distanceAtAngle(a: List<HwPoint>, b: List<HwPoint>, deg: Double) =
        pathDistance(rotate(a, deg * PI / 180.0), b)

    /** Goldener Schnitt über den Winkelbereich (wie im $1-Verfahren). */
    private fun distanceAtBestAngle(a: List<HwPoint>, b: List<HwPoint>): Double {
        var lo = -ANGLE_RANGE
        var hi = ANGLE_RANGE
        var x1 = PHI * lo + (1 - PHI) * hi
        var f1 = distanceAtAngle(a, b, x1)
        var x2 = (1 - PHI) * lo + PHI * hi
        var f2 = distanceAtAngle(a, b, x2)
        while (abs(hi - lo) > ANGLE_PRECISION) {
            if (f1 < f2) {
                hi = x2; x2 = x1; f2 = f1
                x1 = PHI * lo + (1 - PHI) * hi
                f1 = distanceAtAngle(a, b, x1)
            } else {
                lo = x1; x1 = x2; f1 = f2
                x2 = (1 - PHI) * lo + PHI * hi
                f2 = distanceAtAngle(a, b, x2)
            }
        }
        return minOf(f1, f2)
    }

    /** Ähnlichkeit 0..1 zwischen zwei normalisierten Spuren (1 = gleich). */
    fun score(candidate: List<HwPoint>, template: List<HwPoint>): Double {
        val half = 0.5 * sqrt(2.0 * SIZE * SIZE)
        return (1.0 - distanceAtBestAngle(candidate, template) / half).coerceIn(0.0, 1.0)
    }

    data class Result(val glyph: HwGlyph, val score: Double)

    /** Bestes Zeichen für die Spur, oder null, wenn keines [minScore] erreicht. */
    fun recognize(points: List<HwPoint>, glyphs: List<HwGlyph>, minScore: Double = HandwritingLogic.MIN_SCORE): Result? {
        val c = normalize(points) ?: return null
        var best: Result? = null
        for (g in glyphs) {
            for (v in g.variants) {
                val s = score(c, v)
                if (best == null || s > best.score) best = Result(g, s)
            }
        }
        return best?.takeIf { it.score >= minScore }
    }
}

/** Eingebaute Zeichen. Vorlagen als Linienzug in Einheitskoordinaten (y nach unten). */
object HandwritingBuiltins {
    private fun glyph(key: String, name: String, vararg variants: List<HwPoint>) =
        HwGlyph(key, name, true, variants.map { HandwritingRecognizer.normalize(it)!! })

    private fun poly(vararg xy: Float): List<HwPoint> =
        List(xy.size / 2) { HwPoint(xy[it * 2], xy[it * 2 + 1]) }

    /** Kreis; Startpunkt und Richtung sind wählbar, deshalb Vorlagen für 8 Startpunkte in beiden Richtungen. */
    private fun circle(clockwise: Boolean, startDeg: Int): List<HwPoint> =
        (0..48).map {
            val a = (startDeg + (if (clockwise) 1 else -1) * it * 360.0 / 48.0) * PI / 180.0
            HwPoint(cos(a).toFloat(), (-sin(a)).toFloat())
        }

    private fun arcC(): List<HwPoint> =
        (0..36).map {
            val a = (45.0 + it * 270.0 / 36.0) * PI / 180.0
            HwPoint(cos(a).toFloat(), (-sin(a)).toFloat())
        }

    val all: List<HwGlyph> = listOf(
        glyph(
            "builtin:circle", "Kreis",
            *(listOf(true, false).flatMap { cw -> (0 until 8).map { circle(cw, 90 + it * 45) } }).toTypedArray(),
        ),
        glyph("builtin:check", "Haken", poly(0f, 0.55f, 0.35f, 1f, 1f, 0f)),
        glyph("builtin:C", "C", arcC()),
        glyph("builtin:L", "L", poly(0f, 0f, 0f, 1f, 0.7f, 1f)),
        glyph("builtin:Z", "Z", poly(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)),
        glyph("builtin:V", "V", poly(0f, 0f, 0.5f, 1f, 1f, 0f)),
    )
}

/** Reine Logik rund um Handschrift-Gesten (Auswahl, Speicherformat, Hinweise). */
object HandwritingLogic {
    /** Mindestähnlichkeit für eine Erkennung. Fester Wert, nicht einstellbar. */
    const val MIN_SCORE = 0.80

    /** Mindestzahl Punkte, damit eine Spur überhaupt geprüft wird. */
    const val MIN_POINTS = 6

    /**
     * Treffer für die Spur unter den **belegten** Zeichen (Aktion ungleich NONE), sonst null.
     * Gerade Spuren sind Wischen und werden nie als Zeichen gewertet.
     */
    fun match(
        points: List<HwPoint>,
        glyphs: List<HwGlyph>,
        actionFor: (String) -> GestureAction,
        minScore: Double = MIN_SCORE,
    ): Pair<HwGlyph, GestureAction>? {
        if (points.size < MIN_POINTS || HandwritingRecognizer.isStraight(points)) return null
        val assigned = glyphs.filter { actionFor(it.key) != GestureAction.NONE }
        if (assigned.isEmpty()) return null
        val r = HandwritingRecognizer.recognize(points, assigned, minScore) ?: return null
        return r.glyph to actionFor(r.glyph.key)
    }

    /** Hinweis, wenn belegte Zeichen eine Systemaktion nutzen, die Bedienungshilfe aber aus ist; sonst null. */
    fun accessibilityWarning(glyphs: List<HwGlyph>, actionFor: (String) -> GestureAction, accessibilityOn: Boolean): String? {
        if (accessibilityOn) return null
        val list = glyphs.filter { actionFor(it.key).needsAccessibility }
        if (list.isEmpty()) return null
        return "Hinweis: " + list.joinToString(", ") { it.name } +
            " ist mit einer Systemaktion belegt, die nur mit aktiver Bedienungshilfe funktioniert. Ohne sie passiert nichts."
    }

    private fun cleanName(n: String) = n.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    /** Neues eigenes Zeichen aus einer Spur; null bei leerem Namen oder unbrauchbarer Spur. */
    fun newUserGlyph(name: String, points: List<HwPoint>, key: String): HwGlyph? {
        val n = cleanName(name)
        if (n.isEmpty()) return null
        val v = HandwritingRecognizer.normalize(points) ?: return null
        return HwGlyph(key, n, false, listOf(v))
    }

    /** Eigene Zeichen als Text: eine Zeile je Zeichen "key|name|x,y;x,y;...". */
    fun serialize(glyphs: List<HwGlyph>): String =
        glyphs.filter { !it.builtin && it.variants.isNotEmpty() }.joinToString("\n") { g ->
            g.key + "|" + cleanName(g.name) + "|" + g.variants[0].joinToString(";") { "${it.x},${it.y}" }
        }

    fun parse(text: String): List<HwGlyph> =
        text.lines().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size != 3 || parts[0].isBlank() || parts[1].isBlank()) return@mapNotNull null
            val pts = parts[2].split(';').mapNotNull { s ->
                val xy = s.split(',')
                val x = xy.getOrNull(0)?.toFloatOrNull()
                val y = xy.getOrNull(1)?.toFloatOrNull()
                if (xy.size == 2 && x != null && y != null) HwPoint(x, y) else null
            }
            val v = HandwritingRecognizer.normalize(pts) ?: return@mapNotNull null
            HwGlyph(parts[0], parts[1], false, listOf(v))
        }
}
