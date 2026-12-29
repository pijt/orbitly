package app.orbitly

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reine Rechenlogik der Bereichsauswahl „von hier nach da“ (ohne Android). */
object RegionSelectLogic {

    /** Kleinere Auswahl gilt als Abbruch (Pixel je Seite). */
    const val MIN_SIZE_PX = 24

    /** Rechteck in ganzen Pixeln; right/bottom sind exklusiv. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /**
     * Normalisiert zwei beliebige Punkte zu einem Rechteck (egal in welche Richtung gezogen)
     * und begrenzt es auf [0, screenW] × [0, screenH].
     */
    fun normalize(x1: Float, y1: Float, x2: Float, y2: Float, screenW: Int, screenH: Int): Box {
        fun cx(v: Float) = v.roundToInt().coerceIn(0, max(0, screenW))
        fun cy(v: Float) = v.roundToInt().coerceIn(0, max(0, screenH))
        val a = cx(x1)
        val b = cx(x2)
        val c = cy(y1)
        val d = cy(y2)
        return Box(min(a, b), min(c, d), max(a, b), max(c, d))
    }

    /** Gleiches für ein vorhandenes Rechteck (z. B. Objekt-Bounds), Ränder dürfen vertauscht sein. */
    fun normalize(left: Int, top: Int, right: Int, bottom: Int, screenW: Int, screenH: Int): Box =
        normalize(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), screenW, screenH)

    /** Zu klein (eine Seite unter [minSize]) gilt als Abbruch. */
    fun isTooSmall(box: Box, minSize: Int = MIN_SIZE_PX): Boolean =
        box.width < minSize || box.height < minSize

    /** Größenanzeige, z. B. „640 × 480“. */
    fun sizeText(box: Box): String = "${box.width} × ${box.height}"

    /** Größenanzeige in Bitmap-Pixeln, z. B. „1280 × 960“. */
    fun sizeText(box: Box, screenW: Int, screenH: Int, bitmapW: Int, bitmapH: Int): String =
        sizeText(toBitmap(box, screenW, screenH, bitmapW, bitmapH))

    /** Seitenverhältnis als gekürzter Bruch, z. B. 640 × 480 → „4:3“; bei leerer Box „–“. */
    fun ratioText(box: Box): String {
        if (box.width <= 0 || box.height <= 0) return "–"
        val g = gcd(box.width, box.height)
        return "${box.width / g}:${box.height / g}"
    }

    /**
     * Rechnet ein Rechteck in Bildschirmkoordinaten in Bitmap-Koordinaten um
     * (Capture-Auflösung kann von der Fenstergröße abweichen). Ergebnis liegt immer
     * innerhalb des Bitmaps und ist mindestens 1 × 1 groß, solange das Bitmap nicht leer ist.
     */
    fun toBitmap(box: Box, screenW: Int, screenH: Int, bitmapW: Int, bitmapH: Int): Box {
        if (screenW <= 0 || screenH <= 0 || bitmapW <= 0 || bitmapH <= 0) return Box(0, 0, 0, 0)
        val sx = bitmapW.toDouble() / screenW
        val sy = bitmapH.toDouble() / screenH
        val left = (box.left * sx).roundToInt().coerceIn(0, bitmapW - 1)
        val top = (box.top * sy).roundToInt().coerceIn(0, bitmapH - 1)
        val right = (box.right * sx).roundToInt().coerceIn(left + 1, bitmapW)
        val bottom = (box.bottom * sy).roundToInt().coerceIn(top + 1, bitmapH)
        return Box(left, top, right, bottom)
    }

    /** Hat sich der Zeiger seit dem Start so weit bewegt, dass ein Rechteck entsteht? */
    fun hasMoved(startX: Float, startY: Float, x: Float, y: Float, thresholdPx: Float): Boolean =
        abs(x - startX) >= thresholdPx || abs(y - startY) >= thresholdPx

    /** Ankündigung in der Aktionsleiste, dass ohne Auswahl nach [timeoutMs] gespeichert wird. */
    fun autoSaveText(timeoutMs: Long): String =
        "Ohne Auswahl wird nach ${(timeoutMs + 999) / 1000} s automatisch gespeichert."

    /** Lage eines Bildes in einer Ansicht: linke obere Ecke und Maßstab (Bildpixel → Ansicht). */
    data class Fit(val left: Float, val top: Float, val scale: Float)

    /** Bild mittig und ohne Verzerrung in die Ansicht einpassen; null, wenn eine Seite leer ist. */
    fun fitInside(bitmapW: Int, bitmapH: Int, viewW: Int, viewH: Int): Fit? {
        if (bitmapW <= 0 || bitmapH <= 0 || viewW <= 0 || viewH <= 0) return null
        val scale = min(viewW.toFloat() / bitmapW, viewH.toFloat() / bitmapH)
        return Fit((viewW - bitmapW * scale) / 2f, (viewH - bitmapH * scale) / 2f, scale)
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = a
        var y = b
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return max(1, x)
    }
}
