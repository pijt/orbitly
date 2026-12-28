package app.orbitly

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Video komprimieren (Auflösung, Codec, Bitrate), Video oder Musik schneiden, Audio aus Video holen.
 * Die Umwandlung läuft als Hintergrundaufgabe (Job-Schicht), auch mehrere Dateien nacheinander.
 */
class MediaEditorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Reste abgebrochener Umwandlungen aus dem Cache entfernen
        Thread { EditorLogic.cleanCache(cacheDir, MediaJobs.activeFiles()) }.start()
        val initial = initialUri()
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    EditorScreen(initial) { finish() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun initialUri(): Uri? = intent.data ?: intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
}

/** Alles Einstellbare des Editors, für den Vergleich „geändert seit dem Laden/Speichern“. */
internal data class MediaEditorSettings(
    val audioOnly: Boolean,
    val targetHeight: Int,
    val hevc: Boolean,
    val rotation: Int,
    val mute: Boolean,
    val videoKbps: Int,
    val startMs: Long,
    val endMs: Long,
)

/** Reine Rechenhilfen des Editors (testbar). */
internal object EditorLogic {
    const val EXPORT_PREFIX = "export_"

    /** Nur eigene Zwischendateien (export_*.mp4 / export_*.m4a) gelten als aufräumbar. */
    fun isStaleExport(name: String): Boolean =
        name.startsWith(EXPORT_PREFIX) && (name.endsWith(".mp4") || name.endsWith(".m4a"))

    /** Löscht Reste; Dateien in [keep] (laufende Hintergrund-Umwandlungen, siehe [MediaJobs.activeFiles]) bleiben. */
    fun cleanCache(dir: File, keep: Set<String> = emptySet()): Int {
        var n = 0
        dir.listFiles()?.forEach { if (it.isFile && it.name !in keep && isStaleExport(it.name) && it.delete()) n++ }
        return n
    }

    /** Drehung im Uhrzeigersinn um 90 Grad weiter: 0 → 90 → 180 → 270 → 0. */
    fun nextRotation(current: Int): Int = (((current % 360) + 360) % 360 + 90) % 360

    /** Media3 dreht gegen den Uhrzeigersinn; unsere Anzeige zählt im Uhrzeigersinn. */
    fun media3Degrees(clockwise: Int): Float = -(((clockwise % 360) + 360) % 360).toFloat()

    const val MIN_SPAN_MS = 500L

    /** Startmarke auf [posMs] setzen; bleibt mindestens [MIN_SPAN_MS] vor dem Ende. */
    fun withStart(range: ClosedFloatingPointRange<Float>, posMs: Long, durationMs: Long): ClosedFloatingPointRange<Float> {
        val end = range.endInclusive.coerceAtMost(durationMs.toFloat())
        val start = posMs.toFloat().coerceIn(0f, (end - MIN_SPAN_MS).coerceAtLeast(0f))
        return start..end
    }

    /** Endmarke auf [posMs] setzen; bleibt mindestens [MIN_SPAN_MS] nach dem Start. */
    fun withEnd(range: ClosedFloatingPointRange<Float>, posMs: Long, durationMs: Long): ClosedFloatingPointRange<Float> {
        val start = range.start
        val end = posMs.toFloat().coerceIn((start + MIN_SPAN_MS).coerceAtMost(durationMs.toFloat()), durationMs.toFloat())
        return start..end
    }

    /** Zu kurzer Ausschnitt ([MIN_SPAN_MS], bei kürzeren Dateien deren Länge) lässt sich nicht umwandeln. */
    fun spanAllowed(startMs: Float, endMs: Float, durationMs: Long): Boolean =
        endMs - startMs >= minOf(MIN_SPAN_MS, durationMs.coerceAtLeast(1L)).toFloat()

    /** Nachfragen vor dem Schließen: geändert gegenüber dem Laden und nicht so gestartet oder gespeichert. */
    fun hasUnsaved(current: MediaEditorSettings, initial: MediaEditorSettings, exported: MediaEditorSettings?): Boolean =
        current != initial && current != exported

    const val SAVE_FAILED = "Die fertige Datei konnte nicht gespeichert werden."

