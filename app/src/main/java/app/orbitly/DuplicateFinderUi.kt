package app.orbitly

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Duplikate/Ähnliche finden (halb manuell): Kriterien ankreuzen, suchen, Dateien selbst markieren, dann Aktion.
 * Es wird nie automatisch gelöscht; Löschen/Verschieben/Kopieren laufen über die Funktionen des Dateimanagers.
 * [reloadTick] zählt hoch, wenn der Dateimanager neu geladen hat: nicht mehr vorhandene Dateien verschwinden aus den Gruppen.
 */
@Composable
fun DuplicateFinderDialog(
    entries: List<FileItem>,
    reloadTick: Int,
    onShow: (FileItem) -> Unit,
    onDelete: (List<FileItem>) -> Unit,
    onMoveOrCopy: (List<FileItem>, Boolean) -> Unit,
    onPlay: (List<FileItem>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

    var size by remember { mutableStateOf(true) }
    var duration by remember { mutableStateOf(false) }
    var tolText by remember { mutableStateOf("0") }
    var resolution by remember { mutableStateOf(false) }
    var aspect by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(false) }
    var extension by remember { mutableStateOf(false) }
    var checksum by remember { mutableStateOf(false) }
    var recursive by remember { mutableStateOf(false) }

    // Suche läuft als Hintergrundaufgabe (Jobs.submit); die Nummer überlebt Drehen, das Ergebnis liegt im JobRunner.
    var jobId by rememberSaveable { mutableStateOf(NO_JOB) }
    var jobError by remember { mutableStateOf<String?>(null) }
    val allJobs by JobRunner.shared.jobs.collectAsState()
    val jobInfo = allJobs.firstOrNull { it.id == jobId }
    var mode by remember { mutableStateOf(DupMode.EXACT) }
    var sim by remember { mutableStateOf(DupSimilarSettings()) }
    var toleranceText by remember { mutableStateOf(DupSimilarSettings.TOLERANCE_DEFAULT.toString()) }
    var groups by remember { mutableStateOf<List<DupResultGroup>?>(null) }
    var marked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sortKey by remember { mutableStateOf<DupSortKey?>(null) }
    var sortAsc by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<FileItem?>(null) }
    var compare by remember { mutableStateOf<Pair<FileItem, FileItem>?>(null) }

    // Nach Löschen/Verschieben: Gruppen auf noch vorhandene Dateien kürzen
    LaunchedEffect(reloadTick) {
        val g = groups ?: return@LaunchedEffect
        val kept = withContext(Dispatchers.IO) { DupSimilarLogic.prune(g) { File(it).exists() } }
        groups = kept
        val alive = kept.flatMap { it.candidates }.map { it.item.path }.toSet()
        marked = marked.filter { it in alive }.toSet()
    }

    fun criteria() = DupCriteria(
        size = size, duration = duration, durationToleranceSec = tolText.toIntOrNull() ?: 0,
        resolution = resolution, aspect = aspect, name = name, extension = extension, checksum = checksum,
    )

    fun start() {
        jobError = null
        jobId = Jobs.submit(
            context = context,
            kind = JobKind.ANALYSIS,
            title = "Duplikate suchen",
            work = AnalysisJobs.duplicates(entries = entries, recursive = recursive, criteria = criteria()),
        )
    }

    fun startSimilar() {
        jobError = null
        jobId = Jobs.submit(
            context = context,
            kind = JobKind.ANALYSIS,
            title = "Ähnliche suchen: ${mode.label}",
            work = AnalysisJobs.similar(
                entries = entries,
                recursive = recursive,
                mode = mode,
                settings = sim.withToleranceSec(toleranceText.toIntOrNull() ?: 0),
            ),
        )
    }

    // Ergebnis übernehmen, sobald die Aufgabe beendet ist (JobRunner.shared.result)
    LaunchedEffect(jobInfo?.state, jobId) {
        val info = jobInfo ?: return@LaunchedEffect
        if (!info.state.finished) return@LaunchedEffect
        val id = info.id
        when (info.state) {
            JobState.DONE -> {
                val res = JobRunner.shared.result(id)?.payload as? DuplicateJobResult
                if (res != null) {
                    groups = res.groups
                    marked = emptySet()
                }
            }
            JobState.FAILED -> jobError = info.message
            else -> Unit // abgebrochen: zurück zu den Einstellungen
        }
        jobId = NO_JOB
        JobRunner.shared.dismiss(id)
    }

    fun cancelJob() {
        if (jobId != NO_JOB) Jobs.cancel(jobId)
    }

    Dialog(onDismissRequest = { cancelJob(); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Duplikate / Ähnliche finden", style = MaterialTheme.typography.titleLarge)
                val g = groups
                val running = jobInfo
                if (running != null) {
                    Text(JobText.body(running), style = MaterialTheme.typography.bodyMedium)
                    val pct = JobText.percent(running)
                    val pr = running.progress
                    if (pct != null && pr != null) {
                        LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                        if (pr.totalItems > 0) {
                            Text(DupSimilarLogic.progressText(pr.doneItems, pr.totalItems), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = { cancelJob() }) { Text("Abbrechen") }
                } else if (g == null) {
                    jobError?.let { Text("Suche fehlgeschlagen: $it", style = MaterialTheme.typography.bodyMedium) }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DupMode.values().forEach { m ->
                            FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
                        }
                    }
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                      if (mode != DupMode.EXACT) {
                        SimilarSettingsPanel(mode, sim, { sim = it }, toleranceText) { toleranceText = it }
                      } else {
                        Text(
                            "Dateien mit allen angekreuzten Kriterien zugleich landen in einer Gruppe.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        CheckRow("Größe gleich", size) { size = it }
                        CheckRow("Dauer gleich", duration) { duration = it }
                        if (duration) {
                            OutlinedTextField(
                                value = tolText,
                                onValueChange = { tolText = it.filter(Char::isDigit).take(5) },
                                singleLine = true,
                                label = { Text("Toleranz in Sekunden") },
                            )
                        }
                        CheckRow("Auflösung gleich", resolution) { resolution = it }
                        CheckRow("Seitenverhältnis gleich", aspect) { aspect = it }
                        CheckRow("Name ähnlich (ohne Endung, ohne „ (1)“/„_copy“, Groß-/Kleinschreibung egal)", name) { name = it }
                        CheckRow("Gleiche Endung", extension) { extension = it }
                        CheckRow("Prüfsumme gleich (SHA-256, langsam, nur bei gleicher Größe)", checksum) { checksum = it }
                      }
                        HorizontalDivider()
                        CheckRow("Unterordner einbeziehen", recursive) { recursive = it }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { if (mode == DupMode.EXACT) start() else startSimilar() },
                            enabled = mode != DupMode.EXACT || criteria().any,
                        ) { Text(if (mode == DupMode.EXACT) "Suchen" else "Start") }
                        OutlinedButton(onClick = onDismiss) { Text("Schließen") }
                    }
                } else {
                    val shown = remember(g, sortKey, sortAsc) { sortKey?.let { DupSort.apply(g, it, sortAsc) } ?: g }
                    val byPath = remember(g) { g.flatMap { it.candidates }.associate { it.item.path to it.item } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { groups = null; marked = emptySet() }) {
                            Text(if (mode == DupMode.EXACT) "Kriterien ändern" else "Einstellungen ändern")
                        }
                        OutlinedButton(onClick = onDismiss) { Text("Schließen") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            OutlinedButton(onClick = { sortMenu = true }) { Text("Sortieren: ${sortKey?.label ?: "Standard"}") }
                            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                DropdownMenuItem(text = { Text("Standard") }, onClick = { sortKey = null; sortMenu = false })
                                DupSort.keysFor(mode).forEach { k ->
                                    DropdownMenuItem(text = { Text(k.label) }, onClick = { sortKey = k; sortMenu = false })
                                }
                            }
                        }
                        OutlinedButton(onClick = { sortAsc = !sortAsc }, enabled = sortKey != null) {
                            Text(if (sortAsc) "Aufsteigend" else "Absteigend")
                        }
                    }
                    Text(
                        if (g.isEmpty()) "Keine Gruppen gefunden." else "${g.size} Gruppen, ${g.sumOf { it.candidates.size }} Dateien",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LazyColumn(Modifier.weight(1f)) {
                        items(shown.size) { gi ->
                            val rg = shown[gi]
                            val grp = rg.candidates
                            val media = grp.map { it.item }.filter {
                                OpenType.classify(null, it.name).let { k -> k == OpenType.Kind.VIDEO || k == OpenType.Kind.AUDIO }
                            }
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(DupSimilarLogic.groupTitle(gi, rg), style = MaterialTheme.typography.titleSmall)
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { marked = marked - grp.map { it.item.path }.toSet() + DuplicateFinderLogic.markKeepOldest(grp) }) {
                                        Text("Älteste behalten")
                                    }
                                    OutlinedButton(onClick = { marked = marked - grp.map { it.item.path }.toSet() + DuplicateFinderLogic.markKeepNewest(grp) }) {
                                        Text("Neueste behalten")
                                    }
                                    OutlinedButton(onClick = { marked = marked - grp.map { it.item.path }.toSet() + DuplicateFinderLogic.markKeepLargest(grp) }) {
                                        Text("Größte behalten")
                                    }
                                    if (media.isNotEmpty()) {
                                        OutlinedButton(onClick = { onPlay(media) }) { Text("Als Wiedergabeliste abspielen") }
                                    }
                                }
                                grp.forEach { c ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = c.item.path in marked,
                                            onCheckedChange = { on -> marked = if (on) marked + c.item.path else marked - c.item.path },
                                        )
                                        DupThumb(c.item, 64.dp, Modifier.clickable { previewItem = c.item })
                                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                            Text(c.item.name, style = MaterialTheme.typography.bodyLarge)
                                            Text(
                                                c.item.path.substringBeforeLast('/').ifEmpty { "/" },
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            Text(
                                                listOfNotNull(
                                                    Formatter.formatShortFileSize(context, c.item.size),
                                                    (c.durationMs ?: FileMeta.durationMsCached(c.item.path))?.let { FmLogic.formatDuration(it) },
                                                    if (c.width != null && c.height != null) "${c.width}×${c.height}" else null,
                                                ).joinToString("  "),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            DupSimilarLogic.offsetText(rg.offsetsSec, c.item.path)?.let {
                                                Text(it, style = MaterialTheme.typography.bodySmall)
                                            }
                                            if (DupPreviewLoader.isAudio(c.item.name)) {
                                                val at by dupAudioText(c.item.path)
                                                at?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                            }
                                        }
                                        TextButton(onClick = { onShow(c.item) }) { Text("Zeigen im Ordner") }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                    val chosen = marked.mapNotNull { byPath[it] }
                    Text("${chosen.size} markiert", style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onDelete(chosen) }, enabled = chosen.isNotEmpty()) { Text("Löschen") }
                        OutlinedButton(onClick = { onMoveOrCopy(chosen, true) }, enabled = chosen.isNotEmpty()) { Text("Verschieben nach…") }
                        OutlinedButton(onClick = { onMoveOrCopy(chosen, false) }, enabled = chosen.isNotEmpty()) { Text("Kopieren nach…") }
                        OutlinedButton(onClick = { marked = emptySet() }, enabled = chosen.isNotEmpty()) { Text("Markierung aufheben") }
                        val pair = DupSimilarLogic.comparePair(marked, g)
                        OutlinedButton(onClick = { compare = pair }, enabled = pair != null) { Text("Vergleichen (2 markierte)") }
                    }
                }
            }
        }
    }
    previewItem?.let { DupPreviewDialog(it) { previewItem = null } }
    compare?.let { (a, b) -> DupCompareDialog(a, b) { compare = null } }
}

