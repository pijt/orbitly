package app.orbitly

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
private fun <T> ChoiceButton(label: String, current: String, options: List<Pair<String, T>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("$label: $current") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (text, value) ->
                val isCurrent = text == current
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = { onPick(value); open = false },
                    modifier = Modifier.semantics { selected = isCurrent },
                    trailingIcon = if (isCurrent) { { Text("✓", modifier = Modifier.clearAndSetSemantics { }) } } else null,
                )
            }
        }
    }
}

/** Name und Wert eines Reglers für TalkBack; der sichtbare Text darüber gehört sonst nicht dazu. */
private fun Modifier.sliderInfo(name: String, value: String): Modifier = semantics {
    contentDescription = name
    stateDescription = value
}

/** Startverhalten und Einhandbedienung (Prefs `playerhome`); auch im Optionen-Dialog der Startansicht. */
@Composable
fun PlayerStartOptions() {
    val c = LocalContext.current
    val prefs = remember { PlayerHomePrefs(c) }
    var mode by remember { mutableStateOf(prefs.startMode) }
    var hand by remember { mutableStateOf(prefs.handSide) }
    ChoiceButton("Beim Start", mode.label, StartMode.entries.map { entry -> entry.label to entry }) { picked ->
        mode = picked; prefs.startMode = picked
    }
    Text(mode.hint)
    ChoiceButton("Einhandbedienung", hand.label, HandSide.entries.map { entry -> entry.label to entry }) { picked ->
        hand = picked; prefs.handSide = picked
    }
    Text("Größere Knöpfe; Menü und Tasten der Steuerleiste liegen unten auf der Seite deines Daumens.")
}

/** Player-Einstellungen wie im MX Player (Schlüssel player_*). */
/** Abschnitte der Player-Einstellungen (Sprungziele und Suchbegriffe). */
val PlayerSettingsGroups = listOf(
    SettingsGroup("start", "Start und Bedienung", listOf("start", "startverhalten", "einhand", "hand", "bedienung", "fortsetzen")),
    SettingsGroup("tempo", "Tempo und Suchen", listOf("standardtempo", "geschwindigkeit", "suchschritt", "doppeltipp", "vorspulen")),
    SettingsGroup("gesten", "Gesten", listOf("helligkeit", "lautstärke", "suchen", "empfindlichkeit", "wischen")),
    SettingsGroup("wiedergabe", "Wiedergabe", listOf("am ende", "dekoder", "hardware", "ausrichtung", "fortsetzen", "hintergrund", "genaues suchen", "helligkeit merken", "ordner", "versteckte", "nomedia")),
    SettingsGroup("bild", "Bild", listOf("seitenverhältnis", "bildschirm anlassen", "display")),
    SettingsGroup("untertitel", "Untertitel", listOf("größe", "farbe", "automatisch laden")),
    SettingsGroup("ton", "Ton", listOf("verstärkung", "lautstärke", "boost")),
)

