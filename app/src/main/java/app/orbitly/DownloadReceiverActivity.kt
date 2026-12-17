package app.orbitly

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Nimmt Adressen von anderen Apps entgegen ("Teilen" mit Text oder "Öffnen mit" für Links)
 * und lädt sie mit dem eigenen Downloader herunter. Zeigt keine Oberfläche.
 */
class DownloadReceiverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = extractUrl(intent)
        if (url == null) {
            Toast.makeText(this, "Keine Adresse zum Herunterladen gefunden.", Toast.LENGTH_LONG).show()
        } else {
            Downloader.enqueue(this, url, null, null, null)
        }
        finish()
    }

    /** Nur http/https, begrenzte Länge; alles andere (file://, content://, data:) wird verworfen. */
    private fun extractUrl(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_SEND) {
            return Downloader.firstUrlIn(intent.getStringExtra(Intent.EXTRA_TEXT))
        }
        if (intent.action != Intent.ACTION_VIEW) return null
        return Downloader.validHttpUrl(intent.data?.toString())
    }
}
