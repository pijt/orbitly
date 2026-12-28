package app.orbitly

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Namenseingabe zum Speichern oder Umbenennen. [error] wird unter dem Feld angezeigt. */
@Composable
fun PlaylistNameDialog(title: String, initial: String, error: String?, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Name") })
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Verwaltung der gespeicherten Listen: laden, umbenennen, löschen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistManagerDialog(
    lists: List<SavedPlaylist>,
    onLoad: (SavedPlaylist) -> Unit,
    onRename: (SavedPlaylist) -> Unit,
    onDelete: (SavedPlaylist) -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf<SavedPlaylist?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gespeicherte Listen") },
        text = {
            if (lists.isEmpty()) Text("Es sind noch keine Listen gespeichert. Mit „Speichern“ legst du die aktuelle Liste hier ab.")
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(lists, key = { it.name }) { l ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(l.name + (if (l.paths.size == 1) " (1 Eintrag)" else " (${l.paths.size} Einträge)"), style = MaterialTheme.typography.bodyLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { onLoad(l) }, modifier = Modifier.semantics { contentDescription = "Laden: ${l.name}" }) { Text("Laden") }
                            TextButton(onClick = { onRename(l) }, modifier = Modifier.semantics { contentDescription = "Umbenennen: ${l.name}" }) { Text("Umbenennen") }
                            TextButton(onClick = { confirmDelete = l }, modifier = Modifier.semantics { contentDescription = "Löschen: ${l.name}" }) { Text("Löschen") }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
    confirmDelete?.let { l ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Liste löschen?") },
            text = { Text("„${l.name}“ wird gelöscht. Die Mediendateien bleiben erhalten.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; onDelete(l) }) { Text("Löschen") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Abbrechen") } },
        )
    }
}
