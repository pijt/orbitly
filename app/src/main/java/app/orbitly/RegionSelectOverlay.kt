package app.orbitly

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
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
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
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

    /** Setzt das Rechteck (Bildschirmpixel); [dimmed] dunkelt den Außenbereich ab. */
    fun setBox(box: RegionSelectLogic.Box?, dimmed: Boolean = true) {
        view?.let {
            it.box = box
            it.dimmed = dimmed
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
        val r = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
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

        // Größenanzeige oberhalb, sonst innerhalb des Rechtecks
        val text = RegionSelectLogic.sizeText(b)
        val pad = 6f * density
        val tw = labelText.measureText(text)
        val th = labelText.textSize
        val bg = Rect()
        val lx = r.left.coerceIn(0f, (w - tw - 2 * pad).coerceAtLeast(0f))
        var ly = r.top - th - 2 * pad - 4f * density
        if (ly < 0f) ly = r.top + 4f * density
        bg.set(lx.toInt(), ly.toInt(), (lx + tw + 2 * pad).toInt(), (ly + th + 2 * pad).toInt())
        canvas.drawRoundRect(RectF(bg), 6f * density, 6f * density, labelBg)
        canvas.drawText(text, lx + pad, ly + pad + th * 0.85f, labelText)
    }
}
