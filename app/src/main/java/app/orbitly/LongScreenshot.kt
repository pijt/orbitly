package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import kotlin.math.abs

/**
 * Langer Screenshot: scrollt den Bildschirm über die Bedienungshilfe nach unten, holt nach jedem
 * Schritt ein Bild und setzt die Bilder zusammen.
 *
 * Zusammengesetzt wird nur der Bereich zwischen Statusleiste und Navigationsleiste. Den Versatz
 * zwischen zwei Bildern sucht [findShift] über einen Streifen im mittleren Bereich. Feste Elemente
 * der App (Kopfleiste, Tab-Leiste) erscheinen deshalb nur einmal oben beziehungsweise können doppelt
 * auftauchen, wenn sie am unteren Rand kleben.
 */
class LongScreenshot(
    private val context: Context,
    private val capture: CaptureService,
    private val a11y: FloatAccessibilityService,
    private val handler: Handler,
    private val onFinished: (Bitmap?) -> Unit,
) {
    companion object {
        private const val MAX_FRAMES = 12
        private const val MAX_HEIGHT = 16000
        private const val SETTLE_MS = 700L

        /** Meldet Android das Ende einer Wischgeste nicht, geht es nach dieser Zeit mit den Bildern bis dahin zu Ende. */
        private const val SWIPE_TIMEOUT_MS = 3000L
    }

    private val frames = mutableListOf<Bitmap>()
    private val top: Int = systemBar("status_bar_height")
    private val bottom: Int = capture.screenHeight - systemBar("navigation_bar_height")

    fun start() {
        val first = capture.grab()
        if (first == null) {
            onFinished(null)
            return
        }
        frames.add(first)
        scrollNext()
    }

    private fun scrollNext() {
        if (frames.size >= MAX_FRAMES) {
            finish()
            return
        }
        // Genau eine Antwort je Wisch zählt: die der Geste oder das Zeitlimit.
        var answered = false
        val timeout = Runnable {
            if (!answered) {
                answered = true
                finish()
            }
        }
        handler.postDelayed(timeout, SWIPE_TIMEOUT_MS)
        a11y.scrollDown(capture.screenWidth, capture.screenHeight) { ok ->
            if (answered) return@scrollDown
            answered = true
            handler.removeCallbacks(timeout)
            if (!ok) {
                finish()
            } else {
                handler.postDelayed({
                    val next = capture.grab()
                    if (next == null || !fits(next) || isSame(frames.last(), next)) {
                        next?.recycle()
                        finish()
                    } else {
                        frames.add(next)
                        scrollNext()
                    }
                }, SETTLE_MS)
            }
        }
    }

    /** Nach einer Drehung hat das Bild andere Maße und lässt sich nicht anfügen. */
    private fun fits(next: Bitmap): Boolean =
        next.width == frames[0].width && next.height == frames[0].height && bottom <= next.height

    private fun finish() {
        Thread {
            val result = try {
                stitch()
            } catch (e: Throwable) {
                null
            }
            frames.forEach { it.recycle() }
            frames.clear()
            handler.post { onFinished(result) }
        }.start()
    }

    /** Wahr, wenn sich der Inhalt zwischen den beiden Bildern praktisch nicht geändert hat (Ende erreicht). */
    private fun isSame(a: Bitmap, b: Bitmap): Boolean {
        if (a.width != b.width || a.height != b.height) return false
        var same = 0
        var total = 0
        var y = top
        while (y < bottom) {
            var x = 0
            while (x < a.width) {
                total++
                if (close(a.getPixel(x, y), b.getPixel(x, y))) same++
                x += 24
            }
            y += 24
        }
        return total > 0 && same.toDouble() / total > 0.995
    }

    private fun close(p: Int, q: Int): Boolean =
        abs(Color.red(p) - Color.red(q)) < 12 &&
            abs(Color.green(p) - Color.green(q)) < 12 &&
            abs(Color.blue(p) - Color.blue(q)) < 12

    private fun stitch(): Bitmap? {
        val n = frames.size
        if (n == 0) return null
        val w = frames[0].width
        val bandH = bottom - top
        if (bandH <= 0) return null
        if (n == 1) return Bitmap.createBitmap(frames[0], 0, top, w, bandH)

        val nominal = (capture.screenHeight * FloatAccessibilityService.SWIPE_FRACTION).toInt()
        val shifts = IntArray(n - 1)
        var usedPairs = 0
        var total = bandH
        for (k in 0 until n - 1) {
            val s = findShift(frames[k], frames[k + 1], w, bandH, nominal)
            if (total + s > MAX_HEIGHT) break
            shifts[k] = s
            total += s
            usedPairs++
        }

        val out = Bitmap.createBitmap(w, total, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(frames[0], Rect(0, top, w, bottom), Rect(0, 0, w, bandH), null)
        var y = bandH
        for (k in 0 until usedPairs) {
            val s = shifts[k]
            canvas.drawBitmap(frames[k + 1], Rect(0, bottom - s, w, bottom), Rect(0, y, w, y + s), null)
            y += s
        }
        return out
    }

    private fun findShift(a: Bitmap, b: Bitmap, w: Int, bandH: Int, nominal: Int): Int {
        val stripH = ShiftMatcher.STRIP_H
        val stripTop = ShiftMatcher.stripTop(bandH)
        if (ShiftMatcher.maxShift(bandH) < 8) return nominal.coerceIn(1, bandH)
        val aPix = IntArray(w * bandH)
        a.getPixels(aPix, 0, w, 0, top, w, bandH)
        val bPix = IntArray(w * stripH)
        b.getPixels(bPix, 0, w, 0, top + stripTop, w, stripH)
        return ShiftMatcher.find(aPix, bPix, w, bandH, nominal)
    }

    private fun systemBar(name: String): Int {
        val res = context.resources
        val id = res.getIdentifier(name, "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 0
    }
}

/** Reine Versatz-Suche zwischen zwei Bildern (Pixelfelder, ohne Android-Abhängigkeit außer Color; testbar). */
object ShiftMatcher {
    const val STRIP_H = 32
    private const val COL_STEP = 6
    private const val ROW_STEP = 2

    fun stripTop(bandH: Int): Int = (bandH * 0.35f).toInt()
    fun maxShift(bandH: Int): Int = bandH - stripTop(bandH) - STRIP_H

    /**
     * Sucht, um wie viele Zeilen der Inhalt von Bild a ([aPix], w × bandH) nach Bild b nach oben gerutscht ist.
     * Der Streifen [bPix] (w × [STRIP_H], aus b ab [stripTop]) wird in a gesucht. Bei gleich guten Treffern gewinnt
     * der, der dem Wischweg [nominal] am nächsten liegt; ist kein Treffer gut genug, gilt [nominal].
     */
    fun find(aPix: IntArray, bPix: IntArray, w: Int, bandH: Int, nominal: Int): Int {
        val stripTop = stripTop(bandH)
        val maxShift = maxShift(bandH)
        val fallback = nominal.coerceIn(1, bandH)
        if (maxShift < 8) return fallback
        val samples = ((STRIP_H + ROW_STEP - 1) / ROW_STEP) * ((w + COL_STEP - 1) / COL_STEP)

        var bestErr = Long.MAX_VALUE
        var bestShift = fallback
        for (s in 8..maxShift) {
            var err = 0L
            var r = 0
            var aborted = false
            while (r < STRIP_H && !aborted) {
                val aRow = (stripTop + s + r) * w
                val bRow = r * w
                var x = 0
                while (x < w) {
                    val p = aPix[aRow + x]
                    val q = bPix[bRow + x]
                    err += abs(Color.red(p) - Color.red(q)) +
                        abs(Color.green(p) - Color.green(q)) +
                        abs(Color.blue(p) - Color.blue(q))
                    x += COL_STEP
                }
                if (err > bestErr) aborted = true
                r += ROW_STEP
            }
            if (aborted) continue
            if (err < bestErr || (err == bestErr && abs(s - nominal) < abs(bestShift - nominal))) {
                bestErr = err
                bestShift = s
            }
        }
        val average = if (bestErr == Long.MAX_VALUE) Long.MAX_VALUE else bestErr / samples
        return if (average > 40) fallback else bestShift
    }
}
