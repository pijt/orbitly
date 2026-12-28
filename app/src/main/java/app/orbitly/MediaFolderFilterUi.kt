package app.orbitly

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File

/** Lädt die Medien der eigenen Übersicht: MediaStore, bei Bedarf Dateisystem-Scan, dann Einbeziehen/Ausschließen. Nicht im Hauptthread aufrufen. */
fun loadFilteredEntries(ctx: Context, cfg: FolderFilterConfig): List<MediaEntry> {
    var entries = MediaLibrary.query(ctx.contentResolver)
    if (cfg.needsScan) {
        val scanned = StorageRoots.volumes(ctx).flatMap { v ->
            MediaFolderScan.scan(File(v.path), cfg) { f ->
                runCatching { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f).toString() }.getOrNull()
            }
        }
        entries = MediaFolderScan.merge(entries, scanned)
    }
    return MediaFolderFilter.apply(entries, cfg)
}

/** Dialog: Ordner einbeziehen/ausschließen, versteckte zeigen, .nomedia ignorieren. [knownKeys]: Ordner der Bibliothek zur Auswahl. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaFolderFilterDialog(knownKeys: List<String>, onDismiss: () -> Unit, onChanged: (FolderFilterConfig) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { MediaFolderFilterStore(ctx) }
    var cfg by remember { mutableStateOf(store.load()) }
    var input by remember { mutableStateOf("") }
    var pickFor by remember { mutableStateOf<Boolean?>(null) } // true = einbeziehen, false = ausschließen
    var choose by remember { mutableStateOf<Boolean?>(null) }
    val set: (FolderFilterConfig) -> Unit = { cfg = it; store.save(it); onChanged(it) }
    val add: (Boolean, String) -> Unit = { include, key ->
        set(if (include) cfg.copy(includes = MediaFolderFilter.add(cfg.includes, key)) else cfg.copy(excludes = MediaFolderFilter.add(cfg.excludes, key)))
    }

    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val include = pickFor
        if (uri != null && include != null) {
            val key = runCatching { MediaFolderFilter.keyFromDocumentId(DocumentsContract.getTreeDocumentId(uri)) }.getOrNull()
            if (key != null) add(include, key)
        }
        pickFor = null
    }

    @Composable
    fun Section(title: String, include: Boolean, list: List<String>) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp).semantics { heading() })
        if (list.isEmpty()) Text(if (include) "Leer = alle Ordner werden einbezogen." else "Keine Ordner ausgeschlossen.", style = MaterialTheme.typography.bodySmall)
        list.forEach { k ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(k, Modifier.weight(1f))
                TextButton(modifier = Modifier.semantics { contentDescription = "Entfernen: $k" }, onClick = {
                    set(if (include) cfg.copy(includes = MediaFolderFilter.remove(cfg.includes, k)) else cfg.copy(excludes = MediaFolderFilter.remove(cfg.excludes, k)))
                }) { Text("Entfernen") }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { pickFor = include; tree.launch(null) }) { Text("Ordner wählen") }
            TextButton(onClick = { choose = include }) { Text("Aus Bibliothek") }
        }
        // Auswahl direkt unter dem Knopf, der sie öffnet; am Ende des Dialogs wäre sie leicht zu übersehen.
        if (choose == include) {
            Text("Ordner der Bibliothek", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
            if (knownKeys.none { it.isNotBlank() }) {
                Text("Hier stehen keine Bibliotheksordner zur Auswahl. Nutze „Ordner wählen“ oder gib den Ordner unten ein.", style = MaterialTheme.typography.bodySmall)
            }
            knownKeys.filter { it.isNotBlank() }.forEach { k ->
                TextButton(onClick = { add(include, k); choose = null }) { Text(k) }
            }
            TextButton(onClick = { choose = null }) { Text("Auswahl schließen") }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ordner und Versteckte") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = cfg.showHidden, role = Role.Switch, onValueChange = { set(cfg.copy(showHidden = it)) }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Versteckte Dateien/Ordner zeigen", Modifier.weight(1f))
                    Switch(checked = cfg.showHidden, onCheckedChange = null)
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = cfg.ignoreNomedia, role = Role.Switch, onValueChange = { set(cfg.copy(ignoreNomedia = it)) }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(".nomedia ignorieren")
                        Text("Zeigt auch Ordner, die für Medien-Apps ausgeblendet sind.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = cfg.ignoreNomedia, onCheckedChange = null)
                }
                Section("Nur diese Ordner einbeziehen", true, cfg.includes)
                Section("Diese Ordner ausschließen", false, cfg.excludes)
                OutlinedTextField(
                    input, { input = it }, singleLine = true, label = { Text("Ordner, z. B. Movies/Urlaub") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { add(true, input); input = "" }, enabled = input.isNotBlank()) { Text("Einbeziehen") }
                    TextButton(onClick = { add(false, input); input = "" }, enabled = input.isNotBlank()) { Text("Ausschließen") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fertig") } },
    )
}
