package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * Bereichsauswahl „von hier nach da“: Rechteck aufziehen, Ausschnitt aufnehmen, Nachaktionen anbieten.
 * Nur auf dem Hauptthread benutzen. Die Ereignisse kommen vom Button (OverlayService).
 */
object RegionSelect {

    private const val HIDE_DELAY_MS = 300L
    private const val POST_BAR_TIMEOUT_MS = 6000L

    private val handler = Handler(Looper.getMainLooper())

    private var service: OverlayService? = null
    private var wm: WindowManager? = null
    private var overlay: RegionSelectOverlay? = null
    private var postBar: View? = null
    private var startX = 0f
    private var startY = 0f
    private var screenW = 0
    private var screenH = 0
    private var capturing = false
    private var autoSave: Runnable? = null
    private var generation = 0

    val isActive: Boolean
        get() = overlay != null || capturing || postBar != null

    /** Zeigt das Rubber-Band-Rechteck ab dem Punkt (Bildschirmpixel). */
    fun begin(service: OverlayService, startX: Float, startY: Float) {
        cancel()
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        this.service = service
        this.wm = manager
        this.startX = startX
        this.startY = startY
        val (w, h) = realScreenSize(manager)
        screenW = w
        screenH = h
        val o = RegionSelectOverlay(service, manager)
        if (!o.show()) {
            this.service = null
            this.wm = null
            Toast.makeText(
                service,
                "Anzeige nicht möglich: Berechtigung „Über anderen Apps anzeigen“ prüfen.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        overlay = o
        o.setBox(RegionSelectLogic.normalize(startX, startY, startX, startY, screenW, screenH))
    }

    /** Zieht das Rechteck zum aktuellen Punkt. */
    fun update(x: Float, y: Float) {
        val o = overlay ?: return
        if (capturing) return
        o.setBox(RegionSelectLogic.normalize(startX, startY, x, y, screenW, screenH))
    }

    /** Beendet die Auswahl und nimmt den Ausschnitt auf. Zu klein gilt als Abbruch. */
    fun finish(x: Float, y: Float) {
        val svc = service
        if (overlay == null || svc == null || capturing) return
        val box = RegionSelectLogic.normalize(startX, startY, x, y, screenW, screenH)
        if (RegionSelectLogic.isTooSmall(box)) {
            cancel()
            return
        }
        capture(svc, box)
    }

    /** Entfernt alle Overlays und setzt den Zustand zurück. */
    fun cancel() {
        generation++
        autoSave?.let { handler.removeCallbacks(it) }
        autoSave = null
        overlay?.dismiss()
        overlay = null
        removePostBar()
        if (capturing) {
            capturing = false
            service?.setHiddenForRecording(false)
        }
        service = null
        wm = null
    }

    /** Nimmt einen Bereich direkt auf (z. B. Bounds eines erkannten Objekts) und bietet die Nachaktionen an. */
    fun captureRect(service: OverlayService, left: Int, top: Int, right: Int, bottom: Int) {
        cancel()
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        this.service = service
        this.wm = manager
        val (w, h) = realScreenSize(manager)
        screenW = w
        screenH = h
        val box = RegionSelectLogic.normalize(left, top, right, bottom, screenW, screenH)
        if (RegionSelectLogic.isTooSmall(box)) {
            cancel()
            return
        }
        capture(service, box)
    }

    // --- Aufnahme ---

    private fun capture(svc: OverlayService, box: RegionSelectLogic.Box) {
        val capture = CaptureService.instance
        if (capture == null) {
            // Wie beim Zuschnitt: Dienst fehlt, Erlaubnis anfragen.
            Toast.makeText(
                svc,
                "Screenshot-Dienst startet. Bitte die Bildschirmaufnahme erlauben und die Geste danach nochmal auslösen.",
                Toast.LENGTH_LONG,
            ).show()
            cancel()
            svc.startActivity(
                android.content.Intent(svc, CaptureRequestActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        ScreenshotStore.watermarkPackage = FloatAccessibilityService.instance?.lastApp
        capturing = true
        val gen = ++generation
        overlay?.setVisible(false)
        svc.setHiddenForRecording(true)
        handler.postDelayed({
            if (gen != generation) return@postDelayed
            val full = capture.grab()
            svc.setHiddenForRecording(false)
            capturing = false
            if (full == null) {
                Toast.makeText(svc, "Noch kein Bild verfügbar, bitte nochmal versuchen", Toast.LENGTH_SHORT).show()
                cancel()
                return@postDelayed
            }
            val part = cropBitmap(full, box)
            if (full !== part) full.recycle()
            if (part == null) {
                Toast.makeText(svc, "Speichern fehlgeschlagen", Toast.LENGTH_SHORT).show()
                cancel()
                return@postDelayed
            }
            afterCapture(svc, box, part)
        }, HIDE_DELAY_MS)
    }

    private fun cropBitmap(full: Bitmap, box: RegionSelectLogic.Box): Bitmap? {
        val b = RegionSelectLogic.toBitmap(box, screenW, screenH, full.width, full.height)
        if (b.width <= 0 || b.height <= 0) return null
        return runCatching { Bitmap.createBitmap(full, b.left, b.top, b.width, b.height) }.getOrNull()
    }

    // --- Nachaktionen ---

    private fun afterCapture(svc: OverlayService, box: RegionSelectLogic.Box, part: Bitmap) {
        if (!AppSettings.regionPostBarEnabled) {
            saveAndToast(svc, part)
            cancel()
            return
        }
        // Rahmen bleibt stehen (ohne Abdunklung), die Leiste liegt darunter oder darüber.
        val o = overlay ?: RegionSelectOverlay(svc, wm ?: return).also {
            if (it.show()) overlay = it
        }
        o.setVisible(true)
        o.setBox(box, dimmed = false)
        if (!showPostBar(svc, box, part)) {
            saveAndToast(svc, part)
            cancel()
            return
        }
        val gen = generation
        val task = Runnable {
            if (gen != generation) return@Runnable
            // Leiste ignoriert: Standard „Speichern“
            saveAndToast(svc, part)
            cancel()
        }
        autoSave = task
        handler.postDelayed(task, POST_BAR_TIMEOUT_MS)
    }

    private fun saveAndToast(svc: Context, part: Bitmap): android.net.Uri? {
        val uri = ScreenshotStore.save(svc, part)
        Toast.makeText(
            svc,
            if (uri != null) "Gespeichert in Bilder/Orbitly" else "Speichern fehlgeschlagen",
            Toast.LENGTH_SHORT,
        ).show()
        return uri
    }

    private fun stopAutoSave() {
        autoSave?.let { handler.removeCallbacks(it) }
        autoSave = null
    }

    private fun showPostBar(svc: OverlayService, box: RegionSelectLogic.Box, part: Bitmap): Boolean {
        val manager = wm ?: return false
        val density = svc.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val bar = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.argb(220, 0, 0, 0))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun add(label: String, onClick: () -> Unit) {
            val button = Button(svc).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(44)
                minimumHeight = dp(44)
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener {
                    stopAutoSave()
                    onClick()
                }
            }
            bar.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        add("Speichern") {
            saveAndToast(svc, part)
            cancel()
        }
        add("Teilen") {
            val uri = ScreenshotStore.save(svc, part)
            cancel()
            if (uri != null) {
                ScreenshotStore.share(svc, uri)
            } else {
                Toast.makeText(svc, "Speichern fehlgeschlagen", Toast.LENGTH_SHORT).show()
            }
        }
        add("In Zwischenablage") {
            copyToClipboard(svc, part)
            cancel()
        }
        add("Zuschneiden/Bearbeiten") {
            cancel()
            CropOverlay(svc, manager, part).show()
        }
        add("Text erkennen") {
            cancel()
            recognizeText(svc, manager, part)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        // Größe der Leiste vorab messen, um sie am Rechteck auszurichten.
        bar.measure(
            View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST),
        )
        val barW = bar.measuredWidth
        val barH = bar.measuredHeight
        val margin = dp(8)
        params.x = box.left.coerceIn(0, (screenW - barW).coerceAtLeast(0))
        val below = box.bottom + margin
        params.y = if (below + barH <= screenH) below else (box.top - margin - barH).coerceAtLeast(0)
        return try {
            manager.addView(bar, params)
            postBar = bar
            true
        } catch (e: RuntimeException) {
            postBar = null
            false
        }
    }

    private fun removePostBar() {
        postBar?.let { v -> wm?.let { runCatching { it.removeView(v) } } }
        postBar = null
    }

    private fun copyToClipboard(context: Context, bitmap: Bitmap) {
        val ok = runCatching {
            val file = File(context.cacheDir, "region_clip.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Orbitly Ausschnitt", uri))
        }.isSuccess
        Toast.makeText(
            context,
            if (ok) "In Zwischenablage kopiert" else "Kopieren fehlgeschlagen",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun recognizeText(context: Context, manager: WindowManager, bitmap: Bitmap) {
        OcrEngine.processUpscaled(
            bitmap,
            onResult = { result ->
                val text = result.text.trim()
                if (text.isEmpty()) {
                    Toast.makeText(context, "Kein Text erkannt", Toast.LENGTH_SHORT).show()
                } else {
                    TextResultOverlay(context, manager, "Erkannter Text", text).show()
                }
                OcrEngine.release()
            },
            onFail = {
                Toast.makeText(context, "Texterkennung fehlgeschlagen", Toast.LENGTH_SHORT).show()
                OcrEngine.release()
            },
        )
    }

    @Suppress("DEPRECATION")
    private fun realScreenSize(manager: WindowManager): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= 30) {
            val b = manager.maximumWindowMetrics.bounds
            return b.width() to b.height()
        }
        val m = DisplayMetrics()
        manager.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }
}
