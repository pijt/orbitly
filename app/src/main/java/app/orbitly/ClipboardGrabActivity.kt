package app.orbitly

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Unsichtbare Seite, die nur den Fokus für einen Moment übernimmt, damit Android das Lesen der
 * Zwischenablage erlaubt. Schließt sich sofort wieder.
 */
class ClipboardGrabActivity : Activity() {
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClipboardStore.init(this)
        Handler(Looper.getMainLooper()).postDelayed({ if (!isFinishing) finish() }, 1500)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !done) {
            done = true
            ClipboardWatcher.readAndReport(this, async = true)
            finish()
        }
    }
}
