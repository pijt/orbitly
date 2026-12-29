package app.orbitly

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Was der Finger im Zuschnitt gegriffen hat. */
enum class ScreenPickCropGrip(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false,
) {
    /** Außerhalb: neue Auswahl. */
    NEW,

    /** Im Inneren: Auswahl verschieben. */
    MOVE,
    LEFT(left = true),
    TOP(top = true),
    RIGHT(right = true),
    BOTTOM(bottom = true),
    TOP_LEFT(left = true, top = true),
    TOP_RIGHT(right = true, top = true),
    BOTTOM_LEFT(left = true, bottom = true),
    BOTTOM_RIGHT(right = true, bottom = true),
}

/** Auswahl im Zuschnitt in Bildpixeln. */
data class ScreenPickCropBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** Reine Rechenlogik des Zuschnitts: Griff treffen, ziehen, verschieben, neu aufziehen (ohne Android). */
object ScreenPickCropLogic {

    /**
     * Was liegt unter dem Finger? [reach] ist die Reichweite der Griffe. Sie gilt nach außen voll, nach innen
     * höchstens für ein Drittel der Seite, damit sich auch eine kleine Auswahl noch verschieben lässt.
     */
    fun gripAt(box: ScreenPickCropBox?, x: Float, y: Float, reach: Float): ScreenPickCropGrip {
        if (box == null) return ScreenPickCropGrip.NEW
        if (x < box.left - reach || x > box.right + reach || y < box.top - reach || y > box.bottom + reach) {
            return ScreenPickCropGrip.NEW
        }
        val inX = min(reach, box.width / 3f)
        val inY = min(reach, box.height / 3f)
        val l = x <= box.left + inX
        val r = !l && x >= box.right - inX
        val t = y <= box.top + inY
        val b = !t && y >= box.bottom - inY
        return ScreenPickCropGrip.entries.first {
            if (l || r || t || b) it.left == l && it.right == r && it.top == t && it.bottom == b
            else it == ScreenPickCropGrip.MOVE
        }
    }

    /**
     * Auswahl nach dem Ziehen von (downX, downY) nach (x, y). [start] ist die Auswahl beim Aufsetzen.
     * Das Ergebnis liegt im Bild (0..w, 0..h). Kanten bleiben mindestens [minSize] auseinander;
     * eine neue Auswahl darf beim Aufziehen kleiner sein.
     */
    fun drag(
        grip: ScreenPickCropGrip,
        start: ScreenPickCropBox?,
        downX: Float,
        downY: Float,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        minSize: Float,
    ): ScreenPickCropBox {
        if (grip == ScreenPickCropGrip.NEW || start == null) {
            val ax = downX.coerceIn(0f, w)
            val ay = downY.coerceIn(0f, h)
            val bx = x.coerceIn(0f, w)
            val by = y.coerceIn(0f, h)
            return ScreenPickCropBox(min(ax, bx), min(ay, by), max(ax, bx), max(ay, by))
        }
        val dx = x - downX
        val dy = y - downY
        if (grip == ScreenPickCropGrip.MOVE) {
            val left = (start.left + dx).coerceIn(0f, max(0f, w - start.width))
            val top = (start.top + dy).coerceIn(0f, max(0f, h - start.height))
            return ScreenPickCropBox(left, top, left + start.width, top + start.height)
        }
        return ScreenPickCropBox(
            left = if (grip.left) (start.left + dx).coerceIn(0f, max(0f, start.right - minSize)) else start.left,
            top = if (grip.top) (start.top + dy).coerceIn(0f, max(0f, start.bottom - minSize)) else start.top,
            right = if (grip.right) (start.right + dx).coerceIn(min(w, start.left + minSize), w) else start.right,
            bottom = if (grip.bottom) (start.bottom + dy).coerceIn(min(h, start.top + minSize), h) else start.bottom,
        )
    }

    /** Nur getippt oder winzig: gilt nicht als Auswahl. */
    fun isTooSmall(box: ScreenPickCropBox, minSize: Float): Boolean =
        abs(box.width) < minSize || abs(box.height) < minSize
}
