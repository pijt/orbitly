package app.orbitly

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.Locale
import kotlin.math.roundToInt

/** Was als Nächstes zu tun ist, damit der schwebende Button erscheint. */
enum class SettingsStartStep { OVERLAY, START, RUNNING }

/** Reine Texte und Entscheidungen der Einstellungsseiten (ohne Android, testbar). */
object SettingsBitsLogic {
    fun startStep(overlayOk: Boolean, running: Boolean): SettingsStartStep = when {
        running -> SettingsStartStep.RUNNING
        overlayOk -> SettingsStartStep.START
        else -> SettingsStartStep.OVERLAY
    }

    /**
     * Kurzanleitung aus der aktuellen Belegung, eine Zeile je Geste. Unbelegtes entfällt,
     * ebenso OPEN_PRIVATE: Die Startseite nennt diesen Bereich nicht.
     */
    fun gestureLines(actionFor: (Gesture) -> GestureAction): List<String> =
        listOf(Gesture.TAP, Gesture.DOUBLE_TAP, Gesture.LONG_PRESS)
            .map { it to actionFor(it) }
            .filter { (_, a) -> a != GestureAction.NONE && a != GestureAction.OPEN_PRIVATE }
            .map { (g, a) -> "${g.label}: ${a.label}" }

    /** Größenangabe ohne Fachmaß: Prozent der Voreinstellung. */
    fun percentOf(value: Int, default: Int): String = "${(value * 100f / default).roundToInt()} %"

    /** Millisekunden als Sekunden mit zwei Nachkommastellen ("0,30 s"). */
    fun seconds(ms: Int): String = String.format(Locale.GERMANY, "%.2f s", ms / 1000f)
}

/** Liest [read] beim Anzeigen und jedes Mal neu, wenn man aus den Systemeinstellungen zurückkommt. */
@Composable
fun <T> settingsResumeValue(read: () -> T): T {
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var value by remember { mutableStateOf(read()) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) value = read() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return value
}

private fun packageUri(context: Context): Uri = Uri.parse("package:${context.packageName}")

fun settingsOpenAppInfo(context: Context) {
    startSettingsSafely(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
        Intent(Settings.ACTION_SETTINGS),
    )
}

fun settingsOpenOverlayAccess(context: Context) {
    startSettingsSafely(
        context,
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri(context)),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
    )
}

fun settingsOpenAccessibility(context: Context) {
    startSettingsSafely(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
}

fun settingsOpenNotifications(context: Context) {
    startSettingsSafely(
        context,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context)),
    )
}

/** Überschrift eines Abschnitts; TalkBack kann von Überschrift zu Überschrift springen. */
@Composable
fun SettingsHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
}

@Composable
fun SettingsHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Steht direkt an einer Funktion, der die Bedienungshilfe fehlt: Hinweis und Weg dorthin. */
@Composable
fun SettingsNeedsAccessibility(text: String) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = { settingsOpenAccessibility(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Bedienungshilfe einschalten")
        }
    }
}

/** Regler mit Beschriftung und Wert; TalkBack liest [title] und [valueText] statt eines nackten Prozentwerts. */
@Composable
fun SettingsSlider(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onDone: () -> Unit = {},
    hint: String? = null,
    enabled: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        Text("$title: $valueText")
        if (hint != null) SettingsHint(hint)
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = valueText
            },
        )
    }
}

