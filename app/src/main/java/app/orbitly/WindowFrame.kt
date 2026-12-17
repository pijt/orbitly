package app.orbitly

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Reine Rechenlogik für Fenster (ohne Android, per Unit-Test geprüft). */
object WindowGeometry {
    /** Größe auf [minW]x[minH] bis [maxW]x[maxH] begrenzen. */
    fun clampSize(w: Int, h: Int, minW: Int, minH: Int, maxW: Int, maxH: Int): Pair<Int, Int> =
        max(minW, min(w, max(minW, maxW))) to max(minH, min(h, max(minH, maxH)))

    /** Fenster so verschieben, dass es vollständig auf dem Bildschirm bleibt. */
    fun clampPosition(x: Int, y: Int, w: Int, h: Int, screenW: Int, screenH: Int): Pair<Int, Int> =
        x.coerceIn(0, max(0, screenW - w)) to y.coerceIn(0, max(0, screenH - h))

    /** Nahe an einer Kante (Abstand <= [threshold]) wird bündig angedockt, sonst unverändert. */
    fun snapAxis(pos: Int, size: Int, screen: Int, threshold: Int): Int = when {
        pos <= threshold -> 0
        pos + size >= screen - threshold -> max(0, screen - size)
        else -> pos
    }

    fun snap(x: Int, y: Int, w: Int, h: Int, screenW: Int, screenH: Int, threshold: Int): Pair<Int, Int> =
        snapAxis(x, w, screenW, threshold) to snapAxis(y, h, screenH, threshold)

    /** Kugel rastet immer an den näheren seitlichen Rand ein; y bleibt im Bildschirm. */
    fun bubblePosition(x: Int, y: Int, size: Int, screenW: Int, screenH: Int): Pair<Int, Int> {
        val left = x + size / 2 < screenW / 2
        return (if (left) 0 else max(0, screenW - size)) to y.coerceIn(0, max(0, screenH - size))
    }

    /** Breite der Verschiebezone oben: volle Kopfzeile nur, wenn sie sichtbar ist, sonst schmaler Griff. */
    fun moveZone(headerVisible: Boolean, headerPx: Int): Int =
        if (headerVisible) headerPx else max(headerPx / 3, 1)

    /** Größe ändern über die linke Kante: rechte Kante bleibt fest. Ergebnis (x, breite). */
    fun resizeFromLeft(startX: Int, startW: Int, dx: Int, minW: Int): Pair<Int, Int> {
        val right = startX + startW
        val w = (startW - dx).coerceIn(min(minW, right), max(min(minW, right), right))
        return (right - w) to w
    }

    /** Nur sinnvolle Maße (Breite/Höhe > 0) dürfen gespeichert werden. */
    fun boundsSavable(w: Int, h: Int): Boolean = w > 0 && h > 0

    /** Gespeicherte Fensterlage (x,y,w,h) auf den Bildschirm und die Mindestgröße anpassen. */
    fun fitBounds(
        x: Int, y: Int, w: Int, h: Int, minW: Int, minH: Int, screenW: Int, screenH: Int,
    ): IntArray {
        val (cw, ch) = clampSize(w, h, minW, minH, screenW, screenH)
        val (cx, cy) = clampPosition(x, y, cw, ch, screenW, screenH)
        return intArrayOf(cx, cy, cw, ch)
    }

    /** Transparenz (Deckkraft) auf 0.2..1.0 begrenzen. */
    fun clampAlpha(a: Float): Float = a.coerceIn(0.2f, 1f)

    /** Kugelfarbe aus der Akzentfarbe (ARGB, Alpha wird auf 0xCC gesetzt). */
    fun bubbleColor(accentArgb: Long): Int = ((0xCC shl 24) or (accentArgb and 0xFFFFFF).toInt())
}

/**
 * Wurzel-View des schwebenden Hauptfensters.
 *
 * Verschieben (Kopfzeile) und Größe ändern (untere rechte Ecke) laufen über
 * Bildschirmkoordinaten (rawX/rawY). Würde man die Gesten in Compose auswerten,
 * würde das Fenster unter dem Finger wegwandern und ruckeln.
 * Ein einfaches Tippen auf die Schaltflächen der Kopfzeile bleibt bei Compose;
 * erst eine Bewegung über die Touch-Slop-Schwelle übernimmt dieser Rahmen.
 */