/** Einstellungen des Players. [jumpTo] ist die Id aus [PlayerSettingsGroups]. */
@Composable
fun PlayerSettingsPanel(jumpTo: String? = null) {
    val c = LocalContext.current
    var speed by remember { mutableStateOf(PlayerSettings.defaultSpeed(c)) }
    var step by remember { mutableStateOf(PlayerSettings.seekStepSeconds(c)) }
    var gestures by remember { mutableStateOf(PlayerSettings.gesturesEnabled(c)) }
    var gBright by remember { mutableStateOf(PlayerSettings.brightnessGestureEnabled(c) || !gestures) }
    var gVol by remember { mutableStateOf(PlayerSettings.volumeGestureEnabled(c) || !gestures) }
    var gSeek by remember { mutableStateOf(PlayerSettings.seekGestureEnabled(c) || !gestures) }
    var sBright by remember { mutableStateOf(PlayerSettings.brightnessSensitivity(c)) }
    var sVol by remember { mutableStateOf(PlayerSettings.volumeSensitivity(c)) }
    var sSeek by remember { mutableStateOf(PlayerSettings.seekSensitivity(c)) }
    var orientation by remember { mutableStateOf(PlayerSettings.orientation(c)) }
    var resume by remember { mutableStateOf(PlayerSettings.resumeEnabled(c)) }
    var background by remember { mutableStateOf(PlayerSettings.backgroundPlayback(c)) }
    var aspect by remember { mutableStateOf(PlayerSettings.defaultAspect(c)) }
    var screenOn by remember { mutableStateOf(PlayerSettings.keepScreenOn(c)) }
    var subSize by remember { mutableStateOf(PlayerSettings.subtitleSize(c)) }
    var subAuto by remember { mutableStateOf(PlayerSettings.subtitleAutoLoad(c)) }
    var subColor by remember { mutableStateOf(PlayerSettings.subtitleColor(c)) }
    var doubleTap by remember { mutableStateOf(PlayerSettings.doubleTapAction(c)) }
    var boost by remember { mutableStateOf(PlayerSettings.volumeBoostPercent(c)) }
    var endBehavior by remember { mutableStateOf(PlayerSettings.endBehavior(c)) }
    var decoder by remember { mutableStateOf(PlayerSettings.decoderMode(c)) }
    var rememberBright by remember { mutableStateOf(PlayerSettings.rememberBrightness(c)) }
    var seekExact by remember { mutableStateOf(PlayerSettings.seekExact(c)) }
    var folderFilterOpen by remember { mutableStateOf(false) }

    if (folderFilterOpen) MediaFolderFilterDialog(emptyList(), { folderFilterOpen = false }) { }
    val find = rememberSettingsFind(PlayerSettingsGroups, jumpTo)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSearchField(find)
        SettingsGroupBlock(find, "start") {
        PlayerStartOptions()
        }
        SettingsGroupBlock(find, "tempo") {
        Text("Standardtempo: ${"%.2f".format(speed)}x")
        Slider(modifier = Modifier.sliderInfo("Standardtempo", "${"%.2f".format(speed)}-fach"), value = speed, valueRange = 0.25f..4f, onValueChange = {
            speed = (it * 20f).roundToInt() / 20f
            PlayerSettings.setDefaultSpeed(c, speed)
        })
        ChoiceButton("Suchschritt", "$step s", PlayerSettingsLogic.SEEK_STEPS_S.map { "$it s" to it }) {
            step = it; PlayerSettings.setSeekStepSeconds(c, it)
        }
        ChoiceButton("Doppeltipp", doubleTap.label, DoubleTapAction.entries.map { it.label to it }) {
            doubleTap = it; PlayerSettings.setDoubleTapAction(c, it)
        }
        }
        SettingsGroupBlock(find, "gesten") {
        SwitchRow("Gesten (Helligkeit, Lautstärke, Suchen)", gestures) { gestures = it; PlayerSettings.setGesturesEnabled(c, it) }
        if (gestures) {
            SwitchRow("Helligkeit (links senkrecht)", gBright) { gBright = it; PlayerSettings.setBrightnessGestureEnabled(c, it) }
            Text("Empfindlichkeit Helligkeit: ${"%.2f".format(sBright)}")
            Slider(modifier = Modifier.sliderInfo("Empfindlichkeit Helligkeit", "%.2f".format(sBright)), value = sBright, valueRange = PlayerSettingsLogic.MIN_SENS..PlayerSettingsLogic.MAX_SENS,
                onValueChange = { sBright = it; PlayerSettings.setBrightnessSensitivity(c, it) })
            SwitchRow("Lautstärke (rechts senkrecht)", gVol) { gVol = it; PlayerSettings.setVolumeGestureEnabled(c, it) }
            Text("Empfindlichkeit Lautstärke: ${"%.2f".format(sVol)}")
            Slider(modifier = Modifier.sliderInfo("Empfindlichkeit Lautstärke", "%.2f".format(sVol)), value = sVol, valueRange = PlayerSettingsLogic.MIN_SENS..PlayerSettingsLogic.MAX_SENS,
                onValueChange = { sVol = it; PlayerSettings.setVolumeSensitivity(c, it) })
            SwitchRow("Suchen (waagerecht)", gSeek) { gSeek = it; PlayerSettings.setSeekGestureEnabled(c, it) }
            Text("Empfindlichkeit Suchen: ${"%.2f".format(sSeek)}")
            Slider(modifier = Modifier.sliderInfo("Empfindlichkeit Suchen", "%.2f".format(sSeek)), value = sSeek, valueRange = PlayerSettingsLogic.MIN_SENS..PlayerSettingsLogic.MAX_SENS,
                onValueChange = { sSeek = it; PlayerSettings.setSeekSensitivity(c, it) })
        }
        }
        SettingsGroupBlock(find, "wiedergabe") {
        ChoiceButton("Am Ende", PlayerSettingsLogic.endBehaviorLabel(endBehavior),
            EndBehavior.entries.map { PlayerSettingsLogic.endBehaviorLabel(it) to it }) {
            endBehavior = it; PlayerSettings.setEndBehavior(c, it)
        }
        ChoiceButton("Dekoder", PlayerHudLogic.decoderLabel(decoder), DecoderMode.entries.map { PlayerHudLogic.decoderLabel(it) to it }) {
            decoder = it; PlayerSettings.setDecoderMode(c, it)
        }
        Text(PlayerHudLogic.decoderHint(decoder))
        SwitchRow("Helligkeit merken", rememberBright) { rememberBright = it; PlayerSettings.setRememberBrightness(c, it) }
        SwitchRow("Genaues Suchen", seekExact, hint = "Springt genau an die gewählte Stelle. Das kann etwas länger dauern.") { seekExact = it; PlayerSettings.setSeekExact(c, it) }
        ChoiceButton("Ausrichtung", orientation.label, PlayerOrientation.entries.map { it.label to it }) {
            orientation = it; PlayerSettings.setOrientation(c, it)
        }
        SwitchRow("An letzter Position fortsetzen", resume, hint = "Ein Video startet dort, wo du zuletzt aufgehört hast.") { resume = it; PlayerStore(c).resumeEnabled = it }
        SwitchRow("Hintergrund-Wiedergabe", background) { background = it; PlayerStore(c).backgroundAudio = it }
        OutlinedButton(onClick = { folderFilterOpen = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Ordner und Versteckte (Medienbibliothek)")
        }
        }
        SettingsGroupBlock(find, "bild") {
        ChoiceButton("Standard-Seitenverhältnis", aspect.label, AspectMode.entries.map { it.label to it }) {
            aspect = it; PlayerSettings.setDefaultAspect(c, it)
        }
        SwitchRow("Bildschirm anlassen", screenOn) { screenOn = it; PlayerSettings.setKeepScreenOn(c, it) }
        }
        SettingsGroupBlock(find, "untertitel") {
        ChoiceButton("Untertitelgröße", "${(subSize * 1000).roundToInt() / 10f} %",
            PlayerSettingsLogic.SUB_SIZES.map { "${(it * 1000).roundToInt() / 10f} %" to it }) {
            subSize = it; PlayerSettings.setSubtitleSize(c, it)
        }
        ChoiceButton("Untertitelfarbe", when (subColor) { 0xFFFFFF00.toInt() -> "Gelb"; 0xFF00FFFF.toInt() -> "Cyan"; else -> "Weiß" },
            listOf("Weiß" to 0xFFFFFFFF.toInt(), "Gelb" to 0xFFFFFF00.toInt(), "Cyan" to 0xFF00FFFF.toInt())) {
            subColor = it; PlayerSettings.setSubtitleColor(c, it)
        }
        SwitchRow("Untertitel automatisch laden", subAuto) { subAuto = it; PlayerSettings.setSubtitleAutoLoad(c, it) }
        }
        SettingsGroupBlock(find, "ton") {
        Text("Lautstärke-Verstärkung: $boost %")
        Slider(modifier = Modifier.sliderInfo("Lautstärke-Verstärkung", "$boost Prozent"), value = boost.toFloat(), valueRange = 100f..PlayerSettingsLogic.MAX_BOOST_PERCENT.toFloat(), onValueChange = {
            boost = (it / 10f).roundToInt() * 10
            PlayerSettings.setVolumeBoostPercent(c, boost)
        })
        }
    }
}
