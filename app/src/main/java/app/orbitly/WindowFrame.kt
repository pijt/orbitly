package app.orbitly

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
 * Wurzel-View der schwebenden Fenster (Hauptfenster und Player).
 *
 * Verschieben (Kopfzeile) und Größe ändern (untere Ecken) laufen über
 * Bildschirmkoordinaten (rawX/rawY). Würde man die Gesten in Compose auswerten,
 * würde das Fenster unter dem Finger wegwandern und ruckeln.
 * Ein einfaches Tippen auf die Schaltflächen der Kopfzeile bleibt bei Compose;
 * erst eine Bewegung über die Touch-Slop-Schwelle übernimmt dieser Rahmen.
 *
 * Das Fenster liegt immer in der freien Fläche ohne Leisten und Kamera-Ausschnitt ([area]). [wanted] ist die vom
 * Nutzer gewählte Lage: Nach dem Zurückdrehen des Geräts gilt sie wieder.
 */
class WindowFrame(
    context: Context,
    private val params: WindowManager.LayoutParams,
    private val wm: WindowManager,
    headerPx: Int,
    private val cornerPx: Int,
    private val minWidthPx: Int,
    private val minHeightPx: Int,
    /** Ab hier neu und optional (bestehende Aufrufer bleiben gültig). */
    private val bubblePx: Int = (56 * context.resources.displayMetrics.density).toInt(),
    var dockThresholdPx: Int = (24 * context.resources.displayMetrics.density).toInt(),
    /** Fenstertyp (siehe [WindowPrefs]); null = Größe/Position nicht merken. */
    private val windowType: String? = null,
) : FrameLayout(context) {

    /** Titelleiste sichtbar; ohne Titelleiste bleibt nur ein schmaler Griff zum Verschieben. */
    var titleBarVisible = true

    /** Höhe der Kopfzeile; bei großer Schrift meldet [MainWindowContent] die tatsächliche. */
    var headerHeightPx = headerPx

    /**
     * Ist die Kopfzeile gerade wirklich sichtbar (Einstellung, vorübergehend eingeblendet, Leisten)?
     * Setzt [MainWindowContent]; null = unbekannt, dann gilt [titleBarVisible].
     */
    var titleVisibleNow: Boolean? = null

    private val moveZonePx get() = WindowGeometry.moveZone(titleVisibleNow ?: titleBarVisible, headerHeightPx)

    /** Fenster, die schon ohne Tastatur angelegt sind (Player), bleiben es. */
    private val focusManaged = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0

    /** Bereich, dessen Berührung nicht als „außerhalb“ zählt (Flow-Button): links, oben, rechts, unten. */
    var keepFocusArea: () -> IntArray? = { null }

    /** Nach Verkleinern (true) und Wiederherstellen (false). */
    var onMinimizedChanged: ((Boolean) -> Unit)? = null

    /** Nach jeder Anpassung an Drehung oder neue Bildschirmgröße. */
    var onRefit: (() -> Unit)? = null

    var fullscreen = false
        private set

    var minimized = false
        private set

    /** Vom Nutzer gewählte Lage (x, y, w, h) und die zuletzt daraus berechnete. */
    private var wanted: IntArray? = null
    private var applied: IntArray? = null

    private val hiddenChildren = mutableListOf<View>()

    init {
        registry.add(this)
        // Fensterkoordinaten = Bildschirmkoordinaten; die Leisten berücksichtigt [area].
        if (Build.VERSION.SDK_INT >= 30) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            params.setFitInsetsTypes(0)
        } else {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (focusManaged) params.flags = params.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }

    /** Freie Fläche ohne Leisten und Kamera-Ausschnitt. */
    fun area(): ScreenPickArea = ScreenPickWindow.safeArea(context, wm)

    private fun current() = intArrayOf(params.x, params.y, params.width, params.height)

    private fun place(r: IntArray) {
        params.x = r[0]; params.y = r[1]; params.width = r[2]; params.height = r[3]
    }

    private fun update() {
        if (isAttachedToWindow) runCatching { wm.updateViewLayout(this, params) }
    }

    /** Hat jemand anderes die Lage gesetzt (Aufrufer, Player nach Videogröße), gilt diese als gewünscht. */
    private fun adoptForeignChange() {
        if (minimized || fullscreen) return
        val now = current()
        if (!now.contentEquals(applied) && WindowGeometry.boundsSavable(now[2], now[3])) {
            wanted = now
            applied = now
        }
    }

    /** Lage an den jetzigen Bildschirm anpassen (Öffnen, Drehen, Wiederherstellen). */
    fun refit() {
        adoptForeignChange()
        when {
            minimized -> placeBubble(params.x, params.y, area())
            fullscreen -> placeFullscreen()
            else -> placeNormal()
        }
        update()
        onRefit?.invoke()
    }

    private fun placeNormal() {
        val w = wanted ?: return
        if (!WindowGeometry.boundsSavable(w[2], w[3])) return
        val r = WindowAreaLogicR18.fit(w[0], w[1], w[2], w[3], minWidthPx, minHeightPx, area())
        place(r)
        applied = r
    }

    private fun placeFullscreen() {
        val (w, h) = ScreenPickWindow.screenSize(wm)
        place(intArrayOf(0, 0, w, h))
    }

    private fun placeBubble(x: Int, y: Int, area: ScreenPickArea) {
        val (bx, by) = WindowAreaLogicR18.bubble(x, y, bubblePx, area)
        place(intArrayOf(bx, by, bubblePx, bubblePx))
    }

    /** Vollbild ein/aus; im Vollbild sind Verschieben und Größe ändern gesperrt. */
    fun toggleFullscreen() {
        if (minimized) return
        adoptForeignChange()
        fullscreen = !fullscreen
        if (fullscreen) placeFullscreen() else placeNormal()
        update()
    }

    /** Gewählte Größe/Position für den Fenstertyp merken. */
    fun saveBounds() {
        val t = windowType ?: return
        adoptForeignChange()
        val b = wanted ?: return
        WindowPrefs.saveBounds(context, t, b[0], b[1], b[2], b[3])
    }

    /** Gemerkte Größe/Position anwenden; false, wenn nichts gespeichert ist. */
    fun applySavedBounds(): Boolean {
        val t = windowType ?: return false
        val b = WindowPrefs.bounds(context, t) ?: return false
        wanted = b
        placeNormal()
        update()
        return true
    }

    /** Fenster-Deckkraft 0.2..1.0 (Transparenz). */
    var windowAlpha: Float
        get() = params.alpha
        set(v) {
            params.alpha = WindowGeometry.clampAlpha(v)
            update()
        }

    /** Andocken an Bildschirmränder nach dem Verschieben. */
    var dockingEnabled = true

    // --- Tastatur und Zurück-Taste ---

    /**
     * Mit Fokus gehören Tastatur und Zurück-Taste diesem Fenster, ohne Fokus der App darunter.
     * Tippen im Fenster holt ihn, Tippen außerhalb gibt ihn ab; eine Kugel hat ihn nie.
     */
    private fun setWindowFocus(on: Boolean) {
        if (!focusManaged) return
        val f = WindowFocusLogicR18.flags(params.flags, on && !minimized, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        if (f == params.flags) return
        params.flags = f
        update()
    }

    fun takeFocus() = setWindowFocus(true)

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (WindowFocusLogicR18.releases(ev.rawX, ev.rawY, keepFocusArea())) setWindowFocus(false)
            return false
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) setWindowFocus(true)
        return super.dispatchTouchEvent(ev)
    }

    /** TalkBack tippt nicht wirklich: Wandert seine Markierung in das Fenster, braucht es die Tastatur ebenso. */
    override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) setWindowFocus(true)
        return super.onRequestSendAccessibilityEvent(child, event)
    }

    // --- Kugel ---

    private var bubbleText = ""
    private var bubbleDescription = "Minimiertes Fenster"
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    /** Beschriftung und Vorlesetext der Kugel. */
    fun setBubbleContent(text: String, description: String) {
        bubbleText = text
        bubbleDescription = description
        if (minimized) {
            contentDescription = description
            invalidate()
        }
    }

    /** Zur Kugel verkleinern; Antippen stellt das Fenster wieder her. */
    fun minimize() {
        if (minimized) return
        adoptForeignChange()
        val x = params.x
        val y = params.y
        hiddenChildren.clear()
        for (i in 0 until childCount) getChildAt(i).let {
            if (it.visibility == View.VISIBLE) { hiddenChildren.add(it); it.visibility = View.GONE }
        }
        minimized = true
        mode = Mode.NONE
        contentDescription = bubbleDescription
        isClickable = true
        updateBubbleLook()
        placeBubble(x, y, area())
        // Vor update(): Eine Kugel darf der App darunter nichts wegnehmen.
        if (focusManaged) params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        update()
        onMinimizedChanged?.invoke(true)
    }

    /** Kugel in der Akzentfarbe zeichnen (Transparenz folgt [windowAlpha]). */
    fun updateBubbleLook() {
        if (!minimized) return
        val accent = AppSettings.accent.argb
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(WindowGeometry.bubbleColor(accent))
        }
        bubblePaint.color = FloatThemeLogic.onAccent(accent).toInt()
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!minimized || bubbleText.isEmpty()) return
        val full = bubblePx * 0.4f
        bubblePaint.textSize = full
        bubblePaint.textSize = WindowBubbleLogicR18.textSize(bubblePx.toFloat(), bubblePaint.measureText(bubbleText), full)
        val middle = height / 2f - (bubblePaint.ascent() + bubblePaint.descent()) / 2f
        canvas.drawText(bubbleText, width / 2f, middle, bubblePaint)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (minimized) info.className = "android.widget.Button"
    }

    override fun performClick(): Boolean {
        val handled = super.performClick()
        if (!minimized) return handled
        restore()
        return true
    }

    fun restore() {
        if (!minimized) return
        minimized = false
        mode = Mode.NONE
        background = null
        contentDescription = null
        isClickable = false
        hiddenChildren.forEach { it.visibility = View.VISIBLE }
        hiddenChildren.clear()
        if (fullscreen) placeFullscreen() else placeNormal()
        if (focusManaged) params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        update()
        onMinimizedChanged?.invoke(false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Nicht mitten im Anlegen des Fensters ändern.
        post { if (isAttachedToWindow) refit() }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        mode = Mode.NONE
        post { if (isAttachedToWindow) refit() }
    }

    override fun onDetachedFromWindow() {
        saveBounds()
        registry.remove(this)
        super.onDetachedFromWindow()
    }

    private enum class Mode { NONE, MOVE, RESIZE, RESIZE_LEFT, BUBBLE }

    private var mode = Mode.NONE
    private var downRawX = 0f
    private var downRawY = 0f
    private var start = IntArray(4)
    private var gestureArea = ScreenPickArea(0, 0, 0, 0)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private fun beginGesture(ev: MotionEvent, m: Mode) {
        mode = m
        if (m == Mode.NONE) return
        downRawX = ev.rawX
        downRawY = ev.rawY
        start = current()
        gestureArea = area()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (minimized) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) beginGesture(ev, Mode.BUBBLE)
            return true
        }
        if (fullscreen) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginGesture(
                ev,
                when (WindowAreaLogicR18.grip(ev.x, ev.y, width, height, cornerPx)) {
                    WindowAreaLogicR18.Grip.RIGHT -> Mode.RESIZE
                    WindowAreaLogicR18.Grip.LEFT -> Mode.RESIZE_LEFT
                    WindowAreaLogicR18.Grip.NONE -> if (ev.y < moveZonePx) Mode.MOVE else Mode.NONE
                },
            )
            MotionEvent.ACTION_MOVE -> {
                if (mode != Mode.NONE &&
                    hypot(ev.rawX - downRawX, ev.rawY - downRawY) > slop
                ) return true
            }
        }
        return false
    }

    /** Eine Webseite unter der Ecke darf das Ändern der Größe nicht sperren. */
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept && focusManaged && (mode == Mode.RESIZE || mode == Mode.RESIZE_LEFT)) return
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (mode == Mode.NONE) return false
        val dx = (ev.rawX - downRawX).toInt()
        val dy = (ev.rawY - downRawY).toInt()
        val a = gestureArea
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.MOVE, Mode.BUBBLE -> {
                        val (x, y) = WindowAreaLogicR18.move(start[0] + dx, start[1] + dy, start[2], start[3], a)
                        params.x = x; params.y = y
                    }
                    Mode.RESIZE -> place(
                        WindowAreaLogicR18.resizeRight(start[0], start[1], start[2], start[3], dx, dy, minWidthPx, minHeightPx, a),
                    )
                    Mode.RESIZE_LEFT -> place(
                        WindowAreaLogicR18.resizeLeft(start[0], start[1], start[2], start[3], dx, dy, minWidthPx, minHeightPx, a),
                    )
                    Mode.NONE -> Unit
                }
                update()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val m = mode
                mode = Mode.NONE
                if (m == Mode.BUBBLE) {
                    if (ev.actionMasked == MotionEvent.ACTION_UP && hypot(ev.rawX - downRawX, ev.rawY - downRawY) <= slop) {
                        performClick()
                    } else {
                        placeBubble(params.x, params.y, a)
                        update()
                    }
                    return true
                }
                if (m == Mode.MOVE && dockingEnabled) {
                    val (x, y) = WindowAreaLogicR18.snap(params.x, params.y, params.width, params.height, a, dockThresholdPx)
                    params.x = x; params.y = y
                    update()
                }
                // Neue Lage übernehmen und merken.
                post { saveBounds() }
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
