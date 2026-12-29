package app.orbitly

import android.content.Context
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Ein Eintrag im Flow-Menü. */
data class FlowEntry(val id: String, val label: String, val action: GestureAction)

/** Belegbare Einträge des Flow-Menüs. Gespeichert wird die Liste der Aktionsnamen (Präfix `flow_`). */
object FlowMenuModel {
    private const val PREFS = "orbitly_flow"
    private const val KEY = "flow_entries"
    const val MAX_ENTRIES = 8

    val defaults: List<GestureAction> = listOf(
        GestureAction.TEXT_PICKER,
        GestureAction.SCREENSHOT_FULL,
        GestureAction.SCREENSHOT_CROP,
        GestureAction.OPEN_CLIPBOARD,
        GestureAction.TOGGLE_WINDOW,
        GestureAction.HOME,
    )

    private const val KEY_LABELS = "flow_menu_labels"
    private const val KEY_LAYOUT = "flow_menu_layout"

    private var current: List<GestureAction> = defaults
    private var labels: Boolean = true
    private var layoutMode: FlowLayoutMode = FlowLayoutMode.AUTO

    private const val KEY_SIZE = "flow_menu_size"
    private const val KEY_RADIUS = "flow_menu_radius"
    const val DEFAULT_SIZE_DP = 64
    const val DEFAULT_RADIUS_DP = 110
    val SIZE_RANGE_DP = 40..96
    val RADIUS_RANGE_DP = 70..200
    private var sizeDp: Int = DEFAULT_SIZE_DP
    private var radiusDp: Int = DEFAULT_RADIUS_DP

    fun sizeDp(): Int = sizeDp
    fun radiusDp(): Int = radiusDp

