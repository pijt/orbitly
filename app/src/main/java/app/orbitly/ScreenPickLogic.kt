package app.orbitly

import java.net.URLEncoder

/** Art eines erkannten Objekts unter dem Zeiger. */
enum class ScreenPickKind { IMAGE, TEXT }

/**
 * Erkanntes Objekt in Bildschirmpixeln (rechts/unten exklusiv wie android.graphics.Rect).
 * [text] ist bei TEXT der Inhalt, bei IMAGE ggf. die Bildbeschreibung.
 */
data class ScreenPickTarget(
    val kind: ScreenPickKind,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val text: String = "",
    val className: String = "",
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height.toLong()
    fun contains(x: Float, y: Float): Boolean = x >= left && x < right && y >= top && y < bottom
}

enum class ScreenPickPhase { IDLE, POINTING, REGION, MENU, ENDED }

/** Was die Oberfläche nach einem Fingerereignis tun muss. */
enum class ScreenPickEffect { NONE, TARGET_CHANGED, BEGIN_REGION, UPDATE_REGION, FINISH_REGION, SHOW_MENU, CANCEL }

/** Einträge des kleinen Menüs am Rahmen. */
enum class ScreenPickMenuItem(val label: String) {
    COPY_TEXT("Text kopieren"),
    SHARE_TEXT("Text teilen"),
    SEARCH("Suchen"),
    MORE("Mehr"),
    AS_SCREENSHOT("Als Screenshot"),
    SAVE_IMAGE("Bild speichern"),
    COPY_IMAGE("Bild kopieren"),
    SHARE_IMAGE("Bild teilen"),
}

/** Reine Rechenlogik des Auswahl-Modus (ohne Android). */
object ScreenPickLogic {
    /** Wartezeit ohne Erkennung, bis das Weiterbewegen einen Bereich aufzieht (Schlüssel screenpick_dwell_ms). */
    const val DWELL_DEFAULT_MS = 400
    const val DWELL_MIN_MS = 150
    const val DWELL_MAX_MS = 2000

    /** Mindestabstand von Abfragen der Bedienungshilfe beim Bewegen. */
    const val QUERY_INTERVAL_MS = 60L

    /** So lange wartet das Loslassen höchstens auf die letzte Antwort der Bedienungshilfe. */
    const val RELEASE_LOOKUP_MS = 300L

    /** Höchstlänge des erkannten Textes im Hinweis neben dem Finger. */
    const val HINT_TEXT_MAX = 40

    fun clampDwellMs(v: Int): Int = v.coerceIn(DWELL_MIN_MS, DWELL_MAX_MS)

    /**
     * Startet das sofortige Ziehen den Auswahl-Modus? Nur wenn der Modus an ist, keine Handschrift-Geste
     * die Spur braucht und die Wischrichtung keiner Aktion zugeordnet ist (belegte Wischgesten gehen vor).
     */
    fun shouldStart(enabled: Boolean, handwritingEnabled: Boolean, swipeDirectionAssigned: Boolean): Boolean =
        enabled && !handwritingEnabled && !swipeDirectionAssigned

    /**
     * Ordnet einen Knoten ein: Bild (Klasse enthält "Image", oder Blatt ohne Text mit Beschreibung)
     * oder Text; sonst null (kein Kandidat).
     */
    fun classify(className: String, text: String, description: String, isLeaf: Boolean): ScreenPickKind? {
        if (className.contains("Image")) return ScreenPickKind.IMAGE
        if (text.isNotBlank()) return ScreenPickKind.TEXT
        if (isLeaf && description.isNotBlank()) return ScreenPickKind.IMAGE
        return null
    }

    /** Kleinste Bounds, die den Punkt enthalten; bei Gleichstand das zuletzt gelistete (liegt weiter oben). */
    fun chooseTarget(candidates: List<ScreenPickTarget>, x: Float, y: Float): ScreenPickTarget? {
        var best: ScreenPickTarget? = null
        for (c in candidates) {
            if (!c.contains(x, y) || c.width <= 0 || c.height <= 0) continue
            val b = best
            if (b == null || c.area <= b.area) best = c
        }
        return best
    }

