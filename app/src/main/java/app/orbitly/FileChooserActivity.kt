package app.orbitly

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Transparente Hilfs-Aktivität für `<input type=file>` im Browser: startet die Systemauswahl
 * (aus `FileChooserParams.createIntent()`) und gibt das Ergebnis an den wartenden Tab zurück.
 * Capture (Kamera direkt) wird nicht gesondert behandelt; die Auswahl zeigt, was das System anbietet.
 */
class FileChooserActivity : ComponentActivity() {
    private var delivered = false

    private val launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uris = WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data)
        deliver(uris)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // Ergebnis kommt über den Launcher oder onDestroy liefert null
        val intent = pendingIntent
        if (intent == null || pendingCallback == null) {
            finish()
            return
        }
        try {
            launcher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Keine App gefunden, um eine Datei auszuwählen", Toast.LENGTH_LONG).show()
            deliver(null)
            finish()
        }
    }

    private fun deliver(uris: Array<Uri>?) {
        if (delivered) return
        delivered = true
        val cb = pendingCallback
        pendingCallback = null
        pendingIntent = null
        cb?.invoke(uris)
    }

    override fun onDestroy() {
        // Abbruch ohne Ergebnis (z. B. Prozess-/Konfigurationsende): Seite nicht hängen lassen.
        if (isFinishing) deliver(null)
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var pendingCallback: ((Array<Uri>?) -> Unit)? = null

        @Volatile
        private var pendingIntent: Intent? = null

        /** Startet die Auswahl; [callback] wird genau einmal gerufen (null = abgebrochen). */
        fun start(context: Context, params: WebChromeClient.FileChooserParams?, callback: (Array<Uri>?) -> Unit) {
            val intent = params?.createIntent()
            if (intent == null) {
                callback(null)
                return
            }
            pendingCallback?.invoke(null) // vorherige, nie beendete Anfrage freigeben
            pendingCallback = callback
            pendingIntent = intent
            context.startActivity(
                Intent(context, FileChooserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
