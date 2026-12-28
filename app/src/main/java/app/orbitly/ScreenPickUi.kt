package app.orbitly

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.min

/**
 * Zeiger des Auswahl-Modus: Fadenkreuz, Rahmen um das erkannte Objekt, Ring nach dem Warten.
 * Die Linien reichen über die Fingerkuppe hinaus, der Hinweis steht mit Abstand darüber oder darunter.
 */
class ScreenPickPointerView(context: Context, private val area: ScreenPickArea) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val accent = AppSettings.accent.argb.toInt()

    /** Dunkler Saum, damit das Kreuz auch auf gleichfarbigem Grund sichtbar ist. */
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (accent and 0x00FFFFFF) or 0x33000000
        style = Paint.Style.FILL
    }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 0, 0, 0) }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * context.resources.displayMetrics.scaledDensity
    }

    private val loc = IntArray(2)
    private var px = 0f
    private var py = 0f
    private var frame: ScreenPickTarget? = null
    private var dwell = false
    private var label: StaticLayout? = null
    private var labelText = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Zeigerposition, Rahmen und ob die Wartezeit ohne Erkennung abgelaufen ist (dann zeigt ein Ring die Startecke). */
    fun update(x: Float, y: Float, target: ScreenPickTarget?, dwellReached: Boolean) {
        px = x
        py = y
        frame = target
        dwell = dwellReached
        val text = ScreenPickLogic.pointerHint(target, dwellReached)
        if (text != labelText || label == null) {
            labelText = text
            label = layoutLabel(text)
        }
        invalidate()
    }

    private fun layoutLabel(text: String): StaticLayout {
        val maxW = (area.width - 48 * density).toInt().coerceAtLeast(1)
        val w = min(ceil(labelPaint.measureText(text)).toInt() + 1, maxW).coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, labelPaint, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
    }

    override fun onDraw(canvas: Canvas) {
        // Alle Punkte sind Bildschirmpixel; liegt das Fenster nicht im Ursprung, hier ausgleichen.
        getLocationOnScreen(loc)
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        frame?.let {
            val r = RectF(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
            canvas.drawRect(r, fill)
            canvas.drawRect(r, line)
        }
        val arm = 64f * density
        for (p in arrayOf(halo, line)) {
            canvas.drawLine(px - arm, py, px + arm, py, p)
            canvas.drawLine(px, py - arm, px, py + arm, p)
            if (dwell) canvas.drawCircle(px, py, 40f * density, p)
        }
        drawLabel(canvas)
        canvas.restore()
    }

    private fun drawLabel(canvas: Canvas) {
        val l = label ?: return
        val pad = 8f * density
        val distance = 76f * density
        val w = l.width + 2 * pad
        val h = l.height + 2 * pad
        val x = (px - w / 2).coerceIn(area.left.toFloat(), (area.right - w).coerceAtLeast(area.left.toFloat()))
        val above = py - distance - h
        val y = if (above >= area.top) above else py + distance
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), pad, pad, labelBg)
        canvas.save()
        canvas.translate(x + pad, y + pad)
        l.draw(canvas)
        canvas.restore()
    }
}

/** Rahmen um das gewählte Objekt (nur zeichnen, nicht berührbar). */
private class ScreenPickFrameView(context: Context, private val target: ScreenPickTarget) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val accent = AppSettings.accent.argb.toInt()
    private val loc = IntArray(2)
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
        getLocationOnScreen(loc)
        val r = RectF(target.left.toFloat(), target.top.toFloat(), target.right.toFloat(), target.bottom.toFloat())
        r.offset(-loc[0].toFloat(), -loc[1].toFloat())
        canvas.drawRect(r, fill)
        canvas.drawRect(r, line)
    }
}

/**
 * Menü direkt am Rahmen: Wurzel ist ein Vollbild-Layer (Tippen daneben = abbrechen),
 * darauf der Rahmen und die Chips. Platzierung über [ScreenPickLogic.menuTop]/[ScreenPickLogic.menuLeft],
 * immer innerhalb von [ScreenPickArea].
 */
object ScreenPickMenuView {
    fun build(
        context: Context,
        target: ScreenPickTarget,
        area: ScreenPickArea,
        onItem: (ScreenPickMenuItem) -> Unit,
        onCancel: () -> Unit,
    ): FrameLayout {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = FrameLayout(context)
        root.contentDescription = "Menü schließen"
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
            minWidth = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                setStroke(dp(1), Color.argb(120, 0, 0, 0))
                cornerRadius = dp(20).toFloat()
            }
            elevation = dp(6).toFloat()
            isClickable = true
            setOnClickListener { onClick() }
        }

        val chips = ScreenPickFlowLayout(context, dp(8)).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            clipToPadding = false
        }
        ScreenPickLogic.menuFor(target.kind).forEach { item -> chips.addView(chip(item.label) { onItem(item) }) }
        chips.addView(chip("✕") { onCancel() }.apply { contentDescription = "Abbrechen" })

        // Nur bei sehr großer Schrift oder sehr niedrigem Bildschirm nötig: Menü scrollt statt abzuschneiden.
        val scroll = ScrollView(context).apply { addView(chips) }
        val maxW = min(area.width, dp(400))
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(area.height, View.MeasureSpec.AT_MOST),
        )
        val w = scroll.measuredWidth
        val h = scroll.measuredHeight
        val lp = FrameLayout.LayoutParams(w, h).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = ScreenPickLogic.menuLeft((target.left + target.right) / 2, w, area.right, area.left)
            topMargin = ScreenPickLogic.menuTop(target.top, target.bottom, h, area.bottom, dp(4), area.top)
        }
        root.addView(scroll, lp)
        return root
    }
}
