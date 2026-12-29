package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** Ein auswählbarer Textabschnitt mit seiner Position auf dem Bildschirm. */
data class PickBox(val text: String, val rect: Rect)

/** Reine Rechenhilfen für OCR (ohne Android-Abhängigkeit, testbar). */
object OcrGeometry {
    /** Kleine Ausschnitte (kürzere Seite unter diesem Wert in Pixeln) werden vor der Erkennung vergrößert. */
    const val SMALL_SIDE_PX = 160

    /** Faktor 2 für kleine Ausschnitte, sonst 1. */
    fun upscaleFactor(width: Int, height: Int): Int =
        if (width > 0 && height > 0 && minOf(width, height) < SMALL_SIDE_PX) 2 else 1

    /** Faktor Bildschirm → Bitmap aus der echten Bildgröße und der Fenstergröße (0 oder weniger gilt als 1); vertauscht: Bitmap → Bildschirm. */
    fun scale(bitmapSize: Int, windowSize: Int): Float =
        if (bitmapSize > 0 && windowSize > 0) bitmapSize.toFloat() / windowSize else 1f

    /**
     * Rechteck in Fensterkoordinaten → Pixelbereich im Bitmap (links, oben, rechts, unten),
     * begrenzt auf das Bild und mindestens 1 Pixel groß. Kein Bild: null.
     */
    fun cropBounds(
        l: Int, t: Int, r: Int, b: Int,
        bitmapW: Int, bitmapH: Int, windowW: Int, windowH: Int,
    ): IntArray? {
        if (bitmapW < 1 || bitmapH < 1) return null
        val sx = scale(bitmapW, windowW)
        val sy = scale(bitmapH, windowH)
        val left = (l * sx).toInt().coerceIn(0, bitmapW - 1)
        val top = (t * sy).toInt().coerceIn(0, bitmapH - 1)
        val right = (r * sx).toInt().coerceIn(left + 1, bitmapW)
        val bottom = (b * sy).toInt().coerceIn(top + 1, bitmapH)
        return intArrayOf(left, top, right, bottom)
    }
}

/**
 * Ein gemeinsamer ML-Kit-Erkenner statt eines neuen je Aufruf.
 * Nur auf dem Hauptthread benutzen. [release] schließt ihn, sobald nichts mehr läuft.
 */
object OcrEngine {
    private var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null
    private var pending = 0
    private var releaseWanted = false

    fun process(
        bitmap: Bitmap,
        onResult: (com.google.mlkit.vision.text.Text) -> Unit,
        onFail: () -> Unit,
    ) {
        val rec = recognizer ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { recognizer = it }
        releaseWanted = false
        pending++
        rec.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener {
                pending--
                onResult(it)
                closeIfIdle()
            }
            .addOnFailureListener {
                pending--
                onFail()
                closeIfIdle()
            }
    }

    /** Ausschnitt ggf. 2× vergrößern (kleine Ausschnitte werden besser erkannt), dann erkennen. */
    fun processUpscaled(
        bitmap: Bitmap,
        onResult: (com.google.mlkit.vision.text.Text) -> Unit,
        onFail: () -> Unit,
    ) {
        val f = OcrGeometry.upscaleFactor(bitmap.width, bitmap.height)
        val input = if (f > 1) {
            runCatching { Bitmap.createScaledBitmap(bitmap, bitmap.width * f, bitmap.height * f, true) }.getOrDefault(bitmap)
        } else {
            bitmap
        }
        process(input, onResult, onFail)
    }

    /** Wird beim Schließen der Fenster gerufen; schließt den Erkenner, wenn nichts mehr läuft. */
    fun release() {
        releaseWanted = true
        closeIfIdle()
    }

    private fun closeIfIdle() {
        if (releaseWanted && pending <= 0) {
            runCatching { recognizer?.close() }
            recognizer = null
            releaseWanted = false
        }
    }
}

object ScreenText {

