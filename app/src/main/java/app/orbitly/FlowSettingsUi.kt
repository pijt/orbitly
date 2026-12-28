package app.orbitly

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Abschnitte der Flow-Button-Einstellungen (Sprungziele und Suchbegriffe). */
val FlowSettingsGroups = listOf(
    SettingsGroup("aussehen", "Aussehen", listOf("vorschau", "größe", "form", "symbol", "transparenz", "durchsichtig", "sichtbarkeit", "kugel")),
    SettingsGroup("position", "Position", listOf("andocken", "einrasten", "rand", "merken", "verschieben")),
    SettingsGroup("leerlauf", "Leerlauf", listOf("transparenz", "durchsichtig", "ausblenden", "verzögerung", "verschwindet", "unbenutzt")),
    SettingsGroup("vibration", "Vibration", listOf("berührung", "dauer", "haptik")),
    SettingsGroup("tastatur", "Tastatur", listOf("ausblenden", "geöffnet", "tippen", "schreiben")),
    SettingsGroup("menue", "Flow-Menü", listOf("menü", "einträge", "reihenfolge", "beschriftung", "abstand", "kugel", "belegung")),
    SettingsGroup("aufnahme", "Screenshot und Aufnahme", listOf("bildschirmfoto", "bildschirm aufnehmen", "video", "serie", "mikrofon", "ton", "wasserzeichen", "vorschau")),
)

