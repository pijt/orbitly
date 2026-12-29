package app.orbitly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.io.File

/** Konfliktdialog: Überspringen / Ersetzen / beide behalten (nummerieren), optional "für alle". Jede Wahl nennt ihre Folge. */
@Composable
fun ConflictDialog(
    conflict: FileConflict,
    onChoice: (ConflictChoice, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var all by remember(conflict) { mutableStateOf(false) }
    // Ersetzt wird, was am Ziel liegt: auch ein Ordner, der so heißt wie die neue Datei
    val folder = remember(conflict) { conflict.isDir || File(conflict.target).isDirectory }
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (folder) "Ordner schon vorhanden" else "Datei schon vorhanden") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("„${File(conflict.target).name}“ gibt es im Zielordner schon. Was soll passieren?")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = all, role = Role.Checkbox, onValueChange = { all = it })
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = all, onCheckedChange = null)
                    Text("Bei allen weiteren genauso", modifier = Modifier.padding(start = 12.dp))
                }
                FopChoice("Beide behalten", "Der neue Eintrag bekommt eine Nummer im Namen.") { onChoice(ConflictChoice.RENAME, all) }
                FopChoice("Überspringen", "Der vorhandene Eintrag bleibt, der neue wird ausgelassen.") { onChoice(ConflictChoice.SKIP, all) }
                FopChoice(
                    label = "Ersetzen",
                    explanation = when {
                        all -> "Alle gleichnamigen Dateien und Ordner im Ziel werden endgültig gelöscht."
                        folder -> "Der vorhandene Ordner wird mit seinem ganzen Inhalt endgültig gelöscht."
                        else -> "Die vorhandene Datei wird endgültig gelöscht."
                    },
                    danger = true,
                ) { onChoice(ConflictChoice.REPLACE, all) }
            }
        },
        // Die Möglichkeiten stehen untereinander: nebeneinander wurden sie auf schmalen Displays abgeschnitten.
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } },
    )
}

/** Eine Wahlmöglichkeit mit Erklärung darunter. */
@Composable
private fun FopChoice(label: String, explanation: String, danger: Boolean = false, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = if (danger) 12.dp else 0.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = fopActionColor(danger)),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(label)
            Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Schriftfarbe für Knöpfe: endgültige Aktionen in der Fehlerfarbe (die Beschriftung nennt es zusätzlich). */
@Composable
private fun fopActionColor(danger: Boolean): Color =
    if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary

/** Fortschrittsdialog mit Abbrechen-Knopf. Nach dem Tippen auf Abbrechen steht da, dass der Abbruch läuft. */
@Composable
fun OpProgressDialog(title: String, progress: OpProgress?, onCancel: () -> Unit) {
    var cancelling by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cancelling) Text("Wird abgebrochen …")
                if (progress != null) {
                    Text(progress.current, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                    if (progress.totalItems > 0) Text("${progress.doneItems} von ${progress.totalItems} fertig")
                    if (progress.detailLabel.isNotEmpty()) Text(progress.detailLabel)
                } else {
                    if (!cancelling) Text("Wird vorbereitet …")
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !cancelling, onClick = { cancelling = true; onCancel() }) { Text("Abbrechen") }
        },
    )
}

/**
 * Nicht-modale Fortschrittsleiste (blockiert die Bedienung nicht), z. B. am unteren Rand des Dateimanagers.
 * Zeigt nichts, solange keine Operation läuft. Standard: Zustand aus [FileOpTracker]; [onCancel] meist [FileOpTracker.cancel].
 */
@Composable
fun OpProgressBar(
    onCancel: () -> Unit = { FileOpTracker.cancel() },
    modifier: Modifier = Modifier,
    running: Boolean = FileOpTracker.running,
    title: String = FileOpTracker.title,
    progress: OpProgress? = FileOpTracker.progress,
) {
    if (!running) return
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    listOfNotNull(title.ifEmpty { null }, progress?.current?.ifEmpty { null }).joinToString(": "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (progress != null) LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                val detail = progress?.detailLabel.orEmpty()
                if (detail.isNotEmpty()) Text(detail)
            }
            TextButton(onClick = onCancel) { Text("Abbrechen") }
        }
    }
}

