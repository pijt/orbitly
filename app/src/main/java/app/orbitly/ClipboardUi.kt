package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Verlauf der Zwischenablage. Antippen kopiert den Eintrag wieder in die Zwischenablage,
 * "Löschen" entfernt genau diesen Eintrag.
 */
@Composable
fun ClipboardHistory(showSearch: Boolean, limit: Int, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf("") }
    val version = ClipboardStore.version
    var mode by remember { mutableStateOf(ClipFilterMode.ALL) }
    val items = remember(version, filter, mode) { ClipboardStore.query(filter, limit, mode) }
    val pinnedCount = remember(version) { ClipboardStore.pinnedCount() }
    LaunchedEffect(Unit) { ClipboardStore.purgeExpired() }
    var confirmClear by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var retention by remember { mutableStateOf(ClipboardWatcher.retentionDays(context)) }
    var exempt by remember { mutableStateOf(ClipboardWatcher.exemptAppsRaw(context)) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Alles löschen?") },
            text = { Text("Alle Einträge außer den angehefteten werden entfernt. Das lässt sich nicht rückgängig machen.") },
            confirmButton = {
                TextButton(onClick = {
                    val n = ClipboardStore.clearAll()
                    confirmClear = false
                    Toast.makeText(context, "$n Einträge gelöscht", Toast.LENGTH_SHORT).show()
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } },
        )
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                val result = ClipboardWatcher.readAndReport(context)
                if (result != ClipResult.STORED) Toast.makeText(context, ClipboardStore.status, Toast.LENGTH_LONG).show()
            }) { Text("Jetzt übernehmen") }
            Text(ClipboardStore.status, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            SettingsJumpButton(SettingsSection.CLIPBOARD)
        }
        var shizuku by remember { mutableStateOf(ClipboardWatcher.shizukuEnabled(context)) }
        Text(
            "Grenze: Android erlaubt im Hintergrund kein Mitlesen. Ohne Shizuku speichert die App nur, wenn sie " +
                "kurz den Fokus bekommt (das gelingt nicht immer). Mit Shizuku beobachtet sie das System-Log und holt den " +
                "Text dann mit Fokus ab. Ob das auf deinem Gerät und deiner Android-Version zuverlässig klappt, " +
                "hängt vom Hersteller ab; Einträge können fehlen.",
            style = MaterialTheme.typography.labelSmall,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Hintergrund-Erkennung über Shizuku", modifier = Modifier.weight(1f))
            Switch(checked = shizuku, onCheckedChange = {
                shizuku = it
                if (it && !ShizukuBridge.hasPermission()) ShizukuBridge.requestPermission()
                ClipboardWatcher.setShizukuEnabled(context, it)
            })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showSettings = !showSettings }) {
                Text(if (showSettings) "Aufbewahrung und Ausnahmen ausblenden" else "Aufbewahrung und Ausnahmen")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { confirmClear = true }) { Text("Alles löschen") }
        }
        if (showSettings) {
            Text(
                "Aufbewahrung: " + if (retention <= 0) "aus (Einträge bleiben)" else "$retention Tage (Angeheftete bleiben)",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(0 to "Aus", 1 to "1 Tag", 7 to "7 Tage", 30 to "30 Tage", 90 to "90 Tage").forEach { (d, label) ->
                    TextButton(onClick = {
                        retention = d
                        ClipboardWatcher.setRetentionDays(context, d)
                    }) { Text(if (retention == d) "[$label]" else label) }
                }
            }
            OutlinedTextField(
                value = exempt,
                onValueChange = {
                    exempt = it
                    ClipboardWatcher.setExemptAppsRaw(context, it)
                },
                label = { Text("Ausnahme-Apps (Paketnamen, eine pro Zeile)") },
                supportingText = {
                    Text(
                        "Nur eine Näherung: Android nennt die Quelle einer Kopie nicht. Verglichen wird mit der zuletzt " +
                            "aktiven Vordergrund-App; das geht nur bei aktiver Bedienungshilfe.",
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (showSearch) {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text("Im Verlauf suchen (mehrere Wörter möglich)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ClipFilterMode.values().forEach { m ->
                TextButton(onClick = { mode = m }) {
                    Text(if (mode == m) "[${m.label}]" else m.label)
                }
            }
        }
        Text(
            "${items.size} Einträge · $pinnedCount angeheftet · Antippen kopiert den Eintrag",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        if (items.isEmpty()) {
            Text(
                if (filter.isBlank() && mode == ClipFilterMode.ALL) {
                    "Noch nichts aufgezeichnet. Kopiere einen Text, während der schwebende Button läuft, oder tippe oben auf „Jetzt übernehmen“, um den aktuellen Inhalt der Zwischenablage zu speichern."
                } else {
                    "Nichts gefunden. Ändere den Suchbegriff oder wähle oben einen anderen Filter."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.id }) { entry ->
                    ClipRow(
                        entry = entry,
                        onCopy = { copyBack(context, entry.text) },
                        onDelete = { ClipboardStore.delete(entry.id) },
                        onPin = { ClipboardStore.setPinned(entry.id, !entry.pinned) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun ClipRow(entry: ClipEntry, onCopy: () -> Unit, onDelete: () -> Unit, onPin: () -> Unit) {
    val time = remember(entry.created) {
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(entry.created))
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy)
            .padding(vertical = 8.dp),
    ) {
        Text(
            entry.text,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            if (entry.pinned) "$time · angeheftet" else time,
            style = MaterialTheme.typography.labelSmall,
        )
        // Alle drei Aktionen sichtbar, je mindestens 48 dp hoch.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCopy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Kopieren") }
            TextButton(onClick = onPin, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (entry.pinned) "Lösen" else "Anheften") }
            TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = 48.dp)) { Text("Löschen") }
        }
    }
}

private fun copyBack(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Verlauf", text))
    Toast.makeText(context, "Kopiert", Toast.LENGTH_SHORT).show()
}
