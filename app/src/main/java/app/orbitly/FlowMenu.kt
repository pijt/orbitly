package app.orbitly

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Aufgefächertes Schnellmenü am Flow-Button.
 * Tippen: Eintrag antippen führt aus, Tippen daneben oder Zurück schließt.
 * Ziehen: showDrag, dann dragMove mit Fingerposition, dragRelease beim Loslassen.
 */
object FlowMenu {
    private var root: FrameLayout? = null
    private var windowManager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var items: List<TextView> = emptyList()
    private var points: List<FlowPoint> = emptyList()
    private var menuActions: List<GestureAction> = emptyList()
    private var bubbleSize = 0
    private var hovered = -1
    private var dragging = false
    private var owner: OverlayService? = null

    fun isShown(): Boolean = root != null

    fun dismiss() {
        val v = root ?: return
        runCatching { windowManager?.removeView(v) }
        root = null
        windowManager = null
        params = null
        items = emptyList()
        points = emptyList()
        menuActions = emptyList()
        hovered = -1
        dragging = false
        owner = null
    }

    /** anchorX/anchorY: Mittelpunkt des Buttons in Bildschirmpixeln. */
    fun show(service: OverlayService, anchorX: Int, anchorY: Int) {
        open(service, anchorX, anchorY, drag = false)
    }

    /** Wie show, aber der Finger liegt noch auf dem Button: Auswahl per dragMove/dragRelease. */
    fun showDrag(service: OverlayService, anchorX: Int, anchorY: Int) {
        open(service, anchorX, anchorY, drag = true)
    }

    /** Fingerposition in Bildschirmpixeln während des Ziehens. */
    fun dragMove(rawX: Float, rawY: Float) {
        if (root == null || !dragging) return
        setHovered(FlowMenuGeometry.hitIndex(points, bubbleSize, rawX, rawY))
    }

    /**
     * Finger losgelassen. Liegt er auf einem Eintrag: Menü schließen, Aktion ausführen, true.
     * Sonst bleibt das Menü zum Antippen offen und false kommt zurück.
     */
    fun dragRelease(): Boolean {
        if (root == null || !dragging) return false
        dragging = false
        val idx = hovered
        val svc = owner
        if (idx in menuActions.indices && svc != null) {
            val action = menuActions[idx]
            dismiss()
            svc.perform(action)
            return true
        }
        setHovered(-1)
        // Jetzt im Tipp-Modus: Fokus erlauben, damit Zurück das Menü schließt.
        val r = root
        val p = params
        if (r != null && p != null) {
            p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            runCatching { windowManager?.updateViewLayout(r, p) }
            r.requestFocus()
        }
        return false
    }

    private fun setHovered(idx: Int) {
        if (idx == hovered) return
        hovered = idx
        items.forEachIndexed { i, v ->
            val on = i == idx
            v.scaleX = if (on) 1.2f else 1f
            v.scaleY = if (on) 1.2f else 1f
            v.alpha = if (idx < 0 || on) 1f else 0.7f
        }
    }

    private fun open(service: OverlayService, anchorX: Int, anchorY: Int, drag: Boolean) {
        dismiss()
        FlowMenuModel.load(service)
        val entries = FlowMenuModel.entries()
        if (entries.isEmpty()) return
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = service.resources.displayMetrics
        val density = metrics.density
        fun dp(v: Int) = (v * density).toInt()

        val size = dp(FlowMenuModel.sizeDp())
        val pts = FlowMenuGeometry.layout(
            count = entries.size,
            anchorX = anchorX,
            anchorY = anchorY,
            radius = dp(FlowMenuModel.radiusDp()),
            screenW = metrics.widthPixels,
            screenH = metrics.heightPixels,
            margin = size / 2,
            mode = FlowMenuModel.layoutMode(),
        )
        val accentColor = ((AppSettings.accent.argb and 0xFFFFFFL) or 0xE6000000L).toInt()
        val showLabels = FlowMenuModel.showLabels()

        val layer = object : FrameLayout(service) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) dismiss()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.argb(90, 0, 0, 0))
            isFocusableInTouchMode = true
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) dismiss()
                true
            }
        }
        val views = entries.mapIndexed { i, entry ->
            val item = TextView(service).apply {
                text = FlowMenuModel.bubbleText(entry.action, showLabels)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = if (showLabels) 2 else 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (showLabels) {
                    // Lange Wörter (z. B. „Hauptfenster“) schrumpfen, statt mitten im Wort umzubrechen.
                    setAutoSizeTextTypeUniformWithConfiguration(7, 11, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                } else {
                    // Zwei Buchstaben: schrumpfen bei kleinen Kugeln oder großer Schrift, statt abgeschnitten zu werden.
                    setAutoSizeTextTypeUniformWithConfiguration(8, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }
                setPadding(dp(4), dp(4), dp(4), dp(4))
                contentDescription = entry.label
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accentColor)
                }
                elevation = dp(6).toFloat()
                setOnClickListener {
                    dismiss()
                    service.perform(entry.action)
                }
            }
            val lp = FrameLayout.LayoutParams(size, size).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = pts[i].x - size / 2
                topMargin = pts[i].y - size / 2
            }
            layer.addView(item, lp)
            item
        }

        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (drag) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        )
        val added = runCatching { wm.addView(layer, lp) }.isSuccess
        if (!added) return
        root = layer
        windowManager = wm
        params = lp
        items = views
        points = pts
        menuActions = entries.map { it.action }
        bubbleSize = size
        hovered = -1
        dragging = drag
        owner = service
        if (!drag) layer.requestFocus()
    }
}
