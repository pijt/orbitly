package app.orbitly

import kotlin.math.max
import kotlin.math.min

/** Lage und Größe schwebender Fenster innerhalb der freien Fläche (ohne Leisten und Kamera-Ausschnitt). Ohne Android. */
object WindowAreaLogicR18 {

    enum class Grip { NONE, LEFT, RIGHT }

    /** Fenster (x, y, w, h) ganz in [area] holen. Ist die Fläche kleiner als das Mindestmaß, gewinnt die Fläche. */
    fun fit(x: Int, y: Int, w: Int, h: Int, minW: Int, minH: Int, area: ScreenPickArea): IntArray {
        val r = WindowGeometry.fitBounds(
            x - area.left, y - area.top, w, h,
            min(minW, area.width), min(minH, area.height), area.width, area.height,
        )
        return intArrayOf(r[0] + area.left, r[1] + area.top, r[2], r[3])
    }

    /** Position beim Verschieben: das Fenster verlässt die freie Fläche nicht. */
    fun move(x: Int, y: Int, w: Int, h: Int, area: ScreenPickArea): Pair<Int, Int> =
        shift(WindowGeometry.clampPosition(x - area.left, y - area.top, w, h, area.width, area.height), area)

    /** Am Rand der freien Fläche einrasten. */
    fun snap(x: Int, y: Int, w: Int, h: Int, area: ScreenPickArea, threshold: Int): Pair<Int, Int> =
        shift(WindowGeometry.snap(x - area.left, y - area.top, w, h, area.width, area.height, threshold), area)

    /** Kugel am näheren seitlichen Rand der freien Fläche. */
    fun bubble(x: Int, y: Int, size: Int, area: ScreenPickArea): Pair<Int, Int> =
        shift(WindowGeometry.bubblePosition(x - area.left, y - area.top, size, area.width, area.height), area)

    /** Größe über die rechte untere Ecke; die linke obere Ecke bleibt stehen. */
    fun resizeRight(x: Int, y: Int, w: Int, h: Int, dx: Int, dy: Int, minW: Int, minH: Int, area: ScreenPickArea): IntArray {
        val (nw, nh) = WindowGeometry.clampSize(w + dx, h + dy, minW, minH, area.right - x, area.bottom - y)
        return intArrayOf(x, y, nw, nh)
    }

    /** Größe über die linke untere Ecke; die rechte obere Ecke bleibt stehen. */
    fun resizeLeft(x: Int, y: Int, w: Int, h: Int, dx: Int, dy: Int, minW: Int, minH: Int, area: ScreenPickArea): IntArray {
        val (nx, nw) = WindowGeometry.resizeFromLeft(x - area.left, w, dx, minW)
        val (_, nh) = WindowGeometry.clampSize(w, h + dy, minW, minH, area.width, area.bottom - y)
        return intArrayOf(nx + area.left, y, nw, nh)
    }

    /** Welche untere Ecke der Finger trifft (Kantenlänge [corner]). */
    fun grip(x: Float, y: Float, w: Int, h: Int, corner: Int): Grip = when {
        y <= h - corner -> Grip.NONE
        x > w - corner -> Grip.RIGHT
        x < corner -> Grip.LEFT
        else -> Grip.NONE
    }

    private fun shift(p: Pair<Int, Int>, area: ScreenPickArea) = (p.first + area.left) to (p.second + area.top)
}

/** Wann ein offenes Fenster Tastatur und Zurück-Taste hat. Ohne Android. */
object WindowFocusLogicR18 {
    fun flags(flags: Int, focusable: Boolean, notFocusableFlag: Int): Int =
        if (focusable) flags and notFocusableFlag.inv() else flags or notFocusableFlag

    /**
     * Berührung außerhalb des Fensters: gibt es Tastatur und Zurück ab? Bei fremden Apps meldet Android (0, 0),
     * bei eigenen Fenstern den echten Punkt. Nur der Flow-Button ([keep] = links, oben, rechts, unten) zählt nicht als „außerhalb“.
     */
    fun releases(rawX: Float, rawY: Float, keep: IntArray?): Boolean {
        if (keep == null || (rawX == 0f && rawY == 0f)) return true
        return !(rawX >= keep[0] && rawY >= keep[1] && rawX < keep[2] && rawY < keep[3])
    }
}

/** Beschriftung der Kugeln minimierter Fenster. Ohne Android. */
object WindowBubbleLogicR18 {
    /** Kürzel des Inhalts; leer = nichts verraten, dann bleibt nur die Fensternummer. */
    fun base(browser: Boolean, host: String, secret: Boolean): String {
        if (secret) return ""
        if (!browser) return "Zw"
        val name = host.lowercase().removePrefix("www.").filter { it.isLetterOrDigit() }.take(2)
        return if (name.isEmpty()) "Br" else name.replaceFirstChar { it.uppercase() }
    }

    /** Eindeutige Beschriftungen: Gleiche Kürzel bekommen die Fensternummer dazu. [items] = Nummer und Kürzel. */
    fun labels(items: List<Pair<Int, String>>): List<String> = items.map { (number, base) ->
        if (base.isEmpty() || items.count { it.second == base } > 1) "$base$number" else base
    }

    /** Text zum Vorlesen. */
    fun description(number: Int, browser: Boolean, title: String, secret: Boolean): String {
        val start = "Minimiertes Fenster $number"
        return when {
            secret -> start
            !browser -> "$start: Zwischenablage"
            title.isBlank() -> "$start: Browser"
            else -> "$start: Browser, ${title.trim()}"
        }
    }

    /** Schriftgröße, mit der der Text höchstens drei Viertel der Kugel breit ist. */
    fun textSize(bubble: Float, widthAtFull: Float, full: Float): Float =
        if (widthAtFull <= bubble * 0.75f || widthAtFull <= 0f) full else full * bubble * 0.75f / widthAtFull
}

/** Wer den gemeinsamen Browser zeigt und welcher Tab dabei erscheint. Ohne Android. */
object WindowShareLogicR18 {
    enum class Page { OWN, CURRENT, NEW }

    /** Tab für ein Fenster, das den Browser übernimmt. */
    fun page(ownAlive: Boolean, currentUsedElsewhere: Boolean): Page = when {
        ownAlive -> Page.OWN
        currentUsedElsewhere -> Page.NEW
        else -> Page.CURRENT
    }

    /** Nachfolger beim Schließen: vorderstes sichtbares Fenster mit Browser-Reiter, sonst das vorderste minimierte. [order]: hinterstes zuerst. */
    fun <W> heir(order: List<W>, onBrowser: (W) -> Boolean, minimized: (W) -> Boolean): W? {
        val candidates = order.filter(onBrowser)
        return candidates.lastOrNull { !minimized(it) } ?: candidates.lastOrNull()
    }

    /** Ein nur für das Fenster geöffneter, unbenutzter Tab geht mit dem Fenster zu. Alles andere bleibt offen. */
    fun closesPage(unused: Boolean, usedElsewhere: Boolean, tabCount: Int): Boolean =
        unused && !usedElsewhere && tabCount > 1
}
