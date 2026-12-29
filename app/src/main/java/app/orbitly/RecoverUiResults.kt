package app.orbitly

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Laufende oder beendete Suche mit Funden; während und nach dem Speichern der Stand dazu. */
@Composable
internal fun RecSearchPage(session: RecSession, onLeave: () -> Unit) {
    val saving by session.saving.collectAsState()
    when (val s = saving) {
        null -> RecResultsPage(session)
        is RecSaveState.Running -> {
            BackHandler(onBack = onLeave)
            RecSavingPage(session, s)
        }
        is RecSaveState.Finished -> {
            BackHandler { session.saving.value = null }
            RecReportPage(s.report, onBack = { session.saving.value = null })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecResultsPage(session: RecSession) {
    val state by session.search.collectAsState()
    val selected by session.selected.collectAsState()
    var kindNames by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var qualityNames by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var saveOpen by rememberSaveable { mutableStateOf(false) }
    var closeOpen by rememberSaveable { mutableStateOf(false) }
    val filter = remember(kindNames, qualityNames) {
        RecFilter(
            RecKind.entries.filter { it.name in kindNames }.toSet(),
            RecQuality.entries.filter { it.name in qualityNames }.toSet(),
        )
    }
    // Bei sehr langen Listen nicht im Hauptthread filtern.
    val shown by produceState(emptyList<RecEntry>(), state.items, filter) {
        value = withContext(Dispatchers.Default) { filter.apply(state.items) }
    }
    val allSelected by produceState(false, shown, selected) {
        value = withContext(Dispatchers.Default) { shown.isNotEmpty() && shown.all { it.key in selected } }
    }
    val running = !state.phase.finished

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
            item(key = "kopf") {
                RecTitle(session.title)
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecHeading("${RecTexts.phaseTitle(state)}: ${RecControl.foundText(state.items.size)}")
                    if (running) {
                        val p = state.percent
                        if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(RecTexts.progressLine(state))
                    }
                    RecTexts.phaseHelp(state)?.let { Text(it) }
                    state.notice?.let { Text(it) }
                    if (state.unreadableBytes > 0) {
                        Text("Nicht lesbar und übersprungen: ${ProgressFormat.bytes(state.unreadableBytes)}")
                    }
                    if (running) {
                        OutlinedButton(onClick = { Jobs.cancel(session.searchJob) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Suche abbrechen")
                        }
                    } else {
                        TextButton(
                            onClick = { if (state.items.isEmpty()) RecControl.showStart() else closeOpen = true },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Suche schließen") }
                    }
                }
            }
            if (state.items.isNotEmpty()) item(key = "filter") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecKind.entries.forEach { k ->
                            RecChip(k.label, k.name in kindNames) {
                                kindNames = if (k.name in kindNames) kindNames - k.name else kindNames + k.name
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecQuality.entries.forEach { q ->
                            RecChip(q.label, q.name in qualityNames) {
                                qualityNames = if (q.name in qualityNames) qualityNames - q.name else qualityNames + q.name
                            }
                        }
                    }
                    if (shown.isEmpty()) Text("Kein Fund passt zu dieser Filterauswahl.")
                    else TextButton(onClick = { session.toggleAll(shown) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (allSelected) "Alle ${shown.size} angezeigten abwählen" else "Alle ${shown.size} angezeigten auswählen")
                    }
                }
            }
            items(shown, key = { it.key }) { entry ->
                RecRow(session, entry, entry.key in selected)
                HorizontalDivider()
            }
        }
        if (selected.isNotEmpty()) {
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (running) Text("Speichern geht, sobald die Suche beendet oder abgebrochen ist.", style = MaterialTheme.typography.bodySmall)
                Button(
                    enabled = !running && state.phase != RecPhase.LOST,
                    onClick = { saveOpen = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Speichern (${selected.size})") }
            }
        }
    }
    if (saveOpen) RecSaveDialog(session, onDismiss = { saveOpen = false })
    if (closeOpen) {
        AlertDialog(
            onDismissRequest = { closeOpen = false },
            title = { Text("Suche schließen?") },
            text = {
                Text("Die Liste mit ${RecControl.foundText(state.items.size)} geht verloren. Bereits gespeicherte Dateien bleiben erhalten.")
            },
            confirmButton = { TextButton(onClick = { closeOpen = false; RecControl.showStart() }) { Text("Schließen") } },
            dismissButton = { TextButton(onClick = { closeOpen = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun RecChip(label: String, on: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = on,
        onClick = onClick,
        label = { Text((if (on) "✓ " else "") + label) },
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

@Composable
private fun RecRow(session: RecSession, entry: RecEntry, checked: Boolean) {
    val name = remember(entry) { RecNames.of(entry) }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { session.toggle(entry.key) })
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RecThumb(session, entry)
        Column(Modifier.weight(1f)) {
            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(RecTexts.details(entry.found), style = MaterialTheme.typography.bodySmall)
            Text(entry.found.quality.label, style = MaterialTheme.typography.bodySmall)
            entry.found.note?.let { Text(it.take(300), style = MaterialTheme.typography.bodySmall) }
        }
        Checkbox(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RecSaveDialog(session: RecSession, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var path by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var confirmed by rememberSaveable(path) { mutableStateOf(false) }
    val resumed = recResumeCount()
    val access = remember(resumed) { FileSettings.allFilesAccess() }
    val items = remember { mutableStateOf<List<RecEntry>?>(null) }
    val target by produceState<RecTargetInfo?>(null, path, resumed) {
        value = null
        value = withContext(Dispatchers.IO) {
            val chosen = items.value ?: session.selectedItems().also { items.value = it }
            RecControl.checkTarget(context, session, chosen, path ?: RecControl.defaultTarget())
        }
    }
    val t = target
    val chosen = items.value.orEmpty()

    if (picking) {
        FmFolderPicker(
            source = LocalFiles,
            startPath = DownloadTargetLogic.existingAncestor(t?.path ?: LocalFiles.root, { java.io.File(it).isDirectory }),
            onPick = { path = it; picking = false },
            onDismiss = { picking = false },
        )
        return
    }
    val blocked = when {
        t == null -> null
        t.verdict == RecTargetVerdict.SAME_SOURCE -> RecTexts.SAME_SOURCE
        t.missingBytes > 0 -> RecTexts.noSpace(t)
        else -> null
    }
    val mustConfirm = t?.verdict == RecTargetVerdict.UNKNOWN
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dateien speichern") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t == null) {
                    Text("Ziel wird geprüft …")
                } else {
                    Text("${chosen.size} ${if (chosen.size == 1) "Datei" else "Dateien"}, etwa ${ProgressFormat.bytes(t.neededBytes)}")
                    Text("Ziel: ${DownloadsLogic.friendlyFolder(t.path + "/x")}")
                    Text("Dort frei: ${ProgressFormat.bytes(t.freeBytes)}", style = MaterialTheme.typography.bodySmall)
                }
                blocked?.let { RecMessage(it) }
                if (blocked == null && mustConfirm) {
                    RecMessage(RecTexts.UNKNOWN_TARGET)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = confirmed, role = Role.Checkbox, onValueChange = { confirmed = it }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = confirmed, onCheckedChange = null)
                        Text("Ich bin sicher: Der Ordner liegt nicht auf dem durchsuchten Datenträger.")
                    }
                }
                if (!access) {
                    RecMessage("Zum Speichern braucht Orbitly den „Zugriff auf alle Dateien“.")
                    OutlinedButton(onClick = { FileSettings.openAllFilesAccess(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Zugriff erlauben")
                    }
                }
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Anderer Ordner …") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = t != null && access && blocked == null && chosen.isNotEmpty() && (!mustConfirm || confirmed),
                onClick = {
                    if (t != null) {
                        onDismiss()
                        RecControl.startSave(context, session, chosen, t.path, acceptUnknown = confirmed)
                    }
                },
            ) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun RecSavingPage(session: RecSession, s: RecSaveState.Running) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
    ) {
        RecTitle("Dateien werden gespeichert")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
            Text(
                listOf("${s.doneItems} von ${s.totalItems}", "${s.percent} %", ProgressFormat.eta(s.etaSeconds))
                    .filter { it.isNotEmpty() }.joinToString(" · "),
            )
            Text("Das Speichern läuft weiter, auch wenn du diese Seite verlässt. Bitte den Datenträger angesteckt lassen.")
            OutlinedButton(onClick = { Jobs.cancel(session.saveJob) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Speichern abbrechen")
            }
        }
    }
}

@Composable
private fun RecReportPage(report: RecSaveReport, onBack: () -> Unit) {
    val context = LocalContext.current
    // Ein privater Zielordner darf nach dem Verlassen des Privat-Modus hier nicht mehr stehen.
    val folder = RecPrivacy.folderToName(report.folder, HideRules::isHiddenPath)
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
            item {
                RecTitle(if (report.abortReason == null) "Speichern beendet" else "Speichern vorzeitig beendet")
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report.abortReason?.let { RecMessage(it) }
                    Text("Gerettet: ${report.saved}")
                    Text("Unvollständig oder beschädigt: ${report.incomplete.size}")
                    Text("Fehlgeschlagen: ${report.failed.size}")
                    if (report.notTried > 0) Text("Nicht mehr versucht: ${report.notTried}")
                    if (report.saved + report.incomplete.size > 0) {
                        if (folder != null) Text("Gespeichert in: ${DownloadsLogic.friendlyFolder("$folder/x")}")
                        Text(RecTexts.CHECK_FIRST)
                    }
                }
            }
            problems("Unvollständig oder beschädigt", report.incomplete)
            problems("Fehlgeschlagen", report.failed)
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (folder != null && report.saved + report.incomplete.size > 0) {
                Button(onClick = { RecFolder.open(context, folder) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Ordner öffnen")
                }
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Zurück zu den Funden") }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.problems(title: String, list: List<RecSaveProblem>) {
    if (list.isEmpty()) return
    item { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { RecHeading(title) } }
    items(list) { p ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(p.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(p.reason, style = MaterialTheme.typography.bodySmall)
        }
    }
}
