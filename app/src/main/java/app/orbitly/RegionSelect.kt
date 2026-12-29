package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private var postBarParams: WindowManager.LayoutParams? = null
    private var startX = 0f
    private var startY = 0f
    private var screenW = 0
    private var screenH = 0
    private var capturing = false
    private var autoSave: Runnable? = null
    private var generation = 0

    val isActive: Boolean
        get() = overlay != null || capturing || postBar != null

    /** true in dem kurzen Moment, in dem Button und Rahmen für das Bildschirmfoto ausgeblendet sind. */
    val isCapturing: Boolean get() = capturing

    /** Zeigt das Rubber-Band-Rechteck ab dem Punkt (Bildschirmpixel). */
    fun begin(service: OverlayService, startX: Float, startY: Float) {
        cancel()
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        this.service = service
        this.wm = manager
        this.startX = startX
        this.startY = startY
        val (w, h) = ScreenPickWindow.screenSize(manager)
        screenW = w
        screenH = h
        val o = RegionSelectOverlay(service, manager)
        if (!o.show()) {
            this.service = null
            this.wm = null
            Toast.makeText(service, ScreenPickWindow.DENIED_TEXT, Toast.LENGTH_LONG).show()
            return
        }
        overlay = o
        o.setBox(RegionSelectLogic.normalize(startX, startY, startX, startY, screenW, screenH))
    }

    /** Zieht das Rechteck zum aktuellen Punkt. */
    fun update(x: Float, y: Float) {
        val o = overlay ?: return
        if (capturing) return
        // Größenanzeige immer auf der Seite, die der Finger nicht verdeckt.
        o.setBox(RegionSelectLogic.normalize(startX, startY, x, y, screenW, screenH), labelBelow = y < startY)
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
            service?.setHiddenForCapture(false)
        }
        service = null
        wm = null
    }

    /** Offene Nachaktions-Leiste schließen; der Ausschnitt wird wie beim Ignorieren gespeichert. */
    fun finishPending() {
        autoSave?.run()
    }

    /** Dienst endet: offenen Ausschnitt sichern, alle Fenster weg. */
    fun shutdown() {
        // Eine Aktion, die noch auf die Aufnahme-Erlaubnis wartet, gehört zu diesem Dienst.
        ScreenPickResume.clear()
        finishPending()
        cancel()
    }

    /** Bildschirm gedreht: laufende Auswahl abbrechen; eine offene Leiste bleibt und rückt ins Bild. */
    fun onScreenChanged() {
        val manager = wm ?: return
        val (w, h) = ScreenPickWindow.screenSize(manager)
        if (w == screenW && h == screenH) return
        val bar = postBar
        val svc = service
        if (bar == null || svc == null) {
            cancel()
            return
        }
        screenW = w
        screenH = h
        // Der Rahmen passt nicht mehr zum gedrehten Inhalt.
        overlay?.dismiss()
        overlay = null
        val params = postBarParams ?: return
        val area = ScreenPickWindow.safeArea(svc, manager)
        placeBar(svc, bar, params, area, RegionSelectLogic.Box(area.left, area.bottom, area.right, area.bottom))
        runCatching { manager.updateViewLayout(bar, params) }
    }

    /** Nimmt einen Bereich direkt auf (z. B. Bounds eines erkannten Objekts) und bietet die Nachaktionen an. */
    fun captureRect(service: OverlayService, left: Int, top: Int, right: Int, bottom: Int) {
        cancel()
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        this.service = service
        this.wm = manager
        val (w, h) = ScreenPickWindow.screenSize(manager)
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
        // Fehlt nur die Erlaubnis: Bereich merken und danach ohne zweite Geste aufnehmen.
        val capture = svc.captureOrExplain(boundsMatter = true) {
            captureRect(svc, box.left, box.top, box.right, box.bottom)
        }
        if (capture == null) {
            cancel()
            return
        }
        ScreenshotStore.watermarkPackage = FloatAccessibilityService.instance?.lastApp
        capturing = true
        val gen = ++generation
        overlay?.setVisible(false)
        svc.setHiddenForCapture(true)
        handler.postDelayed({
            if (gen != generation) return@postDelayed
            val full = runCatching { capture.grab() }.getOrNull()
            capturing = false
            svc.setHiddenForCapture(false)
            if (full == null) {
                Toast.makeText(svc, "Noch kein Bild verfügbar, bitte nochmal versuchen", Toast.LENGTH_SHORT).show()
                cancel()
                return@postDelayed
            }
            val fullBox = RegionSelectLogic.toBitmap(box, screenW, screenH, full.width, full.height)
            val source = CropSource(fullBox.left, fullBox.top, full.width, full.height)
            val part = cropBitmap(full, fullBox)
            if (full !== part) full.recycle()
            if (part == null) {
                Toast.makeText(svc, "Der Bereich konnte nicht ausgeschnitten werden, bitte nochmal versuchen", Toast.LENGTH_SHORT).show()
                cancel()
                return@postDelayed
            }
            afterCapture(svc, box, part, source)
        }, HIDE_DELAY_MS)
    }

    private fun cropBitmap(full: Bitmap, b: RegionSelectLogic.Box): Bitmap? {
        if (b.width <= 0 || b.height <= 0) return null
        return runCatching { Bitmap.createBitmap(full, b.left, b.top, b.width, b.height) }.getOrNull()
    }

    // --- Nachaktionen ---

    private fun afterCapture(svc: OverlayService, box: RegionSelectLogic.Box, part: Bitmap, source: CropSource) {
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
        if (!showPostBar(svc, box, part, source)) {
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
        handler.postDelayed(task, postBarTimeoutMs(svc))
    }

    /** Die Leiste wird gerade berührt (z. B. gescrollt): Frist neu beginnen, nicht unter dem Finger speichern. */
    private fun restartAutoSave(context: Context) {
        val task = autoSave ?: return
        handler.removeCallbacks(task)
        handler.postDelayed(task, postBarTimeoutMs(context))
    }

    /** Speichert im Hintergrund; [part] wird danach freigegeben. */
    private fun saveAndToast(svc: Context, part: Bitmap) {
        ScreenshotStore.saveAsync(svc, part, recycle = true) { uri ->
            Toast.makeText(
                svc,
                if (uri != null) "Gespeichert in Bilder/Orbitly" else ScreenshotStore.SAVE_FAILED,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /** 6 s; wer in den Bedienungshilfen mehr Zeit zum Reagieren eingestellt hat, bekommt sie auch hier. */
    private fun postBarTimeoutMs(context: Context): Long {
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return POST_BAR_TIMEOUT_MS
        return am.getRecommendedTimeoutMillis(
            POST_BAR_TIMEOUT_MS.toInt(),
            AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT,
        ).toLong()
    }

    private fun stopAutoSave() {
        autoSave?.let { handler.removeCallbacks(it) }
        autoSave = null
    }

    private fun showPostBar(
        svc: OverlayService,
        box: RegionSelectLogic.Box,
        part: Bitmap,
        source: CropSource,
    ): Boolean {
        val manager = wm ?: return false
        val density = svc.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val content = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        // Passt bei großer Schrift oder im Querformat nicht alles hin, scrollt die Leiste.
        val bar = RegionSelectBar(svc) { restartAutoSave(svc) }.apply {
            setBackgroundColor(Color.argb(220, 0, 0, 0))
            isScrollbarFadingEnabled = false
            addView(content)
        }
        content.addView(
            TextView(svc).apply {
                text = RegionSelectLogic.autoSaveText(postBarTimeoutMs(svc))
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(dp(4), dp(4), dp(4), dp(4))
            },
        )
        val buttons = ScreenPickFlowLayout(svc, dp(4))
        content.addView(buttons)
        fun add(label: String, onClick: () -> Unit) {
            buttons.addView(
                Button(svc).apply {
                    text = label
                    isAllCaps = false
                    textSize = 13f
                    minWidth = 0
                    minimumWidth = dp(48)
                    minHeight = dp(48)
                    minimumHeight = dp(48)
                    setPadding(dp(10), 0, dp(10), 0)
                    setOnClickListener {
                        stopAutoSave()
                        onClick()
                    }
                },
            )
        }

        add("Speichern") {
            cancel()
            saveAndToast(svc, part)
        }
        add("Teilen") {
            cancel()
            ScreenshotStore.saveAsync(svc, part, recycle = true) { uri ->
                if (uri != null) {
                    ScreenshotStore.share(svc, uri)
                } else {
                    Toast.makeText(svc, ScreenshotStore.SAVE_FAILED, Toast.LENGTH_SHORT).show()
                }
            }
        }
        add("In Zwischenablage") {
            cancel()
            copyToClipboard(svc, part)
        }
        add("Zuschneiden/Bearbeiten") {
            cancel()
            CropOverlay(svc, manager, part, source).show()
        }
        add("Text erkennen") {
            cancel()
            recognizeText(svc, manager, part)
        }
        add("Verwerfen") {
            cancel()
            part.recycle()
            Toast.makeText(svc, "Verworfen, nichts gespeichert", Toast.LENGTH_SHORT).show()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).also { ScreenPickWindow.alignToScreen(it) }
        placeBar(svc, bar, params, ScreenPickWindow.safeArea(svc, manager), box)
        return try {
            manager.addView(bar, params)
            postBar = bar
            postBarParams = params
            true
        } catch (e: RuntimeException) {
            postBar = null
            postBarParams = null
            false
        }
    }

    /** Leiste messen und unter, sonst über das Rechteck legen, immer ganz in die nutzbare Fläche. */
    private fun placeBar(
        context: Context,
        bar: View,
        params: WindowManager.LayoutParams,
        area: ScreenPickArea,
        box: RegionSelectLogic.Box,
    ) {
        val margin = (8 * context.resources.displayMetrics.density).toInt()
        bar.measure(
            View.MeasureSpec.makeMeasureSpec((area.width - 2 * margin).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(area.height.coerceAtLeast(1), View.MeasureSpec.AT_MOST),
        )
        params.width = bar.measuredWidth
        params.height = bar.measuredHeight
        params.x = ScreenPickLogic.menuLeft((box.left + box.right) / 2, bar.measuredWidth, area.right, area.left)
        params.y = ScreenPickLogic.menuTop(box.top, box.bottom, bar.measuredHeight, area.bottom, margin, area.top)
    }

    private fun removePostBar() {
        postBar?.let { v -> wm?.let { runCatching { it.removeView(v) } } }
        postBar = null
        postBarParams = null
    }

    private fun copyToClipboard(context: Context, bitmap: Bitmap) {
        Thread {
            val uri = runCatching {
                val file = File(context.cacheDir, "region_clip.png")
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            }.getOrNull()
            bitmap.recycle()
            handler.post {
                val ok = uri != null && runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newUri(context.contentResolver, "Orbitly Ausschnitt", uri))
                }.isSuccess
                Toast.makeText(
                    context,
                    if (ok) "In die Zwischenablage kopiert" else "Kopieren fehlgeschlagen, bitte nochmal versuchen",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }.start()
    }

    private fun recognizeText(context: Context, manager: WindowManager, bitmap: Bitmap) {
        Toast.makeText(context, "Text wird erkannt …", Toast.LENGTH_SHORT).show()
        OcrEngine.processUpscaled(
            bitmap,
            onResult = { result ->
                bitmap.recycle()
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
}

/** Aktionsleiste, die bei Platzmangel scrollt und jede Berührung meldet. */
private class RegionSelectBar(context: Context, private val onTouched: () -> Unit) : ScrollView(context) {
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        onTouched()
        return super.dispatchTouchEvent(ev)
    }
}
