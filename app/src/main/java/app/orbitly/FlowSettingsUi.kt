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
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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

@Composable
private fun FlowSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(label, checked, onChange = onChange)
}

/** Abschnitte der Flow-Button-Einstellungen (Sprungziele und Suchbegriffe). */
val FlowSettingsGroups = listOf(
    SettingsGroup("aussehen", "Aussehen", listOf("vorschau", "größe", "form", "symbol", "transparenz")),
    SettingsGroup("position", "Position", listOf("andocken", "rand", "merken")),
    SettingsGroup("leerlauf", "Leerlauf", listOf("transparenz", "ausblenden", "verzögerung")),
    SettingsGroup("vibration", "Vibration", listOf("berührung", "dauer", "haptik")),
    SettingsGroup("tastatur", "Tastatur", listOf("ausblenden", "geöffnet")),
)

/** Einstellungen des Flow-Buttons (Schlüssel flow_*), wirken sofort über FlowPrefs.register im Dienst. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowSettingsPanel(jumpTo: String? = null) {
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
        Text("Vorschau", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.height(FlowDock.MAX_SIZE_DP.dp).weight(1f), contentAlignment = Alignment.Center) {
                Box(Modifier.alpha(FlowDock.alphaFor(previewIdle, activeAlpha, idleAlpha))) {
                    FloatingButtonVisual(size.roundToInt(), shape, symbol)
                }
            }
            FilterChip(selected = previewIdle, onClick = { previewIdle = !previewIdle }, modifier = Modifier.heightIn(min = 48.dp), label = { Text("Leerlauf zeigen") })
        }

        Text("Größe: ${size.roundToInt()} dp")
        Slider(
            value = size,
            onValueChange = { size = it },
            onValueChangeFinished = { FlowPrefs.setSizeDp(context, size.roundToInt()) },
            valueRange = FlowDock.MIN_SIZE_DP.toFloat()..FlowDock.MAX_SIZE_DP.toFloat(),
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

        Text("Transparenz (aktiv): ${(activeAlpha * 100).roundToInt()} %")
        Slider(
            value = activeAlpha,
            onValueChange = { activeAlpha = it },
            onValueChangeFinished = { FlowPrefs.setAlpha(context, activeAlpha) },
            valueRange = FlowDock.MIN_ACTIVE_ALPHA..1f,
        )

        }
        SettingsGroupBlock(find, "position") {
        FlowSwitchRow("Andocken an Bildschirmrand", dock) { dock = it; FlowPrefs.setDock(context, it) }
        FlowSwitchRow("Position merken", rememberPos) { rememberPos = it; FlowPrefs.setRemember(context, it) }

        }
        SettingsGroupBlock(find, "leerlauf") {
        Text("Transparenz im Leerlauf: ${(idleAlpha * 100).roundToInt()} %")
        Slider(
            value = idleAlpha,
            onValueChange = { idleAlpha = it },
            onValueChangeFinished = { FlowPrefs.setIdleAlpha(context, idleAlpha) },
            valueRange = 0.1f..1f,
        )
        Text("Leerlauf nach ${"%.1f".format(idleSeconds)} s")
        Slider(
            value = idleSeconds,
            onValueChange = { idleSeconds = it },
            onValueChangeFinished = { FlowPrefs.setIdleDelayMs(context, (idleSeconds * 1000).roundToInt()) },
            valueRange = 0.5f..10f,
        )
        Text("Im Leerlauf ausblenden: ${(idleHide / 0.6f * 100).roundToInt()} % (zum Rand hin)")
        Slider(
            value = idleHide,
            onValueChange = { idleHide = it },
            onValueChangeFinished = { FlowPrefs.setIdleHide(context, idleHide) },
            valueRange = 0f..0.6f,
        )

        }
        SettingsGroupBlock(find, "vibration") {
        FlowSwitchRow("Vibration bei Berührung", vibrate) { vibrate = it; FlowPrefs.setVibrate(context, it) }
        if (vibrate) {
            Text("Dauer: ${vibrateMs.roundToInt()} ms", Modifier.padding(start = 8.dp))
            Slider(
                value = vibrateMs,
                onValueChange = { vibrateMs = it },
                onValueChangeFinished = { FlowPrefs.setVibrateMs(context, vibrateMs.roundToInt()) },
                valueRange = FlowDock.MIN_VIBRATE_MS.toFloat()..FlowDock.MAX_VIBRATE_MS.toFloat(),
            )
        }

        }
        SettingsGroupBlock(find, "tastatur") {
        FlowSwitchRow("Bei geöffneter Tastatur ausblenden", hideKeyboard) { hideKeyboard = it; FlowPrefs.setHideOnKeyboard(context, it) }
        }
    }
}