    fun setSizeDp(context: Context, value: Int) {
        sizeDp = value.coerceIn(SIZE_RANGE_DP)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SIZE, sizeDp).apply()
    }

    fun setRadiusDp(context: Context, value: Int) {
        radiusDp = value.coerceIn(RADIUS_RANGE_DP)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_RADIUS, radiusDp).apply()
    }

    /**
     * Text der Kugel. Beschriftung an: Kurzname; aus: Kürzel aus zwei Buchstaben. Beides ist je Aktion eindeutig.
     */
    fun bubbleText(action: GestureAction, showLabels: Boolean): String =
        bubbleName(action).let { if (showLabels) it.short else it.code }

    fun showLabels(): Boolean = labels
    fun layoutMode(): FlowLayoutMode = layoutMode
    fun actions(): List<GestureAction> = current

    fun entries(): List<FlowEntry> = current.map { toEntry(it) }

    fun load(context: Context) {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        current = parseActions(raw) ?: defaults
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Gespeicherte, nicht mehr erlaubte Einträge (z. B. FLOW_MENU) bereinigen.
        if (raw != null && serializeActions(current) != raw) {
            p.edit().putString(KEY, serializeActions(current)).apply()
        }
        labels = p.getBoolean(KEY_LABELS, true)
        sizeDp = p.getInt(KEY_SIZE, DEFAULT_SIZE_DP).coerceIn(SIZE_RANGE_DP)
        radiusDp = p.getInt(KEY_RADIUS, DEFAULT_RADIUS_DP).coerceIn(RADIUS_RANGE_DP)
        layoutMode = FlowLayoutMode.parse(p.getString(KEY_LAYOUT, null))
    }

    fun setShowLabels(context: Context, value: Boolean) {
        labels = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LABELS, value).apply()
    }

    fun setLayoutMode(context: Context, mode: FlowLayoutMode) {
        layoutMode = mode
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAYOUT, mode.name).apply()
    }

    /** Setzt Belegung, Beschriftung und Layout auf Standard zurück. */
    fun reset(context: Context) {
        current = defaults
        labels = true
        layoutMode = FlowLayoutMode.AUTO
        sizeDp = DEFAULT_SIZE_DP
        radiusDp = DEFAULT_RADIUS_DP
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).remove(KEY_LABELS).remove(KEY_LAYOUT).remove(KEY_SIZE).remove(KEY_RADIUS).apply()
    }

    /** Setzt nur die Belegung (Einträge und Reihenfolge) auf Standard zurück; Layout, Größe und Beschriftung bleiben. */
    fun resetEntries(context: Context) {
        current = defaults
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    /** Bedienhinweise für den Editor. */
    val editorHints: List<String> = listOf(
        "\u25B2 und \u25BC verschieben einen Eintrag in der Reihenfolge; die Vorschau unten zeigt sofort das Ergebnis.",
        "\u2715 entfernt einen Eintrag. Jede Aktion kann nur einmal im Menü stehen.",
        "Bis zu ${MAX_ENTRIES} Einträge; ab 7 legt die Anordnung „Automatisch“ einen Kreis.",
    )

    /** Hinzufügen ans Ende; ignoriert NONE, Doppelte und mehr als MAX_ENTRIES. */
    fun add(list: List<GestureAction>, action: GestureAction): List<GestureAction> =
        if (action == GestureAction.NONE || action == GestureAction.FLOW_MENU || action in list || list.size >= MAX_ENTRIES) list else list + action

    fun remove(list: List<GestureAction>, index: Int): List<GestureAction> =
        if (index !in list.indices) list else list.filterIndexed { i, _ -> i != index }

    /** Verschiebt den Eintrag um delta Plätze (-1 hoch, +1 runter); außerhalb des Bereichs unverändert. */
    fun move(list: List<GestureAction>, index: Int, delta: Int): List<GestureAction> {
        val to = index + delta
        if (index !in list.indices || to !in list.indices || delta == 0) return list
        val m = list.toMutableList()
        m.add(to, m.removeAt(index))
        return m
    }

    /** Aktionen, die noch hinzugefügt werden können. */
    fun available(list: List<GestureAction>): List<GestureAction> =
        GestureAction.entries.filter { it != GestureAction.NONE && it != GestureAction.FLOW_MENU && it !in list }

    /** Kurzbeschriftung für die Menükugel, für jede Aktion eine andere. */
    fun shortLabel(action: GestureAction): String = bubbleName(action).short

    private class BubbleName(val short: String, val code: String)

    /** Kurzname und Kürzel je Aktion. Ohne else, damit eine neue Aktion hier nicht vergessen wird. */
    private fun bubbleName(action: GestureAction): BubbleName = when (action) {
        GestureAction.NONE -> BubbleName("Keine Aktion", "–")
        GestureAction.TOGGLE_WINDOW -> BubbleName("Hauptfenster", "Hf")
        GestureAction.NEW_WINDOW -> BubbleName("Neues Fenster", "Nf")
        GestureAction.NEXT_WINDOW -> BubbleName("Nächstes Fenster", "Nä")
        GestureAction.CLOSE_ALL_WINDOWS -> BubbleName("Fenster schließen", "Fs")
        GestureAction.BACK -> BubbleName("Zurück", "Zk")
        GestureAction.HOME -> BubbleName("Home", "Ho")
        GestureAction.RECENTS -> BubbleName("Übersicht", "Üb")
        GestureAction.APP_SWITCH -> BubbleName("Letzte App", "La")
        GestureAction.QUICK_SETTINGS -> BubbleName("Schnell-Schalter", "Sc")
        GestureAction.SCREENSHOT_FULL -> BubbleName("Bild ganz", "Bg")
        GestureAction.SCREENSHOT_CROP -> BubbleName("Bereich", "Be")
        GestureAction.SCREENSHOT_LONG -> BubbleName("Langes Bild", "Lb")
        GestureAction.RECORD_TOGGLE -> BubbleName("Aufnahme", "Au")
        GestureAction.VOICE_INPUT -> BubbleName("Spracheingabe", "Sp")
        GestureAction.CLOSE_THIS_APP -> BubbleName("App schließen", "As")
        GestureAction.CLOSE_OTHER_APPS -> BubbleName("Andere schließen", "An")
        GestureAction.OPEN_CLIPBOARD -> BubbleName("Zwischenablage", "Zw")
        GestureAction.TEXT_PICKER -> BubbleName("Text wählen", "Tx")
        GestureAction.FLOATING_PLAYER -> BubbleName("Schwebe-Player", "Pl")
        GestureAction.BURST_SCREENSHOT -> BubbleName("Bilder-Serie", "Bs")
        GestureAction.OPEN_VIDEO_PLAYER -> BubbleName("Videos", "Vi")
        GestureAction.OPEN_FILE_MANAGER -> BubbleName("Dateien", "Da")
        GestureAction.OPEN_GALLERY -> BubbleName("Galerie", "Ga")
        GestureAction.OPEN_MUSIC_PLAYER -> BubbleName("Musik", "Mu")
        GestureAction.OPEN_PRIVATE -> BubbleName("Privat", "Pr")
        GestureAction.FLOW_MENU -> BubbleName("Flow-Menü", "Fm")
    }

    fun setActions(context: Context, actions: List<GestureAction>) {
        current = sanitize(actions)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, serializeActions(current)).apply()
    }

    internal fun toEntry(action: GestureAction) = FlowEntry("flow_" + action.name, action.label, action)

    /** Entfernt NONE und Doppelte, begrenzt auf MAX_ENTRIES. */
    fun sanitize(actions: List<GestureAction>): List<GestureAction> =
        actions.filter { it != GestureAction.NONE && it != GestureAction.FLOW_MENU }.distinct().take(MAX_ENTRIES)

    fun serializeActions(actions: List<GestureAction>): String = actions.joinToString(",") { it.name }

    /** null, wenn nichts gespeichert ist. Unbekannte Namen werden übersprungen. */
    fun parseActions(raw: String?): List<GestureAction>? {
        if (raw == null) return null
        val list = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { name ->
            GestureAction.entries.firstOrNull { it.name == name }
        }
        return sanitize(list)
    }
}

