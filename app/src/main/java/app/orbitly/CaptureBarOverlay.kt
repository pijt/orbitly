package app.orbitly

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Schmale Leiste oben für Hinweise rund um die Aufnahme. Im Unterschied zu einem Toast lässt sie sich
 * genau dann ausblenden, wenn ein Bild entsteht. Alles auf dem Hauptthread.
 */
class CaptureBarOverlay(context: Context) {
    // Eigener Handler und App-Kontext: Die Leiste verschwindet auch, wenn der Dienst des Buttons inzwischen endet.
    private val app = context.applicationContext
    private val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var label: TextView? = null

    val isShown: Boolean get() = root != null

    fun show(text: String, buttonText: String? = null, onButton: () -> Unit = {}) {
        remove()
        val density = app.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val message = TextView(app).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.WHITE)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val bar = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(16), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.rgb(32, 33, 36))
            }
            addView(message, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        if (buttonText != null) {
            val button = Button(app).apply {
                this.text = buttonText
                isAllCaps = false
                minHeight = dp(48)
                minWidth = dp(64)
                setTextColor(Color.rgb(32, 33, 36))
                background = GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(Color.WHITE)
                }
                setOnClickListener { onButton() }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(12)
            bar.addView(button, lp)
        }
        // Oben: Das automatische Scrollen setzt weiter unten an und träfe sonst die Leiste.
        val params = WindowManager.LayoutParams(
            minOf(app.resources.displayMetrics.widthPixels - dp(16), dp(480)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(8)
        }
        if (runCatching { wm.addView(bar, params) }.isSuccess) {
            root = bar
            label = message
        }
    }

    /** Zeigt [text] für [durationMs], entfernt die Leiste und ruft danach [onGone] auf. */
    fun showFor(text: String, durationMs: Long, onGone: () -> Unit) {
        show(text)
        main.postDelayed({
            remove()
            onGone()
        }, durationMs)
    }

    fun setText(text: String) {
        label?.text = text
    }

    /** Unsichtbar, aber weiter antippbar: „Stopp“ wirkt auch in dem Moment, in dem ein Bild entsteht. */
    fun setInvisible(invisible: Boolean) {
        root?.alpha = if (invisible) 0f else 1f
    }

    fun remove() {
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        label = null
    }
}