    /** Verständlicher Text zu einem Fehler der Umwandlung; technische Meldungen der Bibliothek werden nicht gezeigt. */
    fun errorText(raw: String): String =
        if (raw.startsWith(SAVE_FAILED)) "$SAVE_FAILED Prüfe, ob genug Speicher frei ist."
        else "Die Datei konnte nicht umgewandelt werden. Das Original ist unverändert. Versuche andere Einstellungen oder eine andere Datei."

    /** Geschätzte Größe in Bytes; Audio entfällt bei „Ton aus“ nicht automatisch – dann aKbps = 0 übergeben. */
    fun estimateBytes(videoKbps: Int, audioKbps: Int, seconds: Float): Long =
        ((videoKbps + audioKbps) * 1000L / 8f * seconds.coerceAtLeast(0f)).toLong()
}

/** Qualitätsstufen und Zielgröße → Videobitrate (rein, getestet). */
internal object TargetSizeLogic {
    const val MIN_KBPS = 200
    const val MAX_KBPS = 12000
    const val AUDIO_KBPS = 128
    val TARGET_MB = listOf(8, 16, 25, 50, 100)

    enum class Quality(val label: String, val factor: Float) {
        HIGH("Hoch", 1.0f),
        MEDIUM("Mittel", 0.6f),
        LOW("Niedrig", 0.35f),
    }

    private fun roundTo50(kbps: Float): Int = ((kbps / 50f).roundToInt() * 50).coerceIn(MIN_KBPS, MAX_KBPS)

    fun qualityKbps(defaultKbps: Int, q: Quality): Int = roundTo50(defaultKbps * q.factor)

    /** Rohe Bitrate, die für [targetBytes] in [seconds] übrig bleibt (ohne Begrenzung; kann unter [MIN_KBPS] fallen). */
    fun rawKbps(targetBytes: Long, seconds: Float, mute: Boolean): Float {
        if (seconds <= 0f) return MIN_KBPS.toFloat()
        val total = targetBytes * 8f / 1000f / seconds
        return total - if (mute) 0 else AUDIO_KBPS
    }

    fun kbpsForTarget(targetBytes: Long, seconds: Float, mute: Boolean): Int = roundTo50(rawKbps(targetBytes, seconds, mute))

    /** Ziel ist erreichbar, wenn die Bitrate nicht unter die Untergrenze fällt. */
    fun reachable(targetBytes: Long, seconds: Float, mute: Boolean): Boolean = rawKbps(targetBytes, seconds, mute) >= MIN_KBPS

    fun mbToBytes(mb: Int): Long = mb * 1024L * 1024L
}

private data class MediaInfo(
    val name: String,
    val size: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val hasVideo: Boolean,
)

private fun probe(context: Context, uri: Uri): MediaInfo? {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Datei"
    var size = 0L
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use {
            if (it.moveToFirst()) {
                it.getString(0)?.let { n -> name = n }
                size = it.getLong(1)
            }
        }
    }
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(context, uri)
        val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
        val hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        val swap = rot == 90 || rot == 270
        MediaInfo(name, size, dur, if (swap) h else w, if (swap) w else h, br, hasVideo)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { r.release() }
    }
}