/** Einfügen-Leiste: zeigt "n Elemente" mit Einfügen/Abbrechen. Nur anzeigen, wenn die Zwischenablage nicht leer ist. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PasteBar(onPaste: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    if (FileClipboard.isEmpty()) return
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        // Bricht um, wenn Text und Knöpfe nicht nebeneinander passen (große Schrift, schmales Display)
        FlowRow(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
                FileClipboard.barLabel(),
                modifier = Modifier.padding(horizontal = 12.dp).align(Alignment.CenterVertically),
            )
            Row {
                TextButton(onClick = onCancel, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Abbrechen") }
                TextButton(onClick = onPaste, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Einfügen") }
            }
        }
    }
}

/**
 * Eingabedialog für Neu anlegen / Umbenennen. Ungültige Namen werden direkt am Feld erklärt.
 * [fileName] = Regeln für Dateinamen prüfen (Lesezeichen dürfen frei heißen).
 * [renaming] = vorhandene Datei: Name ohne Endung ist vorausgewählt, eine geänderte Endung wird gemeldet.
 */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    onOk: (String) -> Unit,
    onCancel: () -> Unit,
    fileName: Boolean = !title.startsWith("Lesezeichen"),
    renaming: Boolean = title == "Umbenennen",
) {
    var value by remember {
        mutableStateOf(TextFieldValue(initial, TextRange(0, if (fileName) FopNames.stemEnd(initial) else initial.length)))
    }
    var touched by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val text = value.text
    val problem = if (fileName) FopNames.problem(text) else if (text.isBlank()) "Bitte einen Namen eingeben." else null
    val hint = if (fileName) FopNames.hint(initial, text, renaming) else null
    fun submit() {
        if (problem != null) return
        if (renaming && text.trim() == initial) onCancel() else onOk(text)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = value,
                    onValueChange = {
                        if (it.text != value.text) touched = true
                        value = it
                    },
                    singleLine = true,
                    label = { Text("Name") },
                    isError = touched && problem != null,
                    supportingText = {
                        val note = if (touched) problem ?: hint else null
                        if (note != null) Text(note)
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        },
        confirmButton = { TextButton(enabled = problem == null, onClick = { submit() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } },
    )
}

/**
 * Papierkorb-Ansicht: Liste mit Auswahl, Wiederherstellen, Endgültig löschen, Leeren (mit Rückfrage).
 * [entries] kommt aus [FileOps.listTrash] (nicht im Hauptthread berechnen).
 */
@Composable
fun TrashDialog(
    entries: List<TrashEntry>,
    onRestore: (List<TrashEntry>) -> Unit,
    onPurge: (List<TrashEntry>) -> Unit,
    onEmpty: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf<List<TrashEntry>?>(null) }
    val chosen = entries.filter { it.trashPath in selected }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entries.isEmpty()) "Papierkorb" else "Papierkorb (${entries.size})") },
        text = {
            if (entries.isEmpty()) {
                Text("Der Papierkorb ist leer. Gelöschte Dateien erscheinen hier, wenn beim Löschen „Papierkorb“ gewählt wird.")
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(entries, key = { it.trashPath }) { e ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = e.trashPath in selected,
                                    role = Role.Checkbox,
                                    onValueChange = { on -> selected = if (on) selected + e.trashPath else selected - e.trashPath },
                                )
                                .heightIn(min = 48.dp)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = e.trashPath in selected, onCheckedChange = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(e.name + if (e.isDir) " (Ordner)" else "", maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    e.originalPath?.let { "Aus: ${File(it).parent.orEmpty()}" } ?: "Ursprungsort unbekannt",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        // Ohne Row: so bricht der Dialog die Knöpfe auf schmalen Displays um, statt sie abzuschneiden.
        confirmButton = {
            if (entries.isNotEmpty()) {
                TextButton(enabled = chosen.isNotEmpty(), onClick = { onRestore(chosen) }) { Text("Wiederherstellen") }
                TextButton(
                    enabled = chosen.isNotEmpty(),
                    onClick = { confirmPurge = chosen },
                    colors = ButtonDefaults.textButtonColors(contentColor = fopActionColor(true)),
                ) { Text("Endgültig löschen") }
                TextButton(
                    onClick = { confirmEmpty = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = fopActionColor(true)),
                ) { Text("Papierkorb leeren") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
    confirmPurge?.let { list ->
        FopConfirmDelete(
            title = "Endgültig löschen?",
            message = (if (list.size == 1) "„${list[0].name}“ wird" else "${list.size} Einträge werden") +
                " endgültig gelöscht. Das lässt sich nicht rückgängig machen.",
            action = "Endgültig löschen",
            onConfirm = { confirmPurge = null; onPurge(list) },
            onCancel = { confirmPurge = null },
        )
    }
    if (confirmEmpty) {
        FopConfirmDelete(
            title = "Papierkorb leeren?",
            message = (if (entries.size == 1) "„${entries[0].name}“ wird" else "Alle ${entries.size} Einträge werden") +
                " endgültig gelöscht. Das lässt sich nicht rückgängig machen.",
            action = "Papierkorb leeren",
            onConfirm = { confirmEmpty = false; onEmpty() },
            onCancel = { confirmEmpty = false },
        )
    }
}

/** Rückfrage vor endgültigem Löschen; [message] nennt, was betroffen ist. */
@Composable
private fun FopConfirmDelete(title: String, message: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(message, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = fopActionColor(true)),
            ) { Text(action) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } },
    )
}

/**
 * Liste der Hintergrundaufgaben aus [JobRunner.shared] (Dateioperationen, Downloads, Suchen, Medien):
 * je Aufgabe Titel, Fortschritt, Text und Abbrechen bzw. Schließen. Zeigt nichts, solange die Liste leer ist.
 * [kinds] schränkt auf bestimmte Arten ein (Standard: alle). Laufende stehen oben, darunter die zuletzt beendeten;
 * bei vielen Aufgaben scrollt die Leiste, statt die Dateiliste zu verdrängen.
 */
@Composable
fun JobListBar(
    modifier: Modifier = Modifier,
    kinds: Set<JobKind> = JobKind.values().toSet(),
    runner: JobRunner = JobRunner.shared,
) {
    val all by runner.jobs.collectAsState()
    val (finished, active) = all.filter { it.kind in kinds && (PrivateMode.active || !runner.isDiscreet(it.id)) }.partition { it.state.finished }
    val list = active + finished.asReversed()
    var showErrors by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    if (list.isEmpty()) return
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            list.forEach { j ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            JobText.title(j) + if (j.state == JobState.FAILED) " – fehlgeschlagen" else "",
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!j.state.finished) {
                            val pct = JobText.percent(j)
                            if (pct == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                        }
                        Text(JobText.body(j), maxLines = if (j.state.finished) 4 else 2, overflow = TextOverflow.Ellipsis)
                        val errors = if (j.state.finished) runner.result(j.id)?.errors.orEmpty() else emptyList()
                        if (errors.size > 1) {
                            TextButton(onClick = { showErrors = JobText.title(j) to errors }) { Text("Alle ${errors.size} Fehler zeigen") }
                        }
                    }
                    if (j.state.finished) TextButton(onClick = { runner.dismiss(j.id) }) { Text("Schließen") }
                    else TextButton(onClick = { runner.cancel(j.id) }) { Text("Abbrechen") }
                }
            }
        }
    }
    showErrors?.let { (title, errors) ->
        AlertDialog(
            onDismissRequest = { showErrors = null },
            title = { Text("$title: ${errors.size} Fehler") },
            text = {
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(errors) { Text(it, modifier = Modifier.padding(vertical = 4.dp)) }
                }
            },
            confirmButton = { TextButton(onClick = { showErrors = null }) { Text("Schließen") } },
        )
    }
}