class WindowFrame(
    context: Context,
    private val params: WindowManager.LayoutParams,
    private val wm: WindowManager,
    private val headerPx: Int,
    private val cornerPx: Int,
    private val minWidthPx: Int,
    private val minHeightPx: Int,
    /** Ab hier neu und optional (bestehende Aufrufer bleiben gültig). */
    private val bubblePx: Int = (56 * context.resources.displayMetrics.density).toInt(),
    var dockThresholdPx: Int = (24 * context.resources.displayMetrics.density).toInt(),
    private val screenW: () -> Int = { context.resources.displayMetrics.widthPixels },
    private val screenH: () -> Int = { context.resources.displayMetrics.heightPixels },
    /** Fenstertyp (siehe [WindowPrefs]); null = Größe/Position nicht merken. */
    private val windowType: String? = null,
) : FrameLayout(context) {

    /** Titelleiste sichtbar; ohne Titelleiste bleibt nur ein schmaler Griff zum Verschieben. */
    var titleBarVisible = true

    /**
     * Ist die Kopfzeile gerade wirklich sichtbar (Einstellung, vorübergehend eingeblendet, Leisten)?
     * Setzt [MainWindowContent]; null = unbekannt, dann gilt [titleBarVisible].
     */
    var titleVisibleNow: Boolean? = null

    private val moveZonePx get() = WindowGeometry.moveZone(titleVisibleNow ?: titleBarVisible, headerPx)

    var fullscreen = false
        private set
    private var fsX = 0
    private var fsY = 0
    private var fsW = 0
    private var fsH = 0

    /** Vollbild ein/aus; im Vollbild sind Verschieben und Größe ändern gesperrt. */
    fun toggleFullscreen() {
        if (minimized) return
        if (!fullscreen) {
            fsX = params.x; fsY = params.y; fsW = params.width; fsH = params.height
            fullscreen = true
            locked = true
            params.x = 0; params.y = 0
            params.width = screenW(); params.height = screenH()
        } else {
            fullscreen = false
            locked = false
            params.width = fsW; params.height = fsH
            params.x = fsX; params.y = fsY
        }
        if (isAttachedToWindow) wm.updateViewLayout(this, params)
    }

    /** Aktuelle Größe/Position für den Fenstertyp merken (nicht im Vollbild oder als Kugel). */
    fun saveBounds() {
        val t = windowType ?: return
        if (minimized || fullscreen) return
        if (!WindowGeometry.boundsSavable(params.width, params.height)) return
        WindowPrefs.saveBounds(context, t, params.x, params.y, params.width, params.height)
    }

    /** Gemerkte Größe/Position anwenden; false, wenn nichts gespeichert ist. */
    fun applySavedBounds(): Boolean {
        val t = windowType ?: return false
        val b = WindowPrefs.bounds(context, t) ?: return false
        val r = WindowGeometry.fitBounds(b[0], b[1], b[2], b[3], minWidthPx, minHeightPx, screenW(), screenH())
        params.x = r[0]; params.y = r[1]; params.width = r[2]; params.height = r[3]
        if (isAttachedToWindow) wm.updateViewLayout(this, params)
        return true
    }

    /** Fenster-Deckkraft 0.2..1.0 (Transparenz). */
    var windowAlpha: Float
        get() = params.alpha
        set(v) {
            val a = WindowGeometry.clampAlpha(v)
            params.alpha = a
            restoreAlpha = a
            if (isAttachedToWindow) wm.updateViewLayout(this, params)
        }

    /** Andocken an Bildschirmränder nach dem Verschieben. */
    var dockingEnabled = true

    var minimized = false
        private set

    private var restoreW = 0
    private var restoreH = 0
    private var restoreX = 0
    private var restoreY = 0
    private var restoreAlpha = 1f
    private val hiddenChildren = mutableListOf<View>()

    init {
        registry.add(this)
    }

    /** Zur Kugel verkleinern; Antippen stellt das Fenster wieder her. */
    fun minimize() {
        if (minimized) return
        restoreW = params.width; restoreH = params.height
        restoreX = params.x; restoreY = params.y
        restoreAlpha = params.alpha
        hiddenChildren.clear()
        for (i in 0 until childCount) getChildAt(i).let {
            if (it.visibility == View.VISIBLE) { hiddenChildren.add(it); it.visibility = View.GONE }
        }
        minimized = true
        mode = Mode.NONE
        updateBubbleLook()
        params.width = bubblePx; params.height = bubblePx
        val (bx, by) = WindowGeometry.bubblePosition(params.x, params.y, bubblePx, screenW(), screenH())
        params.x = bx; params.y = by
        if (isAttachedToWindow) wm.updateViewLayout(this, params)
    }

    /** Kugel in der Akzentfarbe zeichnen (Transparenz folgt [windowAlpha]). */
    fun updateBubbleLook() {
        if (!minimized) return
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(WindowGeometry.bubbleColor(AppSettings.accent.argb))
        }
    }

    fun restore() {
        if (!minimized) return
        minimized = false
        background = null
        hiddenChildren.forEach { it.visibility = View.VISIBLE }
        hiddenChildren.clear()
        params.width = restoreW; params.height = restoreH
        val (x, y) = WindowGeometry.clampPosition(restoreX, restoreY, restoreW, restoreH, screenW(), screenH())
        params.x = x; params.y = y
        params.alpha = restoreAlpha
        if (isAttachedToWindow) wm.updateViewLayout(this, params)
    }

    override fun onDetachedFromWindow() {
        saveBounds()
        registry.remove(this)
        super.onDetachedFromWindow()
    }

    /** Im Vollbild sind Verschieben und Größe ändern gesperrt. */
    var locked = false

    private enum class Mode { NONE, MOVE, RESIZE, RESIZE_LEFT, BUBBLE }

    private var mode = Mode.NONE
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var startW = 0
    private var startH = 0
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (minimized) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                downRawX = ev.rawX; downRawY = ev.rawY
                startX = params.x; startY = params.y
                mode = Mode.BUBBLE
            }
            return true
        }
        if (locked) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                startX = params.x
                startY = params.y
                startW = params.width
                startH = params.height
                mode = when {
                    ev.x > width - cornerPx && ev.y > height - cornerPx -> Mode.RESIZE
                    ev.x < cornerPx && ev.y > height - cornerPx -> Mode.RESIZE_LEFT
                    ev.y < moveZonePx -> Mode.MOVE
                    else -> Mode.NONE
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode != Mode.NONE &&
                    hypot(ev.rawX - downRawX, ev.rawY - downRawY) > slop
                ) return true
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (mode == Mode.NONE) return false
        val dx = (ev.rawX - downRawX).toInt()
        val dy = (ev.rawY - downRawY).toInt()
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.MOVE -> {
                        params.x = startX + dx
                        params.y = startY + dy
                    }
                    Mode.RESIZE -> {
                        val (w, h) = WindowGeometry.clampSize(
                            startW + dx, startH + dy, minWidthPx, minHeightPx,
                            screenW() - params.x, screenH() - params.y,
                        )
                        params.width = w
                        params.height = h
                    }
                    Mode.RESIZE_LEFT -> {
                        val (nx, nw) = WindowGeometry.resizeFromLeft(startX, startW, dx, minWidthPx)
                        val (_, h) = WindowGeometry.clampSize(
                            startW, startH + dy, minWidthPx, minHeightPx,
                            screenW(), screenH() - params.y,
                        )
                        params.x = nx
                        params.width = nw
                        params.height = h
                    }
                    Mode.BUBBLE -> {
                        params.x = startX + dx
                        params.y = startY + dy
                    }
                    Mode.NONE -> Unit
                }
                wm.updateViewLayout(this, params)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val m = mode
                mode = Mode.NONE
                if (m == Mode.MOVE || m == Mode.RESIZE || m == Mode.RESIZE_LEFT) post { saveBounds() }
                if (m == Mode.BUBBLE) {
                    if (ev.actionMasked == MotionEvent.ACTION_UP && hypot(ev.rawX - downRawX, ev.rawY - downRawY) <= slop) {
                        restore()
                    } else {
                        val (bx, by) = WindowGeometry.bubblePosition(params.x, params.y, bubblePx, screenW(), screenH())
                        params.x = bx; params.y = by
                        wm.updateViewLayout(this, params)
                    }
                } else if (m == Mode.MOVE && dockingEnabled) {
                    val (x, y) = WindowGeometry.snap(params.x, params.y, params.width, params.height, screenW(), screenH(), dockThresholdPx)
                    params.x = x; params.y = y
                    wm.updateViewLayout(this, params)
                }
            }
        }
        return true
    }

    /**
     * Dieses Fenster über alle anderen legen (nicht während einer Geste aufrufen).
     * Android hat keine API, die Z-Reihenfolge eines Overlay-Fensters ohne Entfernen/Neu-Einfügen
     * zu ändern (updateViewLayout ändert sie nicht); daher bleibt es beim Neu-Einfügen, nur wenn nötig.
     */
    fun raiseToFront() {
        if (!isAttachedToWindow || registry.lastOrNull() === this) return
        runCatching { wm.removeViewImmediate(this); wm.addView(this, params) }
        registry.remove(this); registry.add(this)
    }

    companion object {
        /** Alle offenen Fenster (hinterstes zuerst). */
        val registry = mutableListOf<WindowFrame>()
        fun all(): List<WindowFrame> = registry.toList()

        /** Kugeln aller offenen Fenster neu zeichnen (z. B. nach Akzentwechsel). */
        fun refreshBubbles() = all().forEach { it.updateBubbleLook() }
    }
}
