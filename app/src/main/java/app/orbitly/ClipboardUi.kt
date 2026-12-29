package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** „1 Eintrag“ / „n Einträge“. */
internal fun clipCountText(n: Int): String = if (n == 1) "1 Eintrag" else "$n Einträge"

/**
 * Verlauf der Zwischenablage. Antippen kopiert den Eintrag wieder in die Zwischenablage, danach läuft [onCopied]
 * (die Vollbildansicht schließt sich dann). "Löschen" entfernt genau diesen Eintrag; er lässt sich kurz zurückholen.
 * Selten Gebrauchtes (Alles löschen, Aufbewahrung, Hintergrund) steht hinter „Optionen“, damit die Liste weit oben beginnt.
 *
 * Läuft auch im schwebenden Fenster: Dort hat ein AlertDialog kein gültiges Eltern-Fenster, deshalb stehen
 * Rückfragen in der Liste. Alles liegt in einer scrollenden Liste, damit die Einträge auch im kleinen Fenster
 * und mit großer Schrift erreichbar sind.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipboardHistory(showSearch: Boolean, limit: Int, modifier: Modifier = Modifier, onCopied: (() -> Unit)? = null) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf("") }
    val version = ClipboardStore.version
    var mode by remember { mutableStateOf(ClipFilterMode.ALL) }
    val items = remember(version, filter, mode) { ClipboardStore.query(filter, limit, mode) }
    val pinnedCount = remember(version) { ClipboardStore.pinnedCount() }
    LaunchedEffect(Unit) { ClipboardStore.purgeExpired() }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Long?>(null) }
    var askRetention by remember { mutableStateOf<Int?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf<ClipEntry?>(null) }
    var retention by remember { mutableStateOf(ClipboardWatcher.retentionDays(context)) }
    var exempt by remember { mutableStateOf(ClipboardWatcher.exemptAppsRaw(context)) }
    var shizuku by remember { mutableStateOf(ClipboardWatcher.shizukuEnabled(context)) }

    fun applyRetention(days: Int) {
        retention = days
        askRetention = null
        ClipboardWatcher.setRetentionDays(context, days)
    }

    // Beim Suchen und Filtern Suchfeld und Treffer nach oben holen: Bei offener Tastatur lägen sie sonst unter dem Bildrand.
    val listState = rememberLazyListState()
    var firstRun by remember { mutableStateOf(true) }
    LaunchedEffect(filter, mode) {
        if (firstRun) firstRun = false
        else listState.scrollToItem(1 + (if (showSettings) 1 else 0))
    }

    // „Rückgängig“ verschwindet von selbst; wer mehr Zeit eingestellt hat (Bedienungshilfen), bekommt sie.
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(deleted) {
        if (deleted != null) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(CLIP_UNDO_MS, containsText = true, containsControls = true) ?: CLIP_UNDO_MS)
            deleted = null
        }
    }

    Column(modifier.fillMaxSize()) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
        item(key = "head") {
            Column {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(
                        onClick = {
                            if (PrivateMode.active) {
                                Toast.makeText(context, "Im Privat-Modus wird nichts in den Verlauf übernommen.", Toast.LENGTH_LONG).show()
                            } else {
                                val result = ClipboardWatcher.readAndReport(context)
                                if (result != ClipResult.STORED) Toast.makeText(context, ClipboardStore.status, Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Jetzt übernehmen") }
                    TextButton(
                        onClick = { showSettings = !showSettings; confirmClear = false; askRetention = null },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { stateDescription = if (showSettings) "ausgeklappt" else "eingeklappt" },
                    ) { Text(if (showSettings) "Optionen ▴" else "Optionen ▾") }
                }
                Text(
                    if (PrivateMode.active) "Privat-Modus: Kopiertes wird nicht aufgezeichnet" else ClipboardStore.status,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        if (showSettings) {
            item(key = "options") {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { confirmClear = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Alles löschen") }
                        SettingsJumpButton(SettingsSection.CLIPBOARD)
                    }
                    if (confirmClear) {
                        ClipConfirm(
                            text = "Alle Einträge löschen, auch die gerade durch Suche oder Filter ausgeblendeten? Angeheftete bleiben. " +
                                "Das lässt sich nicht rückgängig machen.",
                            confirmLabel = "Löschen",
                            onConfirm = {
                                ClipboardStore.clearAll()
                                confirmClear = false
                                deleted = null
                                Toast.makeText(context, "Verlauf gelöscht", Toast.LENGTH_SHORT).show()
                            },
                            onCancel = { confirmClear = false },
                        )
                    }
                    Text("Aufbewahrung", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (retention <= 0) "Einträge bleiben, bis du sie löschst." else "Ältere Einträge werden gelöscht. Angeheftete bleiben.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "Aus", 1 to "1 Tag", 7 to "7 Tage", 30 to "30 Tage", 90 to "90 Tage").forEach { (d, label) ->
                            FilterChip(
                                selected = retention == d,
                                onClick = { if (ClipboardStore.expiredCount(d) > 0) askRetention = d else applyRetention(d) },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    askRetention?.let { d ->
                        ClipConfirm(
                            text = "Damit werden Einträge, die älter als ${if (d == 1) "1 Tag" else "$d Tage"} sind, sofort gelöscht. Angeheftete bleiben. " +
                                "Das lässt sich nicht rückgängig machen.",
                            confirmLabel = "Löschen",
                            onConfirm = { applyRetention(d) },
                            onCancel = { askRetention = null },
                        )
                    }
                    Text("Aufzeichnung im Hintergrund", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(
                        "Android lässt Apps im Hintergrund die Zwischenablage nicht lesen. Es können deshalb Einträge fehlen. " +
                            "Mit der Zusatz-App Shizuku klappt es öfter, aber nicht auf jedem Gerät.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = shizuku,
                                role = Role.Switch,
                                onValueChange = {
                                    shizuku = it
                                    if (it && !ShizukuBridge.hasPermission()) ShizukuBridge.requestPermission()
                                    ClipboardWatcher.setShizukuEnabled(context, it)
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Hintergrund-Erkennung über Shizuku", modifier = Modifier.weight(1f).padding(end = 8.dp))
                        Switch(checked = shizuku, onCheckedChange = null)
                    }
                    OutlinedTextField(
                        value = exempt,
                        onValueChange = {
                            exempt = it
                            ClipboardWatcher.setExemptAppsRaw(context, it)
                        },
                        label = { Text("Apps ausnehmen") },
                        supportingText = {
                            Text(
                                "Technischer Name der App (Paketname), einer pro Zeile, zum Beispiel com.beispiel.app. " +
                                    "Klappt nur mit eingeschalteter Bedienungshilfe und nicht immer: Android verrät nicht, aus welcher App ein Text kommt.",
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (showSearch) {
            item(key = "search") {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Im Verlauf suchen") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }
        }
        item(key = "filter") {
            Column {
                // Eine Zeile zum Schieben statt Umbruch: So bleibt mehr Platz für die Liste.
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ClipFilterMode.entries.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                Text(
                    "${clipCountText(items.size)} · $pinnedCount angeheftet · " +
                        if (onCopied != null) "Antippen kopiert und schließt" else "Antippen kopiert den Eintrag",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
        }
        if (items.isEmpty()) {
            item(key = "empty") {
                Text(
                    if (filter.isBlank() && mode == ClipFilterMode.ALL) {
                        "Noch nichts aufgezeichnet. Kopiere einen Text, während der schwebende Button läuft, oder tippe oben auf „Jetzt übernehmen“, um den aktuellen Inhalt der Zwischenablage zu speichern."
                    } else {
                        "Nichts gefunden. Ändere den Suchbegriff oder wähle oben einen anderen Filter."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            items(items, key = { it.id }) { entry ->
                ClipRow(
                    entry = entry,
                    onCopy = {
                        copyBack(context, entry.text)
                        onCopied?.invoke()
                    },
                    onDelete = { confirmDelete = entry.id },
                    onPin = { ClipboardStore.setPinned(entry.id, !entry.pinned) },
                )
                if (confirmDelete == entry.id) {
                    ClipConfirm(
                        text = "Diesen Eintrag löschen?",
                        confirmLabel = "Löschen",
                        onConfirm = {
                            confirmDelete = null
                            deleted = ClipboardStore.delete(entry.id)
                        },
                        onCancel = { confirmDelete = null },
                    )
                }
                HorizontalDivider()
            }
        }
    }
    // Außerhalb der Liste, damit „Rückgängig“ an jeder Scroll-Stelle sichtbar ist.
    deleted?.let { entry ->
        ClipUndoBar(onUndo = {
            deleted = null
            ClipboardStore.restore(entry)
        })
    }
    }
}

/** So lange lässt sich ein gelöschter Eintrag mindestens zurückholen. */
private const val CLIP_UNDO_MS = 8_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipUndoBar(onUndo: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) {
        FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "Eintrag gelöscht",
                Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
            TextButton(
                onClick = onUndo,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inverseOnSurface),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Rückgängig") }
        }
    }
}

/** Rückfrage direkt in der Liste (statt Dialog, siehe [ClipboardHistory]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipConfirm(text: String, confirmLabel: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.End)) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
                TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) { Text(confirmLabel) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipRow(entry: ClipEntry, onCopy: () -> Unit, onDelete: () -> Unit, onPin: () -> Unit) {
    val time = remember(entry.created) {
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(entry.created))
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Kopieren", onClick = onCopy)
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
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
