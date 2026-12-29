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

    /**
     * Aufnahme-Dienst, wenn gerade ein Bildschirmfoto möglich ist. Sonst sagt der Dienst, was fehlt, und es kommt null.
     * Fehlt nur die Erlaubnis, läuft [resume] nach dem Erlauben; [boundsMatter]: nicht, wenn inzwischen gedreht wurde.
     */
    fun captureOrExplain(boundsMatter: Boolean, resume: () -> Unit): CaptureService?

    /** Kurze Vibration: Ab jetzt zieht Weiterbewegen einen Bereich auf. */
    fun vibrateRegionReady()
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
    private val finder = ScreenPickFinder(handler)
    private var lastQueryTime = 0L

    /** Finger liegt auf und steuert den Modus. */
    private var active = false

    /** Finger ist weg, die Erkennung am letzten Punkt läuft noch. */
    private var settling = false

    /** Zählt Durchgänge; Antworten aus einem früheren Durchgang werden verworfen. */
    private var session = 0

    /** true, solange ein Finger den Modus steuert. */
    val isActive: Boolean get() = active

    private val dwellRunnable = Runnable {
        val m = machine ?: return@Runnable
        if (active && m.dwellElapsed()) {
            host.vibrateRegionReady()
            refreshPointer()
        }
    }

    private val queryRunnable = Runnable { requestLookup() }

    private val settleRunnable = Runnable {
        // Die App antwortet nicht rechtzeitig: mit dem zuletzt Erkannten weitermachen.
        if (settling) completeRelease()
    }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    /** Startet den Modus am Punkt (Bildschirmpixel). false, wenn er nicht starten kann; dann gilt das normale Wischen. */
    fun begin(x: Float, y: Float): Boolean {
        if (active || RegionSelect.isCapturing) return false
        cancel()
        // Leiste eines früheren Bereichs noch offen: wie beim Ignorieren speichern, dann neu beginnen.
        RegionSelect.finishPending()
        val view = ScreenPickPointerView(service, ScreenPickWindow.safeArea(service, wm))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).also { ScreenPickWindow.alignToScreen(it) }
        try {
            wm.addView(view, params)
        } catch (e: RuntimeException) {
            return false
        }
        session++
        pointer = view
        val m = ScreenPickMachine(AppSettings.screenPickDwellMs.toLong(), dp(10).toFloat())
        machine = m
        active = true
        lastQueryTime = 0L
        host.setButtonHidden(true)
        m.start(x, y, null)
        refreshPointer()
        restartDwellTimer()
        if (FloatAccessibilityService.instance != null) requestLookup() else prefetchOcr()
        return true
    }

    fun move(x: Float, y: Float) {
        val m = machine ?: return
        if (!active) return
        when (m.move(x, y, knownTargetAt(m, x, y))) {
            ScreenPickEffect.BEGIN_REGION -> {
                removePointer()
                RegionSelect.begin(service, m.anchorX, m.anchorY)
                RegionSelect.update(x, y)
            }
            ScreenPickEffect.UPDATE_REGION -> RegionSelect.update(x, y)
            else -> refreshPointer()
        }
        if (m.restMoved) restartDwellTimer()
        requestLookup()
    }

    fun release(x: Float, y: Float) {
        val m = machine ?: return
        if (!active) return
        // Auch der letzte Punkt zählt: Ein schneller Zug nach dem Warten beginnt den Bereich erst hier.
        move(x, y)
        active = false
        handler.removeCallbacks(dwellRunnable)
        if (isSearching(m) && FloatAccessibilityService.instance != null) {
            // Letzte Position frisch erkennen, nicht aus dem gedrosselten Stand.
            settling = true
            handler.postDelayed(settleRunnable, ScreenPickLogic.RELEASE_LOOKUP_MS)
            lastQueryTime = 0L
            requestLookup()
            return
        }
        completeRelease()
    }

    private fun completeRelease() {
        val m = machine ?: return
        val dwellReached = m.dwellReached
        val effect = m.release(m.x, m.y)
        // Erst Zeiger weg und Button zurück; was danach kommt, darf ihn nicht mehr verschwinden lassen.
        finishInteraction()
        when (effect) {
            ScreenPickEffect.FINISH_REGION -> RegionSelect.finish(m.x, m.y)
            ScreenPickEffect.SHOW_MENU -> m.target?.let { showMenu(it, m) }
            else -> if (!dwellReached && FloatAccessibilityService.instance == null && CaptureService.instance == null) {
                Toast.makeText(
                    service,
                    "Texte und Bilder erkennt Orbitly nur mit eingeschalteter Bedienungshilfe " +
                        "(Einstellungen, Berechtigungen). Für einen Bereich: ziehen, kurz halten, weiterziehen.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** Abbruch (Berührung abgebrochen, Button ausgeblendet, Bildschirm gedreht, Dienst beendet). */
    fun cancel() {
        if (active || settling) {
            val m = machine
            if (m != null && m.phase == ScreenPickPhase.REGION) RegionSelect.cancel()
            m?.cancel()
            finishInteraction()
        }
        closeMenu()
    }

    /** Dienst endet: abbrechen und den Hilfsthread beenden. */
    fun close() {
        cancel()
        finder.close()
    }

    // --- Erkennung ---

    /** Es wird noch nach einem Objekt gesucht (kein Bereich, Wartezeit nicht abgelaufen). */
    private fun isSearching(m: ScreenPickMachine) = m.phase == ScreenPickPhase.POINTING && !m.dwellReached

    /** Was ohne Abfrage bekannt ist: das bisherige Ziel, solange der Punkt darin liegt, bzw. die OCR-Zeile. */
    private fun knownTargetAt(m: ScreenPickMachine, x: Float, y: Float): ScreenPickTarget? = when {
        !isSearching(m) -> null
        FloatAccessibilityService.instance != null -> m.target?.takeIf { it.contains(x, y) }
        else -> ScreenPickLogic.ocrLineAt(ocrWords, x, y)
    }

    /** Fragt die Bedienungshilfe nach dem aktuellen Punkt: höchstens alle [ScreenPickLogic.QUERY_INTERVAL_MS], der letzte Punkt immer. */
    private fun requestLookup() {
        handler.removeCallbacks(queryRunnable)
        val m = machine ?: return
        if (!(active || settling) || !isSearching(m) || finder.busy) return
        val a11y = FloatAccessibilityService.instance ?: return
        val now = SystemClock.uptimeMillis()
        val wait = lastQueryTime + ScreenPickLogic.QUERY_INTERVAL_MS - now
        if (wait > 0) {
            handler.postDelayed(queryRunnable, wait)
            return
        }
        lastQueryTime = now
        val x = m.x
        val y = m.y
        val s = session
        finder.request(a11y, x, y) { hit -> onLookup(s, x, y, hit) }
    }

    private fun onLookup(s: Int, x: Float, y: Float, hit: ScreenPickTarget?) {
        val m = machine ?: return
        if (s != session || !isSearching(m)) {
            // Antwort gehört zu einem früheren Durchgang; der laufende braucht noch eine eigene.
            if (s != session) requestLookup()
            return
        }
        val current = x == m.x && y == m.y
        if (current || (hit != null && hit.contains(m.x, m.y))) applyHit(m, hit)
        if (settling && current) completeRelease() else if (!current) requestLookup()
    }

    private fun applyHit(m: ScreenPickMachine, hit: ScreenPickTarget?) {
        m.move(m.x, m.y, hit)
        refreshPointer()
        if (active && m.restMoved) restartDwellTimer()
    }

    /** Ohne Bedienungshilfe: Texterkennung auf dem letzten Bildschirmfoto, das der Aufnahme-Dienst schon hat. */
    private fun prefetchOcr() {
        ocrWords = emptyList()
        val capture = CaptureService.instance ?: return
        val (w, h) = host.realScreenSize()
        val s = session
        Thread {
            val bmp = capture.grab()
            if (bmp != null) handler.post { recognizeWords(s, bmp, w, h) }
        }.start()
    }

    private fun recognizeWords(s: Int, bmp: Bitmap, w: Int, h: Int) {
        if (s != session) {
            bmp.recycle()
            return
        }
        ScreenText.recognize(bmp, OcrGeometry.scale(w, bmp.width), OcrGeometry.scale(h, bmp.height)) { boxes ->
            bmp.recycle()
            val m = machine
            if (s != session || m == null) return@recognize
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
            // Der Finger ruht vielleicht schon auf dem Text: nicht erst auf die nächste Bewegung warten.
            if (active && isSearching(m)) applyHit(m, ScreenPickLogic.ocrLineAt(ocrWords, m.x, m.y))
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
        session++
        active = false
        settling = false
        handler.removeCallbacks(dwellRunnable)
        handler.removeCallbacks(queryRunnable)
        handler.removeCallbacks(settleRunnable)
        ocrWords = emptyList()
        removePointer()
        host.setButtonHidden(false)
    }

    // --- Menü ---

    private fun showMenu(target: ScreenPickTarget, m: ScreenPickMachine) {
        val root = ScreenPickMenuView.build(
            context = service,
            target = target,
            area = ScreenPickWindow.safeArea(service, wm),
            onItem = { item -> closeMenu(); m.menuClosed(); onItem(item, target) },
            onCancel = { closeMenu(); m.menuClosed() },
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).also { ScreenPickWindow.alignToScreen(it) }
        try {
            wm.addView(root, params)
            menu = root
        } catch (e: RuntimeException) {
            menu = null
            toast(ScreenPickWindow.DENIED_TEXT)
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
            ScreenPickMenuItem.MORE -> TextResultOverlay(service, wm, "Erkannter Text", t.text).show()
            ScreenPickMenuItem.AS_SCREENSHOT ->
                RegionSelect.captureRect(service, t.left, t.top, t.right, t.bottom)
            ScreenPickMenuItem.SAVE_IMAGE -> grabCrop(t) { bmp ->
                ScreenshotStore.saveAsync(service, bmp, recycle = true) { uri ->
                    toast(if (uri != null) "Gespeichert in Bilder/Orbitly" else ScreenshotStore.SAVE_FAILED)
                }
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
        val capture = host.captureOrExplain(boundsMatter = true) { grabCrop(t, then) } ?: return
        ScreenshotStore.watermarkPackage = FloatAccessibilityService.instance?.lastApp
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
            val part = b?.let {
                runCatching { Bitmap.createBitmap(bitmap, it[0], it[1], it[2] - it[0], it[3] - it[1]) }.getOrNull()
            }
            if (part !== bitmap) bitmap.recycle()
            if (part == null) toast("Dieses Bild konnte nicht ausgeschnitten werden") else then(part)
        }, 300)
    }

    /** PNG in den Cache schreiben und als FileProvider-Uri liefern. */
    private fun cacheUri(bmp: Bitmap, then: (Uri) -> Unit) {
        Thread {
            val file = runCatching {
                val dir = File(service.cacheDir, "screenpick").apply { mkdirs() }
                // Alte Kopien aufräumen; frische bleiben, weil eine andere App sie noch lesen kann.
                val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
                File(dir, "bild_${System.currentTimeMillis()}.png").also { f ->
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }.getOrNull()
            bmp.recycle()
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
