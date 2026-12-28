package app.orbitly

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Abschnitte der Gesten-Einstellungen (Sprungziele und Suchbegriffe). */
val GestureSettingsGroups = listOf(
    SettingsGroup("belegung", "Belegung", listOf("wischen", "tippen", "doppeltippen", "richtung", "aktion", "empfohlen", "8 richtungen", "bedienungshilfe", "auswahl-modus", "ziehen", "bereich", "drücken", "knopf", "zurück", "home", "ändern")),
    SettingsGroup("zeiten", "Zeiten und Empfindlichkeit", listOf("halte-dauer", "halten", "wartezeit", "doppeltipp-intervall", "wisch-empfindlichkeit", "zurücksetzen", "geschwindigkeit", "schnell", "langsam", "vibrieren", "ausprobieren")),
    SettingsGroup("handschrift", "Handschrift", listOf("handschrift", "zeichen", "kreis", "haken", "buchstaben", "aufnehmen", "zeichnen")),
)

/** Belegung der Flow-Button-Gesten: Umschalter 4/8 Richtungen plus eine Zeile je Geste. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GestureSettingsSection(jumpTo: String? = null) {
    val context = LocalContext.current
    val find = rememberSettingsFind(GestureSettingsGroups, jumpTo)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    SettingsSearchField(find)
    SettingsGroupBlock(find, "belegung", spacing = 12.dp) {
    SwitchRow(
        "Auch schräg wischen (8 Richtungen)",
        AppSettings.flowEightDirections,
        hint = "Aus: nur oben, unten, links und rechts.",
    ) { AppSettings.setFlowEightDirections(context, it) }
    SwitchRow(
        "Beim Ziehen Inhalte auswählen",
        AppSettings.screenPickEnabled,
        hint = "Ziehst du den Button sofort los, wählst du Bild, Text oder einen Bereich auf dem Bildschirm. Das gilt nur für Richtungen ohne eigene Wischgeste. Zum Verschieben erst halten, dann ziehen.",
    ) { AppSettings.setScreenPickEnabled(context, it) }
    val a11yOn = settingsResumeValue { isAccessibilityEnabled(context) }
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
    GestureTuning.accessibilityWarning(assigned, AppSettings.flowEightDirections, a11yOn)?.let {
        SettingsNeedsAccessibility(it)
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
                FlowRow {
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
            SettingsHeading(group.label)
            list.forEach { gesture ->
                SettingsActionRow(title = gesture.label, description = gesture.description, current = AppSettings.actionFor(gesture)) {
                    AppSettings.setGestureAction(context, gesture, it)
                }
            }
        }
    }
    }
    SettingsGroupBlock(find, "zeiten", spacing = 12.dp) {
    SettingsHeading("Zeiten und Empfindlichkeit")
    SettingsSlider(
        title = "Pause beim Doppeltippen",
        valueText = SettingsBitsLogic.seconds(AppSettings.doubleTapMs),
        value = AppSettings.doubleTapMs.toFloat(),
        range = GestureTuning.DOUBLE_TAP_MIN_MS.toFloat()..GestureTuning.DOUBLE_TAP_MAX_MS.toFloat(),
        onChange = { AppSettings.setDoubleTapMs(context, it.toInt()) },
        hint = "So viel Zeit darf zwischen den beiden Tippern liegen. Länger, wenn Doppeltippen oft nicht klappt.",
    )
    SettingsSlider(
        title = "Halte-Dauer",
        valueText = SettingsBitsLogic.seconds(AppSettings.longPressMs),
        value = AppSettings.longPressMs.toFloat(),
        range = GestureTuning.LONG_PRESS_MIN_MS.toFloat()..GestureTuning.LONG_PRESS_MAX_MS.toFloat(),
        onChange = { AppSettings.setLongPressMs(context, it.toInt()) },
        hint = "So lange hältst du den Button, bis es als langes Drücken zählt.",
    )
    SettingsSlider(
        title = "Wisch-Empfindlichkeit",
        valueText = "${AppSettings.swipeSensitivity} %",
        value = AppSettings.swipeSensitivity.toFloat(),
        range = GestureTuning.SENSITIVITY_MIN.toFloat()..GestureTuning.SENSITIVITY_MAX.toFloat(),
        onChange = { AppSettings.setSwipeSensitivity(context, it.toInt()) },
        hint = "Höher: ein kurzes Wischen genügt. Niedriger: du musst weiter wischen.",
    )
    TextButton(onClick = { AppSettings.resetGestureTuning(context) }) { Text("Zeiten zurücksetzen") }
    GesturePreviewBox()
    GestureHapticSwitch()
    }
    SettingsGroupBlock(find, "handschrift", spacing = 12.dp) {
    HandwritingSection()
    }
    }
}
