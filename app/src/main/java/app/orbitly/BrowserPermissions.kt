package app.orbitly

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/** Reine Logik für Web-Rechte (ohne Android-Klassen, testbar). */
object BrowserPermLogic {
    /** Android-Rechte, die für einen Web-Zugriff nötig sind (Kamera/Mikrofon). */
    fun androidFor(webResources: List<String>, videoRes: String, audioRes: String): List<String> =
        webResources.flatMap {
            when (it) {
                videoRes -> listOf(Manifest.permission.CAMERA)
                audioRes -> listOf(Manifest.permission.RECORD_AUDIO)
                else -> emptyList()
            }
        }.distinct()

    /** Rechte, die noch fehlen. */
    fun missing(needed: List<String>, granted: (String) -> Boolean): List<String> = needed.filterNot(granted)

    /** Ergebnis für alle [needed]: schon vorhandene Rechte gelten, abgefragte ([missing]) nur bei Zustimmung. */
    fun merge(needed: List<String>, missing: List<String>, results: Map<String, Boolean>): Map<String, Boolean> =
        needed.associateWith { it !in missing || results[it] == true }

    /** Standort gilt als erlaubt, wenn mindestens eines der beiden Rechte gewährt ist. */
    fun locationGranted(results: Map<String, Boolean>): Boolean = results.values.any { it }

    /** Alle angefragten Rechte gewährt (leere Ergebnisliste = nicht gewährt). */
    fun allGranted(results: Map<String, Boolean>): Boolean = results.isNotEmpty() && results.values.all { it }
}

/**
 * Transparente Hilfs-Aktivität: fragt Android-Laufzeitrechte für Web-Anfragen (Kamera, Mikrofon,
 * Standort), weil der Browser im Fenster-Dienst keine Aktivität hat. Manifest-Eintrag: siehe
 * docs/integration/r5-A.md. [callback] wird genau einmal gerufen.
 */
class BrowserPermissionActivity : ComponentActivity() {
    private var delivered = false

    private val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        deliver(res)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val perms = pendingPerms
        if (perms.isNullOrEmpty() || pendingCallback == null) {
            deliver(emptyMap())
            finish()
            return
        }
        try {
            launcher.launch(perms)
        } catch (_: Exception) {
            deliver(emptyMap())
            finish()
        }
    }

    private fun deliver(res: Map<String, Boolean>) {
        if (delivered) return
        delivered = true
        val cb = pendingCallback
        pendingCallback = null
        pendingPerms = null
        cb?.invoke(res)
    }

    override fun onDestroy() {
        if (isFinishing) deliver(emptyMap())
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var pendingCallback: ((Map<String, Boolean>) -> Unit)? = null

        @Volatile
        private var pendingPerms: Array<String>? = null

        /** Fragt [perms] an; ohne fehlende Rechte sofort mit true-Ergebnis. */
        fun request(context: Context, perms: List<String>, callback: (Map<String, Boolean>) -> Unit) {
            val missing = BrowserPermLogic.missing(perms) {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) {
                callback(perms.associateWith { true })
                return
            }
            pendingCallback?.invoke(emptyMap())
            // Schon erteilte Rechte mitmelden, sonst gälte z. B. die Kamera als verweigert, wenn nur das Mikrofon fehlt.
            pendingCallback = { res -> callback(BrowserPermLogic.merge(perms, missing, res)) }
            pendingPerms = missing.toTypedArray()
            try {
                context.startActivity(
                    Intent(context, BrowserPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) {
                pendingCallback = null
                pendingPerms = null
                callback(emptyMap())
            }
        }
    }
}
