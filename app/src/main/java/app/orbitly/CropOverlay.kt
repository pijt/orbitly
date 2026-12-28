package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlin.math.max
import kotlin.math.min

/** Woher ein Ausschnitt stammt: linke obere Ecke und Maße des ganzen Bildschirmfotos in dessen Pixeln. */
data class CropSource(val left: Int, val top: Int, val fullW: Int, val fullH: Int)

/**
 * Vollbild-Fenster über allem: zeigt den Screenshot, der Nutzer zieht einen Bereich auf.
 * Danach: Speichern, Teilen, Text erkennen, Code lesen (QR und Barcodes) oder Abbrechen.
 * Ohne aufgezogenen Bereich gilt das ganze Bild. Ist [screenshot] selbst nur ein Ausschnitt,
 * sagt [source], wo er auf dem Bildschirm lag (für „Bereich aufnehmen“).
 */
class CropOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val screenshot: Bitmap,
    private val source: CropSource = CropSource(0, 0, screenshot.width, screenshot.height),
) {
    private var root: View? = null
    private var saving = false

    fun show() {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val cropView = CropView(context, screenshot)
        val bar = ScreenPickFlowLayout(context, dp(4)).apply { setPadding(dp(8), dp(8), dp(8), dp(8)) }

        fun add(label: String, onClick: () -> Unit) {
            bar.addView(
                Button(context).apply {
                    text = label
                    isAllCaps = false
                    minHeight = dp(48)
                    minimumHeight = dp(48)
                    setOnClickListener { onClick() }
                },
            )
        }

        add("Speichern") {
            save(cropView) {
                Toast.makeText(context, "Gespeichert in Bilder/Orbitly", Toast.LENGTH_SHORT).show()
            }
        }
        add("Teilen") { save(cropView) { uri -> ScreenshotStore.share(context, uri) } }
        add("Text erkennen") { recognizeText(cropView.selectedBitmap() ?: screenshot) }
        add("Code lesen") { scanCode(cropView.selectedBitmap() ?: screenshot) }
        add("Bereich aufnehmen") { recordRegion(cropView.selectedRegion(source)) }
        add("Abbrechen") { dismiss() }

        // Bild und Leiste untereinander: Die Leiste verdeckt keinen Teil des Bildes.
        val panel = BackAwarePanel(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            onBack = { dismiss() }
            addView(cropView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                bar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        fun padToSafeArea() {
            val (w, h) = ScreenPickWindow.screenSize(wm)
            val area = ScreenPickWindow.safeArea(context, wm)
            panel.setPadding(area.left, area.top, w - area.right, h - area.bottom)
        }
        padToSafeArea()
        panel.onConfigChanged = { padToSafeArea() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT,
        ).also { ScreenPickWindow.alignToScreen(it) }

        try {
            wm.addView(panel, params)
            root = panel
            panel.requestFocus()
        } catch (e: RuntimeException) {
            // Überlagerungs-Berechtigung entzogen (SecurityException) oder ungültiges Fenster (BadTokenException)
            root = null
            Toast.makeText(context, ScreenPickWindow.DENIED_TEXT, Toast.LENGTH_LONG).show()
        }
    }

    /** Speichert Auswahl oder ganzes Bild. Klappt es nicht, bleibt das Fenster für einen neuen Versuch offen. */
    private fun save(cropView: CropView, onSaved: (Uri) -> Unit) {
        if (saving) return
        saving = true
        ScreenshotStore.saveAsync(context, cropView.selectedBitmap() ?: screenshot) { uri ->
            saving = false
            if (uri != null) {
                dismiss()
                onSaved(uri)
            } else {
                Toast.makeText(context, ScreenshotStore.SAVE_FAILED, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun dismiss() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        OcrEngine.release()
    }

    /** Startet die Bildschirmaufnahme für den gewählten Bereich (Ton nach Einstellung „Mikrofon“). */
    private fun recordRegion(region: RecordingLogic.Region?) {
        if (region == null) {
            Toast.makeText(context, "Erst mit dem Finger einen Bereich im Bild aufziehen, nicht zu klein", Toast.LENGTH_SHORT).show()
            return
        }
        val capture = CaptureService.instance
        if (capture == null) {
            Toast.makeText(context, "Der Screenshot-Dienst läuft nicht mehr. Bitte in den Einstellungen neu starten.", Toast.LENGTH_LONG).show()
            return
        }
        dismiss()
        if (AppSettings.hideDuringRecording) OverlayService.instance?.setHiddenForRecording(true)
        // Kurz warten, bis dieses Fenster weg ist, sonst landet es im Video.
        Handler(Looper.getMainLooper()).postDelayed({
            if (!capture.startRecording(region)) {
                OverlayService.instance?.setHiddenForRecording(false)
                Toast.makeText(context, "Aufnahme konnte nicht gestartet werden", Toast.LENGTH_SHORT).show()
            }
        }, 300)
    }

    private fun recognizeText(bitmap: Bitmap) {
        Toast.makeText(context, "Text wird erkannt …", Toast.LENGTH_SHORT).show()
        OcrEngine.processUpscaled(
            bitmap,
            onResult = { result ->
                // Inzwischen geschlossen: kein Ergebnisfenster mehr aufdrängen.
                if (root == null) return@processUpscaled
                val text = result.text.trim()
                if (text.isEmpty()) {
                    Toast.makeText(context, "Kein Text erkannt", Toast.LENGTH_SHORT).show()
                } else {
                    dismiss()
                    TextResultOverlay(context, wm, "Erkannter Text", text).show()
                }
            },
            onFail = { Toast.makeText(context, "Texterkennung fehlgeschlagen", Toast.LENGTH_SHORT).show() },
        )
    }

    private fun scanCode(bitmap: Bitmap) {
        val scanner = BarcodeScanning.getClient()
        scanner.process(InputImage.fromBitmap(bitmap, 0))
            .addOnCompleteListener { runCatching { scanner.close() } }
            .addOnSuccessListener { codes ->
                if (root == null) return@addOnSuccessListener
                val values = codes.mapNotNull { it.rawValue }.filter { it.isNotBlank() }
                if (values.isEmpty()) {
                    Toast.makeText(context, "Kein Code erkannt", Toast.LENGTH_SHORT).show()
                } else {
                    dismiss()
                    TextResultOverlay(context, wm, "Gelesener Code", values.joinToString("\n\n")).show()
                }
            }
            .addOnFailureListener {
                Toast.makeText(context, "Code lesen fehlgeschlagen", Toast.LENGTH_SHORT).show()
            }
    }
}

/** Zeigt den Screenshot abgedunkelt und lässt einen Bereich aufziehen. */
private class CropView(context: Context, private val bitmap: Bitmap) : View(context) {

    init {
        contentDescription = "Screenshot. Bereich mit dem Finger aufziehen; ohne Auswahl gilt das ganze Bild."
    }

    private val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val border = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * context.resources.displayMetrics.density
    }
    private val hintSize = 18f * context.resources.displayMetrics.scaledDensity
    private val hint = Paint().apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    // Auswahl in Bildpixeln: bleibt beim Drehen und bei jeder Anzeigegröße richtig.
    private var startX = 0f
    private var startY = 0f
    private var endX = 0f
    private var endY = 0f
    private var hasSelection = false

    private fun fit(): RegionSelectLogic.Fit? = RegionSelectLogic.fitInside(bitmap.width, bitmap.height, width, height)

    private fun selection() = RectF(min(startX, endX), min(startY, endY), max(startX, endX), max(startY, endY))

    override fun onDraw(canvas: Canvas) {
        val f = fit() ?: return
        // Seitenverhältnis erhalten: Ein kleiner Ausschnitt darf nicht auf den ganzen Bildschirm verzerrt werden.
        val image = RectF(f.left, f.top, f.left + bitmap.width * f.scale, f.top + bitmap.height * f.scale)
        canvas.drawBitmap(bitmap, null, image, smooth)

        if (!hasSelection) {
            canvas.drawRect(image, dim)
            val text = "Bereich mit dem Finger aufziehen"
            hint.textSize = hintSize
            val textW = hint.measureText(text)
            if (textW > width * 0.9f) hint.textSize = hintSize * width * 0.9f / textW
            canvas.drawText(text, width / 2f, height / 2f, hint)
            return
        }
        val p = selection()
        val s = RectF(
            f.left + p.left * f.scale,
            f.top + p.top * f.scale,
            f.left + p.right * f.scale,
            f.top + p.bottom * f.scale,
        )
        canvas.drawRect(image.left, image.top, image.right, s.top, dim)
        canvas.drawRect(image.left, s.bottom, image.right, image.bottom, dim)
        canvas.drawRect(image.left, s.top, s.left, s.bottom, dim)
        canvas.drawRect(s.right, s.top, image.right, s.bottom, dim)
        canvas.drawRect(s, border)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val f = fit() ?: return true
        val x = ((e.x - f.left) / f.scale).coerceIn(0f, bitmap.width.toFloat())
        val y = ((e.y - f.top) / f.scale).coerceIn(0f, bitmap.height.toFloat())
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = x
                startY = y
                endX = x
                endY = y
                hasSelection = true
            }
            MotionEvent.ACTION_MOVE -> {
                endX = x
                endY = y
            }
            MotionEvent.ACTION_UP -> {
                endX = x
                endY = y
                // Nur getippt: Es gilt wieder das ganze Bild, und das soll man auch sehen.
                val s = selection()
                if (s.width() < MIN_PX || s.height() < MIN_PX) hasSelection = false
            }
        }
        invalidate()
        return true
    }

    /** Der gewählte Ausschnitt oder null, wenn nichts oder etwas Winziges gewählt ist. */
    fun selectedBitmap(): Bitmap? {
        if (!hasSelection) return null
        val s = selection()
        val left = s.left.toInt().coerceIn(0, bitmap.width - 1)
        val top = s.top.toInt().coerceIn(0, bitmap.height - 1)
        val right = s.right.toInt().coerceIn(left + 1, bitmap.width)
        val bottom = s.bottom.toInt().coerceIn(top + 1, bitmap.height)
        if (right - left < MIN_PX || bottom - top < MIN_PX) return null
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    /** Der gewählte Bereich in Pixeln des ganzen Bildschirms (gerade Maße) oder null, wenn nichts Brauchbares gewählt ist. */
    fun selectedRegion(source: CropSource): RecordingLogic.Region? {
        if (!hasSelection) return null
        val s = selection()
        return RecordingLogic.alignRegion(
            source.left + s.left.toInt(),
            source.top + s.top.toInt(),
            source.left + s.right.toInt(),
            source.top + s.bottom.toInt(),
            source.fullW,
            source.fullH,
        )
    }

    private companion object {
        const val MIN_PX = 10
    }
}
