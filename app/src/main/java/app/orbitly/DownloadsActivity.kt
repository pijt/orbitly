package app.orbitly

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Eine Zeile der Download-Liste (Daten aus dem DownloadManager). */
data class DownloadItem(
    val id: Long,
    val title: String,
    val status: Int,
    val totalBytes: Long,
    val doneBytes: Long,
    val mime: String?,
    val reason: Int,
    /** Tatsächlicher Zielpfad (aus COLUMN_LOCAL_URI, nur file://), sonst null. */
    val localPath: String? = null,
    /** Ursprüngliche Adresse (für „Erneut versuchen“). */
    val url: String? = null,
)

/** Reine Logik der Download-Liste (testbar, ohne Android-Abhängigkeit). */
object DownloadsLogic {
    // Entsprechen DownloadManager.STATUS_*; hier als Zahlen, damit Tests ohne Android laufen.
    const val PENDING = 1
    const val RUNNING = 2
    const val PAUSED = 4
    const val SUCCESSFUL = 8
    const val FAILED = 16

    /** Zielpfad aus einer file://-Adresse (prozent-dekodiert); null bei anderen Adressen (z. B. content://). */
    fun displayPath(localUri: String?): String? {
        val s = localUri?.trim() ?: return null
        if (!s.startsWith("file://")) return null
        return try {
            java.net.URLDecoder.decode(s.removePrefix("file://").replace("+", "%2B"), "UTF-8").takeIf { it.isNotBlank() }
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** Aktionen einer Job-Zeile. */
    enum class JobAction(val label: String) {
        CANCEL("Abbrechen"), RETRY("Erneut versuchen"), OPEN("Öffnen"), FOLDER("Ordner"), DISMISS("Aus Liste entfernen")
    }

    /** Welche Knöpfe eine Job-Zeile zeigt: laufend = Abbrechen; fertig = Öffnen/Ordner/Entfernen; sonst Erneut versuchen/Entfernen. */
    fun jobActions(state: JobState, canRetry: Boolean, hasFile: Boolean): List<JobAction> = when {
        !state.finished -> listOf(JobAction.CANCEL)
        state == JobState.DONE ->
            (if (hasFile) listOf(JobAction.OPEN, JobAction.FOLDER) else emptyList()) + JobAction.DISMISS
        else -> (if (canRetry) listOf(JobAction.RETRY) else emptyList()) + JobAction.DISMISS
    }

    /** Ordner einer Datei (null bei leerem Pfad oder ohne Ordnerteil). */
    fun parentDir(path: String?): String? {
        val p = path?.trim()?.trimEnd('/') ?: return null
        val i = p.lastIndexOf('/')
        return if (i <= 0) null else p.substring(0, i)
    }

    /** Ordner einer Datei so, wie Menschen ihn kennen: „Downloads/Orbitly“ statt „/storage/emulated/0/Download/Orbitly“. */
    fun friendlyFolder(path: String): String {
        val dir = parentDir(path) ?: return path
        if (isAppPrivate(path)) return "eigener Ordner von Orbitly (hier über „Öffnen“ erreichbar)"
        val root = listOf("/storage/emulated/0", "/sdcard").firstOrNull { dir == it || dir.startsWith("$it/") } ?: return dir
        val rel = dir.removePrefix(root).trim('/')
        return when {
            rel.isEmpty() -> "Interner Speicher"
            rel == "Download" || rel.startsWith("Download/") -> "Downloads" + rel.removePrefix("Download")
            else -> "Interner Speicher/$rel"
        }
    }

    /** Liegt die Datei im geschützten Ordner einer App? Den kann die Dateien-App nicht öffnen. */
    fun isAppPrivate(path: String): Boolean = path.contains("/Android/data/") || path.startsWith("/data/")

    /** Grund eines Fehlschlags (DownloadManager.ERROR_* oder HTTP-Code); null = unbekannt. */
    fun failureText(reason: Int): String? = when (reason) {
        in 400..599 -> BrowserTexts.httpFailure(reason)
        1001 -> "Die Datei konnte nicht gespeichert werden."
        1002, 1005 -> "Der Server hat unerwartet geantwortet."
        1004, 1008 -> "Die Verbindung wurde unterbrochen."
        1006 -> "Der Speicher ist voll. Schaffe Platz und versuche es erneut."
        1007 -> "Der Speicher ist nicht erreichbar."
        1009 -> "Eine Datei mit diesem Namen gibt es schon."
        else -> null
    }

    /** Worauf ein pausierter Download wartet (DownloadManager.PAUSED_*); null = unbekannt. */
    fun pauseText(reason: Int): String? = when (reason) {
        1 -> "Neuer Versuch folgt automatisch."
        2 -> "Wartet auf eine Internetverbindung."
        3 -> "Wartet auf WLAN."
        else -> null
    }

    /**
     * Dokument-Adresse des Speicher-Anbieters für einen Ordner im Hauptspeicher (/storage/emulated/0/… oder /sdcard/…);
     * null für andere Pfade.
     */
    fun folderDocUri(dir: String): String? {
        val rel = listOf("/storage/emulated/0", "/sdcard").firstNotNullOfOrNull { root ->
            when {
                dir == root -> ""
                dir.startsWith("$root/") -> dir.removePrefix("$root/")
                else -> null
            }
        } ?: return null
        val enc = java.net.URLEncoder.encode("primary:$rel", "UTF-8").replace("+", "%20")
        return "content://com.android.externalstorage.documents/document/$enc"
    }

    fun isActive(status: Int): Boolean = status == PENDING || status == RUNNING || status == PAUSED

    /** Anteil 0..1 oder null, wenn die Gesamtgröße unbekannt ist. */
    fun fraction(done: Long, total: Long): Float? =
        if (total <= 0L) null else (done.toDouble() / total).coerceIn(0.0, 1.0).toFloat()

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "?"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return if (i == 0) "$bytes B" else String.format(java.util.Locale.GERMANY, "%.1f %s", v, units[i])
    }

    fun statusText(status: Int, done: Long, total: Long, reason: Int = 0): String = when (status) {
        PENDING -> "Wartet"
        RUNNING -> if (total > 0) "Lädt: ${formatSize(done)} von ${formatSize(total)}" else "Lädt: ${formatSize(done)}"
        PAUSED -> listOfNotNull("Pausiert", pauseText(reason)).joinToString(": ")
        SUCCESSFUL -> "Fertig" + if (total > 0) " (${formatSize(total)})" else ""
        FAILED -> listOfNotNull("Fehlgeschlagen", failureText(reason)).joinToString(": ")
        else -> "Unbekannt"
    }

    /** Laufende zuerst, danach Fertige/Fehlgeschlagene; innerhalb der Gruppe neueste (höchste ID) zuerst. */
    fun sorted(items: List<DownloadItem>): List<DownloadItem> =
        items.sortedWith(compareByDescending<DownloadItem> { isActive(it.status) }.thenByDescending { it.id })
}

/** Download-Liste: laufend/fertig, Abbrechen, Öffnen, Löschen. Nur intern aufrufbar (nicht exportiert). */
class DownloadsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    DownloadsScreen()
                }
            }
        }
    }

    @Composable
    private fun DownloadsScreen() {
        val ctx = this
        var items by remember { mutableStateOf<List<DownloadItem>>(emptyList()) }
        var unreachable by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf<DownloadItem?>(null) }
        var loaded by remember { mutableStateOf(false) }
        var tick by remember { mutableStateOf(0) }
        // Aktualisiert jede Sekunde, solange die Liste sichtbar ist.
        LaunchedEffect(tick) {
            val found = withContext(Dispatchers.IO) { query(ctx) }
            unreachable = found == null
            items = DownloadsLogic.sorted(found.orEmpty())
            loaded = true
            delay(1000)
            tick++
        }
        val jobs by JobRunner.shared.jobs.collectAsState()
        // Aufgaben aus dem Privat-Modus im Normalbetrieb nicht nennen; sie laufen weiter.
        val dlJobs = jobs.filter { it.kind == JobKind.DOWNLOAD && (PrivateMode.active || !JobRunner.shared.isDiscreet(it.id)) }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Text(
                "Downloads",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(16.dp).semantics { heading() },
            )
            when {
                !loaded -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                unreachable -> Text(
                    "Die Download-Liste von Android ist gerade nicht erreichbar. Sie erscheint, sobald sie wieder verfügbar ist.",
                    modifier = Modifier.padding(16.dp),
                )
                items.isEmpty() && dlJobs.isEmpty() -> Text(
                    "Noch keine Downloads. Halte im Browser einen Link oder ein Bild gedrückt und tippe auf „Herunterladen“.",
                    modifier = Modifier.padding(16.dp),
                )
            }
            LaunchedEffect(jobs) { DownloadRegistry.retainOnly(jobs.map { it.id }.toSet()) }
            LazyColumn(Modifier.fillMaxSize()) {
                items(dlJobs.reversed(), key = { "job" + it.id }) { j -> JobRow(j) }
                items(items, key = { it.id }) { item ->
                    DownloadRow(item, onChanged = { tick++ }, onDelete = { deleting = item })
                }
            }
        }
        deleting?.let { item ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Datei löschen?") },
                text = { Text("„${item.title}“ wird endgültig vom Gerät gelöscht, nicht nur aus dieser Liste.") },
                confirmButton = {
                    TextButton(onClick = {
                        deleting = null
                        remove(ctx, item.id)
                        tick++
                    }) { Text("Löschen") }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Abbrechen") } },
            )
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun DownloadRow(item: DownloadItem, onChanged: () -> Unit, onDelete: () -> Unit) {
        val ctx = this
        val active = DownloadsLogic.isActive(item.status)
        val done = item.status == DownloadsLogic.SUCCESSFUL
        val statusLine = DownloadsLogic.statusText(item.status, item.doneBytes, item.totalBytes, item.reason)
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = done) { open(item) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(statusLine, style = MaterialTheme.typography.bodySmall)
            if (done) item.localPath?.let {
                Text("Gespeichert in: ${DownloadsLogic.friendlyFolder(it)}", style = MaterialTheme.typography.bodySmall)
            }
            if (active) {
                val f = DownloadsLogic.fraction(item.doneBytes, item.totalBytes)
                if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (done) TextButton(onClick = { open(item) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Öffnen") }
                if (done && item.localPath != null && !DownloadsLogic.isAppPrivate(item.localPath)) {
                    TextButton(onClick = { openFolder(DownloadsLogic.parentDir(item.localPath)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ordner") }
                }
                if (item.status == DownloadsLogic.FAILED && Downloader.validHttpUrl(item.url) != null) {
                    TextButton(
                        onClick = { Downloader.retryDownload(ctx, item); onChanged() },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(DownloadsLogic.JobAction.RETRY.label) }
                }
                // Bei fertigen Downloads löscht der Dienst auch die Datei: vorher nachfragen.
                TextButton(
                    onClick = { if (done) onDelete() else { remove(ctx, item.id); onChanged() } },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (active) "Abbrechen" else if (done) "Löschen" else DownloadsLogic.JobAction.DISMISS.label) }
            }
        }
        HorizontalDivider()
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun JobRow(j: JobInfo) {
        val ctx = this
        val path = JobRunner.shared.result(j.id)?.payload as? String
        val actions = DownloadsLogic.jobActions(j.state, DownloadRegistry.get(j.id) != null, path != null)
            .filter { it != DownloadsLogic.JobAction.FOLDER || (path != null && !DownloadsLogic.isAppPrivate(path)) }
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            val title = DownloadPrivateLogic.listTitle(JobText.title(j), DownloadRegistry.get(j.id)?.fileName, PrivateMode.active)
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(JobText.body(j), style = MaterialTheme.typography.bodySmall)
            path?.let { Text("Gespeichert in: ${DownloadsLogic.friendlyFolder(it)}", style = MaterialTheme.typography.bodySmall) }
            if (!j.state.finished) {
                val pct = JobText.percent(j)
                if (pct == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                else LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                actions.forEach { a ->
                    TextButton(
                        onClick = {
                            when (a) {
                                DownloadsLogic.JobAction.CANCEL -> JobRunner.shared.cancel(j.id)
                                DownloadsLogic.JobAction.RETRY -> Downloader.retryJob(ctx, j.id)
                                DownloadsLogic.JobAction.OPEN -> path?.let { openFile(it) }
                                DownloadsLogic.JobAction.FOLDER -> openFolder(DownloadsLogic.parentDir(path))
                                DownloadsLogic.JobAction.DISMISS -> {
                                    JobRunner.shared.dismiss(j.id)
                                    DownloadRegistry.remove(j.id)
                                }
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(a.label) }
                }
            }
        }
        HorizontalDivider()
    }

    private fun openFile(path: String) {
        val f = java.io.File(path)
        if (!f.isFile) {
            Toast.makeText(this, "Die Datei ist nicht mehr vorhanden.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
            OpenWith.open(this, uri, null, false)
        } catch (e: Exception) {
            Toast.makeText(this, "Die Datei kann nicht geöffnet werden.", Toast.LENGTH_SHORT).show()
        }
    }

    /** Zeigt den Zielordner im eigenen Dateimanager. */
    private fun openFolder(dir: String?) {
        if (dir == null) {
            Toast.makeText(this, "Der Ordner ist nicht bekannt.", Toast.LENGTH_LONG).show()
            return
        }
        startActivity(folderIntent(this, dir))
    }

    private fun open(item: DownloadItem) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri: Uri? = try { dm.getUriForDownloadedFile(item.id) } catch (e: Exception) { null }
        if (uri == null) {
            Toast.makeText(this, "Die Datei ist nicht mehr vorhanden.", Toast.LENGTH_SHORT).show()
            return
        }
        OpenWith.open(this, uri, item.mime, false)
    }

    private fun remove(context: Context, id: Long) {
        // remove() bricht laufende Downloads ab und löscht bei fertigen auch die Datei.
        runCatching { (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id) }
    }

    /** null = der Download-Dienst ist nicht erreichbar. */
    private fun query(context: Context): List<DownloadItem>? {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val out = ArrayList<DownloadItem>()
        try {
            val cursor = dm.query(DownloadManager.Query()) ?: return null
            cursor.use { c ->
                val iId = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val iTitle = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                val iStatus = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                val iTotal = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val iDone = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val iMime = c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)
                val iReason = c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                val iUri = c.getColumnIndex(DownloadManager.COLUMN_URI)
                val iLocal = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                while (c.moveToNext()) {
                    val path = if (iLocal >= 0) DownloadsLogic.displayPath(c.getString(iLocal)) else null
                    out.add(
                        DownloadItem(
                            id = c.getLong(iId),
                            title = DownloadPrivateLogic.listTitle(
                                c.getString(iTitle)?.takeIf { it.isNotBlank() } ?: "download",
                                path?.substringAfterLast('/'),
                                PrivateMode.active,
                            ),
                            status = c.getInt(iStatus),
                            totalBytes = c.getLong(iTotal),
                            doneBytes = c.getLong(iDone),
                            mime = c.getString(iMime),
                            reason = c.getInt(iReason),
                            localPath = path,
                            url = if (iUri >= 0) c.getString(iUri) else null,
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            return null
        }
        return out
    }

    companion object {
        internal fun folderIntent(context: Context, dir: String): Intent =
            Intent(context, FileManagerActivity::class.java).putExtra(FileManagerActivity.EXTRA_OPEN_FOLDER, dir)
    }
}
