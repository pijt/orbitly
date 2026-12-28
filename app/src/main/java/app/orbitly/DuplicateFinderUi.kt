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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Duplikate/Ähnliche finden (halb manuell): Kriterien ankreuzen, suchen, Dateien selbst markieren, dann Aktion.
 * Es wird nie automatisch gelöscht, und Löschen ist gesperrt, solange in einer Gruppe keine Datei übrig bliebe ([DupSafety]); Löschen/Verschieben/Kopieren laufen über die Funktionen des Dateimanagers.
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
    val scope = rememberCoroutineScope()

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
    var deleteNote by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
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

    /** Löschen erst, wenn feststeht, dass in jeder betroffenen Gruppe wirklich noch eine unmarkierte Datei liegt. */
    fun requestDelete(shown: List<DupResultGroup>, chosen: List<FileItem>) {
        if (checking) return
        checking = true
        val markedNow = marked
        scope.launch {
            val blocked = withContext(Dispatchers.IO) {
                DupSafety.withoutSurvivor(shown, markedNow) { path -> File(path).let { it.isFile && !isSymlink(it) } }
            }
            checking = false
            deleteNote = DupSafety.blockedText(blocked)
            if (blocked.isEmpty()) onDelete(chosen)
        }
    }

    fun cancelJob() {
        if (jobId != NO_JOB) Jobs.cancel(jobId)
    }

    Dialog(onDismissRequest = { cancelJob(); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Duplikate / Ähnliche finden",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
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
                    jobError?.let {
                        Text("Suche fehlgeschlagen. $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }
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
                            "In eine Gruppe kommen Dateien, auf die alles Angekreuzte zutrifft.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        CheckRow("Größe gleich", size) { size = it }
                        CheckRow("Dauer gleich", duration) { duration = it }
                        if (duration) {
                            OutlinedTextField(
                                value = tolText,
                                onValueChange = { tolText = it.filter(Char::isDigit).take(5) },
                                singleLine = true,
                                label = { Text("Erlaubter Unterschied in Sekunden") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                        CheckRow("Auflösung gleich", resolution) { resolution = it }
                        CheckRow("Seitenverhältnis gleich", aspect) { aspect = it }
                        CheckRow("Name ähnlich (Endung, „(1)“, „_copy“ und Groß/klein egal)", name) { name = it }
                        CheckRow("Gleiche Endung", extension) { extension = it }
                        CheckRow("Inhalt genau gleich (sicherste Prüfung, dauert länger)", checksum) { checksum = it }
                      }
                        HorizontalDivider()
                        CheckRow("Unterordner einbeziehen", recursive) { recursive = it }
                    }
                    if (mode == DupMode.EXACT && !criteria().any) {
                        Text("Bitte mindestens ein Merkmal ankreuzen.", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { if (mode == DupMode.EXACT) start() else startSimilar() },
                            enabled = mode != DupMode.EXACT || criteria().any,
                        ) { Text("Suchen") }
                        OutlinedButton(onClick = onDismiss) { Text("Schließen") }
                    }
                } else {
                    val shown = remember(g, sortKey, sortAsc) { sortKey?.let { DupSort.apply(g, it, sortAsc) } ?: g }
                    // Der Hinweis gilt nur für den Stand, bei dem Löschen getippt wurde
                    LaunchedEffect(shown, marked) { deleteNote = null }
                    val byPath = remember(g) { g.flatMap { it.candidates }.associate { it.item.path to it.item } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { groups = null; marked = emptySet() }) {
                            Text("Suche ändern")
                        }
                        OutlinedButton(onClick = onDismiss) { Text("Schließen") }
                    }
                    if (g.isNotEmpty()) Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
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
                        if (g.isEmpty()) "Keine doppelten Dateien gefunden. Über „Suche ändern“ lassen sich andere Merkmale oder Unterordner wählen."
                        else DupSafety.countText(g.size, g.sumOf { it.candidates.size }),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (g.isNotEmpty()) DupSafety.certaintyText(mode, checksum)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    val full = remember(shown, marked) { DupSafety.fullyMarked(shown, marked) }
                    LazyColumn(Modifier.weight(1f)) {
                        items(shown.size) { gi ->
                            val rg = shown[gi]
                            val grp = rg.candidates
                            val media = grp.map { it.item }.filter {
                                OpenType.classify(null, it.name).let { k -> k == OpenType.Kind.VIDEO || k == OpenType.Kind.AUDIO }
                            }
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(
                                    DupSimilarLogic.groupTitle(gi, rg),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.semantics { heading() },
                                )
                                if (gi in full) {
                                    Text(
                                        "Alle Dateien dieser Gruppe sind markiert. Zum Löschen muss mindestens eine bleiben.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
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
                                            modifier = Modifier.semantics { contentDescription = "${c.item.name} markieren" },
                                        )
                                        DupThumb(c.item, 64.dp, Modifier.clickable(onClickLabel = "Vorschau öffnen", role = Role.Button) { previewItem = c.item })
                                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                            Text(c.item.name, style = MaterialTheme.typography.bodyLarge)
                                            DupSafety.stateText(rg, marked, c.item.path)?.let {
                                                Text(
                                                    it,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (c.item.path in marked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                                )
                                            }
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
                                            TextButton(onClick = { onShow(c.item) }) { Text("Im Ordner zeigen") }
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                    val chosen = marked.mapNotNull { byPath[it] }
                    val note = DupSafety.blockedText(full) ?: deleteNote
                    if (note != null) {
                        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (g.isNotEmpty()) {
                        Text(
                            if (chosen.isEmpty()) "Nichts markiert. Zum Löschen Dateien ankreuzen oder in einer Gruppe „… behalten“ wählen."
                            else "${chosen.size} markiert (${Formatter.formatShortFileSize(context, chosen.sumOf { it.size })})",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (g.isNotEmpty()) Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { requestDelete(shown, chosen) },
                            enabled = chosen.isNotEmpty() && full.isEmpty() && !checking,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.padding(end = 12.dp),
                        ) { Text("Löschen") }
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
            Text("Verglichene Bilder", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DupFrameMode.values().forEach { fm ->
                    FilterChip(selected = s.frameMode == fm, onClick = { onChange(s.copy(frameMode = fm)) }, label = { Text(fm.label) })
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = s.subclip, role = Role.Switch, onValueChange = { onChange(s.copy(subclip = it)) })
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(checked = s.subclip, onCheckedChange = null)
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
            label = { Text("Erlaubter Unterschied der Dauer in Sekunden") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        DupMode.EXACT -> Unit
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

private const val NO_JOB = -1L