@Composable
private fun SimilarSettingsPanel(
    mode: DupMode,
    s: DupSimilarSettings,
    onChange: (DupSimilarSettings) -> Unit,
    toleranceText: String,
    onTolerance: (String) -> Unit,
) {
    when (mode) {
        DupMode.PHOTOS -> {
            Text("Ähnlichkeit: ${s.photoPercent} %", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = s.photoPercent.toFloat(),
                onValueChange = { onChange(s.withPhotoPercent(it.toInt())) },
                valueRange = DupSimilarSettings.PHOTO_MIN.toFloat()..100f,
                steps = 100 - DupSimilarSettings.PHOTO_MIN - 1,
            )
        }
        DupMode.VIDEOS -> {
            Text("Bildermodus", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DupFrameMode.values().forEach { fm ->
                    FilterChip(selected = s.frameMode == fm, onClick = { onChange(s.copy(frameMode = fm)) }, label = { Text(fm.label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = s.subclip, onCheckedChange = { onChange(s.copy(subclip = it)) })
                Text(
                    "Auch Ausschnitte finden (kürzeres Video ist Teil eines längeren)",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Text("Ähnlichkeit: ${s.videoPercent} %", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = s.videoPercent.toFloat(),
                onValueChange = { onChange(s.withVideoPercent(it.toInt())) },
                valueRange = DupSimilarSettings.VIDEO_MIN.toFloat()..100f,
                steps = 100 - DupSimilarSettings.VIDEO_MIN - 1,
            )
        }
        DupMode.MUSIC -> OutlinedTextField(
            value = toleranceText,
            onValueChange = { onTolerance(it.filter(Char::isDigit).take(5)) },
            singleLine = true,
            label = { Text("Toleranz Dauer in Sekunden") },
        )
        DupMode.EXACT -> Unit
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val NO_JOB = -1L
