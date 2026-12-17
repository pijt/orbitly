package app.orbitly

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

/** Konfliktdialog: Überspringen / Ersetzen / Umbenennen, optional "für alle". */
@Composable
fun ConflictDialog(
    conflict: FileConflict,
    onChoice: (ConflictChoice, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var all by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Ziel existiert schon") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("„${File(conflict.target).name}“" + (if (conflict.isDir) " (Ordner)" else "") + " gibt es im Zielordner schon. Was soll passieren?")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = all, onCheckedChange = { all = it })
                    Text("Für alle weiteren")
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onChoice(ConflictChoice.SKIP, all) }) { Text("Überspringen") }
                TextButton(onClick = { onChoice(ConflictChoice.RENAME, all) }) { Text("Umbenennen") }
                TextButton(onClick = { onChoice(ConflictChoice.REPLACE, all) }) { Text("Ersetzen") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } },
    )
}

/** Fortschrittsdialog mit Abbrechen-Knopf. */
@Composable
fun OpProgressDialog(title: String, progress: OpProgress?, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (progress != null) {
                    Text(progress.current, maxLines = 1)
                    LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${progress.doneItems} / ${progress.totalItems}")
                    if (progress.detailLabel.isNotEmpty()) Text(progress.detailLabel)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } },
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
@Composable
fun PasteBar(onPaste: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    if (FileClipboard.isEmpty()) return
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(FileClipboard.barLabel(), modifier = Modifier.padding(start = 12.dp))
            Row {
                TextButton(onClick = onCancel, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Abbrechen") }
                TextButton(onClick = onPaste, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Einfügen") }
            }
        }
    }
}

/** Eingabedialog für Neu anlegen / Umbenennen. */
@Composable
fun NameDialog(title: String, initial: String, onOk: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onOk(text) }),
            )
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text) }) { Text("OK") } },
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
    val chosen = entries.filter { it.trashPath in selected }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Papierkorb") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (entries.isEmpty()) Text("Der Papierkorb ist leer.")
                entries.forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (e.trashPath in selected) selected - e.trashPath else selected + e.trashPath
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = e.trashPath in selected,
                            onCheckedChange = { on -> selected = if (on) selected + e.trashPath else selected - e.trashPath },
                        )
                        Column {
                            Text(e.name + if (e.isDir) " (Ordner)" else "", maxLines = 1)
                            Text(e.originalPath ?: "Ursprungsort unbekannt", maxLines = 1)
                        }
                    }
                }
                if (confirmEmpty) Text("Papierkorb endgültig leeren? Das lässt sich nicht rückgängig machen.")
            }
        },
        confirmButton = {
            Row {
                if (confirmEmpty) {
                    TextButton(onClick = { confirmEmpty = false; onEmpty() }) { Text("Ja, leeren") }
                    TextButton(onClick = { confirmEmpty = false }) { Text("Nein") }
                } else {
                    TextButton(enabled = chosen.isNotEmpty(), onClick = { onRestore(chosen) }) { Text("Wiederherstellen") }
                    TextButton(enabled = chosen.isNotEmpty(), onClick = { onPurge(chosen) }) { Text("Löschen") }
                    TextButton(enabled = entries.isNotEmpty(), onClick = { confirmEmpty = true }) { Text("Leeren") }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

/**
 * Liste der Hintergrundaufgaben aus [JobRunner.shared] (Dateioperationen, Downloads, Suchen, Medien):
 * je Aufgabe Titel, Fortschritt, Text und Abbrechen bzw. Schließen. Zeigt nichts, solange die Liste leer ist.
 * [kinds] schränkt auf bestimmte Arten ein (Standard: alle).
 */
@Composable
fun JobListBar(
    modifier: Modifier = Modifier,
    kinds: Set<JobKind> = JobKind.values().toSet(),
    runner: JobRunner = JobRunner.shared,
) {
    val all by runner.jobs.collectAsState()
    val list = all.filter { it.kind in kinds }
    if (list.isEmpty()) return
    Surface(tonalElevation = 3.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEach { j ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(JobText.title(j), maxLines = 1)
                        if (!j.state.finished) {
                            val pct = JobText.percent(j)
                            if (pct == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                        }
                        Text(JobText.body(j), maxLines = 2)
                    }
                    if (j.state.finished) TextButton(onClick = { runner.dismiss(j.id) }) { Text("Schließen") }
                    else TextButton(onClick = { runner.cancel(j.id) }) { Text("Abbrechen") }
                }
            }
        }
    }
}