/** Anordnung: AUTO = Fächer, ab 7 Einträgen Kreis; FAN = immer Fächer; CIRCLE = immer Kreis. */
enum class FlowLayoutMode(val label: String) {
    AUTO("Automatisch"), FAN("Fächer"), CIRCLE("Kreis");

    companion object {
        fun parse(raw: String?): FlowLayoutMode = entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/** Mittelpunkt eines Menüeintrags in Bildschirmpixeln. */
data class FlowPoint(val x: Int, val y: Int)

/** Reine Geometrie des aufgefächerten Menüs, ohne Android-Abhängigkeit. */
object FlowMenuGeometry {
    /**
     * Mittelpunkte der Einträge um den Anker. Der Fächer zeigt zur Bildschirmmitte;
     * ab 7 Einträgen wird ein voller Kreis gelegt. Ergebnis liegt immer im Bereich
     * [margin, Breite-margin] x [margin, Höhe-margin].
     */
    fun layout(
        count: Int,
        anchorX: Int,
        anchorY: Int,
        radius: Int,
        screenW: Int,
        screenH: Int,
        margin: Int,
        mode: FlowLayoutMode = FlowLayoutMode.AUTO,
    ): List<FlowPoint> {
        if (count <= 0) return emptyList()
        val classic = layoutClassic(count, anchorX, anchorY, radius, screenW, screenH, margin, mode)
        // Passt alles (nichts geklemmt, keine überlappenden Kugeln), bleibt es beim bisherigen Fächer.
        if (margin <= 0 || !hasConflict(classic, anchorX, anchorY, radius, screenW, screenH, margin)) return classic
        return layoutRings(count, anchorX, anchorY, radius, screenW, screenH, margin)
    }

    /** Kugeln (Durchmesser 2*margin) liegen auf dem Bildschirm und überlappen sich nicht. */
    private fun hasConflict(
        pts: List<FlowPoint>, anchorX: Int, anchorY: Int, radius: Int, screenW: Int, screenH: Int, margin: Int,
    ): Boolean {
        // Geklemmt = Abstand zum Anker weicht vom Radius ab.
        val clamped = pts.any {
            kotlin.math.abs(kotlin.math.hypot((it.x - anchorX).toDouble(), (it.y - anchorY).toDouble()) - radius) > 3.0
        }
        if (clamped) return true
        val minD = 2.0 * margin * 1.05
        for (i in pts.indices) for (j in i + 1 until pts.size) {
            if (kotlin.math.hypot((pts[i].x - pts[j].x).toDouble(), (pts[i].y - pts[j].y).toDouble()) < minD) return true
        }
        return false
    }

    /**
     * Fächer in Ringen: Pro Ring nur die Winkel, bei denen die Kugel ganz auf dem Bildschirm liegt, mit
     * Mindestabstand zwischen den Kugeln. Passt nicht alles auf einen Ring, folgt ein weiterer Ring außen.
     */
    private fun layoutRings(
        count: Int, anchorX: Int, anchorY: Int, radius: Int, screenW: Int, screenH: Int, margin: Int,
    ): List<FlowPoint> {
        val toCenter = atan2((screenH / 2.0 - anchorY), (screenW / 2.0 - anchorX))
        val minChord = 2.0 * margin * 1.1
        val maxStep = PI / 4
        val out = ArrayList<FlowPoint>(count)
        var remaining = count
        var ring = 0
        while (remaining > 0 && ring < 8) {
            val r = radius + ring * minChord
            fun ok(a: Double): Boolean {
                val x = anchorX + r * cos(a)
                val y = anchorY + r * sin(a)
                return x >= margin && x <= screenW - margin && y >= margin && y <= screenH - margin
            }
            val minStep = 2.0 * kotlin.math.asin(kotlin.math.min(1.0, minChord / (2.0 * r)))
            val deg = PI / 180
            // Zusammenhängender erlaubter Winkelbereich, der der Achse am nächsten liegt (relativ zur Achse, in Grad).
            var nearest = Int.MAX_VALUE
            for (d in 0..180) {
                if (ok(toCenter + d * deg)) { nearest = d; break }
                if (ok(toCenter - d * deg)) { nearest = -d; break }
            }
            if (nearest == Int.MAX_VALUE) { ring++; continue }
            var lo = nearest
            while (lo > -180 && ok(toCenter + (lo - 1) * deg)) lo--
            var hi = nearest
            while (hi < 180 && ok(toCenter + (hi + 1) * deg)) hi++
            val full = lo <= -180 && hi >= 180
            val capacity = if (full) (2 * PI / minStep).toInt() else ((hi - lo) * deg / minStep).toInt() + 1
            val n = kotlin.math.min(remaining, kotlin.math.max(1, capacity))
            val angles = if (full) {
                val step = 2 * PI / n
                List(n) { toCenter + step * it }
            } else {
                val span = (hi - lo) * deg
                val step = if (n > 1) kotlin.math.min(maxStep, span / (n - 1)) else 0.0
                val mid = ((lo + hi) / 2.0) * deg
                val lowB = toCenter + lo * deg
                val highB = kotlin.math.max(lowB, toCenter + hi * deg - step * (n - 1))
                val start = (toCenter + mid - step * (n - 1) / 2.0).coerceIn(lowB, highB)
                List(n) { start + step * it }
            }
            for (a in angles) {
                out += FlowPoint(
                    clamp((anchorX + r * cos(a)).toInt(), margin, screenW - margin),
                    clamp((anchorY + r * sin(a)).toInt(), margin, screenH - margin),
                )
            }
            remaining -= n
            ring++
        }
        // Nichts passte mehr (winziger Bildschirm): Rest geklemmt auf den letzten Punkt/Anker.
        while (out.size < count) {
            out += FlowPoint(clamp(anchorX, margin, screenW - margin), clamp(anchorY, margin, screenH - margin))
        }
        return out
    }

    private fun layoutClassic(
        count: Int,
        anchorX: Int,
        anchorY: Int,
        radius: Int,
        screenW: Int,
        screenH: Int,
        margin: Int,
        mode: FlowLayoutMode,
    ): List<FlowPoint> {
        val toCenter = atan2((screenH / 2.0 - anchorY), (screenW / 2.0 - anchorX))
        val full = when (mode) {
            FlowLayoutMode.AUTO -> count >= 7
            FlowLayoutMode.FAN -> false
            FlowLayoutMode.CIRCLE -> count >= 2
        }
        val step = if (full) 2 * PI / count else min(PI / 4, PI * 1.5 / count)
        // Mittelachse: bevorzugt zur Bildschirmmitte; bei Randlage so drehen, dass nichts geklemmt werden muss.
        var bestOffset = 0.0
        var bestScore = Double.MAX_VALUE
        var k = 0
        while (k <= 36) {
            for (sign in if (k == 0) intArrayOf(1) else intArrayOf(1, -1)) {
                val off = sign * k * (PI / 36)
                val score = overshoot(count, anchorX, anchorY, radius, screenW, screenH, margin, toCenter + off, step, full)
                if (score < bestScore - 1e-9) { bestScore = score; bestOffset = off }
            }
            if (bestScore <= 0.0) break
            k++
        }
        val axis = toCenter + bestOffset
        val first = if (full) axis else axis - step * (count - 1) / 2.0
        return List(count) { i ->
            val a = first + step * i
            FlowPoint(
                clamp((anchorX + radius * cos(a)).toInt(), margin, screenW - margin),
                clamp((anchorY + radius * sin(a)).toInt(), margin, screenH - margin),
            )
        }
    }

    /** Summe, um wie viel die Mittelpunkte außerhalb von [margin, Breite-margin] x [margin, Höhe-margin] lägen. */
    private fun overshoot(
        count: Int, anchorX: Int, anchorY: Int, radius: Int, screenW: Int, screenH: Int, margin: Int,
        axis: Double, step: Double, full: Boolean,
    ): Double {
        val first = if (full) axis else axis - step * (count - 1) / 2.0
        var sum = 0.0
        for (i in 0 until count) {
            val a = first + step * i
            val x = (anchorX + radius * cos(a)).toInt()
            val y = (anchorY + radius * sin(a)).toInt()
            sum += outside(x, margin, screenW - margin) + outside(y, margin, screenH - margin)
        }
        return sum
    }

    private fun outside(v: Int, lo: Int, hi: Int): Double =
        if (hi < lo) 0.0 else if (v < lo) (lo - v).toDouble() else if (v > hi) (v - hi).toDouble() else 0.0

    /**
     * Kurzname aus ganzen Wörtern, höchstens maxChars Zeichen. Ist schon das erste Wort länger,
     * bleibt es ganz stehen (die Ansicht kürzt dann mit Ellipse). Nie leer, wenn text nicht leer ist.
     */
    fun shortLabel(text: String, maxChars: Int): String {
        val t = text.trim()
        if (t.length <= maxChars) return t
        val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return t
        var out = words[0]
        for (w in words.drop(1)) {
            if (out.length + 1 + w.length > maxChars) break
            out += " $w"
        }
        return out
    }

    /** Index des Eintrags, dessen Kugel (Durchmesser size) den Punkt enthält, sonst -1. Der nächste gewinnt. */
    fun hitIndex(points: List<FlowPoint>, size: Int, x: Float, y: Float): Int {
        val r = size / 2f
        var best = -1
        var bestD = Float.MAX_VALUE
        points.forEachIndexed { i, p ->
            val dx = x - p.x
            val dy = y - p.y
            val d = dx * dx + dy * dy
            if (d <= r * r && d < bestD) { best = i; bestD = d }
        }
        return best
    }

    private fun clamp(v: Int, lo: Int, hi: Int): Int = if (hi < lo) lo else v.coerceIn(lo, hi)
}
