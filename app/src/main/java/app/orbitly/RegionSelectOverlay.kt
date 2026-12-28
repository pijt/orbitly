package app.orbitly

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.WindowManager

/**
 * Durchsichtiges Vollbild-Fenster für das Rubber-Band-Rechteck. Es nimmt keine Berührung an
 * (FLAG_NOT_TOUCHABLE), der Ereignisstrom kommt vom Button. Griffpunkte sind nur Anzeige.
 */
class RegionSelectOverlay(
    private val context: Context,
    private val wm: WindowManager,
) {
    private var view: RegionSelectView? = null

    val isShown: Boolean get() = view != null

    /** Zeigt das Fenster. Gibt false zurück, wenn Android es ablehnt. */
    fun show(): Boolean {
        if (view != null) return true
        val v = RegionSelectView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).also {
            ScreenPickWindow.alignToScreen(it)
            // Ab Android 12 verwirft das System Berührungen an die App darunter, wenn ein durchlässiges
            // Fenster deckender als 0,8 ist. Der Rahmen bleibt neben der Leiste stehen, die App soll bedienbar sein.
            it.alpha = 0.8f
        }
        return try {
            wm.addView(v, params)
            view = v
            true
        } catch (e: RuntimeException) {
            view = null
            false
        }
    }

    /** Setzt das Rechteck (Bildschirmpixel); [dimmed] dunkelt den Außenbereich ab, [labelBelow]: Größe unter dem Rahmen. */
    fun setBox(box: RegionSelectLogic.Box?, dimmed: Boolean = true, labelBelow: Boolean = false) {
        view?.let {
            it.box = box
            it.dimmed = dimmed
            it.labelBelow = labelBelow
            it.invalidate()
        }
    }

    /** Blendet das Fenster aus/ein, ohne es zu entfernen (für die Aufnahme). */
    fun setVisible(visible: Boolean) {
        view?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    fun dismiss() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }
}

private class RegionSelectView(context: Context) : View(context) {

    var box: RegionSelectLogic.Box? = null
    var dimmed: Boolean = true
    var labelBelow: Boolean = false
    private val loc = IntArray(2)

    private val density = context.resources.displayMetrics.density
    private val dim = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val border = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        isAntiAlias = true
    }
    private val handleFill = Paint().apply {
        color = Color.WHITE
        isAntiAlias = true
    }
    private val handleLine = Paint().apply {
        color = Color.argb(160, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        isAntiAlias = true
    }
    private val labelBg = Paint().apply {
        color = Color.argb(200, 0, 0, 0)
        isAntiAlias = true
    }
    private val labelText = Paint().apply {
        color = Color.WHITE
        textSize = 14f * context.resources.displayMetrics.scaledDensity
        isAntiAlias = true
    }

    init {
        contentDescription = "Bereichsauswahl"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val b = box ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        // Das Rechteck kommt in Bildschirmpixeln; liegt das Fenster nicht im Ursprung, hier ausgleichen.
        getLocationOnScreen(loc)
        val r = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        r.offset(-loc[0].toFloat(), -loc[1].toFloat())
        if (dimmed) {
            canvas.drawRect(0f, 0f, w, r.top, dim)
            canvas.drawRect(0f, r.bottom, w, h, dim)
            canvas.drawRect(0f, r.top, r.left, r.bottom, dim)
            canvas.drawRect(r.right, r.top, w, r.bottom, dim)
        }
        canvas.drawRect(r, border)

        // Griffpunkte nur zur Anzeige: Ecken und Kantenmitten
        val hr = 5f * density
        val cx = r.centerX()
        val cy = r.centerY()
        val points = listOf(
            r.left to r.top, cx to r.top, r.right to r.top,
            r.left to cy, r.right to cy,
            r.left to r.bottom, cx to r.bottom, r.right to r.bottom,
        )
        points.forEach { (px, py) ->
            canvas.drawCircle(px, py, hr, handleFill)
            canvas.drawCircle(px, py, hr, handleLine)
        }

        // Größenanzeige oberhalb bzw. unterhalb, sonst innerhalb des Rechtecks
        val text = RegionSelectLogic.sizeText(b)
        val pad = 6f * density
        val tw = labelText.measureText(text)
        val th = labelText.textSize
        val bg = Rect()
        val lx = r.left.coerceIn(0f, (w - tw - 2 * pad).coerceAtLeast(0f))
        val gap = 8f * density
        val lh = th + 2 * pad
        val ly = if (labelBelow) {
            if (r.bottom + gap + lh <= h) r.bottom + gap else r.bottom - gap - lh
        } else {
            if (r.top - gap - lh >= 0f) r.top - gap - lh else r.top + gap
        }
        bg.set(lx.toInt(), ly.toInt(), (lx + tw + 2 * pad).toInt(), (ly + th + 2 * pad).toInt())
        canvas.drawRoundRect(RectF(bg), 6f * density, 6f * density, labelBg)
        canvas.drawText(text, lx + pad, ly + pad + th * 0.85f, labelText)
    }
}
