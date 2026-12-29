package app.orbitly

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import java.io.File

/**
 * Gelöschte Dateien wiederherstellen. Zeigt nur an, was [RecControl] hält; Suche und Speichern laufen unabhängig
 * von dieser Activity weiter. Nicht exportiert.
 */
class RecoverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        RecControl.checkInterrupted(applicationContext)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    RecoverScreen(onLeave = { finish() })
                }
            }
        }
    }
}

/** Öffnet den Zielordner im eigenen Dateimanager, ersatzweise in der Dateien-App des Systems. */
object RecFolder {
    /** Dokument-Kennung („primary:Download/x“ oder „ABCD-1234:x“); null bei Pfaden außerhalb der Datenträger. */
    fun documentId(path: String): String? {
        val p = StorageLogic.canonicalStorage(path)
        val internal = "/storage/emulated/0"
        if (p == internal || p.startsWith("$internal/")) return "primary:" + p.removePrefix(internal).trimStart('/')
        val m = Regex("^/storage/([0-9A-Za-z-]+)(?:/(.*))?$").matchEntire(p) ?: return null
        if (m.groupValues[1] == "emulated" || m.groupValues[1] == "self") return null
        return m.groupValues[1] + ":" + m.groupValues[2]
    }

    /** Zeigt der eigene Dateimanager diesen Ordner? Sonst bliebe er dort kommentarlos beim bisherigen Ordner. */
    private fun ownCanShow(context: Context, path: String): Boolean {
        val volumes = StorageRoots.volumes(context).map { it.path }
        return File(path).isDirectory && StorageLogic.volumeFor(StorageLogic.canonicalStorage(path), volumes) != null &&
            (PrivateMode.active || !StorageLogic.isHiddenPath(path) && !HideRules.isHiddenPath(path))
    }

    fun open(context: Context, path: String) {
        if (ownCanShow(context, path)) {
            val own = Intent(context, FileManagerActivity::class.java)
                .putExtra(FileManagerActivity.EXTRA_OPEN_FOLDER, path)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(own) }.isSuccess) return
        }
        val id = documentId(path)
        if (id != null) {
            val uri = Uri.Builder().scheme("content").authority("com.android.externalstorage.documents")
                .appendPath("document").appendPath(id).build()
            // Zuerst gezielt die Dateien-App: Sie zeigt den Ordner selbst an.
            for (pkg in listOf("com.google.android.documentsui", "com.android.documentsui", null)) {
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "vnd.android.document/directory")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .setPackage(pkg)
                try {
                    context.startActivity(intent)
                    return
                } catch (e: ActivityNotFoundException) {
                    // nächster Versuch
                } catch (e: SecurityException) {
                    // nächster Versuch
                }
            }
        }
        Toast.makeText(context, "Der Ordner lässt sich nicht direkt öffnen. Du findest ihn hier: $path", Toast.LENGTH_LONG).show()
    }
}
