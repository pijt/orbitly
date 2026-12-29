package app.orbitly

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Eigenschaften (Paket 13): Details und Prüfsummen (MD5, SHA-1, SHA-256). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilePropsDialog(item: FileItem, shizuku: Boolean = false, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var details by remember { mutableStateOf<FileDetails?>(null) }
    var sums by remember { mutableStateOf<Map<HashAlgo, String>?>(null) }
    var summing by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var checksumJob by remember { mutableStateOf(-1L) }
    var checksumText by remember { mutableStateOf<String?>(null) }
    var checksumLabel by remember { mutableStateOf("") }
    val allJobs by JobRunner.shared.jobs.collectAsState()

    LaunchedEffect(item.path) {
        details = withContext(Dispatchers.IO) {
            if (shizuku) FileProps.detailsShell(item.path) ?: FileProps.details(File(item.path))
            else FileProps.details(File(item.path))
        }
    }

    AlertDialog(
        onDismissRequest = { job?.cancel(); if (checksumJob >= 0) Jobs.cancel(checksumJob); onDismiss() },
        title = { Text("Eigenschaften") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val d = details
                if (d == null) {
                    Text("Angaben werden gelesen …")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    PropLine("Name", d.name)
                    PropLine("Pfad", d.path)
                    PropLine("Typ", d.type)
                    PropLine("Größe", FileProps.formatSize(d.size) + if (d.size >= 1024) " (${d.size} Bytes)" else "")
                    if (d.isDir) PropLine("Inhalt", "${d.fileCount} ${if (d.fileCount == 1) "Datei" else "Dateien"}, ${d.dirCount} Ordner")
                    PropLine("Geändert", FileProps.formatDate(d.modified))
                    PropLine("Zugriff", FileProps.accessText(d))
                    d.owner?.let { PropLine("Besitzer", it + (d.group?.let { g -> " / $g" } ?: "")) }
                    if (d.hidden) PropLine("Versteckt", "Ja")
                    d.linkTarget?.let { PropLine("Link auf", it) }
                    if (shizuku) {
                        // Shizuku-Pfade: weiter über die Shell, ohne Hintergrundaufgabe
                        if (!d.isDir) {
                            sums?.forEach { (algo, hex) -> PropLine(algo.label, hex) }
                            if (summing) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                TextButton(onClick = { job?.cancel() }) { Text("Berechnung abbrechen") }
                            } else {
                                TextButton(onClick = {
                                    job = scope.launch {
                                        summing = true
                                        sums = null
                                        try {
                                            sums = withContext(Dispatchers.IO) {
                                                val m = LinkedHashMap<HashAlgo, String>()
                                                for (a in HashAlgo.values()) {
                                                    if (!isActive) return@withContext null
                                                    m[a] = FileProps.checksumShell(a, item.path) ?: "nicht lesbar"
                                                }
                                                m
                                            }
                                        } finally {
                                            summing = false
                                        }
                                    }
                                }) { Text("Prüfsummen berechnen") }
                            }
                        }
                    } else {
                        // Lokal: Prüfsumme als Hintergrundaufgabe (Fortschritt, Abbrechen), Ergebnis im sha256sum-Format
                        val running = allJobs.firstOrNull { it.id == checksumJob && !it.state.finished }
                        if (running != null) {
                            Text(JobText.body(running), style = MaterialTheme.typography.bodySmall)
                            val pct = JobText.percent(running)
                            if (pct != null) LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton(onClick = { Jobs.cancel(running.id) }) { Text("Berechnung abbrechen") }
                        } else {
                            Text("Prüfsumme", style = MaterialTheme.typography.labelSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ChecksumAlgorithm.values().forEach { algo ->
                                    TextButton(onClick = {
                                        checksumText = null
                                        checksumLabel = algo.label
                                        checksumJob = Jobs.submit(
                                            context = context,
                                            kind = JobKind.ANALYSIS,
                                            title = "${algo.label}: ${d.name}",
                                            work = AnalysisJobs.checksums(paths = listOf(item.path), algorithm = algo),
                                            onDone = { _, outcome ->
                                                @Suppress("UNCHECKED_CAST")
                                                val list = outcome?.payload as? List<ChecksumEntry>
                                                checksumText = when {
                                                    outcome == null -> null
                                                    list == null -> outcome.message
                                                    else -> Checksums.format(list).ifEmpty { outcome.message }
                                                }
                                            },
                                        )
                                    }) { Text(algo.label) }
                                }
                            }
                        }
                        checksumText?.let { text ->
                            PropLine(checksumLabel, text)
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(text))
                                // Ab Android 13 zeigt das System selbst an, dass kopiert wurde
                                if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Kopiert", Toast.LENGTH_SHORT).show()
                            }) { Text("Prüfsumme kopieren") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { job?.cancel(); if (checksumJob >= 0) Jobs.cancel(checksumJob); onDismiss() }) { Text("Schließen") } },
    )
}

