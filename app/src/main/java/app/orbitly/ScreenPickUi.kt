package app.orbitly

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Zeiger des Auswahl-Modus: Fadenkreuz, Rahmen um das erkannte Objekt, Startmarke nach dem Warten. */
class ScreenPickPointerView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val accent = AppSettings.accent.argb.toInt()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (accent and 0x00FFFFFF) or 0x33000000
        style = Paint.Style.FILL
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.FILL
    }

    private var px = 0f
    private var py = 0f
    private var frame: ScreenPickTarget? = null
    private var dwell = false

    /** Zeigerposition, Rahmen und ob die Wartezeit ohne Erkennung abgelaufen ist (dann zeigt ein Ring die Startecke). */
    fun update(x: Float, y: Float, target: ScreenPickTarget?, dwellReached: Boolean) {
        px = x
        py = y
        frame = target
        dwell = dwellReached
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        frame?.let {
            val r = RectF(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
            canvas.drawRect(r, fill)
            canvas.drawRect(r, line)
        }
        val arm = 14f * density
        canvas.drawLine(px - arm, py, px + arm, py, line)
        canvas.drawLine(px, py - arm, px, py + arm, line)
        canvas.drawCircle(px, py, 3f * density, dot)
        if (dwell) canvas.drawCircle(px, py, 22f * density, line)
    }
}

/** Rahmen um das gewählte Objekt (nur zeichnen, nicht berührbar). */
private class ScreenPickFrameView(context: Context, private val target: ScreenPickTarget) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val accent = AppSettings.accent.argb.toInt()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (accent and 0x00FFFFFF) or 0x33000000
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        val r = RectF(target.left.toFloat(), target.top.toFloat(), target.right.toFloat(), target.bottom.toFloat())
        canvas.drawRect(r, fill)
        canvas.drawRect(r, line)
    }
}

/**
 * Menü direkt am Rahmen: Wurzel ist ein Vollbild-Layer (Tippen daneben = abbrechen),
 * darauf der Rahmen und die Chips. Platzierung über [ScreenPickLogic.menuTop]/[ScreenPickLogic.menuLeft].
 */
object ScreenPickMenuView {
    fun build(
        context: Context,
        target: ScreenPickTarget,
        screenW: Int,
        screenH: Int,
        onItem: (ScreenPickMenuItem) -> Unit,
        onCancel: () -> Unit,
    ): FrameLayout {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = FrameLayout(context)
        root.setOnClickListener { onCancel() }
        root.addView(ScreenPickFrameView(context, target), FrameLayout.LayoutParams(-1, -1))

        fun chip(label: String, onClick: () -> Unit) = TextView(context).apply {
            text = label
            contentDescription = label
            textSize = 14f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(20).toFloat()
            }
            elevation = dp(6).toFloat()
            isClickable = true
            setOnClickListener { onClick() }
        }

        val items = ScreenPickLogic.menuFor(target.kind)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val rows = items.chunked(2)
        rows.forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            pair.forEach { item ->
                row.addView(
                    chip(item.label) { onItem(item) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
                )
            }
            column.addView(row)
        }
        val close = chip("✕") { onCancel() }.apply { contentDescription = "Abbrechen" }
        (column.getChildAt(column.childCount - 1) as LinearLayout).addView(
            close,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) },
        )

        column.measure(
            View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST),
        )
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = ScreenPickLogic.menuLeft((target.left + target.right) / 2, column.measuredWidth, screenW)
            topMargin = ScreenPickLogic.menuTop(target.top, target.bottom, column.measuredHeight, screenH, dp(8))
        }
        root.addView(column, lp)
        return root
    }
}
