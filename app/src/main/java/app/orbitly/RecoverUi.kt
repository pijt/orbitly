package app.orbitly

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Zählt bei jeder Rückkehr auf die Seite hoch, z. B. nach einer Systemfrage oder den Einstellungen. */
@Composable
internal fun recResumeCount(): Int {
    var count by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) count++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return count
}

@Composable
internal fun RecHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

@Composable
internal fun RecTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
    )
}

/** Meldung, die TalkBack von selbst vorliest. */
@Composable
internal fun RecMessage(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun RecPage(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        RecTitle(title)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun RecoverScreen(onLeave: () -> Unit) {
    val stage by RecControl.stage.collectAsState()
    // Suche und Funde bleiben beim Verlassen erhalten; aus den Vorstufen geht es einen Schritt zurück.
    BackHandler(enabled = stage !is RecStage.Start && stage !is RecStage.Search) {
        if (stage is RecStage.Devices) RecControl.showStart() else RecControl.showDevices()
    }
    when (val s = stage) {
        is RecStage.Start -> RecStartPage(s.message)
        is RecStage.Devices -> RecDevicesPage(s)
        is RecStage.Eject -> RecEjectPage(s.info)
        is RecStage.Opening -> RecPage(s.info?.title ?: "Abbilddatei") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text("Wird geöffnet …")
            }
            TextButton(onClick = { RecControl.showStart() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
        }
        is RecStage.Permission -> RecPermissionPage(s.info)
        is RecStage.Choose -> RecChoosePage(s.opened)
        is RecStage.Search -> RecSearchPage(s.session, onLeave)
    }
}

@Composable
private fun RecStartPage(message: String?) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) RecControl.openImage(context, uri)
    }
    val resumed = recResumeCount()
    var useShell by rememberSaveable { mutableStateOf(true) }
    val allFiles = remember(resumed) { FileSettings.allFilesAccess() }
    RecPage("Gelöschte Dateien wiederherstellen") {
        message?.let { RecMessage(it) }
        Text(RecTexts.STOP_USING, style = MaterialTheme.typography.titleSmall)
        Text(RecTexts.EXTERNAL)
        Text(RecTexts.INTERNAL)
        Text("${RecTexts.NO_PROMISE} ${RecTexts.READ_ONLY}")

        Button(onClick = { RecControl.startLeftovers(context, useShell) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Reste auf diesem Gerät suchen")
        }
        if (!allFiles) {
            Text("Ohne „Zugriff auf alle Dateien“ findet die Suche nach Resten nur wenig.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { FileSettings.openAllFilesAccess(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Zugriff erlauben")
            }
        }
        RecShellOption(resumed, useShell, onUse = { useShell = it })
        HorizontalDivider()
        Button(onClick = { RecControl.showDevices() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("USB-Stick oder SD-Karte durchsuchen")
        }
        Button(
            onClick = {
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (e: android.content.ActivityNotFoundException) {
                    Toast.makeText(context, "Auf diesem Gerät fehlt die Dateiauswahl.", Toast.LENGTH_LONG).show()
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Abbilddatei öffnen") }
        Text(
            "Ein Abbild ist die vollständige Kopie eines Datenträgers in einer Datei, z. B. .img, .dd oder .bin.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Shizuku als Zusatz zur Suche nach Resten: Zustand, Nutzen, nächster Schritt. */
@Composable
private fun RecShellOption(resumed: Int, use: Boolean, onUse: (Boolean) -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<RecShellState?>(null) }
    LaunchedEffect(resumed) {
        // Shizuku meldet sich nach dem Öffnen der Seite oder nach der Erlaubnis manchmal erst kurz verzögert.
        repeat(5) {
            state = withContext(Dispatchers.IO) { RecControl.gateway.shellState(context) }
            delay(1000)
        }
    }
    RecHeading("Zusätzlich mit Shizuku")
    Text(RecTexts.SHELL_USE, style = MaterialTheme.typography.bodySmall)
    val s = state
    val ready = s == RecShellState.READY
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = ready && use, enabled = ready, role = Role.Switch, onValueChange = onUse),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Mit Shizuku suchen", Modifier.weight(1f))
        Switch(checked = ready && use, onCheckedChange = null, enabled = ready)
    }
    Text(if (s == null) "Wird geprüft …" else RecTexts.shellState(s))
    val action = s?.let { RecTexts.shellAction(it) }
    if (s != null && action != null) {
        OutlinedButton(onClick = { recShellStep(context, s) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
    }
}

private fun recShellStep(context: Context, state: RecShellState) {
    val intent = when (state) {
        RecShellState.NOT_INSTALLED -> Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))
        RecShellState.NOT_RUNNING -> context.packageManager.getLaunchIntentForPackage(ShizukuGuide.PACKAGE)
        RecShellState.NOT_ALLOWED -> {
            RecControl.gateway.requestShell()
            return
        }
        RecShellState.READY -> return
    }
    val started = intent != null && runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    if (!started) Toast.makeText(context, "Das ließ sich nicht öffnen. Bitte die Shizuku-App selbst öffnen.", Toast.LENGTH_LONG).show()
}

@Composable
private fun RecDevicesPage(stage: RecStage.Devices) {
    val context = LocalContext.current
    val resumed = recResumeCount()
    var reload by remember { mutableIntStateOf(0) }
    var list by remember { mutableStateOf<List<RecSourceInfo>?>(null) }
    // Mit [stage]: Nach jedem Öffnungsversuch neu laden, etwa wenn ein Leser mehrere Karten gemeldet hat.
    LaunchedEffect(stage, resumed, reload) {
        list = null
        list = withContext(Dispatchers.IO) { runCatching { RecControl.gateway.sources(context) }.getOrDefault(emptyList()) }
    }
    RecPage("USB-Stick oder SD-Karte") {
        stage.message?.let { RecMessage(it) }
        Text(RecTexts.STOP_USING)
        val sources = list
        when {
            sources == null -> Text("Datenträger werden gesucht …")
            sources.isEmpty() -> Text(
                "Kein Datenträger gefunden. Stecke einen USB-Stick oder eine SD-Karte im USB-Kartenleser an und tippe auf „Neu prüfen“.",
            )
            else -> sources.forEach { info ->
                HorizontalDivider()
                RecHeading(info.title)
                if (info.sizeBytes > 0) Text(ProgressFormat.bytes(info.sizeBytes), style = MaterialTheme.typography.bodySmall)
                val blocked = info.blockedReason
                if (blocked != null) Text("Nicht nutzbar: $blocked")
                else Button(onClick = { RecControl.choose(context, info) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Durchsuchen") }
            }
        }
        HorizontalDivider()
        OutlinedButton(onClick = { reload++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Neu prüfen") }
        TextButton(onClick = { RecControl.showStart() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Zurück") }
    }
}

/** Pflichtschritt vor dem Öffnen einer USB-Quelle. */
@Composable
private fun RecEjectPage(info: RecSourceInfo) {
    val context = LocalContext.current
    RecPage(info.title) {
        RecHeading("Zuerst auswerfen")
        Text(RecUsbTexts.BEFORE_OPEN)
        Text(RecUsbTexts.AFTER_CLOSE)
        OutlinedButton(onClick = { recOpenStorageSettings(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Speicher-Einstellungen öffnen")
        }
        Button(onClick = { RecControl.open(context, info) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Ist ausgeworfen, weiter")
        }
        TextButton(onClick = { RecControl.showDevices() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
    }
}

private fun recOpenStorageSettings(context: Context) {
    val opened = listOf(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_SETTINGS).any { action ->
        runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
    if (!opened) Toast.makeText(context, "Bitte die Android-Einstellungen selbst öffnen und dort „Speicher“ wählen.", Toast.LENGTH_LONG).show()
}

@Composable
private fun RecPermissionPage(info: RecSourceInfo) {
    val context = LocalContext.current
    val resumed = recResumeCount()
    var denied by remember { mutableStateOf(false) }
    // War schon ein anderes USB-Gerät erlaubt, sagt die Abfrage nichts aus: dann geht es mit „Weiter“ voran.
    val otherAllowed = remember { RecControl.usbAllowed(context) }
    LaunchedEffect(resumed) {
        denied = false
        if (info.type != RecSourceType.USB_STORAGE || otherAllowed) return@LaunchedEffect
        // Während der Frage geduldig warten, nach der Rückkehr nur kurz.
        repeat(if (resumed > 1) 6 else 240) {
            if (RecControl.usbAllowed(context)) {
                RecControl.open(context, info)
                return@LaunchedEffect
            }
            delay(500)
        }
        denied = true
    }
    RecPage(info.title) {
        Text("Android fragt, ob Orbitly auf den Datenträger zugreifen darf. Bitte erlauben.")
        if (denied) RecMessage("Bisher liegt keine Erlaubnis vor. Ohne sie kann Orbitly den Datenträger nicht lesen.")
        Button(onClick = { RecControl.open(context, info) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (denied) "Noch einmal fragen" else "Weiter")
        }
        TextButton(onClick = { RecControl.showDevices() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecChoosePage(opened: RecOpened) {
    val context = LocalContext.current
    var names by rememberSaveable { mutableStateOf(RecKind.entries.map { it.name }) }
    val kinds = RecKind.entries.filter { it.name in names }.toSet()
    RecPage(opened.info.title) {
        // Die Größe aus der Liste kann 0 sein; nach dem Öffnen ist sie bekannt.
        Text("Größe: ${ProgressFormat.bytes(opened.source.sizeBytes)}")
        opened.volumes.take(16).forEach { Text(RecTexts.volume(it), style = MaterialTheme.typography.bodySmall) }
        if (!opened.quickPossible) Text(RecTexts.UNKNOWN_SYSTEM)

        RecHeading("Welche Dateien?")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecKind.entries.forEach { k ->
                FilterChip(
                    selected = k in kinds,
                    onClick = { names = if (k.name in names) names - k.name else names + k.name },
                    label = { Text((if (k in kinds) "✓ " else "") + k.label) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        if (kinds.isEmpty()) RecMessage("Bitte mindestens eine Art auswählen.")

        if (opened.quickPossible) {
            RecHeading(RecTexts.QUICK)
            Text(RecTexts.QUICK_HELP)
            Button(
                enabled = kinds.isNotEmpty(),
                onClick = { RecControl.startSearch(context, opened, thorough = false, kinds = kinds) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("Schnell suchen") }
        }
        RecHeading(RecTexts.THOROUGH)
        Text(RecTexts.THOROUGH_HELP)
        Button(
            enabled = kinds.isNotEmpty(),
            onClick = { RecControl.startSearch(context, opened, thorough = true, kinds = kinds) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Gründlich suchen") }
        TextButton(onClick = { RecControl.showDevices() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
    }
}
