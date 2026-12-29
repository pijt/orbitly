package app.orbitly

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Date
import java.util.concurrent.Executors

/**
 * Serie von Screenshots: [count] Bilder im Abstand [intervalMs]. Holt jedes Bild vom CaptureService
 * (neuestes Bild, ein VirtualDisplay) und speichert es auf einem eigenen Thread, damit das Speichern
 * den Takt nicht verschiebt. Läuft immer nur eine Serie.
 */
class BurstScreenshot private constructor(
    private val context: Context,
    private val capture: CaptureService,
    private val count: Int,
    private val intervalMs: Long,
) {
    companion object {
        private var active by mutableStateOf<BurstScreenshot?>(null)

        /** Beobachtbar: Oberflächen in Compose zeichnen sich neu, wenn eine Serie beginnt oder endet. */
        val isRunning: Boolean get() = active != null

        /** Startet eine Serie. Gibt false zurück, wenn der Dienst fehlt oder schon eine Serie läuft. */
        fun start(context: Context, count: Int, intervalMs: Long): Boolean {
            if (active != null) return false
            val capture = CaptureService.instance ?: return false
            if (capture.isRecording) return false
            val burst = BurstScreenshot(
                context.applicationContext,
                capture,
                RecordingLogic.clampCount(count),
                RecordingLogic.clampIntervalMs(intervalMs),
            )
            active = burst
            burst.begin()
            return true
        }

        fun cancel() {
            active?.finish(cancelled = true)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val saver = Executors.newSingleThreadExecutor()
    private val startedAt = Date()
    private var taken = 0
    private var saved = 0
    private var failed = 0
    private var pending = 0
    private var done = false

    private fun begin() {
        ScreenshotStore.watermarkPackage = FloatAccessibilityService.instance?.lastApp
        OverlayService.instance?.setHiddenForRecording(true)
        toast("Serie startet: $count Bilder, alle ${intervalMs / 1000.0} s")
        // Kurz warten, bis der Button ausgeblendet ist.
        main.postDelayed({ shoot() }, 300)
    }

    private fun shoot() {
        if (done) return
        val bitmap = capture.grab()
        taken++
        if (bitmap == null) {
            failed++
        } else {
            val index = taken
            pending++
            saver.execute {
                val name = RecordingLogic.burstName(startedAt, index, count)
                // save wirft nicht; sonst bliebe die Serie (und der Button unsichtbar) hängen.
                val uri = ScreenshotStore.save(context, bitmap, name)
                bitmap.recycle()
                main.post {
                    pending--
                    if (uri != null) saved++ else failed++
                    if (taken >= count && pending == 0) finish(cancelled = false)
                }
            }
        }
        if (taken < count) {
            main.postDelayed({ shoot() }, intervalMs)
        } else if (pending == 0) {
            finish(cancelled = false)
        }
    }

    private fun finish(cancelled: Boolean) {
        if (done) return
        done = true
        active = null
        main.removeCallbacksAndMessages(null)
        saver.shutdown()
        OverlayService.instance?.setHiddenForRecording(false)
        val text = when {
            cancelled -> "Serie abgebrochen: $saved von $count gespeichert"
            failed == 0 -> "Serie fertig: $saved Bilder in Bilder/Orbitly"
            else -> "Serie fertig: $saved gespeichert, $failed fehlgeschlagen"
        }
        toast(text)
    }

    private fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}
