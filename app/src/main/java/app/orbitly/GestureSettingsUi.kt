package app.orbitly

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Abschnitte der Gesten-Einstellungen (Sprungziele und Suchbegriffe). */
val GestureSettingsGroups = listOf(
    SettingsGroup("belegung", "Belegung", listOf("wischen", "tippen", "doppeltippen", "richtung", "aktion", "empfohlen", "8 richtungen", "bedienungshilfe", "auswahl-modus", "ziehen", "bereich")),
    SettingsGroup("zeiten", "Zeiten und Empfindlichkeit", listOf("halte-dauer", "halten", "wartezeit", "doppeltipp-intervall", "wisch-empfindlichkeit", "zurücksetzen")),
    SettingsGroup("handschrift", "Handschrift", listOf("handschrift", "zeichen", "kreis", "haken", "buchstaben", "aufnehmen", "zeichnen")),
)

/** Belegung der Flow-Button-Gesten: Umschalter 4/8 Richtungen plus eine Zeile je Geste. */
@Composable
fun GestureSettingsSection(jumpTo: String? = null) {
    val context = LocalContext.current
    val find = rememberSettingsFind(GestureSettingsGroups, jumpTo)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    SettingsSearchField(find)
    SettingsGroupBlock(find, "belegung", spacing = 12.dp) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Wischen in 8 Richtungen (sonst 4)", Modifier.weight(1f))
        Switch(
            checked = AppSettings.flowEightDirections,
            onCheckedChange = { AppSettings.setFlowEightDirections(context, it) },
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Auswahl-Modus beim Ziehen", Modifier.weight(1f))
        Switch(
            checked = AppSettings.screenPickEnabled,
            onCheckedChange = { AppSettings.setScreenPickEnabled(context, it) },
        )
    }
    Text(
        "Sofort ziehen wählt Bild, Text oder einen Bereich auf dem Bildschirm (nur bei Richtungen ohne belegte Wischgeste). Zum Verschieben erst halten, dann ziehen.",
        style = MaterialTheme.typography.bodySmall,
    )
    val assigned = Gesture.entries.associateWith { AppSettings.actionFor(it) }
    Text(
        GestureTuning.dragHint(AppSettings.actionFor(Gesture.LONG_PRESS)),
        style = MaterialTheme.typography.bodySmall,
    )
    if (!AppSettings.flowMenuAssigned()) {
        Text(
            "Hinweis: Das Flow-Menü ist keiner Geste zugeordnet und lässt sich so nicht öffnen. Ordne es einer Geste zu (z. B. Doppeltippen) oder nutze „Empfohlene Belegung“.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    GestureTuning.accessibilityWarning(assigned, AppSettings.flowEightDirections, isAccessibilityEnabled(context))?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    GestureTuning.doubleTapWaitHint(assigned, AppSettings.doubleTapMs)?.let {
        Text(it, style = MaterialTheme.typography.bodySmall)
    }
    var askRecommended by remember { mutableStateOf(false) }
    OutlinedButton(onClick = {
        if (GestureTuning.recommendedConflicts(assigned).isEmpty()) AppSettings.applyRecommendedGestures(context)
        else askRecommended = true
    }) { Text("Empfohlene Belegung") }
    if (askRecommended) {
        val conflicts = GestureTuning.recommendedConflicts(assigned)
        AlertDialog(
            onDismissRequest = { askRecommended = false },
            title = { Text("Empfohlene Belegung") },
            text = {
                Text(
                    "Diese Gesten sind schon belegt: " + conflicts.joinToString(", ") { "${it.label} (${AppSettings.actionFor(it).label})" } +
                        ". Alles ersetzen setzt alle Gesten auf die Empfehlung (Wischen frei). Nur Freie füllen lässt Belegtes unverändert.",
                )
            },
            confirmButton = {
                TextButton(onClick = { askRecommended = false; AppSettings.applyRecommendedGestures(context) }) { Text("Alles ersetzen") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { askRecommended = false; AppSettings.fillRecommendedUnassigned(context) }) { Text("Nur Freie füllen") }
                    TextButton(onClick = { askRecommended = false }) { Text("Abbrechen") }
                }
            },
        )
    }
    Text(
        "Empfohlen: Tippen = Text wählen, Doppeltippen = Flow-Menü, Lange drücken = Hauptfenster; Wischen frei.",
        style = MaterialTheme.typography.bodySmall,
    )
    val available = Gesture.available(AppSettings.flowEightDirections)
    GestureGroup.entries.forEach { group ->
        val list = available.filter { it.group == group }
        if (list.isNotEmpty()) {
            Text(group.label, style = MaterialTheme.typography.titleSmall)
            list.forEach { gesture ->
                GestureActionRow(gesture, AppSettings.actionFor(gesture)) {
                    AppSettings.setGestureAction(context, gesture, it)
                }
            }
        }
    }
    }
    SettingsGroupBlock(find, "zeiten", spacing = 12.dp) {
    Text("Zeiten und Empfindlichkeit", style = MaterialTheme.typography.titleSmall)
    TuningSlider(
        "Doppeltipp-Intervall: ${AppSettings.doubleTapMs} ms",
        AppSettings.doubleTapMs, GestureTuning.DOUBLE_TAP_MIN_MS, GestureTuning.DOUBLE_TAP_MAX_MS,
    ) { AppSettings.setDoubleTapMs(context, it) }
    TuningSlider(
        "Halte-Dauer: ${AppSettings.longPressMs} ms",
        AppSettings.longPressMs, GestureTuning.LONG_PRESS_MIN_MS, GestureTuning.LONG_PRESS_MAX_MS,
    ) { AppSettings.setLongPressMs(context, it) }
    TuningSlider(
        "Wisch-Empfindlichkeit: ${AppSettings.swipeSensitivity} % (höher = kürzerer Wischweg, niedriger = längerer)",
        AppSettings.swipeSensitivity, GestureTuning.SENSITIVITY_MIN, GestureTuning.SENSITIVITY_MAX,
    ) { AppSettings.setSwipeSensitivity(context, it) }
    TextButton(onClick = { AppSettings.resetGestureTuning(context) }) { Text("Zeiten zurücksetzen") }
    GesturePreviewBox()
    GestureHapticSwitch()
    }
    SettingsGroupBlock(find, "handschrift", spacing = 12.dp) {
    HandwritingSection()
    }
    }
}

@Composable
private fun TuningSlider(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Text(label)
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.toInt()) },
        valueRange = min.toFloat()..max.toFloat(),
    )
}

@Composable
fun GestureActionRow(gesture: Gesture, current: GestureAction, onSelect: (GestureAction) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(gesture.label)
            Text(gesture.description, style = MaterialTheme.typography.bodySmall)
        }
        ActionPickerButton(current, onSelect)
    }
}

/** Auswahl einer Aktion (gegliedert nach Gruppen); gemeinsam für Gesten und Handschrift-Zeichen. */
@Composable
fun ActionPickerButton(current: GestureAction, onSelect: (GestureAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(current.label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            GestureAction.grouped().forEach { (group, actions) ->
                Text(
                    group.label,
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                actions.forEach { action ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(action.label)
                                Text(action.description, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(action)
                        },
                    )
                }
            }
        }
    }
}