private fun defaultKbps(height: Int): Int = when {
    height >= 1440 -> 8000
    height >= 1080 -> 4000
    height >= 720 -> 2000
    height >= 480 -> 1000
    else -> 600
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Legt eine fertige Datei in Filme/Orbitly oder Musik/Orbitly ab. */
internal fun saveToMediaStore(context: Context, file: File, displayName: String, mime: String, video: Boolean): Uri? {
    val resolver = context.contentResolver
    val collection = if (video) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Orbitly" else "Music/Orbitly")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: return null
    return try {
        val out = resolver.openOutputStream(uri) ?: throw IOException("Ziel nicht schreibbar")
        out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        uri
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorScreen(initial: Uri?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var uri by rememberSaveable { mutableStateOf(initial) }
    var info by remember { mutableStateOf<MediaInfo?>(null) }
    var probing by remember { mutableStateOf(initial != null) }

    // Weitere Dateien für die Warteschlange (ab 2 gewählten Dateien); uri ist dann die erste, nach ihr richten sich die Einstellungen.
    var batch by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var batchNote by remember { mutableStateOf("") }
    var qState by remember { mutableStateOf<MediaQueueState?>(null) }
    var qFraction by remember { mutableFloatStateOf(0f) }

    // 0 bereit, 1 läuft, 2 fertig, 3 Fehler
    var phase by rememberSaveable { mutableIntStateOf(0) }
    var cancelled by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNotEmpty()) {
            // Die Umwandlung läuft im Hintergrund weiter und braucht den Zugriff auch nach dem Schließen dieser Seite.
            picked.forEach { runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            batch = if (picked.size > 1) ArrayList(picked.map { it.toString() }) else ArrayList()
            batchNote = ""
            val next = picked.first()
            if (next != uri) {
                // Ergebnis und Angaben der vorigen Datei gehören nicht zur neuen.
                probing = true
                info = null
                uri = next
            }
            phase = 0
            cancelled = false
        }
    }

    LaunchedEffect(Unit) {
        MediaJobs.lastQueue.collectLatest { q ->
            if (q == null) qState = null else q.state.collect { qState = it }
        }
    }
    LaunchedEffect(qState?.jobId) {
        val id = qState?.jobId ?: 0L
        if (id == 0L) return@LaunchedEffect
        JobRunner.shared.jobs.collect { list -> qFraction = list.firstOrNull { it.id == id }?.progress?.fraction ?: 0f }
    }

    LaunchedEffect(uri) {
        val u = uri ?: return@LaunchedEffect
        probing = true
        info = withContext(Dispatchers.IO) { probe(context, u) }
        probing = false
    }

    val i = info
    var audioOnly by remember(i) { mutableStateOf(i != null && !i.hasVideo) }
    var targetHeight by remember(i) { mutableIntStateOf(0) } // 0 = Originalauflösung
    var hevc by remember(i) { mutableStateOf(false) }
    var rotation by remember(i) { mutableIntStateOf(0) } // Uhrzeigersinn, 0/90/180/270
    var mute by remember(i) { mutableStateOf(false) }
    var vKbps by remember(i) { mutableIntStateOf(if (i != null) defaultKbps(i.height) else 2000) }
    // Die Audiobitrate legt der Encoder fest (AAC, etwa 128 kbit/s); nur für die Schätzung.
    val aKbps = 128
    var range by remember(i) { mutableStateOf(0f..((i?.durationMs ?: 1L).coerceAtLeast(1L)).toFloat()) }

    val settings = MediaEditorSettings(
        audioOnly = audioOnly,
        targetHeight = targetHeight,
        hevc = hevc,
        rotation = rotation,
        mute = mute,
        videoKbps = vKbps,
        startMs = range.start.toLong(),
        endMs = range.endInclusive.toLong(),
    )
    val initialSettings = remember(i) { settings }
    var exportedSettings by remember(i) { mutableStateOf<MediaEditorSettings?>(null) }
    val unsaved = i != null && EditorLogic.hasUnsaved(current = settings, initial = initialSettings, exported = exportedSettings)
    var askLeave by rememberSaveable { mutableStateOf(false) }

    var waiting by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var resultUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var resultSize by rememberSaveable { mutableLongStateOf(0L) }
    var resultMime by rememberSaveable { mutableStateOf("video/mp4") }
    var errorText by rememberSaveable { mutableStateOf("") }
    // Nummer der Hintergrundaufgabe (0 = keine); überlebt Drehen und Neustart der Seite
    var jobId by rememberSaveable { mutableLongStateOf(0L) }

    LaunchedEffect(jobId) {
        if (jobId == 0L) return@LaunchedEffect
        JobRunner.shared.jobs.collect { list ->
            val j = list.firstOrNull { it.id == jobId }
            if (j == null) {
                // Aufgabe unbekannt (z. B. nach Neustart der App)
                if (phase == 1) phase = 0
                jobId = 0L
                return@collect
            }
            when (j.state) {
                JobState.QUEUED, JobState.RUNNING -> {
                    phase = 1
                    waiting = j.state == JobState.QUEUED
                    progress = j.progress?.fraction ?: 0f
                }
                JobState.DONE -> {
                    val r = JobRunner.shared.result(j.id)?.payload as? MediaExportResult
                    if (r != null) {
                        resultUri = r.uri
                        resultSize = r.size
                        resultMime = r.mime
                        phase = 2
                    } else {
                        errorText = EditorLogic.errorText(j.message)
                        exportedSettings = null
                        phase = 3
                    }
                    jobId = 0L
                }
                JobState.FAILED -> {
                    // Technische Ursache nur ins Protokoll, in der Oberfläche steht der verständliche Text.
                    Log.w("MediaEditor", "Umwandlung fehlgeschlagen: ${j.message}")
                    errorText = EditorLogic.errorText(j.message)
                    exportedSettings = null
                    phase = 3
                    jobId = 0L
                }
                JobState.CANCELLED -> {
                    phase = 0
                    cancelled = true
                    exportedSettings = null
                    jobId = 0L
                }
            }
        }
    }

    fun start() {
        val u = uri ?: return
        val inf = info ?: return
        val spec = MediaExportSpec(
            source = u,
            sourceName = inf.name,
            sourceHasVideo = inf.hasVideo,
            durationMs = inf.durationMs,
            audioOnly = audioOnly,
            trimStartMs = range.start.toLong(),
            trimEndMs = range.endInclusive.toLong(),
            targetHeight = targetHeight,
            hevc = hevc,
            rotation = rotation,
            mute = mute,
            videoKbps = vKbps,
        )
        progress = 0f
        cancelled = false
        waiting = false
        exportedSettings = settings
        phase = 1
        jobId = MediaJobs.submit(context, spec)
    }

    fun startBatch() {
        if (info == null) return
        val started = settings
        scope.launch {
            val specs = ArrayList<MediaExportSpec>()
            var skipped = 0
            withContext(Dispatchers.IO) {
                batch.map { Uri.parse(it) }.forEach { u ->
                    val p = probe(context, u)
                    if (p == null) {
                        skipped++
                    } else {
                        val onlyAudio = audioOnly || !p.hasVideo
                        specs += MediaExportSpec(
                            source = u,
                            sourceName = p.name,
                            sourceHasVideo = p.hasVideo,
                            durationMs = p.durationMs,
                            audioOnly = onlyAudio,
                            trimStartMs = 0L,
                            trimEndMs = p.durationMs,
                            targetHeight = if (targetHeight in 1 until p.height) targetHeight else 0,
                            hevc = hevc,
                            rotation = rotation,
                            mute = mute,
                            videoKbps = vKbps,
                        )
                    }
                }
            }
            batchNote = if (skipped > 0) (if (skipped == 1) "1 Datei war" else "$skipped Dateien waren") + " nicht lesbar und wurden übersprungen." else ""
            if (specs.isNotEmpty()) {
                MediaJobs.submitQueue(context, specs)
                exportedSettings = started
            }
        }
    }

    fun requestClose() { if (unsaved) askLeave = true else onClose() }
    BackHandler(enabled = unsaved) { askLeave = true }
    if (askLeave) {
        AlertDialog(
            onDismissRequest = { askLeave = false },
            title = { Text("Änderungen verwerfen?") },
            text = { Text("Schnitt und Einstellungen sind noch nicht als neue Datei gespeichert und gehen beim Schließen verloren. Das Original bleibt unverändert.") },
            confirmButton = {
                TextButton(
                    onClick = { askLeave = false; onClose() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Verwerfen") }
            },
            dismissButton = { TextButton(onClick = { askLeave = false }) { Text("Weiter bearbeiten") } },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Komprimieren und Schneiden", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
            TextButton(onClick = { requestClose() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Schließen") }
        }

        OutlinedButton(
            enabled = phase != 1,
            onClick = { picker.launch(arrayOf("video/*", "audio/*")) },
        ) { Text(if (uri == null) "Datei(en) wählen" else "Andere Datei(en) wählen") }
        if (uri == null) Text("Wähle ein Video oder eine Musikdatei. Das Original bleibt unverändert, das Ergebnis wird als neue Datei gespeichert.")

        val q = qState
        if (q != null) {
            Text("Warteschlange: ${MediaQueueLogic.summary(q)}", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { MediaQueueLogic.fraction(q, qFraction) }, modifier = Modifier.fillMaxWidth())
            q.items.forEachIndexed { idx, item ->
                val mark = when (item.state) {
                    null -> "wartet"
                    JobState.RUNNING -> "läuft"
                    JobState.DONE -> "fertig"
                    JobState.FAILED -> "Fehler: ${EditorLogic.errorText(item.message)}"
                    else -> "abgebrochen"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${idx + 1}. ${item.name}: $mark", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    val r = item.result
                    if (r != null) {
                        TextButton(onClick = { OpenWith.open(context, r.uri, r.mime, false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Öffnen") }
                        TextButton(onClick = { shareResult(context, r.uri, r.mime) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Teilen") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!q.finished) OutlinedButton(onClick = { MediaJobs.lastQueue.value?.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
                else TextButton(onClick = { MediaJobs.lastQueue.value = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ausblenden") }
            }
            Text("Alle fertigen Dateien liegen in Filme/Orbitly bzw. Musik/Orbitly.", style = MaterialTheme.typography.bodySmall)
        }
        if (batchNote.isNotEmpty()) Text(batchNote, style = MaterialTheme.typography.bodySmall)

        if (probing) Text("Lese Datei …")
        if (uri != null && !probing && i == null) Text("Diese Datei kann nicht gelesen werden. Sie ist vielleicht beschädigt oder wurde verschoben. Wähle eine andere Video- oder Musikdatei.", color = MaterialTheme.colorScheme.error)

        if (i != null) {
            Text(i.name, style = MaterialTheme.typography.titleMedium)
            Text(
                buildString {
                    append(Formatter.formatFileSize(context, i.size))
                    append("  ·  ").append(formatTime(i.durationMs))
                    if (i.hasVideo) append("  ·  ${i.width}×${i.height}")
                    if (i.bitrate > 0) append("  ·  ${i.bitrate / 1000} kbit/s")
                },
                style = MaterialTheme.typography.bodySmall,
            )

            if (batch.size > 1) {
                Text(
                    "${batch.size} Dateien gewählt. Die Einstellungen unten gelten für alle, sie laufen nacheinander. " +
                        "Schneiden gibt es nur bei einer einzelnen Datei; hier wird jede Datei ganz umgewandelt.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (i.hasVideo) {
                ToggleRow("Nur Audio herausziehen (m4a)", audioOnly) { audioOnly = it }
            }

            if (!audioOnly) {
                Text("Auflösung", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = targetHeight == 0,
                        onClick = {
                            targetHeight = 0
                            vKbps = defaultKbps(i.height)
                        },
                        label = { Text("Original (${i.height}p)") },
                    )
                    listOf(1080, 720, 480, 360).filter { it < i.height }.forEach { h ->
                        FilterChip(
                            selected = targetHeight == h,
                            onClick = {
                                targetHeight = h
                                vKbps = defaultKbps(h)
                            },
                            label = { Text("${h}p") },
                        )
                    }
                }

                Text("Videoformat", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !hevc, onClick = { hevc = false }, label = { Text("H.264 (überall abspielbar)") })
                    FilterChip(selected = hevc, onClick = { hevc = true }, label = { Text("H.265 (kleiner)") })
                }

                Text("Drehen und Ton", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { rotation = EditorLogic.nextRotation(rotation) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = "Video um 90 Grad im Uhrzeigersinn drehen, aktuell $rotation Grad" },
                    ) { Text("Drehen ($rotation°)") }
                    FilterChip(
                        selected = mute,
                        onClick = { mute = !mute },
                        label = { Text("Ton entfernen") },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }

                Text("Datenrate: $vKbps kbit/s (höher = besseres Bild, größere Datei)", style = MaterialTheme.typography.titleSmall)
                Slider(
                    value = vKbps.toFloat(),
                    onValueChange = { vKbps = (it / 50).roundToInt() * 50 },
                    valueRange = 200f..12000f,
                    modifier = Modifier.semantics { contentDescription = "Datenrate, $vKbps Kilobit pro Sekunde" },
                )

                Text("Qualität", style = MaterialTheme.typography.titleSmall)
                val baseKbps = defaultKbps(if (targetHeight > 0) targetHeight else i.height)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TargetSizeLogic.Quality.values().forEach { quality ->
                        FilterChip(
                            selected = vKbps == TargetSizeLogic.qualityKbps(baseKbps, quality),
                            onClick = { vKbps = TargetSizeLogic.qualityKbps(baseKbps, quality) },
                            label = { Text(quality.label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }

                if (batch.size <= 1) {
                    Text("Zielgröße (stellt die Datenrate passend zum Ausschnitt ein)", style = MaterialTheme.typography.titleSmall)
                    val secs = (range.endInclusive - range.start) / 1000f
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TargetSizeLogic.TARGET_MB.forEach { mb ->
                            FilterChip(
                                selected = false,
                                enabled = TargetSizeLogic.reachable(TargetSizeLogic.mbToBytes(mb), secs, mute),
                                onClick = { vKbps = TargetSizeLogic.kbpsForTarget(TargetSizeLogic.mbToBytes(mb), secs, mute) },
                                label = { Text("$mb MB") },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    if (TargetSizeLogic.TARGET_MB.any { !TargetSizeLogic.reachable(TargetSizeLogic.mbToBytes(it), secs, mute) }) {
                        Text("Nicht wählbare Größen sind für diese Länge zu klein. Ein kürzerer Ausschnitt hilft.", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "Gilt für die aktuelle Länge (${secs.roundToInt()} s). Nach dem Ändern von Ausschnitt oder Ton neu antippen. " +
                            "Die fertige Datei kann etwas größer oder kleiner werden.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            val dur = i.durationMs.coerceAtLeast(1L).toFloat()
            if (batch.size <= 1) {
            val srcUri = uri
            if (srcUri != null) {
                TrimPreview(
                    uri = srcUri,
                    showVideo = i.hasVideo,
                    durationMs = i.durationMs,
                    range = range,
                    onStart = { pos -> range = EditorLogic.withStart(range, pos, i.durationMs) },
                    onEnd = { pos -> range = EditorLogic.withEnd(range, pos, i.durationMs) },
                )
            }
            Text(
                "Ausschnitt: ${formatTime(range.start.toLong())} bis ${formatTime(range.endInclusive.toLong())}",
                style = MaterialTheme.typography.titleSmall,
            )
            RangeSlider(
                value = range,
                onValueChange = { if (EditorLogic.spanAllowed(startMs = it.start, endMs = it.endInclusive, durationMs = i.durationMs)) range = it },
                valueRange = 0f..dur,
                modifier = Modifier.semantics { contentDescription = "Ausschnitt, Anfang und Ende" },
            )
            }

            val seconds = if (batch.size > 1) i.durationMs / 1000f else (range.endInclusive - range.start) / 1000f
            val estimate = EditorLogic.estimateBytes(
                if (audioOnly) 0 else vKbps,
                if (!audioOnly && mute) 0 else aKbps,
                seconds,
            )
            Text(
                "Geschätzte Größe: ${Formatter.formatFileSize(context, estimate)}",
                style = MaterialTheme.typography.bodyMedium,
            )

            if (phase == 0 && cancelled) Text("Abgebrochen. Es wurde keine neue Datei gespeichert.")
            when (phase) {
                1 -> {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text((if (waiting) "Wartet auf eine andere Aufgabe." else "Läuft im Hintergrund: ${(progress * 100).roundToInt()} %.") + " Diese Seite darf geschlossen werden, Fortschritt und Abbrechen stehen auch in der Benachrichtigung.")
                    OutlinedButton(onClick = { JobRunner.shared.cancel(jobId) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
                }
                2 -> {
                    val done = resultUri
                    Text(
                        "Fertig: ${Formatter.formatFileSize(context, resultSize)} " +
                            "(vorher ${Formatter.formatFileSize(context, i.size)}). " +
                            "Gespeichert in ${if (resultMime.startsWith("video")) "Filme" else "Musik"}/Orbitly.",
                    )
                    if (done != null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                context.startActivity(
                                    Intent(context, ViewerActivity::class.java).setDataAndType(done, resultMime),
                                )
                            }) { Text("Ansehen") }
                            OutlinedButton(onClick = { OpenWith.open(context, done, resultMime, true) }) { Text("Öffnen mit …") }
                            OutlinedButton(onClick = { shareResult(context, done, resultMime) }) { Text("Teilen") }
                        }
                    }
                    Button(onClick = { phase = 0 }) { Text("Nochmal mit anderen Einstellungen") }
                }
                3 -> {
                    Text("Fehlgeschlagen: $errorText", color = MaterialTheme.colorScheme.error)
                    if (hevc) Text("Tipp: Manche Geräte können kein H.265 schreiben. Dann H.264 wählen.", style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { phase = 0 }) { Text("Einstellungen anpassen") }
                }
                else -> if (batch.size > 1) {
                    Button(enabled = qState?.finished != false, onClick = { startBatch() }) {
                        Text("Alle ${batch.size} Dateien nacheinander umwandeln")
                    }
                } else Button(onClick = { start() }) {
                    Text(if (audioOnly) "Audio speichern" else "Komprimieren")
                }
            }
        }
    }
}


internal fun shareResult(context: Context, uri: Uri, mime: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

/**
 * Vorschau mit Schnittmarken: Abspielen, Position wählen, mit „Start hier“/„Ende hier“ die Marken setzen,
 * „Ausschnitt abspielen“ zeigt genau den Bereich zwischen den Marken. Die Leiste zeigt den Ausschnitt farbig.
 */
@Composable
private fun TrimPreview(
    uri: Uri,
    showVideo: Boolean,
    durationMs: Long,
    range: ClosedFloatingPointRange<Float>,
    onStart: (Long) -> Unit,
    onEnd: (Long) -> Unit,
) {
    val context = LocalContext.current
    val player = remember(uri) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare() } }
    DisposableEffect(player) { onDispose { player.release() } }
    var pos by remember(uri) { mutableLongStateOf(0L) }
    var playing by remember(uri) { mutableStateOf(false) }
    var stopAtEnd by remember(uri) { mutableStateOf(false) }
    val endMs = range.endInclusive.toLong()

    LaunchedEffect(player, endMs, stopAtEnd) {
        while (true) {
            pos = player.currentPosition
            playing = player.isPlaying
            if (stopAtEnd && player.isPlaying && pos >= endMs) {
                player.pause()
                player.seekTo(range.start.toLong())
                stopAtEnd = false
            }
            delay(200)
        }
    }

    if (showVideo) {
        AndroidView(
            factory = { c -> PlayerView(c).apply { useController = false; this.player = player } },
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
    }
    val dur = durationMs.coerceAtLeast(1L).toFloat()
    val track = MaterialTheme.colorScheme.surfaceVariant
    val sel = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(14.dp)
            .semantics { contentDescription = "Schnittleiste: Ausschnitt ${formatTime(range.start.toLong())} bis ${formatTime(endMs)}, Position ${formatTime(pos)}" },
    ) {
        drawRect(track, size = size)
        drawRect(sel, Offset(size.width * range.start / dur, 0f), Size(size.width * (range.endInclusive - range.start) / dur, size.height))
        val x = size.width * (pos / dur).coerceIn(0f, 1f)
        drawRect(Color.Red, Offset(x - 1.5f, 0f), Size(3f, size.height))
    }
    Slider(
        value = pos.toFloat().coerceIn(0f, dur),
        onValueChange = { pos = it.toLong(); player.seekTo(pos) },
        valueRange = 0f..dur,
        modifier = Modifier.semantics { contentDescription = "Vorschau-Position" },
    )
    Text("Position ${formatTime(pos)} von ${formatTime(durationMs)}", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { if (playing) player.pause() else { stopAtEnd = false; player.play() } },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(if (playing) "Pause" else "Abspielen") }
        OutlinedButton(onClick = { onStart(pos) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Start hier") }
        OutlinedButton(onClick = { onEnd(pos) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ende hier") }
        OutlinedButton(
            onClick = { player.seekTo(range.start.toLong()); stopAtEnd = true; player.play() },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Ausschnitt abspielen") }
    }
}
