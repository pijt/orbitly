package app.orbitly

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Reine Logik für Download-Ziele (Pfadbereinigung, Namenskonflikt, Zielwahl). */
object DownloadTargetLogic {
    const val STORAGE_FALLBACK_ROOT = "/storage/emulated/0"

    /**
     * Bereinigt einen absoluten Ordnerpfad: Leerraum, doppelte und abschließende Schrägstriche, "." und ".."
     * werden aufgelöst. null bei leerem/relativem Pfad, Steuerzeichen, "/" allein oder ".." über die Wurzel.
     */
    fun cleanDir(raw: String?): String? {
        val t = raw?.trim() ?: return null
        if (t.isEmpty() || !t.startsWith("/") || t.length > 1024 || t.any { it.isISOControl() }) return null
        val out = ArrayList<String>()
        for (seg in t.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (out.isEmpty()) return null else out.removeAt(out.size - 1)
                else -> out.add(seg)
            }
        }
        if (out.isEmpty()) return null
        return "/" + out.joinToString("/")
    }

    /** Hängt bei Namenskonflikt eine fortlaufende Nummer an: "a.txt" -> "a (1).txt". [exists] prüft den Namen. */
    fun uniqueName(name: String, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (n in 1..9999) {
            val candidate = "$base ($n)$ext"
            if (!exists(candidate)) return candidate
        }
        return "$base (${System.currentTimeMillis()})$ext"
    }

    /**
     * Vorbelegter Zielordner: bei [ask] der zuletzt gewählte (falls gültig), sonst der eingestellte Ordner,
     * sonst [default].
     */
    fun initialDir(configured: String?, last: String?, ask: Boolean, default: String): String {
        if (ask) cleanDir(last)?.let { return it }
        return cleanDir(configured) ?: default
    }

    /** Nächster vorhandener Ordner oberhalb von [path] (für den Ordner-Wähler); sonst [fallback]. */
    fun existingAncestor(path: String, isDir: (String) -> Boolean, fallback: String = STORAGE_FALLBACK_ROOT): String {
        var p: String? = path.trimEnd('/')
        while (!p.isNullOrEmpty()) {
            if (isDir(p)) return p
            p = FmFolderPickerLogic.parentOf(p)
        }
        return fallback
    }

    /** Legt [dir] bei Bedarf an; true, wenn er danach ein beschreibbarer Ordner ist. */
    fun ensureWritableDir(dir: File): Boolean {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return false
        return dir.canWrite()
    }
}

/** Wartende Downloads, die erst nach der Abfrage (Name/Ordner) ausgeführt werden. */
object DownloadPending {
    class Request(
        val url: String?,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
        val referer: String?,
        val bytes: ByteArray?,
        val name: String,
    )

    private val map = ConcurrentHashMap<Int, Request>()
    private val ids = AtomicInteger(0)

    fun put(r: Request): Int {
        val id = ids.incrementAndGet()
        map[id] = r
        return id
    }

    fun peek(id: Int): Request? = map[id]
    fun take(id: Int): Request? = map.remove(id)
}

/** Dialog „Vor jedem Download fragen“: Dateiname und Zielordner ändern, dann herunterladen oder abbrechen. */
class DownloadTargetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(EXTRA_ID, -1)
        val req = DownloadPending.peek(id)
        if (req == null) {
            Toast.makeText(this, "Dieser Download ist nicht mehr verfügbar. Starte ihn auf der Seite erneut.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        BrowserSettings.load(applicationContext)
        val startDir = DownloadTargetLogic.initialDir(
            BrowserSettings.downloadDir, BrowserSettings.lastDownloadDir, true, Downloader.defaultDir(),
        )
        setContent {
            FloatTheme {
                DownloadTargetDialog(
                    startName = req.name,
                    startDir = startDir,
                    onOk = { name, dir -> confirm(id, name, dir) },
                    onCancel = {
                        DownloadPending.take(id)
                        finish()
                    },
                )
            }
        }
    }

    private fun confirm(id: Int, name: String, dir: String) {
        val req = DownloadPending.take(id)
        val app = applicationContext
        if (req != null) {
            BrowserSettings.updateLastDownloadDir(dir)
            if (req.url != null) {
                Downloader.enqueue(
                    app, req.url, req.userAgent, req.contentDisposition, req.mimeType, req.referer,
                    dir = dir, nameOverride = name, skipAsk = true,
                )
            } else if (req.bytes != null) {
                Thread { Downloader.saveBytes(app, req.bytes, name, req.mimeType, dir = dir, skipAsk = true) }.start()
            }
        }
        finish()
    }

    companion object {
        private const val EXTRA_ID = "pending_id"

        fun start(context: Context, id: Int) {
            context.startActivity(
                Intent(context, DownloadTargetActivity::class.java)
                    .putExtra(EXTRA_ID, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

@Composable
private fun DownloadTargetDialog(startName: String, startDir: String, onOk: (String, String) -> Unit, onCancel: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(startName) }
    var dir by rememberSaveable { mutableStateOf(startDir) }
    var picker by remember { mutableStateOf(false) }
    val cleanDir = DownloadTargetLogic.cleanDir(dir)
    val cleanName = Downloader.safeFileName(name)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Herunterladen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Dateiname") },
                    isError = name.isBlank(),
                    supportingText = if (name.isBlank()) ({ Text("Bitte einen Dateinamen eingeben.") }) else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dir,
                    onValueChange = { dir = it },
                    label = { Text("Zielordner") },
                    isError = cleanDir == null,
                    supportingText = if (cleanDir == null) ({ Text("Dieser Ordner ist ungültig. Tippe auf „Ordner wählen …“.") }) else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(onClick = { picker = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ordner wählen …") }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && cleanDir != null, onClick = { onOk(cleanName, cleanDir!!) }) {
                Text("Herunterladen")
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } },
    )
    if (picker) {
        FmFolderPicker(
            source = LocalFiles,
            startPath = DownloadTargetLogic.existingAncestor(cleanDir ?: Downloader.defaultDir(), { File(it).isDirectory }),
            onPick = {
                dir = it
                picker = false
            },
            onDismiss = { picker = false },
            title = "Download-Ordner wählen",
        )
    }
}