@Composable
private fun PropLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Stapel-Umbenennen (Paket 13) mit Vorschau. [onFinished] erhält den Ergebnistext. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchRenameDialog(
    dir: String,
    items: List<FileItem>,
    otherNames: Collection<String>,
    onFinished: (String) -> Unit,
    onDismiss: () -> Unit,
    onUndo: (List<UndoEntry>) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var pattern by remember { mutableStateOf("{name}") }
    var start by remember { mutableStateOf("1") }
    var step by remember { mutableStateOf("1") }
    var search by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var ignoreCase by remember { mutableStateOf(false) }
    var caseMode by remember { mutableStateOf(CaseMode.KEEP) }

    val rule = RenameRule(
        pattern = pattern,
        counterStart = start.toIntOrNull() ?: 1,
        counterStep = step.toIntOrNull() ?: 1,
        search = search,
        replace = replace,
        useRegex = regex,
        ignoreCase = ignoreCase,
        caseMode = caseMode,
    )
    val previews = remember(rule, items, otherNames) {
        BatchRename.preview(items.map { it.name }, rule, items.map { it.modified }, otherNames)
    }
    // Namen mit Problem zuerst, damit der Grund für den gesperrten Knopf sichtbar ist
    val shownPreviews = previews.sortedBy { !(it.changed && it.problem != null) }
    var busy by remember { mutableStateOf(false) }
    val ok = previews.any { it.changed } && previews.filter { it.changed }.all { it.problem == null }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("${items.size} Einträge umbenennen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    pattern, { pattern = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Neuer Name (Muster)") },
                    supportingText = { Text("{name} = bisheriger Name, {n:3} = Nummer (001), {date} = Datum. Die Endung bleibt gleich.") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        start, { start = it.filter(Char::isDigit) }, singleLine = true,
                        modifier = Modifier.weight(1f), label = { Text("Zähler ab") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    OutlinedTextField(
                        step, { step = it.filter(Char::isDigit) }, singleLine = true,
                        modifier = Modifier.weight(1f), label = { Text("Schritt") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                OutlinedTextField(
                    search, { search = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Suchen") },
                )
                OutlinedTextField(
                    replace, { replace = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ersetzen durch") },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = regex, onClick = { regex = !regex }, label = { Text("Regulärer Ausdruck") })
                    FilterChip(selected = ignoreCase, onClick = { ignoreCase = !ignoreCase }, label = { Text("Groß/klein egal") })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaseMode.entries.forEach { m ->
                        FilterChip(
                            selected = caseMode == m,
                            onClick = { caseMode = m },
                            label = {
                                Text(
                                    when (m) {
                                        CaseMode.KEEP -> "Schreibung beibehalten"
                                        CaseMode.LOWER -> "klein"
                                        CaseMode.UPPER -> "GROSS"
                                        CaseMode.CAPITALIZE -> "Wörter Groß"
                                    },
                                )
                            },
                        )
                    }
                }
                HorizontalDivider()
                Text(
                    BatchRename.summary(previews),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (previews.any { it.changed && it.problem != null }) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                shownPreviews.take(50).forEach { p ->
                    Column {
                        Text(p.oldName + " → " + p.newName, style = MaterialTheme.typography.bodySmall)
                        p.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                    }
                }
                if (previews.size > 50) Text("… und ${previews.size - 50} weitere", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = ok && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { BatchRename.applyWithUndo(File(dir), previews) } }
                        busy = false
                        r.getOrNull()?.let { if (it.isNotEmpty()) onUndo(it) }
                        val count = previews.count { it.changed && it.problem == null }
                        onFinished(
                            r.fold(
                                onSuccess = { "$count umbenannt" },
                                onFailure = { "Nichts umbenannt. ${JobErrorText.describe(it)}" },
                            ),
                        )
                    }
                },
            ) { Text(if (busy) "Läuft …" else "Umbenennen") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Abbrechen") } },
    )
}

private const val SEARCH_MAX_RESULTS = 1000

/** Suche (Paket 15) ab [startPath]: Name (Teilstring oder * ?), Typ. Antippen eines Treffers ruft [onOpen]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileSearchDialog(source: FileSource, startPath: String, onOpen: (FileItem) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pattern by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(SearchType.ALL) }
    val results = remember { mutableStateListOf<FileItem>() }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Inhaltssuche gibt es nur für die lokale Quelle
    val contentAvailable = source === LocalFiles
    var contentMode by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val contentResults = remember { mutableStateListOf<ContentMatch>() }
    var searched by remember { mutableStateOf(false) }
    var stopped by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val inContent = contentMode && contentAvailable
    val canSearch = !inContent || query.isNotBlank()

    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    fun start() {
        if (!canSearch) return
        job?.cancel()
        keyboard?.hide()
        searched = true
        stopped = false
        failure = null
        results.clear()
        contentResults.clear()
        running = true
        job = scope.launch {
            try {
                if (contentMode && contentAvailable) {
                    FileSearch.searchContent(source, startPath, query, SearchFilter(pattern = pattern.trim(), type = type))
                        .take(SEARCH_MAX_RESULTS)
                        .collect { contentResults.add(it) }
                } else {
                    FileSearch.search(source, startPath, SearchFilter(pattern = pattern.trim(), type = type))
                        .take(SEARCH_MAX_RESULTS)
                        .collect { results.add(it) }
                }
                running = false
            } catch (e: CancellationException) {
                throw e // neue Suche oder „Stopp“: den Zustand setzt der Auslöser
            } catch (e: Exception) {
                running = false
                failure = JobErrorText.network(e)
            }
        }
    }

    fun stop() {
        job?.cancel()
        running = false
        stopped = true
    }

    AlertDialog(
        onDismissRequest = { job?.cancel(); onDismiss() },
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("Suchen") },
        text = {
            // Eingaben und Treffer in einer Liste: so bleiben die Treffer auch mit Tastatur oder großer Schrift erreichbar.
            val searchKeys = KeyboardOptions(imeAction = ImeAction.Search)
            val searchAction = KeyboardActions(onSearch = { start() })
            LazyColumn(Modifier.fillMaxWidth()) {
                item(key = "eingabe") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            pattern, { pattern = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Name (auch mit * und ?)") },
                            keyboardOptions = searchKeys, keyboardActions = searchAction,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SearchType.entries.forEach { t ->
                                FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                            }
                        }
                        if (contentAvailable) {
                            FilterChip(
                                selected = contentMode,
                                onClick = {
                                    job?.cancel()
                                    running = false
                                    searched = false
                                    contentMode = !contentMode
                                },
                                label = { Text("In Dateiinhalten suchen") },
                            )
                            if (contentMode) {
                                OutlinedTextField(
                                    query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Gesuchter Text") },
                                    supportingText = { Text("Durchsucht Textdateien bis 2 MB.") },
                                    keyboardOptions = searchKeys, keyboardActions = searchAction,
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = canSearch, onClick = { start() }) { Text("Suchen") }
                            if (running) TextButton(onClick = { stop() }) { Text("Stopp") }
                        }
                        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                        val count = if (inContent) contentResults.size else results.size
                        val problem = failure
                        Text(
                            when {
                                problem != null -> "Suche fehlgeschlagen. $problem"
                                !searched -> "Sucht in diesem Ordner und allen Unterordnern."
                                running -> "Suche läuft … $count Treffer"
                                count >= SEARCH_MAX_RESULTS -> "Die ersten $count Treffer. Bitte genauer suchen, um alle zu sehen."
                                stopped -> "Suche angehalten. $count Treffer"
                                count == 0 -> "Nichts gefunden. Bitte einen kürzeren Namen oder den Typ „Alle“ versuchen."
                                else -> "$count Treffer"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (inContent) {
                    items(contentResults.size) { i ->
                        val m = contentResults[i]
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClickLabel = "Im Ordner zeigen") { job?.cancel(); onOpen(m.item) }
                                .heightIn(min = 48.dp)
                                .padding(vertical = 6.dp),
                        ) {
                            Text(
                                "${m.item.name}, Zeile ${m.lineNumber}", style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Text(m.line, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "Im Ordner zeigen: ${m.folder}", style = MaterialTheme.typography.labelSmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    items(results.size) { i ->
                        val item = results[i]
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClickLabel = if (item.isDir) "Ordner öffnen" else "Im Ordner zeigen") { job?.cancel(); onOpen(item) }
                                .heightIn(min = 48.dp)
                                .padding(vertical = 6.dp),
                        ) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(item.path, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { job?.cancel(); onDismiss() }) { Text("Schließen") } },
    )
}

/** Netzwerkverbindungen (Paket 16): FTP und WebDAV anlegen, öffnen, löschen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetConnectionsDialog(store: NetConnectionStore, onOpen: (NetConnection) -> Unit, onDismiss: () -> Unit) {
    val context: Context = LocalContext.current
    var list by remember { mutableStateOf(store.list()) }
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(NetType.FTP) }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Netzwerk") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (list.isEmpty()) Text("Noch keine Verbindung gespeichert.", style = MaterialTheme.typography.bodySmall)
                list.forEach { c ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton(onClick = { onOpen(c) }, modifier = Modifier.weight(1f)) {
                            Text("${c.name} (${c.type.label}, ${c.host})", maxLines = 1)
                        }
                        TextButton(onClick = {
                            store.delete(c.id)
                            list = store.list()
                        }) { Text("Löschen") }
                    }
                }
                HorizontalDivider()
                Text("Neue Verbindung", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NetType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                    }
                }
                OutlinedTextField(
                    host, { host = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Server") },
                )
                OutlinedTextField(
                    port, { port = it.filter(Char::isDigit) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Port (leer = ${type.defaultPort})") },
                )
                OutlinedTextField(
                    user, { user = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Benutzer (leer = anonym)") },
                )
                OutlinedTextField(
                    password, { password = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Passwort") },
                    visualTransformation = PasswordVisualTransformation(),
                )
                Button(
                    enabled = host.isNotEmpty(),
                    onClick = {
                        val conn = NetConnection(
                            name = name.ifBlank { host },
                            type = type,
                            host = host,
                            port = port.toIntOrNull() ?: type.defaultPort,
                            user = user,
                        )
                        try {
                            store.save(conn, password)
                            list = store.list()
                            name = ""; host = ""; port = ""; user = ""; password = ""
                        } catch (e: Exception) {
                            Toast.makeText(context, "Speichern fehlgeschlagen: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text("Verbindung speichern") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

/** "Zuletzt geöffnet": Tippen öffnet die Datei, "Ordner" springt in ihren Ordner. Gelöschte Dateien erscheinen nicht. */
@Composable
fun FmRecentDialog(onOpenFile: (String) -> Unit, onOpenFolder: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var list by remember { mutableStateOf(FmRecents.existing(FmRecents.load(context)) { File(it).isFile }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Zuletzt geöffnet") },
        text = {
            if (list.isEmpty()) {
                Text("Noch keine Dateien geöffnet.")
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it }) { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { onOpenFile(p) }.padding(vertical = 8.dp)) {
                                Text(File(p).name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(File(p).parent.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(onClick = { onOpenFolder(p) }) { Text("Ordner") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
        dismissButton = if (list.isEmpty()) null else ({
            TextButton(onClick = { FmRecents.clear(context); list = emptyList() }) { Text("Liste leeren") }
        }),
    )
}