/**
 * Einstellungen des Flow-Buttons (Schlüssel flow_*), wirken sofort über FlowPrefs.register im Dienst.
 * [capture] ist der Inhalt des Abschnitts „Screenshot und Aufnahme“, damit Suche und Sprung auch ihn finden.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowSettingsPanel(jumpTo: String? = null, capture: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    var size by remember { mutableStateOf(FlowPrefs.sizeDp(context).toFloat()) }
    var activeAlpha by remember { mutableStateOf(FlowPrefs.alpha(context)) }
    var shape by remember { mutableStateOf(FlowPrefs.shape(context)) }
    var symbol by remember { mutableStateOf(FlowPrefs.symbol(context)) }
    var dock by remember { mutableStateOf(FlowPrefs.dock(context)) }
    var rememberPos by remember { mutableStateOf(FlowPrefs.remember(context)) }
    var idleAlpha by remember { mutableStateOf(FlowPrefs.idleAlpha(context)) }
    var idleSeconds by remember { mutableStateOf(FlowPrefs.idleDelayMs(context) / 1000f) }
    var idleHide by remember { mutableStateOf(FlowPrefs.idleHide(context)) }
    var vibrate by remember { mutableStateOf(FlowPrefs.vibrate(context)) }
    var vibrateMs by remember { mutableStateOf(FlowPrefs.vibrateMs(context).toFloat()) }
    var hideKeyboard by remember { mutableStateOf(FlowPrefs.hideOnKeyboard(context)) }
    var previewIdle by remember { mutableStateOf(false) }

    val find = rememberSettingsFind(FlowSettingsGroups, jumpTo)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSearchField(find)
        SettingsGroupBlock(find, "aussehen") {
        SettingsHeading("Aussehen des Buttons")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.height(FlowDock.MAX_SIZE_DP.dp).weight(1f), contentAlignment = Alignment.Center) {
                Box(Modifier.alpha(FlowDock.alphaFor(previewIdle, activeAlpha, idleAlpha))) {
                    FloatingButtonVisual(size.roundToInt(), shape, symbol)
                }
            }
            FilterChip(selected = previewIdle, onClick = { previewIdle = !previewIdle }, modifier = Modifier.heightIn(min = 48.dp), label = { Text("Leerlauf zeigen") })
        }

        SettingsSlider(
            title = "Größe",
            valueText = SettingsBitsLogic.percentOf(size.roundToInt(), FlowDock.DEFAULT_SIZE_DP),
            value = size,
            range = FlowDock.MIN_SIZE_DP.toFloat()..FlowDock.MAX_SIZE_DP.toFloat(),
            onChange = { size = it },
            onDone = { FlowPrefs.setSizeDp(context, size.roundToInt()) },
        )

        Text("Form")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowShape.values().forEach { s ->
                FilterChip(selected = shape == s, onClick = { shape = s; FlowPrefs.setShape(context, s) }, modifier = Modifier.heightIn(min = 48.dp), label = { Text(s.label) })
            }
        }
        Text("Symbol")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowSymbol.values().forEach { s ->
                FilterChip(selected = symbol == s, onClick = { symbol = s; FlowPrefs.setSymbol(context, s) }, modifier = Modifier.heightIn(min = 48.dp), label = { Text(s.label) })
            }
        }

        SettingsSlider(
            title = "Sichtbarkeit",
            valueText = "${(activeAlpha * 100).roundToInt()} %",
            value = activeAlpha,
            range = FlowDock.MIN_ACTIVE_ALPHA..1f,
            onChange = { activeAlpha = it },
            onDone = { FlowPrefs.setAlpha(context, activeAlpha) },
            hint = "Je kleiner der Wert, desto durchsichtiger ist der Button.",
        )

        }
        SettingsGroupBlock(find, "position") {
        SettingsHeading("Position")
        SwitchRow("Am Bildschirmrand einrasten", dock, hint = "Nach dem Verschieben gleitet der Button an den nächsten Rand.") { dock = it; FlowPrefs.setDock(context, it) }
        SwitchRow("Position merken", rememberPos, hint = "Der Button erscheint beim nächsten Start dort, wo du ihn zuletzt hingeschoben hast.") { rememberPos = it; FlowPrefs.setRemember(context, it) }

        }
        SettingsGroupBlock(find, "leerlauf") {
        SettingsHeading("Leerlauf")
        SettingsHint("Leerlauf heißt: Du hast den Button eine Weile nicht berührt.")
        SettingsSlider(
            title = "Leerlauf beginnt nach",
            valueText = String.format(java.util.Locale.GERMANY, "%.1f s", idleSeconds),
            value = idleSeconds,
            range = 0.5f..10f,
            onChange = { idleSeconds = it },
            onDone = { FlowPrefs.setIdleDelayMs(context, (idleSeconds * 1000).roundToInt()) },
        )
        SettingsSlider(
            title = "Sichtbarkeit im Leerlauf",
            valueText = "${(idleAlpha * 100).roundToInt()} %",
            value = idleAlpha,
            range = 0.1f..1f,
            onChange = { idleAlpha = it },
            onDone = { FlowPrefs.setIdleAlpha(context, idleAlpha) },
            hint = "Je kleiner der Wert, desto durchsichtiger ist der Button.",
        )
        SettingsSlider(
            title = "Im Leerlauf hinter den Rand schieben",
            valueText = if (idleHide <= 0f) "aus" else "${(idleHide * 100).roundToInt()} % des Buttons",
            value = idleHide,
            range = 0f..0.6f,
            onChange = { idleHide = it },
            onDone = { FlowPrefs.setIdleHide(context, idleHide) },
        )

        }
        SettingsGroupBlock(find, "vibration") {
        SwitchRow("Vibration am Button", vibrate, hint = "Kurzes Vibrieren, zum Beispiel wenn du den Button hältst und verschieben kannst.") { vibrate = it; FlowPrefs.setVibrate(context, it) }
        if (vibrate) {
            SettingsSlider(
                title = "Dauer der Vibration",
                valueText = "${vibrateMs.roundToInt()} Millisekunden",
                value = vibrateMs,
                range = FlowDock.MIN_VIBRATE_MS.toFloat()..FlowDock.MAX_VIBRATE_MS.toFloat(),
                onChange = { vibrateMs = it },
                onDone = { FlowPrefs.setVibrateMs(context, vibrateMs.roundToInt()) },
            )
        }

        }
        SettingsGroupBlock(find, "tastatur") {
        SwitchRow("Bei geöffneter Tastatur ausblenden", hideKeyboard, hint = "Der Button verdeckt dann beim Schreiben nichts.") { hideKeyboard = it; FlowPrefs.setHideOnKeyboard(context, it) }
        }
        SettingsGroupBlock(find, "menue") {
        FlowMenuEditorPanel()
        }
        SettingsGroupBlock(find, "aufnahme", spacing = 12.dp) {
        capture()
        }
    }
}
