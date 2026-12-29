package app.orbitly

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** Bereiche der Startseite, in der Reihenfolge wie bei fooView. */
enum class SettingsSection(val title: String) {
    PERMISSIONS("Berechtigungen"),
    FLOW_BUTTON("Flow-Button"),
    WINDOW("Fenster"),
    GESTURES("Gesten"),
    CLIPBOARD("Zwischenablage"),
    BROWSER("Browser"),
    FILES("Dateien"),
    PLAYER("Player"),
    APPEARANCE("Aussehen"),
    BACKUP("Sicherung"),
}

fun isNotificationGranted(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

/** Reine Prüfung, ob [component] in der Liste der aktivierten Bedienungshilfen steht (Format "a/b:c/d"). */
fun isServiceListed(enabledServices: String?, flatName: String, shortName: String): Boolean {
    if (enabledServices.isNullOrEmpty()) return false
    return enabledServices.split(':').any {
        it.equals(flatName, ignoreCase = true) || it.equals(shortName, ignoreCase = true)
    }
}

fun isAccessibilityEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    )
    val component = ComponentName(context, FloatAccessibilityService::class.java)
    return isServiceListed(enabled, component.flattenToString(), component.flattenToShortString())
}

/** Schaltet [name] in der Komma-Liste [list] ein/aus. */
fun toggled(list: String, name: String): String {
    val items = list.split(',').filter { it.isNotEmpty() }
    return (if (name in items) items - name else items + name).joinToString(",")
}

