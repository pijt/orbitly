package app.orbitly

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Was der Auswahl-Modus vom OverlayService braucht. */
interface ScreenPickHost {
    /** Flow-Button unsichtbar (Finger liegt noch darauf) bzw. wieder in Ruhe zeigen. */
    fun setButtonHidden(hidden: Boolean)

    /** Button und Fenster für ein Bildschirmfoto aus-/einblenden. */
    fun hideForCapture(hide: Boolean)
    fun realScreenSize(): Pair<Int, Int>
    fun requestCapture()
}

/**
 * Auswahl-Modus des Flow-Buttons: Zeiger, Erkennung unter dem Zeiger, Menü am Rahmen,
 * Weitergabe an den Bereichsmodus ([RegionSelect]). Die Zustände entscheidet [ScreenPickMachine].
 */
class ScreenPickController(
    private val service: OverlayService,
    private val wm: WindowManager,
    private val handler: Handler,
    private val host: ScreenPickHost,
) {
    private var machine: ScreenPickMachine? = null
    private var pointer: ScreenPickPointerView? = null
    private var menu: View? = null
    private var ocrWords: List<ScreenPickTarget> = emptyList()
    private var lastQueryTime = 0L
    private var active = false

    /** true, solange ein Finger den Modus steuert. */
    val isActive: Boolean get() = active

    private val dwellRunnable = Runnable {
        val m = machine ?: return@Runnable
        if (active && m.dwellElapsed()) refreshPointer()
    }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    /** Startet den Modus am Punkt (Bildschirmpixel). false, wenn er nicht starten kann; dann gilt das normale Wischen. */
    fun begin(x: Float, y: Float): Boolean {
        if (active || RegionSelect.isActive) return false
        closeMenu()
        val view = ScreenPickPointerView(service)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START }
        // Texterkennung vorab, solange der Zeiger noch nicht im Bild ist (nur ohne Bedienungshilfe).
        prefetchOcr()
        try {
            wm.addView(view, params)
        } catch (e: RuntimeException) {
            return false
        }
        pointer = view
        val m = ScreenPickMachine(AppSettings.screenPickDwellMs.toLong(), dp(10).toFloat())
        machine = m
        active = true
        host.setButtonHidden(true)
        m.start(x, y, lookup(x, y))
        lastQueryTime = SystemClock.uptimeMillis()
        refreshPointer()
        restartDwellTimer()
        return true
    }

    fun move(x: Float, y: Float) {
        val m = machine ?: return
        if (!active) return
        val hit: ScreenPickTarget? = when {
            m.phase != ScreenPickPhase.POINTING || m.dwellReached -> null
            else -> {
                val now = SystemClock.uptimeMillis()
                if (now - lastQueryTime >= ScreenPickLogic.QUERY_INTERVAL_MS) {
                    lastQueryTime = now
                    lookup(x, y)
                } else {
                    m.target
                }
            }
        }
        when (m.move(x, y, hit)) {
            ScreenPickEffect.BEGIN_REGION -> {
                removePointer()
                RegionSelect.begin(service, m.anchorX, m.anchorY)
                RegionSelect.update(x, y)
            }
            ScreenPickEffect.UPDATE_REGION -> RegionSelect.update(x, y)
            else -> refreshPointer()
        }
        if (m.restMoved) restartDwellTimer()
    }

    fun release(x: Float, y: Float) {
        val m = machine ?: return
        if (!active) return
        if (m.phase == ScreenPickPhase.POINTING && !m.dwellReached) {
            // Letzte Position frisch erkennen, nicht aus dem gedrosselten Stand.
            m.move(x, y, lookup(x, y))
        }
        when (m.release(x, y)) {
            ScreenPickEffect.FINISH_REGION -> {
                RegionSelect.finish(x, y)
                finishInteraction()
            }
            ScreenPickEffect.SHOW_MENU -> {
                val t = m.target
                finishInteraction()
                if (t != null) showMenu(t, m)
            }
            else -> finishInteraction()
        }
    }

    /** Abbruch (Berührung abgebrochen, Dienst beendet). */
    fun cancel() {
        val m = machine
        if (active) {
            if (m != null && m.phase == ScreenPickPhase.REGION) RegionSelect.cancel()
            m?.cancel()
            finishInteraction()
        }
        closeMenu()
    }

    // --- Erkennung ---

    private fun lookup(x: Float, y: Float): ScreenPickTarget? {
        val a11y = FloatAccessibilityService.instance
        if (a11y != null) return a11y.nodeAt(x.toInt(), y.toInt())
        return ScreenPickLogic.ocrLineAt(ocrWords, x, y)
    }

    private fun prefetchOcr() {
        ocrWords = emptyList()
        if (FloatAccessibilityService.instance != null) return
        val capture = CaptureService.instance ?: return
        val bmp = capture.grab() ?: return
        val (w, h) = host.realScreenSize()
        ScreenText.recognize(bmp, OcrGeometry.scale(bmp.width, w), OcrGeometry.scale(bmp.height, h)) { boxes ->
            ocrWords = boxes.map {
                ScreenPickTarget(
                    kind = ScreenPickKind.TEXT,
                    left = it.rect.left,
                    top = it.rect.top,
                    right = it.rect.right,
                    bottom = it.rect.bottom,
                    text = it.text,
                )
            }
        }
    }

    // --- Anzeige ---

    private fun refreshPointer() {
        val m = machine ?: return
        pointer?.update(m.x, m.y, m.target, m.dwellReached)
    }

    private fun restartDwellTimer() {
        val m = machine ?: return
        handler.removeCallbacks(dwellRunnable)
        if (m.needsDwellTimer()) handler.postDelayed(dwellRunnable, m.dwellMs)
    }

    private fun removePointer() {
        pointer?.let { runCatching { wm.removeView(it) } }
        pointer = null
    }

    /** Zeiger weg, Button zurück in Ruhe. */
    private fun finishInteraction() {
        handler.removeCallbacks(dwellRunnable)
        removePointer()
        active = false
        host.setButtonHidden(false)
    }

    // --- Menü ---

    private fun showMenu(target: ScreenPickTarget, m: ScreenPickMachine) {
        val (w, h) = host.realScreenSize()
        val root = ScreenPickMenuView.build(
            context = service,
            target = target,
            screenW = w,
            screenH = h,
            onItem = { item -> closeMenu(); m.menuClosed(); onItem(item, target) },
            onCancel = { closeMenu(); m.menuClosed() },
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START }
        try {
            wm.addView(root, params)
            menu = root
        } catch (e: RuntimeException) {
            menu = null
        }
    }

    fun closeMenu() {
        menu?.let { runCatching { wm.removeView(it) } }
        menu = null
    }

    private fun toast(text: String) = Toast.makeText(service, text, Toast.LENGTH_SHORT).show()

    private fun onItem(item: ScreenPickMenuItem, t: ScreenPickTarget) {
        when (item) {
            ScreenPickMenuItem.COPY_TEXT -> {
                val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Text", t.text))
                toast("Kopiert")
            }
            ScreenPickMenuItem.SHARE_TEXT -> {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t.text)
                startChooser(send, "Text teilen")
            }
            ScreenPickMenuItem.SEARCH -> {
                BrowserSettings.load(service)
                val url = ScreenPickLogic.searchUrl(BrowserSettings.searchTemplate(), t.text)
                try {
                    service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: ActivityNotFoundException) {
                    toast("Keine App dafür gefunden")
                }
            }
            ScreenPickMenuItem.AS_SCREENSHOT ->
                RegionSelect.captureRect(service, t.left, t.top, t.right, t.bottom)
            ScreenPickMenuItem.SAVE_IMAGE -> grabCrop(t) { bmp ->
                val uri = ScreenshotStore.save(service, bmp)
                toast(if (uri != null) "Gespeichert in Bilder/Orbitly" else "Speichern fehlgeschlagen")
            }
            ScreenPickMenuItem.COPY_IMAGE -> grabCrop(t) { bmp ->
                cacheUri(bmp) { uri ->
                    val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newUri(service.contentResolver, "Bild", uri))
                    toast("Bild kopiert")
                }
            }
            ScreenPickMenuItem.SHARE_IMAGE -> grabCrop(t) { bmp ->
                cacheUri(bmp) { uri ->
                    val send = Intent(Intent.ACTION_SEND).setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startChooser(send, "Bild teilen")
                }
            }
        }
    }

    private fun startChooser(send: Intent, title: String) {
        try {
            service.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            toast("Keine App zum Teilen gefunden")
        }
    }

    /** Bildschirmfoto (Button kurz aus) auf die Bounds des Objekts zuschneiden. */
    private fun grabCrop(t: ScreenPickTarget, then: (Bitmap) -> Unit) {
        val capture = CaptureService.instance
        if (capture == null) {
            host.requestCapture()
            return
        }
        host.hideForCapture(true)
        handler.postDelayed({
            val bitmap = capture.grab()
            host.hideForCapture(false)
            if (bitmap == null) {
                toast("Noch kein Bild verfügbar, bitte nochmal versuchen")
                return@postDelayed
            }
            val (w, h) = host.realScreenSize()
            val b = OcrGeometry.cropBounds(t.left, t.top, t.right, t.bottom, bitmap.width, bitmap.height, w, h)
            if (b == null) {
                toast("Bereich nicht lesbar")
                return@postDelayed
            }
            then(Bitmap.createBitmap(bitmap, b[0], b[1], b[2] - b[0], b[3] - b[1]))
        }, 300)
    }

    /** PNG in den Cache schreiben und als FileProvider-Uri liefern. */
    private fun cacheUri(bmp: Bitmap, then: (Uri) -> Unit) {
        Thread {
            val file = runCatching {
                val dir = File(service.cacheDir, "screenpick").apply { mkdirs() }
                File(dir, "bild_${System.currentTimeMillis()}.png").also { f ->
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }.getOrNull()
            handler.post {
                if (file == null) {
                    toast("Bild konnte nicht vorbereitet werden")
                } else {
                    then(FileProvider.getUriForFile(service, "${service.packageName}.files", file))
                }
            }
        }.start()
    }
}
