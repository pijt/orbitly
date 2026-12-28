package app.orbitly

import android.os.Handler
import android.os.HandlerThread

/**
 * Fragt die Bedienungshilfe abseits des Hauptthreads. Antwortet die App unter dem Finger nicht,
 * wartet Android mehrere Sekunden; auf dem Hauptthread stünde dann auch der Flow-Button still.
 * Es läuft höchstens eine Abfrage. Alle Methoden nur auf dem Hauptthread aufrufen.
 */
class ScreenPickFinder(private val main: Handler) {
    private val thread = HandlerThread("orbitly-pick").also { it.start() }
    private val worker = Handler(thread.looper)

    /** true, solange eine Abfrage läuft. */
    var busy = false
        private set

    fun request(a11y: FloatAccessibilityService, x: Float, y: Float, onDone: (ScreenPickTarget?) -> Unit) {
        if (busy) return
        busy = true
        worker.post {
            val hit = runCatching { a11y.nodeAt(x.toInt(), y.toInt()) }.getOrNull()
            main.post {
                busy = false
                onDone(hit)
            }
        }
    }

    fun close() {
        thread.quit()
    }
}
