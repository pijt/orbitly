package app.orbitly

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlin.math.max
import kotlin.math.min

/**
 * Vollbild-Fenster über allem: zeigt den Screenshot, der Nutzer zieht einen Bereich auf.
 * Danach: Speichern, Teilen, Text erkennen, Code lesen (QR und Barcodes) oder Abbrechen.
 * Ohne aufgezogenen Bereich gilt das ganze Bild.
 */
class CropOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val screenshot: Bitmap,
) {
    private var root: FrameLayout? = null

    fun show() {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val cropView = CropView(context, screenshot)

        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 0, 0, 0))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        fun addRow(buttons: List<Pair<String, () -> Unit>>) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.forEach { (label, onClick) ->
                val button = Button(context).apply {
                    text = label
                    isAllCaps = false
                    minHeight = (48 * density).toInt()
                    minimumHeight = (48 * density).toInt()
                    setOnClickListener { onClick() }
                }
                row.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            bar.addView(row)
        }

        addRow(
            listOf(
                "Speichern" to {
                    val part = cropView.selectedBitmap() ?: screenshot
                    val uri = ScreenshotStore.save(context, part)
                    Toast.makeText(
                        context,
                        if (uri != null) "Gespeichert in Bilder/Orbitly" else "Speichern fehlgeschlagen",
                        Toast.LENGTH_SHORT,
                    ).show()
                    if (uri != null) dismiss()
                },
                "Teilen" to {
                    val part = cropView.selectedBitmap() ?: screenshot
                    val uri = ScreenshotStore.save(context, part)
                    if (uri != null) {
                        dismiss()
                        ScreenshotStore.share(context, uri)
                    } else {
                        Toast.makeText(context, "Speichern fehlgeschlagen", Toast.LENGTH_SHORT).show()
                    }
                },
                "Abbrechen" to { dismiss() },
            ),
        )
        addRow(
            listOf(
                "Text erkennen" to { recognizeText(cropView.selectedBitmap() ?: screenshot) },
                "Code lesen" to { scanCode(cropView.selectedBitmap() ?: screenshot) },
            ),
        )
        addRow(
            listOf(
                "Bereich aufnehmen" to { recordRegion(cropView.selectedRegion()) },
            ),
        )

        val frame = FrameLayout(context)
        frame.addView(
            cropView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        frame.addView(
            bar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        try {
            wm.addView(frame, params)
            root = frame
        } catch (e: RuntimeException) {
            // Überlagerungs-Berechtigung entzogen (SecurityException) oder ungültiges Fenster (BadTokenException)
            root = null
            android.widget.Toast.makeText(
                context,
                "Anzeige nicht möglich: Berechtigung „Über anderen Apps anzeigen“ prüfen.",
                android.widget.Toast.LENGTH_LONG,
            ).show()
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
            Toast.makeText(context, "Erst einen Bereich aufziehen (mindestens ${RecordingLogic.MIN_REGION_PX} Pixel)", Toast.LENGTH_SHORT).show()
            return
        }
        val capture = CaptureService.instance
        if (capture == null) {
            Toast.makeText(context, "Screenshot-Dienst läuft nicht", Toast.LENGTH_SHORT).show()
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
        OcrEngine.processUpscaled(
            bitmap,
            onResult = { result ->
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
    private val hint = Paint().apply {
        color = Color.WHITE
        textSize = 18f * context.resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    private var startX = 0f
    private var startY = 0f
    private var endX = 0f
    private var endY = 0f
    private var hasSelection = false

    private fun selection() = RectF(
        min(startX, endX).coerceIn(0f, width.toFloat()),
        min(startY, endY).coerceIn(0f, height.toFloat()),
        max(startX, endX).coerceIn(0f, width.toFloat()),
        max(startY, endY).coerceIn(0f, height.toFloat()),
    )

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawBitmap(bitmap, null, RectF(0f, 0f, w, h), null)

        if (!hasSelection) {
            canvas.drawRect(0f, 0f, w, h, dim)
            canvas.drawText("Bereich mit dem Finger aufziehen", w / 2, h / 2, hint)
            return
        }
        val s = selection()
        canvas.drawRect(0f, 0f, w, s.top, dim)
        canvas.drawRect(0f, s.bottom, w, h, dim)
        canvas.drawRect(0f, s.top, s.left, s.bottom, dim)
        canvas.drawRect(s.right, s.top, w, s.bottom, dim)
        canvas.drawRect(s, border)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x
                startY = e.y
                endX = e.x
                endY = e.y
                hasSelection = true
            }
            MotionEvent.ACTION_MOVE -> {
                endX = e.x
                endY = e.y
            }
            MotionEvent.ACTION_UP -> {
                endX = e.x
                endY = e.y
            }
        }
        invalidate()
        return true
    }

    /** Der gewählte Ausschnitt oder null, wenn nichts oder etwas Winziges gewählt ist. */
    fun selectedBitmap(): Bitmap? {
        if (!hasSelection || width == 0 || height == 0) return null
        val s = selection()
        val sx = bitmap.width.toFloat() / width
        val sy = bitmap.height.toFloat() / height
        val left = (s.left * sx).toInt().coerceIn(0, bitmap.width - 1)
        val top = (s.top * sy).toInt().coerceIn(0, bitmap.height - 1)
        val right = (s.right * sx).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = (s.bottom * sy).toInt().coerceIn(top + 1, bitmap.height)
        if (right - left < 10 || bottom - top < 10) return null
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    /** Der gewählte Bereich in Bildpixeln (gerade Maße) oder null, wenn nichts Brauchbares gewählt ist. */
    fun selectedRegion(): RecordingLogic.Region? {
        if (!hasSelection || width == 0 || height == 0) return null
        val s = selection()
        val sx = bitmap.width.toFloat() / width
        val sy = bitmap.height.toFloat() / height
        return RecordingLogic.alignRegion(
            (s.left * sx).toInt(),
            (s.top * sy).toInt(),
            (s.right * sx).toInt(),
            (s.bottom * sy).toInt(),
            bitmap.width,
            bitmap.height,
        )
    }
}
