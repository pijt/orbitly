package app.orbitly

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Startet den Player mit [items] ab [index] (FileProvider-Uris). Nur über [VideoPlayerActivity.start]. */
internal fun playPlaylist(context: Context, items: List<FileItem>, index: Int) {
    if (items.isEmpty()) {
        Toast.makeText(context, "Die Liste ist leer", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uris = items.map { FileProvider.getUriForFile(context, "${context.packageName}.files", File(it.path)) }
        VideoPlayerActivity.start(context, uris, index.coerceIn(0, items.size - 1))
    } catch (e: Exception) {
        Toast.makeText(context, "Die Liste kann nicht abgespielt werden. Prüfe, ob alle Dateien noch vorhanden sind.", Toast.LENGTH_SHORT).show()
    }
}

/** Eintrag zu einem Pfad; null, wenn die Datei nicht (mehr) existiert. */
internal fun playlistItemOf(path: String): FileItem? {
    val f = File(path)
    return if (f.isFile) FileItem(f.name, path, false, f.length(), f.lastModified()) else null
}

/** Wiedergabeliste als Vollbild-Dialog: sortieren, umordnen, Einträge aus der Liste nehmen, ab Eintrag abspielen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MediaPlaylistDialog(initial: List<FileItem>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(initial) }
    var key by remember { mutableStateOf<PlaylistKey?>(null) }
    var ascending by remember { mutableStateOf(true) }
    var metaTick by remember { mutableIntStateOf(0) }
    val store = remember { PlaylistStore(context) }
    var saved by remember { mutableStateOf(store.load()) }
    var showSave by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var showManager by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SavedPlaylist?>(null) }
    var renameError by remember { mutableStateOf<String?>(null) }
    var currentName by remember { mutableStateOf("Wiedergabeliste") }

    var replacing by remember { mutableStateOf<Pair<String, String>?>(null) } // vorhandener Name, Eingabe

    fun saveAs(name: String) {
        val err = store.save(name, entries.map { it.path })
        saveError = err
        if (err == null) {
            currentName = PlaylistStoreLogic.cleanName(name) ?: currentName
            saved = store.load()
            showSave = false
            Toast.makeText(context, "Liste gespeichert.", Toast.LENGTH_SHORT).show()
        }
    }

    fun setPaths(paths: List<String>, skipped: Int) {
        val found = paths.mapNotNull(::playlistItemOf)
        entries = found
        val missing = paths.size - found.size
        val note = listOfNotNull(
            if (missing > 0) "$missing nicht gefunden" else null,
            if (skipped > 0) "$skipped übersprungen" else null,
        ).joinToString(", ")
        Toast.makeText(context, "${found.size} Einträge geladen" + if (note.isEmpty()) "" else " ($note)", Toast.LENGTH_SHORT).show()
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        if (uri != null) scope.launch {
            val text = PlaylistStoreLogic.toM3u(entries.map { it.path })
            val msg = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                "Liste exportiert."
            } catch (e: Exception) {
                "Exportieren fehlgeschlagen. Wähle einen anderen Speicherort und versuche es erneut."
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
                }
                val r = PlaylistStoreLogic.parseM3u(text)
                setPaths(r.paths, r.skipped)
            } catch (e: Exception) {
                Toast.makeText(context, "Importieren fehlgeschlagen. Die Datei kann nicht gelesen werden.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Metadaten im Hintergrund laden, danach neu zeichnen
    LaunchedEffect(initial) { FileMeta.preload(initial.map { it.path }, onDone = { metaTick++ }) }

    fun rowOf(item: FileItem): PlaylistRow {
        val i = FileMeta.cached(item.path)
        return PlaylistRow(item, i?.durationMs, i?.width, i?.height)
    }

    fun applySort(k: PlaylistKey, asc: Boolean) {
        scope.launch {
            FileMeta.preload(entries.map { it.path })
            metaTick++
            entries = MediaPlaylistLogic.sort(entries.map(::rowOf), k, asc).map { it.item }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Wiedergabeliste (${entries.size})", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { playPlaylist(context, entries, 0) }, enabled = entries.isNotEmpty()) {
                        Text("Abspielen")
                    }
                    OutlinedButton(onClick = onDismiss) { Text("Schließen") }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                    // Bedienzeilen scrollen mit, damit im Querformat und bei großer Schrift Platz für die Liste bleibt.
                    item(key = "bedienung") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { saveError = null; showSave = true }, enabled = entries.isNotEmpty()) { Text("Speichern") }
                                OutlinedButton(onClick = { saved = store.load(); showManager = true }) { Text("Gespeicherte Listen") }
                                OutlinedButton(
                                    onClick = { exporter.launch(PlaylistStoreLogic.exportFileName(currentName)) },
                                    enabled = entries.isNotEmpty(),
                                ) { Text("Als m3u8 exportieren") }
                                OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("m3u/m3u8 importieren") }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PlaylistKey.values().forEach { k ->
                                    FilterChip(
                                        selected = key == k,
                                        onClick = { key = k; applySort(k, ascending) },
                                        label = { Text(k.label) },
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                FilterChip(
                                    selected = ascending,
                                    onClick = { ascending = true; key?.let { applySort(it, true) } },
                                    label = { Text("Aufsteigend") },
                                )
                                FilterChip(
                                    selected = !ascending,
                                    onClick = { ascending = false; key?.let { applySort(it, false) } },
                                    label = { Text("Absteigend") },
                                )
                            }
                            if (entries.isEmpty()) Text("Die Liste ist leer. Über „Gespeicherte Listen“ oder „m3u/m3u8 importieren“ kannst du eine laden.")
                        }
                    }
                    itemsIndexed(entries, key = { i, e -> "$i:" + e.path }) { index, item ->
                        val row = remember(item, metaTick) { rowOf(item) }
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Ab hier abspielen") { playPlaylist(context, entries, index) }.heightIn(min = 48.dp)) {
                                Text("${index + 1}. ${item.name}", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    listOfNotNull(
                                        row.durationMs?.let { FmLogic.formatDuration(it) },
                                        if (row.width != null && row.height != null) "${row.width}×${row.height}" else null,
                                        MediaPlaylistLogic.aspectText(row.width, row.height),
                                        Formatter.formatShortFileSize(context, item.size),
                                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.modified)),
                                        row.type.uppercase().ifEmpty { null },
                                    ).joinToString("  "),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            FlowRow {
                                TextButton(
                                    onClick = { entries = MediaPlaylistLogic.move(entries, index, -1) },
                                    enabled = index > 0,
                                    modifier = Modifier.semantics { contentDescription = "Nach oben: ${item.name}" },
                                ) { Text("Nach oben") }
                                TextButton(
                                    onClick = { entries = MediaPlaylistLogic.move(entries, index, 1) },
                                    enabled = index < entries.size - 1,
                                    modifier = Modifier.semantics { contentDescription = "Nach unten: ${item.name}" },
                                ) { Text("Nach unten") }
                                TextButton(
                                    onClick = { entries = MediaPlaylistLogic.remove(entries, index) },
                                    modifier = Modifier.semantics { contentDescription = "Aus Liste entfernen: ${item.name}" },
                                ) {
                                    Text("Aus Liste entfernen")
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    if (showSave) PlaylistNameDialog(
        title = "Liste speichern",
        initial = currentName,
        error = saveError,
        onConfirm = { n ->
            val clean = PlaylistStoreLogic.cleanName(n)
            val existing = store.load().firstOrNull { it.name.equals(clean, ignoreCase = true) }
            if (existing != null) replacing = existing.name to n else saveAs(n)
        },
        onDismiss = { showSave = false },
    )
    replacing?.let { (existingName, typed) ->
        AlertDialog(
            onDismissRequest = { replacing = null },
            title = { Text("Liste ersetzen?") },
            text = { Text("„$existingName“ gibt es schon. Der bisherige Inhalt der Liste wird ersetzt. Die Mediendateien bleiben erhalten.") },
            confirmButton = { TextButton(onClick = { replacing = null; saveAs(typed) }) { Text("Ersetzen") } },
            dismissButton = { TextButton(onClick = { replacing = null }) { Text("Abbrechen") } },
        )
    }
    if (showManager) PlaylistManagerDialog(
        lists = saved,
        onLoad = { l -> currentName = l.name; setPaths(l.paths, skipped = 0); showManager = false },
        onRename = { l -> renameError = null; renaming = l },
        onDelete = { l -> store.delete(l.name); saved = store.load() },
        onDismiss = { showManager = false },
    )
    renaming?.let { l ->
        PlaylistNameDialog(
            title = "Liste umbenennen",
            initial = l.name,
            error = renameError,
            onConfirm = { n ->
                val err = store.rename(l.name, n)
                renameError = err
                if (err == null) {
                    if (currentName == l.name) currentName = PlaylistStoreLogic.cleanName(n) ?: currentName
                    saved = store.load()
                    renaming = null
                }
            },
            onDismiss = { renaming = null },
        )
    }
}
