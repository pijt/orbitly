package app.orbitly

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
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
        CANCEL("Abbrechen"), RETRY("Wiederholen"), OPEN("Öffnen"), FOLDER("Ordner"), DISMISS("Schließen")
    }

    /** Welche Knöpfe eine Job-Zeile zeigt: laufend = Abbrechen; fertig = Öffnen/Ordner/Schließen; sonst Wiederholen/Schließen. */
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

    fun statusText(status: Int, done: Long, total: Long): String = when (status) {
        PENDING -> "Wartet"
        RUNNING -> if (total > 0) "Lädt: ${formatSize(done)} von ${formatSize(total)}" else "Lädt: ${formatSize(done)}"
        PAUSED -> "Pausiert"
        SUCCESSFUL -> "Fertig" + if (total > 0) " (${formatSize(total)})" else ""
        FAILED -> "Fehlgeschlagen"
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
        var loaded by remember { mutableStateOf(false) }
        var tick by remember { mutableStateOf(0) }
        // Aktualisiert jede Sekunde, solange die Liste sichtbar ist.
        LaunchedEffect(tick) {
            items = withContext(Dispatchers.IO) { DownloadsLogic.sorted(query(ctx)) }
            loaded = true
            delay(1000)
            tick++
        }
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Text("Downloads", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
            if (loaded && items.isEmpty() && JobRunner.shared.jobs.value.none { it.kind == JobKind.DOWNLOAD }) {
                Text("Keine Downloads vorhanden.", modifier = Modifier.padding(16.dp))
            }
            val jobs by JobRunner.shared.jobs.collectAsState()
            val dlJobs = jobs.filter { it.kind == JobKind.DOWNLOAD }
            LaunchedEffect(jobs) { DownloadRegistry.retainOnly(jobs.map { it.id }.toSet()) }
            LazyColumn(Modifier.fillMaxSize()) {
                items(dlJobs.reversed(), key = { "job" + it.id }) { j -> JobRow(j) }
                items(items, key = { it.id }) { item ->
                    DownloadRow(item, onChanged = { tick++ })
                }
            }
        }
    }

    @Composable
    private fun DownloadRow(item: DownloadItem, onChanged: () -> Unit) {
        val ctx = this
        val active = DownloadsLogic.isActive(item.status)
        val done = item.status == DownloadsLogic.SUCCESSFUL
        val statusLine = DownloadsLogic.statusText(item.status, item.doneBytes, item.totalBytes)
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "${item.title}, $statusLine" }
                .clickable(enabled = done) { open(item) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(statusLine, style = MaterialTheme.typography.bodySmall)
            item.localPath?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
            if (active) {
                val f = DownloadsLogic.fraction(item.doneBytes, item.totalBytes)
                if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (done) TextButton(onClick = { open(item) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Öffnen") }
                if (done && item.localPath != null) {
                    TextButton(onClick = { openFolder(DownloadsLogic.parentDir(item.localPath)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ordner") }
                }
                TextButton(
                    onClick = { remove(ctx, item.id); onChanged() },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (active) "Abbrechen" else "Löschen") }
            }
        }
    }

    @Composable
    private fun JobRow(j: JobInfo) {
        val ctx = this
        val path = JobRunner.shared.result(j.id)?.payload as? String
        val actions = DownloadsLogic.jobActions(j.state, DownloadRegistry.get(j.id) != null, path != null)
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(JobText.title(j), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(JobText.body(j), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            path?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
            if (!j.state.finished) {
                val pct = JobText.percent(j)
                if (pct == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                else LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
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

    private fun openFolder(dir: String?) {
        val doc = dir?.let { DownloadsLogic.folderDocUri(it) }
        if (doc != null) {
            try {
                startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW)
                        .setDataAndType(Uri.parse(doc), "vnd.android.document/directory"),
                )
                return
            } catch (e: Exception) {
                // Rückfall: Pfad anzeigen
            }
        }
        Toast.makeText(this, dir ?: "Ordner unbekannt", Toast.LENGTH_LONG).show()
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

    private fun query(context: Context): List<DownloadItem> {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val out = ArrayList<DownloadItem>()
        try {
            dm.query(DownloadManager.Query())?.use { c ->
                val iId = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val iTitle = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                val iStatus = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                val iTotal = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val iDone = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val iMime = c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)
                val iReason = c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                val iLocal = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                while (c.moveToNext()) {
                    out.add(
                        DownloadItem(
                            id = c.getLong(iId),
                            title = c.getString(iTitle)?.takeIf { it.isNotBlank() } ?: "download",
                            status = c.getInt(iStatus),
                            totalBytes = c.getLong(iTotal),
                            doneBytes = c.getLong(iDone),
                            mime = c.getString(iMime),
                            reason = c.getInt(iReason),
                            localPath = if (iLocal >= 0) DownloadsLogic.displayPath(c.getString(iLocal)) else null,
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            // Liste bleibt leer, wenn der Download-Dienst nicht erreichbar ist.
        }
        return out
    }
}
