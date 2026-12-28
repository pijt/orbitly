package app.orbitly

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.max

/** Nutzbare Fläche in Bildschirmpixeln, ohne Leisten und Kamera-Ausschnitt (right/bottom exklusiv). */
data class ScreenPickArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Gemeinsame Fensterhilfen: Fensterkoordinaten = Bildschirmkoordinaten (rawX/rawY, Bedienungshilfe, Bildschirmfoto). */
object ScreenPickWindow {

    const val DENIED_TEXT = "Anzeige nicht möglich: Berechtigung „Über anderen Apps anzeigen“ prüfen."

    /**
     * Fenster am echten Bildschirmursprung ausrichten. Ohne diese Angaben schiebt Android das Fenster
     * unter Statusleiste oder Kamera-Ausschnitt, dann passen Zeichnung und Finger nicht zusammen.
     */
    fun alignToScreen(params: WindowManager.LayoutParams) {
        params.gravity = Gravity.TOP or Gravity.START
        params.flags = params.flags or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (Build.VERSION.SDK_INT >= 30) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            params.setFitInsetsTypes(0)
        } else {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** Echte Bildschirmgröße in der aktuellen Drehung. */
    @Suppress("DEPRECATION")
    fun screenSize(wm: WindowManager): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            return b.width() to b.height()
        }
        val m = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    /** Fläche, in der Menüs und Leisten liegen dürfen. */
    fun safeArea(context: Context, wm: WindowManager): ScreenPickArea {
        val (w, h) = screenSize(wm)
        if (Build.VERSION.SDK_INT >= 30) {
            val insets = runCatching {
                wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
            }.getOrNull()
            if (insets != null && insets.top + insets.bottom + insets.left + insets.right > 0) {
                return ScreenPickArea(insets.left, insets.top, w - insets.right, h - insets.bottom)
            }
        }
        // Ältere Geräte: Leistenhöhen aus den Systemwerten. Quer liegt die Navigationsleiste je nach Gerät
        // links oder rechts, deshalb dort beide Seiten freihalten.
        val status = systemDimen(context, "status_bar_height")
        val nav = systemDimen(context, "navigation_bar_height")
        return if (w > h) ScreenPickArea(nav, status, w - nav, h - nav) else ScreenPickArea(0, status, w, h - nav)
    }

    private fun systemDimen(context: Context, name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }
}

/** Reiht Knöpfe zeilenweise auf und bricht um, wenn der Platz nicht reicht (schmale Displays, große Schrift). */
class ScreenPickFlowLayout(context: Context, private val gapPx: Int) : ViewGroup(context) {
    private var rows: List<List<View>> = emptyList()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val unlimited = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
        val maxW = if (unlimited) Int.MAX_VALUE / 2
        else max(0, MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight)
        val childW = if (unlimited) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        else MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
        val childH = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val shown = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != View.GONE }
        shown.forEach { it.measure(childW, childH) }
        rows = ScreenPickLogic.wrapRows(shown.map { it.measuredWidth }, maxW, gapPx).map { row -> row.map { shown[it] } }
        val contentW = rows.maxOfOrNull { rowWidth(it) } ?: 0
        val contentH = rows.sumOf { rowHeight(it) } + gapPx * max(0, rows.size - 1)
        setMeasuredDimension(
            resolveSize(contentW + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(contentH + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val inner = r - l - paddingLeft - paddingRight
        var y = paddingTop
        for (row in rows) {
            val h = rowHeight(row)
            var x = paddingLeft + max(0, (inner - rowWidth(row)) / 2)
            for (child in row) {
                val top = y + (h - child.measuredHeight) / 2
                child.layout(x, top, x + child.measuredWidth, top + child.measuredHeight)
                x += child.measuredWidth + gapPx
            }
            y += h + gapPx
        }
    }

    private fun rowWidth(row: List<View>): Int = row.sumOf { it.measuredWidth } + gapPx * max(0, row.size - 1)

    private fun rowHeight(row: List<View>): Int = row.maxOfOrNull { it.measuredHeight } ?: 0
}
