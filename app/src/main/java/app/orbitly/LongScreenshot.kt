package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import kotlin.math.abs

/**
 * Langer Screenshot: scrollt den Bildschirm über die Bedienungshilfe nach unten, holt nach jedem
 * Schritt ein Bild und setzt die Bilder zusammen. Den Ablauf steuert [LongShotRun]; eine Leiste oben kündigt an,
 * zeigt den Fortschritt und bietet „Stopp“. Für jedes Bild wird sie unsichtbar.
 *
 * Zusammengesetzt wird nur der Bereich zwischen Statusleiste und Navigationsleiste. Den Versatz
 * zwischen zwei Bildern sucht [findShift] über einen Streifen im mittleren Bereich. Feste Elemente
 * der App (Kopfleiste, Tab-Leiste) erscheinen deshalb nur einmal oben beziehungsweise können doppelt
 * auftauchen, wenn sie am unteren Rand kleben.
 */
class LongScreenshot(
    context: Context,
    private val capture: CaptureService,
    private val a11y: FloatAccessibilityService,
    private val isAlive: () -> Boolean,
    /** Kommt genau einmal auf dem Hauptthread, sobald kein Bild mehr geholt wird: Button wieder einblenden. */
    private val onCaptured: () -> Unit,
) : LongShotPorts<Bitmap> {
    companion object {
        const val MAX_HEIGHT = 16000
    }

    private class Stitched(val bitmap: Bitmap, val frames: Int, val unsureSeams: Int, val cutAtHeight: Boolean)

    private val app = context.applicationContext

    // Eigener Handler: Der des Dienstes wird beim Beenden geleert, dann bliebe der Ablauf mittendrin stehen.
    private val main = Handler(Looper.getMainLooper())
    private val bar = CaptureBarOverlay(app)
    private val run = LongShotRun(this)
    private var hiddenAt = 0L
    private var top = 0
    private var bottom = 0

    fun start() {
        bar.show(LongShotText.ANNOUNCE, buttonText = "Stopp", onButton = { run.stop() })
        run.start()
    }

    // --- Schritte des Ablaufs ---

    override fun post(delayMs: Long, block: () -> Unit) {
        main.postDelayed({ block() }, delayMs)
    }

    override fun scroll(onDone: (Boolean) -> Unit) = a11y.scrollDown(capture.screenWidth, capture.screenHeight, onDone)

    override fun hideBar() {
        hiddenAt = SystemClock.uptimeMillis()
        bar.setInvisible(true)
    }

    override fun showBar(frames: Int) {
        bar.setText(LongShotText.progress(frames))
        bar.setInvisible(false)
    }

    // Ohne Leiste ändert das Ausblenden nichts am Bildschirm, dann kommt auf einer ruhigen Seite auch kein neues Bild.
    override fun frameIsFresh(): Boolean = !bar.isShown || capture.lastFrameAt >= hiddenAt

    override fun alive(): Boolean = isAlive()

    override fun grab(): Bitmap? = capture.grab()

    override fun release(frame: Bitmap) = frame.recycle()

    /** Nach einer Drehung hat das Bild andere Maße und lässt sich nicht anfügen. */
    override fun fits(first: Bitmap, next: Bitmap): Boolean = next.width == first.width && next.height == first.height

    override fun same(last: Bitmap, next: Bitmap): Boolean {
        setBand(last)
        return isSame(last, next)
    }

    override fun finished(frames: List<Bitmap>, end: LongShotEnd) {
        // Zuerst der Button: Was danach schiefgeht, darf ihn nicht unsichtbar lassen.
        try {
            onCaptured()
        } finally {
            bar.remove()
        }
        if (frames.isEmpty()) {
            toast(LongShotText.nothing(end))
            return
        }
        toast("Langer Screenshot wird gespeichert …")
        Thread {
            val messages = try {
                store(frames, end)
            } catch (e: Throwable) {
                // z. B. zu wenig Arbeitsspeicher für das lange Bild
                listOf(LongShotText.nothing(LongShotEnd.FAILED))
            }
            main.post { messages.forEach { toast(it) } }
        }.start()
    }

    private fun store(frames: List<Bitmap>, end: LongShotEnd): List<String> {
        val result = try {
            stitch(frames)
        } finally {
            frames.forEach { it.recycle() }
        }
        if (result == null) return listOf(LongShotText.nothing(LongShotEnd.FAILED))
        val uri = ScreenshotStore.save(app, result.bitmap)
        result.bitmap.recycle()
        if (uri == null) return listOf(ScreenshotStore.SAVE_FAILED)
        return LongShotText.saved(end, result.frames, result.unsureSeams, result.cutAtHeight, MAX_HEIGHT)
    }

    private fun toast(text: String) {
        Toast.makeText(app, text, Toast.LENGTH_LONG).show()
    }

    // --- Bilder vergleichen und zusammensetzen ---

    private fun setBand(frame: Bitmap) {
        top = systemBar("status_bar_height")
        bottom = frame.height - systemBar("navigation_bar_height")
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

    private fun stitch(frames: List<Bitmap>): Stitched? {
        val first = frames.firstOrNull() ?: return null
        setBand(first)
        val w = first.width
        val bandH = bottom - top
        if (bandH <= 0) return null

        val nominal = (first.height * FloatAccessibilityService.SWIPE_FRACTION).toInt()
        val shifts = mutableListOf<Int>()
        var unsure = 0
        var total = bandH
        var cut = false
        for (k in 0 until frames.size - 1) {
            val m = findShift(frames[k], frames[k + 1], w, bandH, nominal)
            if (total + m.shift > MAX_HEIGHT) {
                cut = true
                break
            }
            shifts += m.shift
            total += m.shift
            if (!m.certain) unsure++
        }

        val out = Bitmap.createBitmap(w, total, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(first, Rect(0, top, w, bottom), Rect(0, 0, w, bandH), null)
        var y = bandH
        shifts.forEachIndexed { k, s ->
            canvas.drawBitmap(frames[k + 1], Rect(0, bottom - s, w, bottom), Rect(0, y, w, y + s), null)
            y += s
        }
        return Stitched(out, shifts.size + 1, unsure, cut)
    }

    private fun findShift(a: Bitmap, b: Bitmap, w: Int, bandH: Int, nominal: Int): ShiftMatcher.Match {
        val fallback = ShiftMatcher.Match(nominal.coerceIn(1, bandH), certain = false)
        if (ShiftMatcher.maxShift(bandH) < 8) return fallback
        val aPix = IntArray(w * bandH)
        a.getPixels(aPix, 0, w, 0, top, w, bandH)
        val bPix = IntArray(w * ShiftMatcher.STRIP_H)
        // Ein leerer Streifen (Absatzlücke) passt an viele Stellen: dann einen anderen nehmen, statt zu raten.
        var best: ShiftMatcher.Match? = null
        for (stripTop in ShiftMatcher.stripTops(bandH)) {
            b.getPixels(bPix, 0, w, 0, top + stripTop, w, ShiftMatcher.STRIP_H)
            val m = ShiftMatcher.match(aPix, bPix, w, bandH, nominal, stripTop)
            if (m.certain) return m
            if (best == null) best = m
        }
        return best ?: fallback
    }

    private fun systemBar(name: String): Int {
        val res = app.resources
        val id = res.getIdentifier(name, "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 0
    }
}

/** Reine Versatz-Suche zwischen zwei Bildern (Pixelfelder, ohne Android-Abhängigkeit; testbar). */
object ShiftMatcher {
    const val STRIP_H = 32
    private const val COL_STEP = 6
    private const val ROW_STEP = 2
    private const val MIN_SHIFT = 8

    /** Mittlere Abweichung je Bildpunkt (Summe der drei Farben), ab der ein Treffer nicht mehr zählt. */
    private const val MAX_ERROR = 40

    /** Liegt eine andere Stelle so dicht am besten Treffer, ist er nicht eindeutig. */
    private const val AMBIGUOUS_ERROR = 2

    /** Direkte Nachbarzeilen ähneln sich immer und zählen nicht als andere Stelle. */
    private const val NEIGHBOUR_ROWS = 4

    /** [certain] ist falsch, wenn der Versatz nur geschätzt ist: kein guter oder kein eindeutiger Treffer. */
    data class Match(val shift: Int, val certain: Boolean)

    fun stripTop(bandH: Int): Int = (bandH * 0.35f).toInt()
    fun maxShift(bandH: Int, stripTop: Int = stripTop(bandH)): Int = bandH - stripTop - STRIP_H

    /** Streifen in der Reihenfolge, in der sie versucht werden. Alle lassen Platz für den üblichen Wischweg. */
    fun stripTops(bandH: Int): List<Int> =
        listOf(stripTop(bandH)) + listOf(0.42f, 0.28f, 0.48f, 0.22f).map { (bandH * it).toInt() }

    /** Nur der Versatz aus [match]. */
    fun find(aPix: IntArray, bPix: IntArray, w: Int, bandH: Int, nominal: Int): Int =
        match(aPix, bPix, w, bandH, nominal).shift

    /**
     * Sucht, um wie viele Zeilen der Inhalt von Bild a ([aPix], w × bandH) nach Bild b nach oben gerutscht ist.
     * Der Streifen [bPix] (w × [STRIP_H], aus b ab [stripTop]) wird in a gesucht. Bei gleich guten Treffern gewinnt
     * der, der dem Wischweg [nominal] am nächsten liegt; ist kein Treffer gut genug, gilt [nominal].
     * Beides ist geschätzt und wird als nicht sicher gemeldet.
     */
    fun match(
        aPix: IntArray,
        bPix: IntArray,
        w: Int,
        bandH: Int,
        nominal: Int,
        stripTop: Int = stripTop(bandH),
    ): Match {
        val maxShift = maxShift(bandH, stripTop)
        val fallback = nominal.coerceIn(1, bandH)
        if (maxShift < MIN_SHIFT) return Match(fallback, certain = false)
        val samples = ((STRIP_H + ROW_STEP - 1) / ROW_STEP) * ((w + COL_STEP - 1) / COL_STEP)

        var bestErr = Long.MAX_VALUE
        var bestShift = fallback
        for (s in MIN_SHIFT..maxShift) {
            val err = error(aPix, bPix, w, stripTop + s, limit = bestErr) ?: continue
            if (err < bestErr || (err == bestErr && abs(s - nominal) < abs(bestShift - nominal))) {
                bestErr = err
                bestShift = s
            }
        }
        if (bestErr == Long.MAX_VALUE || bestErr / samples > MAX_ERROR) return Match(fallback, certain = false)
        val limit = bestErr + samples.toLong() * AMBIGUOUS_ERROR
        val ambiguous = (MIN_SHIFT..maxShift).any { s ->
            abs(s - bestShift) > NEIGHBOUR_ROWS && error(aPix, bPix, w, stripTop + s, limit) != null
        }
        return Match(bestShift, certain = !ambiguous)
    }

    /** Abweichung des Streifens von a ab Zeile [row], oder null, sobald sie über [limit] liegt. */
    private fun error(aPix: IntArray, bPix: IntArray, w: Int, row: Int, limit: Long): Long? {
        var err = 0L
        var r = 0
        while (r < STRIP_H) {
            val aRow = (row + r) * w
            val bRow = r * w
            var x = 0
            while (x < w) {
                val p = aPix[aRow + x]
                val q = bPix[bRow + x]
                err += abs((p shr 16 and 255) - (q shr 16 and 255)) +
                    abs((p shr 8 and 255) - (q shr 8 and 255)) +
                    abs((p and 255) - (q and 255))
                x += COL_STEP
            }
            if (err > limit) return null
            r += ROW_STEP
        }
        return err
    }
}