    /** Sammelt sichtbaren Text aus einem Fenster der Bedienungshilfe. Passwortfelder werden übersprungen. */
    fun collect(node: AccessibilityNodeInfo, out: MutableList<PickBox>, depth: Int = 0) {
        if (depth > 60 || out.size > 2000 || !node.isVisibleToUser || node.isPassword) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = if (text.isNotEmpty()) text else if (node.childCount == 0) desc else ""
        if (label.isNotEmpty()) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0 && out.none { it.text == label && it.rect == r }) {
                out.add(PickBox(label, r))
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, out, depth + 1)
        }
    }

    /**
     * Fügt die gewählten Abschnitte in Lesereihenfolge zusammen: Abschnitte, deren Mitte in der Höhe der
     * ersten Box einer Zeile liegt, bilden eine Zeile (links nach rechts, Leerzeichen); Zeilen trennt ein Umbruch.
     * So bleibt die Reihenfolge auch bei leicht versetzten Oberkanten stabil.
     */
    fun join(selected: List<PickBox>): String {
        val byTop = selected.sortedWith(compareBy({ it.rect.top }, { it.rect.left }))
        val lines = mutableListOf<MutableList<PickBox>>()
        for (box in byTop) {
            val line = lines.lastOrNull()
            val ref = line?.first()
            val cy = box.rect.centerY()
            if (line != null && ref != null && cy >= ref.rect.top && cy <= ref.rect.bottom) line.add(box) else lines.add(mutableListOf(box))
        }
        return lines.joinToString("\n") { l -> l.sortedBy { it.rect.left }.joinToString(" ") { it.text } }
    }

    /**
     * Texterkennung per ML Kit auf einem Bildschirmfoto. Die Positionen werden auf Bildschirmpixel umgerechnet.
     * Gewählt wird je Wort ([com.google.mlkit.vision.text.Text.Element]); fehlen Wörter, gilt die Zeile.
     */
    fun recognize(bitmap: Bitmap, scaleX: Float, scaleY: Float, onDone: (List<PickBox>) -> Unit) {
        fun scaled(b: Rect) = Rect(
            (b.left * scaleX).toInt(),
            (b.top * scaleY).toInt(),
            (b.right * scaleX).toInt(),
            (b.bottom * scaleY).toInt(),
        )
        OcrEngine.process(
            bitmap,
            onResult = { result ->
                val out = mutableListOf<PickBox>()
                for (block in result.textBlocks) {
                    for (line in block.lines) {
                        val words = line.elements.filter { it.boundingBox != null && it.text.isNotBlank() }
                        if (words.isEmpty()) {
                            val b = line.boundingBox ?: continue
                            out.add(PickBox(line.text, scaled(b)))
                        } else {
                            words.forEach { w -> out.add(PickBox(w.text, scaled(w.boundingBox!!))) }
                        }
                    }
                }
                onDone(out)
            },
            onFail = { onDone(emptyList()) },
        )
    }
}

/** Was der Picker vom Overlay-Dienst braucht (Bildschirmfoto, Button ausblenden, Erlaubnis anfordern). */
interface PickerHost {
    fun captureReady(): Boolean
    fun grab(): Bitmap?
    fun hideButton(hide: Boolean)

    /** Fragt nach der Aufnahme-Erlaubnis; [resume] läuft nach dem Erlauben, außer es wurde inzwischen gedreht. */
    fun requestCapture(resume: () -> Unit)
    fun ocrWholeScreen()
}

private class PickerView(context: Context, private val boxes: List<PickBox>, val selected: MutableSet<Int>) : View(context) {
    var onChange: (() -> Unit)? = null
    var onRegion: ((Rect) -> Unit)? = null
    var regionMode = false
        set(value) {
            field = value
            rubber = null
            invalidate()
        }

    init {
        contentDescription = "Bildschirmtext auswählen. Abschnitte antippen oder mit dem Finger überstreichen."
    }

    private val density = context.resources.displayMetrics.density
    private val stroke = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.parseColor("#4FC3F7")
    }
    private val fill = Paint().apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#774FC3F7")
    }
    private val rubberFill = Paint().apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#33FFFFFF")
    }
    private val rubberStroke = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
    }
    private val loc = IntArray(2)
    private var dragAdd: Boolean? = null
    private var rubber: Rect? = null
    private var rubberMode = false
    private var startX = 0
    private var startY = 0

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(loc)
        canvas.drawColor(Color.parseColor("#44000000"))
        if (!regionMode) {
            boxes.forEachIndexed { i, b ->
                val r = RectF(
                    (b.rect.left - loc[0]).toFloat(),
                    (b.rect.top - loc[1]).toFloat(),
                    (b.rect.right - loc[0]).toFloat(),
                    (b.rect.bottom - loc[1]).toFloat(),
                )
                if (i in selected) canvas.drawRect(r, fill)
                canvas.drawRect(r, stroke)
            }
        }
        rubber?.let {
            val r = RectF(
                (it.left - loc[0]).toFloat(),
                (it.top - loc[1]).toFloat(),
                (it.right - loc[0]).toFloat(),
                (it.bottom - loc[1]).toFloat(),
            )
            canvas.drawRect(r, rubberFill)
            canvas.drawRect(r, rubberStroke)
        }
    }

    private fun hit(x: Int, y: Int): Int =
        boxes.withIndex()
            .filter { it.value.rect.contains(x, y) }
            .minByOrNull { it.value.rect.width().toLong() * it.value.rect.height() }
            ?.index ?: -1

    private fun apply(index: Int) {
        val add = dragAdd ?: return
        if (index < 0) return
        val changed = if (add) selected.add(index) else selected.remove(index)
        if (changed) {
            invalidate()
            onChange?.invoke()
        }
    }

    private fun normalized(x: Int, y: Int) =
        Rect(minOf(startX, x), minOf(startY, y), maxOf(startX, x), maxOf(startY, y))

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.rawX.toInt()
        val y = e.rawY.toInt()
        if (regionMode) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = x
                    startY = y
                    rubber = Rect(x, y, x, y)
                }
                MotionEvent.ACTION_MOVE -> {
                    rubber = normalized(x, y)
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    val r = normalized(x, y)
                    rubber = if (r.width() > 24 && r.height() > 24) r else null
                    invalidate()
                    rubber?.let { onRegion?.invoke(it) }
                }
                MotionEvent.ACTION_CANCEL -> {
                    rubber = null
                    invalidate()
                }
            }
            return true
        }
        val index = hit(x, y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (index >= 0) {
                    dragAdd = index !in selected
                    apply(index)
                } else {
                    // Auf leerer Fläche beginnen: Rahmen aufziehen und alles darin auswählen
                    rubberMode = true
                    startX = x
                    startY = y
                    rubber = Rect(x, y, x, y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (rubberMode) {
                    val r = normalized(x, y)
                    rubber = r
                    var changed = false
                    boxes.forEachIndexed { i, b ->
                        if (r.contains(b.rect.centerX(), b.rect.centerY()) && selected.add(i)) changed = true
                    }
                    invalidate()
                    if (changed) onChange?.invoke()
                } else {
                    apply(index)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragAdd = null
                rubberMode = false
                rubber = null
                invalidate()
            }
        }
        return true
    }
}