    /**
     * OCR-Wörter → Zeile unter dem Punkt: das Wort am Punkt (mit [padPx] Toleranz) und seine
     * Nachbarn in derselben Zeile, solange die Lücke höchstens eine Zeilenhöhe beträgt.
     */
    fun ocrLineAt(words: List<ScreenPickTarget>, x: Float, y: Float, padPx: Int = 8): ScreenPickTarget? {
        val hit = words
            .filter { x >= it.left - padPx && x < it.right + padPx && y >= it.top - padPx && y < it.bottom + padPx }
            .minByOrNull { it.area } ?: return null
        val sameLine = words.filter {
            val cy = (it.top + it.bottom) / 2
            cy >= hit.top && cy < hit.bottom
        }.sortedBy { it.left }
        val maxGap = hit.height
        val idx = sameLine.indexOf(hit)
        if (idx < 0) return hit.copy(kind = ScreenPickKind.TEXT)
        var from = idx
        while (from > 0 && sameLine[from].left - sameLine[from - 1].right <= maxGap) from--
        var to = idx
        while (to < sameLine.size - 1 && sameLine[to + 1].left - sameLine[to].right <= maxGap) to++
        val part = sameLine.subList(from, to + 1)
        return ScreenPickTarget(
            kind = ScreenPickKind.TEXT,
            left = part.minOf { it.left },
            top = part.minOf { it.top },
            right = part.maxOf { it.right },
            bottom = part.maxOf { it.bottom },
            text = part.joinToString(" ") { it.text },
        )
    }

    /** Menüeinträge je Art des Ziels. */
    fun menuFor(kind: ScreenPickKind): List<ScreenPickMenuItem> = when (kind) {
        ScreenPickKind.TEXT -> listOf(
            ScreenPickMenuItem.COPY_TEXT,
            ScreenPickMenuItem.SHARE_TEXT,
            ScreenPickMenuItem.SEARCH,
            ScreenPickMenuItem.MORE,
        )
        ScreenPickKind.IMAGE -> listOf(
            ScreenPickMenuItem.AS_SCREENSHOT,
            ScreenPickMenuItem.SAVE_IMAGE,
            ScreenPickMenuItem.COPY_IMAGE,
            ScreenPickMenuItem.SHARE_IMAGE,
        )
    }