@Composable
fun SettingsScreen(
    refresh: Int,
    onRequestNotifications: () -> Unit,
    jump: SettingsJump.Target? = null,
    notificationsDenied: Boolean = false,
) {
    val context = LocalContext.current

    // refresh wird nur gelesen, damit die Prüfungen nach onResume neu laufen
    @Suppress("UNUSED_EXPRESSION") refresh
    val overlayOk = Settings.canDrawOverlays(context)
    val notificationsOk = isNotificationGranted(context)
    val a11yOk = isAccessibilityEnabled(context)
    val shizukuOk = ShizukuBridge.hasPermission()
    var query by rememberSaveable { mutableStateOf("") }
    var openName by rememberSaveable { mutableStateOf("") } // Name des geöffneten Bereichs, leer = Übersicht
    var pickedGroup by rememberSaveable { mutableStateOf("") } // Abschnitt aus einem Suchtreffer, leer = keiner
    var recent by remember { mutableStateOf(SettingsRecent.load(context)) }
    val open = settingsSectionOrNull(openName)
    LaunchedEffect(jump) { if (jump != null) { openName = jump.section.name; pickedGroup = "" } }
    // Merkt den geöffneten Bereich für "Zuletzt geöffnet"
    LaunchedEffect(openName) { settingsSectionOrNull(openName)?.let { recent = SettingsRecent.record(context, it) } }
    fun openSection(s: SettingsSection, group: String = "") { pickedGroup = group; openName = s.name }
    val jumpGroup = pickedGroup.ifBlank { null } ?: jump?.takeIf { it.section == open }?.group
    val running = OverlayBus.running
    val capturing = OverlayBus.capturing
    val missing = listOf(overlayOk, notificationsOk, a11yOk).count { !it }

    BackHandler(enabled = open == null && query.isNotEmpty()) { query = "" }
    BackHandler(enabled = open != null) { openName = ""; pickedGroup = "" }
    // Eigene Scroll-Lage je Bereich: ein Bereich beginnt oben, die Übersicht bleibt, wo sie war.
    val overviewScroll = rememberScrollState()
    val sectionScroll = key(openName) { rememberScrollState() }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(if (open == null) overviewScroll else sectionScroll)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (open != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { openName = ""; pickedGroup = "" }, modifier = Modifier.heightIn(min = 48.dp)) { Text("‹ Zurück") }
                Text(settingsHeaderTitle(open), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            }
            SettingsSectionBody(
                section = open,
                overlayOk = overlayOk,
                notificationsOk = notificationsOk,
                a11yOk = a11yOk,
                shizukuOk = shizukuOk,
                notificationsDenied = notificationsDenied,
                running = running,
                capturing = capturing,
                onRequestNotifications = onRequestNotifications,
                jumpTo = jumpGroup,
            )
        } else {
            Text(settingsHeaderTitle(null), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            SettingsQueryField(query = query, label = "Einstellungen durchsuchen", onChange = { query = it })
            if (query.isBlank()) SettingsStartCard(overlayOk = overlayOk, running = running)
            val searching = query.isNotBlank()
            val shown = settingsOrdered(query)
            val groupHits = settingsGroupHits(query)
            if (shown.isEmpty() && groupHits.isEmpty()) {
                Text("Keine Einstellung gefunden.", style = MaterialTheme.typography.bodyMedium)
                SettingsHint("Versuche ein kürzeres oder anderes Wort.")
            } else if (searching) {
                shown.forEach { s ->
                    SettingsTile(s, if (s == SettingsSection.PERMISSIONS) permissionsHint(missing) else null, settingsHitArea(s)) { openSection(s) }
                }
                groupHits.forEach { hit ->
                    SettingsGroupHitTile(hit) { openSection(hit.section, hit.group.id) }
                }
            } else {
                val recentSections = SettingsRecent.parse(recent)
                if (recentSections.isNotEmpty()) {
                    Text("Zuletzt geöffnet", Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    recentSections.forEach { s ->
                        androidx.compose.material3.HorizontalDivider()
                        SettingsTile(s, if (s == SettingsSection.PERMISSIONS) permissionsHint(missing) else null) { openSection(s) }
                    }
                }
                SettingsTileGroup.entries.forEach { g ->
                    Text(g.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    g.sections.forEach { s ->
                        androidx.compose.material3.HorizontalDivider()
                        SettingsTile(s, if (s == SettingsSection.PERMISSIONS) permissionsHint(missing) else null) { openSection(s) }
                    }
                }
                InfoFooter()
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Inhalt eines einzelnen Bereichs (bisher der ausgeklappte Teil). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsSectionBody(
    section: SettingsSection,
    overlayOk: Boolean,
    notificationsOk: Boolean,
    a11yOk: Boolean,
    shizukuOk: Boolean,
    notificationsDenied: Boolean,
    running: Boolean,
    capturing: Boolean,
    onRequestNotifications: () -> Unit,
    jumpTo: String? = null,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(settingsSummary(section), style = MaterialTheme.typography.bodyMedium)
        when (section) {
            SettingsSection.PERMISSIONS -> {
            SettingsPermissionsPanel(
                overlayOk = overlayOk,
                notificationsOk = notificationsOk,
                a11yOk = a11yOk,
                shizukuOk = shizukuOk,
                notificationsDenied = notificationsDenied,
                onRequestNotifications = onRequestNotifications,
            )
            }
            SettingsSection.FLOW_BUTTON -> {
            Button(
                onClick = { settingsToggleButton(context, running) },
                enabled = overlayOk || running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (running) "Schwebenden Button beenden" else "Schwebenden Button starten")
            }
            if (!overlayOk) {
                Text(
                    "Zum Starten fehlt das Recht „Über anderen Apps anzeigen“.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(onClick = { settingsOpenOverlayAccess(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Erlaubnis öffnen")
                }
            }
            SwitchRow("Button auf Berechtigungsseiten ausblenden", AppSettings.autoHide, hint = "Der schwebende Button verschwindet, solange eine Berechtigungsseite offen ist. Android lässt dort sonst manche Knöpfe nicht zu.") {
                AppSettings.setAutoHide(context, it)
            }
            if (AppSettings.autoHide && !a11yOk) {
                SettingsNeedsAccessibility("Wirkt erst, wenn die Bedienungshilfe eingeschaltet ist.")
            }
            FlowSettingsPanel(jumpTo = jumpTo, capture = { CaptureSettings(capturing) })
            }
            SettingsSection.WINDOW -> {
            WindowSettingsPanel(jumpTo)
            }
            SettingsSection.GESTURES -> {
            GestureSettingsSection(jumpTo)
            }
            SettingsSection.CLIPBOARD -> {
            Text(
                "Der Verlauf zeichnet auf, solange der schwebende Button läuft. Einträge bleiben, bis du sie löschst oder eine eingestellte Aufbewahrung abläuft. Als sensibel markierte Einträge (zum Beispiel aus Passwortmanagern) werden nicht gespeichert. Im Hauptfenster siehst du die letzten 100 Einträge.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = { context.startActivity(Intent(context, ClipboardActivity::class.java)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Verlauf mit Suche öffnen")
            }
            }
            SettingsSection.BROWSER -> {
            BrowserSettingsSection(jumpTo)
            }
            SettingsSection.FILES -> {
            OutlinedButton(
                onClick = { context.startActivity(Intent(context, FileManagerActivity::class.java)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Dateimanager öffnen") }
            FileSettingsPanel(jumpTo)
            }
            SettingsSection.PLAYER -> {
            OutlinedButton(
                onClick = { context.startActivity(Intent(context, MediaEditorActivity::class.java)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Komprimieren / Schneiden öffnen") }
            PlayerSettingsPanel(jumpTo)
            OutlinedButton(
                onClick = { context.startActivity(Intent(context, MediaLibraryActivity::class.java)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Medienbibliothek öffnen") }
            }
            SettingsSection.APPEARANCE -> {
            SettingsHeading("Hell oder dunkel")
            SettingsHint("„System“ richtet sich nach der Einstellung deines Geräts.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = AppSettings.themeMode == mode,
                        onClick = { AppSettings.setThemeMode(context, mode) },
                        label = { Text(mode.label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            SettingsHeading("Akzentfarbe")
            SettingsHint("Farbe für Knöpfe, Überschriften und den schwebenden Button.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Accent.entries.forEach { accent ->
                    FilterChip(
                        selected = AppSettings.accent == accent,
                        onClick = { AppSettings.setAccent(context, accent) },
                        label = { Text(accent.label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            }
            SettingsSection.BACKUP -> {
            BackupPanel()
            ForgetSettingsPanel()
            }
        }
    }
}

/** Screenshot-Dienst, Aufnahme und die Schalter dazu (Abschnitt „Screenshot und Aufnahme“). */
@Composable
private fun CaptureSettings(capturing: Boolean) {
    val context = LocalContext.current
    SettingsHeading("Screenshot und Aufnahme")
    SettingsHint(
        "Der Screenshot-Dienst hält den Bildschirm bereit. Android fragt dafür einmal nach der Erlaubnis, danach geht ein Screenshot sofort. Welche Geste ihn auslöst, legst du unter „Gesten“ fest.",
    )
    Button(
        onClick = {
            if (capturing) {
                context.startService(
                    Intent(context, CaptureService::class.java).setAction(CaptureService.ACTION_STOP),
                )
            } else {
                context.startActivity(Intent(context, CaptureRequestActivity::class.java))
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(if (capturing) "Screenshot-Dienst beenden" else "Screenshot-Dienst starten")
    }
    if (!capturing) SettingsHint("Serie und Bildschirmaufnahme gehen erst, wenn der Screenshot-Dienst läuft.")
    RecordingSettingsPanel()
    OutlinedButton(
        onClick = {
            val service = CaptureService.instance
            if (service != null) {
                if (service.isRecording) service.stopRecording() else service.startRecording()
            }
        },
        enabled = capturing,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(if (OverlayBus.recording) "Bildschirmaufnahme stoppen" else "Bildschirmaufnahme starten")
    }
    SwitchRow("App-Symbol im Screenshot", AppSettings.watermark, hint = "Setzt das Symbol der gezeigten App als Wasserzeichen ins Bild.") {
        AppSettings.setWatermark(context, it)
    }
    SwitchRow("Screenshot vor dem Speichern ansehen", AppSettings.confirmScreenshot, hint = "Du siehst eine Vorschau und bestätigst, bevor der Screenshot gespeichert wird.") {
        AppSettings.setConfirmScreenshot(context, it)
    }
    SwitchRow("Button während der Aufnahme ausblenden", AppSettings.hideDuringRecording, hint = "Der schwebende Button ist im Video nicht zu sehen.") {
        AppSettings.setHideDuringRecording(context, it)
    }
}

/**
 * Schalter-Zeile: die ganze Zeile ist die Tippfläche (mindestens 56 dp hoch), optional mit kurzer Beschreibung darunter.
 * Die Bedienungshilfe liest Beschriftung, Beschreibung und Zustand als einen Schalter.
 */
@Composable
fun SwitchRow(label: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Ganz unten in den Einstellungen: installierte Version der App. */
@Composable
fun InfoFooter() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val text = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "Version ${info.versionName} (Build ${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
        }.getOrDefault("Version unbekannt")
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.HorizontalDivider()
        Text("Info", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text("Orbitly", style = MaterialTheme.typography.bodyLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