/**
 * Vollbild-Ebene über der aktuellen App.
 *
 * Text: Jeder erkannte Abschnitt ist eine Fläche. Antippen, darüberwischen oder auf leerer Fläche
 * einen Rahmen aufziehen wählt aus.
 * Bereich: Rahmen aufziehen und darin Text erkennen, Code lesen oder das Bild speichern.
 * Codes: liest QR- und Barcodes auf dem ganzen Bildschirm.
 */
class TextPickerOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val boxes: List<PickBox>,
    private val host: PickerHost,
) {
    companion object {
        /** Name des Fensters: für die Vorlesefunktion und zum Wiederfinden im Test. */
        const val WINDOW_TITLE = "Orbitly Textauswahl"
        private var open: TextPickerOverlay? = null
    }

    private var root: FrameLayout? = null
    private var frame: Bitmap? = null

    fun show(startInRegionMode: Boolean = false) {
        // Nie zwei Auswahl-Ebenen übereinander, z. B. wenn eine nach der Erlaubnis wiederkommt.
        open?.dismiss()
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val selected = mutableSetOf<Int>()
        val picker = PickerView(context, boxes, selected)
        var region: Rect? = null

        fun selectedBoxes() = selected.sorted().map { boxes[it] }
        fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

        fun button(label: String, onClick: () -> Unit) = Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            minWidth = 0
            minimumWidth = dp(48)
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { onClick() }
        }

        fun row(vararg buttons: Button) = ScreenPickFlowLayout(context, 0).apply {
            buttons.forEach { addView(it) }
        }

        val copyButton = button("Kopieren (0)") {}
        copyButton.contentDescription = "Auswahl kopieren"
        picker.onChange = {
            copyButton.text = "Kopieren (${selected.size})"
            copyButton.contentDescription = "Auswahl kopieren, ${selected.size} ausgewählt"
        }
        copyButton.setOnClickListener {
            val text = ScreenText.join(selectedBoxes())
            if (text.isBlank()) {
                toast("Nichts ausgewählt")
            } else {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Text", text))
                toast("Kopiert")
                dismiss()
            }
        }

        // Aktionen für den aufgezogenen Bereich
        val regionBar = row(
            button("Text (OCR)") {
                val r = region ?: return@button
                withFrame { bmp ->
                    val crop = crop(bmp, r) ?: return@withFrame
                    toast("Text wird erkannt …")
                    OcrEngine.processUpscaled(
                        crop,
                        onResult = { res ->
                            // Inzwischen geschlossen: kein Ergebnisfenster mehr aufdrängen.
                            if (root == null) return@processUpscaled
                            val t = res.text.trim()
                            if (t.isEmpty()) {
                                toast("Kein Text erkannt")
                            } else {
                                dismiss()
                                TextResultOverlay(context, wm, "Erkannter Text", t).show()
                            }
                        },
                        onFail = { toast("Texterkennung fehlgeschlagen") },
                    )
                }
            },
            button("Code") {
                val r = region ?: return@button
                withFrame { bmp -> scanCodes(crop(bmp, r) ?: return@withFrame) }
            },
            button("Bild speichern") {
                val r = region ?: return@button
                withFrame { bmp ->
                    val crop = crop(bmp, r) ?: return@withFrame
                    ScreenshotStore.saveAsync(context, crop) { uri ->
                        toast(if (uri != null) "Gespeichert in Bilder/Orbitly" else ScreenshotStore.SAVE_FAILED)
                    }
                    dismiss()
                }
            },
        ).apply { visibility = View.GONE }
        picker.onRegion = { r ->
            region = r
            regionBar.visibility = View.VISIBLE
        }

        lateinit var regionToggle: Button
        regionToggle = button("Bereich") {
            if (!host.captureReady()) {
                dismiss()
                // Nach dem Erlauben dieselbe Auswahl wieder zeigen, gleich im Bereichsmodus.
                host.requestCapture { show(startInRegionMode = true) }
            } else {
                picker.regionMode = !picker.regionMode
                regionToggle.text = if (picker.regionMode) "Bereich ✓" else "Bereich"
                regionToggle.contentDescription =
                    if (picker.regionMode) "Bereichsmodus an, zum Beenden antippen" else "Bereich aufziehen"
                region = null
                regionBar.visibility = View.GONE
            }
        }

        if (startInRegionMode && host.captureReady()) regionToggle.performClick()

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            elevation = dp(8).toFloat()
            addView(regionBar)
            addView(
                row(
                    button("Alle") {
                        selected.addAll(boxes.indices)
                        picker.invalidate()
                        picker.onChange?.invoke()
                    },
                    button("Keine") {
                        selected.clear()
                        picker.invalidate()
                        picker.onChange?.invoke()
                    },
                    copyButton,
                    button("Mehr") {
                        val text = ScreenText.join(selectedBoxes())
                        if (text.isBlank()) {
                            toast("Nichts ausgewählt")
                        } else {
                            dismiss()
                            TextResultOverlay(context, wm, "Ausgewählter Text", text).show()
                        }
                    },
                    button("✕") { dismiss() }.apply {
                    contentDescription = "Schließen"
                    minimumWidth = dp(48)
                },
                ),
            )
            addView(
                row(
                    regionToggle,
                    button("Codes") { withFrame { bmp -> scanCodes(bmp) } },
                    button("OCR") {
                        dismiss()
                        host.ocrWholeScreen()
                    },
                ),
            )
        }

        val rootFrame = FrameLayout(context)
        rootFrame.addView(picker, FrameLayout.LayoutParams(-1, -1))
        // Leiste immer über der Navigationsleiste und neben einem Kamera-Ausschnitt
        val (screenW, screenH) = ScreenPickWindow.screenSize(wm)
        val area = ScreenPickWindow.safeArea(context, wm)
        rootFrame.addView(
            panel,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                leftMargin = area.left
                rightMargin = screenW - area.right
                topMargin = area.top
                bottomMargin = maxOf(dp(72), screenH - area.bottom + dp(8))
            },
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).also {
            ScreenPickWindow.alignToScreen(it)
            it.title = WINDOW_TITLE
        }

        try {
            wm.addView(rootFrame, params)
            root = rootFrame
            open = this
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

    /** Holt einmal ein Bildschirmfoto (Picker kurz unsichtbar) und führt danach [block] aus. */
    private fun withFrame(block: (Bitmap) -> Unit) {
        frame?.let {
            block(it)
            return
        }
        if (!host.captureReady()) {
            dismiss()
            host.requestCapture {
                show()
                withFrame(block)
            }
            return
        }
        val r = root ?: return
        r.visibility = View.INVISIBLE
        host.hideButton(true)
        Handler(Looper.getMainLooper()).postDelayed({
            val bmp = runCatching { host.grab() }.getOrNull()
            host.hideButton(false)
            r.visibility = View.VISIBLE
            if (root == null) return@postDelayed
            if (bmp == null) {
                Toast.makeText(context, "Noch kein Bild verfügbar, bitte nochmal versuchen", Toast.LENGTH_SHORT).show()
            } else {
                frame = bmp
                block(bmp)
            }
        }, 300)
    }

    private fun crop(bmp: Bitmap, r: Rect): Bitmap? {
        // Der Bereich kommt in Bildschirmpixeln (rawX/rawY), also zählt die Bildschirm-, nicht die Fenstergröße.
        val (winW, winH) = ScreenPickWindow.screenSize(wm)
        val b = OcrGeometry.cropBounds(r.left, r.top, r.right, r.bottom, bmp.width, bmp.height, winW, winH) ?: return null
        return runCatching { Bitmap.createBitmap(bmp, b[0], b[1], b[2] - b[0], b[3] - b[1]) }.getOrNull()
    }

    private fun scanCodes(bitmap: Bitmap) {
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

    fun dismiss() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        frame = null
        if (open === this) open = null
        OcrEngine.release()
    }
}