/** Suchfeld mit Knopf zum Leeren. */
@Composable
fun SettingsQueryField(query: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        trailingIcon = if (query.isEmpty()) null else {
            {
                IconButton(onClick = { onChange("") }) {
                    Text("✕", Modifier.clearAndSetSemantics { contentDescription = "Suche leeren" })
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Rückfrage vor einer Änderung, die sich nicht zurücknehmen lässt. */
@Composable
fun SettingsConfirm(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Zeile „Geste oder Zeichen → Aktion“: Die ganze Zeile öffnet die nach Gruppen gegliederte Auswahl. */
@Composable
fun SettingsActionRow(
    title: String,
    description: String?,
    current: GestureAction,
    modifier: Modifier = Modifier,
    onSelect: (GestureAction) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClickLabel = "Aktion ändern", role = Role.DropdownList) { expanded = true }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title)
                if (description != null) SettingsHint(description)
                Text(
                    "Aktion: ${current.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text("▾", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.titleLarge)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            GestureAction.grouped().forEach { (group, actions) ->
                Text(
                    group.label,
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                actions.forEach { action ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(if (action == current) "✓ ${action.label}" else action.label)
                                Text(action.description, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(action)
                        },
                        modifier = Modifier.semantics { selected = action == current },
                    )
                }
            }
        }
    }
}

/** Startet den Dienst des schwebenden Buttons oder beendet ihn. */
fun settingsToggleButton(context: Context, running: Boolean) {
    val intent = Intent(context, OverlayService::class.java)
    if (running) context.stopService(intent) else ContextCompat.startForegroundService(context, intent)
}

/** Oben auf der Startseite: der nächste Schritt bis zum laufenden Button, danach eine Kurzanleitung. */
@Composable
fun SettingsStartCard(overlayOk: Boolean, running: Boolean) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (SettingsBitsLogic.startStep(overlayOk = overlayOk, running = running)) {
                SettingsStartStep.OVERLAY -> {
                    StartTitle("So geht es los – Schritt 1 von 2")
                    Text("Orbitly legt einen schwebenden Button über deine Apps. Android braucht dafür deine Erlaubnis.")
                    Text("Tippe auf „Erlaubnis öffnen“, wähle in der Liste Orbitly und schalte den Schalter ein. Komm danach hierher zurück.")
                    Button(
                        onClick = { settingsOpenOverlayAccess(context) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Erlaubnis öffnen") }
                }
                SettingsStartStep.START -> {
                    StartTitle("So geht es los – Schritt 2 von 2")
                    Text("Starte den schwebenden Button. Er bleibt am Bildschirmrand sichtbar, auch wenn du andere Apps benutzt.")
                    Button(
                        onClick = { settingsToggleButton(context, running = false) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Schwebenden Button starten") }
                }
                SettingsStartStep.RUNNING -> {
                    StartTitle("Der schwebende Button läuft")
                    SettingsBitsLogic.gestureLines(AppSettings::actionFor).forEach { Text(it) }
                    SettingsHint("Ändern kannst du das unter „Gesten“, beenden unter „Flow-Button“.")
                }
            }
        }
    }
}

@Composable
private fun StartTitle(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

/** Bereich „Berechtigungen“: je Recht wofür, Status und der Weg zur passenden Systemseite. */
@Composable
fun SettingsPermissionsPanel(
    overlayOk: Boolean,
    notificationsOk: Boolean,
    a11yOk: Boolean,
    shizukuOk: Boolean,
    notificationsDenied: Boolean,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    val filesOk = settingsResumeValue { FileSettings.allFilesAccess() }
    val shizukuRuns = settingsResumeValue { ShizukuBridge.isAvailable() }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        StatusRow(
            title = "Über anderen Apps anzeigen",
            purpose = "Nötig für den schwebenden Button und die Fenster. Ohne dieses Recht startet der Button nicht.",
            ok = overlayOk,
            actionLabel = "Erlaubnis öffnen",
            note = "Erscheint eine Liste, wähle Orbitly und schalte den Schalter ein.",
            onManage = { settingsOpenOverlayAccess(context) },
            onAction = { settingsOpenOverlayAccess(context) },
        )
        StatusRow(
            title = "Benachrichtigungen",
            purpose = "Zeigt an, dass der schwebende Button läuft, und den Fortschritt von Dateiaufgaben.",
            ok = notificationsOk,
            actionLabel = if (notificationsDenied) "Einstellungen öffnen" else "Erlauben",
            note = if (notificationsDenied) "Android fragt nicht noch einmal. Schalte die Benachrichtigungen in den Einstellungen ein." else null,
            onManage = { settingsOpenNotifications(context) },
            onAction = { if (notificationsDenied) settingsOpenNotifications(context) else onRequestNotifications() },
        )
        StatusRow(
            title = "Bedienungshilfe",
            purpose = "Nötig für Zurück, Home, Übersicht, App-Wechsel, Schnelleinstellungen, lange Screenshots und das Ausblenden des Buttons auf Berechtigungsseiten.",
            ok = a11yOk,
            actionLabel = "Bedienungshilfe öffnen",
            note = "Tippe in der Liste auf „Orbitly Bedienungshilfe“ und schalte sie ein.",
            onManage = { settingsOpenAccessibility(context) },
            onAction = { settingsOpenAccessibility(context) },
        )
        if (!a11yOk && Build.VERSION.SDK_INT >= 33) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SettingsHint(
                    "Der Schalter ist grau oder gesperrt? Öffne die App-Info, tippe oben rechts auf die drei Punkte und dann auf „Eingeschränkte Einstellungen zulassen“. Versuche es danach noch einmal.",
                )
                OutlinedButton(onClick = { settingsOpenAppInfo(context) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("App-Info öffnen")
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            StatusRow(
                title = "Zugriff auf alle Dateien",
                purpose = "Damit der Dateimanager alle Ordner zeigt, nicht nur Medien und App-Ordner.",
                ok = filesOk,
                actionLabel = "Erlaubnis öffnen",
                optional = true,
                onManage = { FileSettings.openAllFilesAccess(context) },
                onAction = { FileSettings.openAllFilesAccess(context) },
            )
        }
        val shizukuApp = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        StatusRow(
            title = "Shizuku",
            purpose = "Zusatz-App für Fortgeschrittene. Nur nötig, um andere Apps zu beenden und geschützte Ordner zu öffnen.",
            ok = shizukuOk,
            actionLabel = when {
                shizukuRuns -> "Erlauben"
                shizukuApp != null -> "Shizuku öffnen"
                else -> null
            },
            note = when {
                shizukuRuns -> null
                shizukuApp != null -> "Shizuku läuft nicht. Starte dort den Dienst, komm hierher zurück und tippe auf „Erlauben“."
                else -> "Die App Shizuku ist nicht installiert. Alles andere funktioniert auch ohne sie."
            },
            optional = true,
            onAction = {
                if (shizukuRuns) ShizukuBridge.requestPermission()
                else if (shizukuApp != null) startSettingsSafely(context, shizukuApp)
            },
        )
    }
}

private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

/** Ein Recht: Name, wofür, Status als Text und der Knopf zur passenden Stelle. */
@Composable
fun StatusRow(
    title: String,
    purpose: String,
    ok: Boolean,
    actionLabel: String?,
    note: String? = null,
    optional: Boolean = false,
    onManage: (() -> Unit)? = null,
    onAction: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text(purpose, style = MaterialTheme.typography.bodyMedium)
        Text(
            when {
                ok -> "✓ Erteilt"
                optional -> "Nicht erteilt (freiwillig)"
                else -> "✕ Fehlt"
            },
            style = MaterialTheme.typography.labelLarge,
            color = when {
                ok -> MaterialTheme.colorScheme.primary
                optional -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.error
            },
        )
        if (ok) {
            if (onManage != null) {
                TextButton(
                    onClick = onManage,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$title ändern" },
                ) { Text("Ändern") }
            }
        } else {
            if (note != null) SettingsHint(note)
            if (actionLabel != null) {
                OutlinedButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(actionLabel) }
            }
        }
    }
}