    /**
     * Liest bis zu [attempts] Mal, solange nichts kommt und [stopped] nicht gilt. Während eines Fensterwechsels
     * gibt die Bedienungshilfe kurz gar nichts her; dann hilft ein zweiter Versuch nach [pause].
     */
    fun <T> readUntilFound(attempts: Int, stopped: () -> Boolean, pause: () -> Unit, read: () -> List<T>): List<T> {
        for (i in 0 until attempts) {
            if (i > 0) pause()
            if (stopped()) return emptyList()
            val found = read()
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    /** Suchadresse aus einer Vorlage mit %s (wie die Browser-Suchmaschine). */
    fun searchUrl(template: String, text: String): String =
        template.replace("%s", URLEncoder.encode(text.trim().take(200), "UTF-8"))

    /**
     * Obere Kante des Menüs: unter dem Rahmen, sonst darüber, sonst am unteren Rand.
     * [minTop] und [screenHeight] begrenzen die nutzbare Fläche (ohne Leisten und Kamera-Ausschnitt).
     */
    fun menuTop(
        targetTop: Int,
        targetBottom: Int,
        menuHeight: Int,
        screenHeight: Int,
        gap: Int,
        minTop: Int = 0,
    ): Int {
        val below = (targetBottom + gap).coerceAtLeast(minTop)
        if (below + menuHeight <= screenHeight) return below
        val above = minOf(targetTop, screenHeight) - gap - menuHeight
        if (above >= minTop) return above
        return (screenHeight - menuHeight - gap).coerceAtLeast(minTop)
    }

    /** Linke Kante des Menüs: mittig zum Ziel, zwischen [minLeft] und [screenWidth] gehalten. */
    fun menuLeft(targetCenterX: Int, menuWidth: Int, screenWidth: Int, minLeft: Int = 0): Int =
        (targetCenterX - menuWidth / 2).coerceIn(minLeft, (screenWidth - menuWidth).coerceAtLeast(minLeft))

    /** Verteilt Elemente der Breiten [widths] auf Zeilen, die höchstens [maxWidth] breit sind (Indizes je Zeile). */
    fun wrapRows(widths: List<Int>, maxWidth: Int, gap: Int): List<List<Int>> {
        val rows = mutableListOf<MutableList<Int>>()
        var used = 0
        widths.forEachIndexed { i, w ->
            val row = rows.lastOrNull()
            if (row == null || used + gap + w > maxWidth) {
                rows.add(mutableListOf(i))
                used = w
            } else {
                row.add(i)
                used += gap + w
            }
        }
        return rows
    }

    /** Hinweis neben dem Finger: was gerade erkannt ist und was als Nächstes geht. */
    fun pointerHint(target: ScreenPickTarget?, dwellReached: Boolean): String = when {
        dwellReached -> "Weiterziehen, um einen Bereich zu wählen"
        target == null -> "Kurz halten, dann Bereich ziehen"
        target.kind == ScreenPickKind.IMAGE -> "Bild – loslassen für das Menü"
        else -> {
            val t = target.text.replace(Regex("\\s+"), " ").trim()
            val short = if (t.length > HINT_TEXT_MAX) t.take(HINT_TEXT_MAX).trimEnd() + "…" else t
            "Text „$short“ – loslassen für das Menü"
        }
    }
}

/**
 * Zustandsmaschine des Auswahl-Modus. Ablauf: [start] beim Ziehen, [move] je Fingerbewegung
 * (mit dem Ergebnis der Erkennung am Punkt), [dwellElapsed] wenn die Wartezeit ohne Erkennung abgelaufen ist,
 * [release] beim Loslassen.
 *
 * - Ziel erkannt + Loslassen → SHOW_MENU.
 * - Nichts erkannt + Warten + Weiterbewegen → Bereich ab dem Wartepunkt (BEGIN_REGION, UPDATE_REGION, FINISH_REGION).
 * - Nichts erkannt, nicht gewartet oder nicht weiterbewegt + Loslassen → CANCEL.
 */
class ScreenPickMachine(
    val dwellMs: Long = ScreenPickLogic.DWELL_DEFAULT_MS.toLong(),
    private val slopPx: Float = 24f,
) {
    var phase: ScreenPickPhase = ScreenPickPhase.IDLE
        private set
    var target: ScreenPickTarget? = null
        private set
    var x: Float = 0f
        private set
    var y: Float = 0f
        private set

    /** Startecke des Bereichs (Punkt des Wartens); gültig ab [dwellReached]. */
    var anchorX: Float = 0f
        private set
    var anchorY: Float = 0f
        private set
    var dwellReached: Boolean = false
        private set

    /** true, wenn der letzte [move] den Ruhepunkt verschoben hat oder das Ziel verloren ging: Warte-Timer neu starten. */
    var restMoved: Boolean = false
        private set

    private var restX = 0f
    private var restY = 0f

    /** Muss ein Warte-Timer laufen? */
    fun needsDwellTimer(): Boolean = phase == ScreenPickPhase.POINTING && target == null && !dwellReached

    fun start(startX: Float, startY: Float, hit: ScreenPickTarget?): ScreenPickEffect {
        phase = ScreenPickPhase.POINTING
        x = startX
        y = startY
        restX = startX
        restY = startY
        target = hit
        dwellReached = false
        restMoved = true
        return if (hit != null) ScreenPickEffect.TARGET_CHANGED else ScreenPickEffect.NONE
    }

    fun move(newX: Float, newY: Float, hit: ScreenPickTarget?): ScreenPickEffect {
        x = newX
        y = newY
        restMoved = false
        when (phase) {
            ScreenPickPhase.REGION -> return ScreenPickEffect.UPDATE_REGION
            ScreenPickPhase.POINTING -> Unit
            else -> return ScreenPickEffect.NONE
        }
        if (dwellReached) {
            return if (dist(newX, newY, anchorX, anchorY) > slopPx) {
                phase = ScreenPickPhase.REGION
                ScreenPickEffect.BEGIN_REGION
            } else {
                ScreenPickEffect.NONE
            }
        }
        if (dist(newX, newY, restX, restY) > slopPx) {
            restX = newX
            restY = newY
            restMoved = true
        }
        val changed = hit != target
        if (target != null && hit == null) {
            // Ziel verlassen: Ab hier beginnt das Warten, auch wenn der Finger kaum weiterwandert.
            restX = newX
            restY = newY
            restMoved = true
        }
        target = hit
        return if (changed) ScreenPickEffect.TARGET_CHANGED else ScreenPickEffect.NONE
    }

    /** Wartezeit abgelaufen. true, wenn nichts erkannt ist und der Punkt zur Startecke wurde. */
    fun dwellElapsed(): Boolean {
        if (!needsDwellTimer()) return false
        dwellReached = true
        anchorX = x
        anchorY = y
        return true
    }

    fun release(upX: Float, upY: Float): ScreenPickEffect {
        x = upX
        y = upY
        return when (phase) {
            ScreenPickPhase.REGION -> {
                phase = ScreenPickPhase.ENDED
                ScreenPickEffect.FINISH_REGION
            }
            ScreenPickPhase.POINTING -> if (target != null) {
                phase = ScreenPickPhase.MENU
                ScreenPickEffect.SHOW_MENU
            } else {
                phase = ScreenPickPhase.ENDED
                ScreenPickEffect.CANCEL
            }
            else -> ScreenPickEffect.NONE
        }
    }

    /** Abbruch (Zurücktippen, Berührung abgebrochen). */
    fun cancel(): ScreenPickEffect {
        if (phase == ScreenPickPhase.IDLE || phase == ScreenPickPhase.ENDED) return ScreenPickEffect.NONE
        phase = ScreenPickPhase.ENDED
        return ScreenPickEffect.CANCEL
    }

    /** Menü wurde geschlossen (Eintrag gewählt oder abgebrochen). */
    fun menuClosed() {
        if (phase == ScreenPickPhase.MENU) phase = ScreenPickPhase.ENDED
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float =
        Math.hypot((ax - bx).toDouble(), (ay - by).toDouble()).toFloat()
}
