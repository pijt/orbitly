package app.orbitly

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Versteckter Einstieg: langes Drücken auf die Überschrift öffnet den privaten Bereich. */
fun Modifier.privateEntry(context: Context): Modifier = this.pointerInput(Unit) {
    detectTapGestures(onLongPress = { PrivateHome.open(context) })
}

object PrivateHome {
    /** Öffnet den privaten Bereich (und schaltet den Privat-Modus ein). */
    fun open(context: Context) {
        context.startActivity(
            android.content.Intent(context, PrivateHomeActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    const val LAUNCHER_ALIAS = "app.orbitly.PrivateLauncher"

    fun launcherIconOn(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, LAUNCHER_ALIAS)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setLauncherIcon(context: Context, on: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, LAUNCHER_ALIAS),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
}

/**
 * Solange der Privat-Modus an ist, zeigt die Übersicht der letzten Apps kein Vorschaubild der Orbitly-Seiten
 * (ab Android 13). Beim Fortsetzen einer Seite wird der aktuelle Modus übernommen.
 */
private object PrivateRecentsGuard : Application.ActivityLifecycleCallbacks {
    private var installed = false

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!PrivateMode.active)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

class PrivateHomeActivity : ComponentActivity() {
    /** Zählt jedes Fortsetzen: der Dateimanager kann private Ordner inzwischen geändert haben. */
    private var resumes by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        PrivateMode.enter()
        PrivateRecentsGuard.install(application)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    PrivateHomeScreen(
                        onLeave = { PrivateMode.leaveAndClean(this@PrivateHomeActivity); finish() },
                        refresh = resumes,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!PrivateMode.active) {
            // Inzwischen woanders beendet (Dateimanager): hier nicht weiter „aktiv“ anzeigen, sondern sauber abschließen.
            PrivateMode.leaveAndClean(this)
            finish()
            return
        }
        resumes++
    }
}

@Composable
fun PrivateHomeScreen(onLeave: () -> Unit, refresh: Int = 0) {
    val ctx = LocalContext.current
    var folders by remember { mutableStateOf(PrivateAreas.all()) }
    LaunchedEffect(refresh) { folders = PrivateAreas.all() }
    var iconOn by remember { mutableStateOf(PrivateHome.launcherIconOn(ctx)) }
    var confirmClear by remember { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val path = runCatching {
                PrivateLogic.fromTreeDocId(
                    DocumentsContract.getTreeDocumentId(uri),
                    android.os.Environment.getExternalStorageDirectory().absolutePath,
                )
            }.getOrNull()
            if (path == null) {
                Toast.makeText(ctx, "Dieser Ordner lässt sich nicht als privat markieren. Wähle einen Ordner auf dem Gerät oder der Speicherkarte.", Toast.LENGTH_LONG).show()
            } else {
                PrivateAreas.add(ctx, path)
                folders = PrivateAreas.all()
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding(),
        contentPadding = PaddingValues(16.dp),
    ) {
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Privat", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(
                    "Der Privat-Modus ist an und bleibt an, auch wenn du diese Seite schließt. Er endet mit „Privat-Modus beenden“ oder wenn Orbitly neu startet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = onLeave, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Privat-Modus beenden") }
            }
        }
        item(key = "scope") {
            Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Was geschützt ist", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    "Orbitly führt Verläufe, Fortsetz-Positionen und Meistgenutzt jetzt getrennt. Kopierter Text kommt nicht in den Zwischenablage-Verlauf. " +
                        "Private Ordner und alles, was zu deinen Regeln passt, blendet Orbitly im normalen Betrieb aus.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("Was nicht geschützt ist", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    "Nichts wird verschlüsselt, verschoben oder mit einem Passwort gesichert. Andere Apps und ein angeschlossener Computer sehen die Dateien weiter. " +
                        "Benachrichtigungen zu Downloads, Kopieren und anderen Aufgaben können Dateinamen zeigen. Ordner auf Netzlaufwerken werden nicht ausgeblendet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (Build.VERSION.SDK_INT < 33) {
                    Text(
                        "Auf diesem Gerät kann die Übersicht der letzten Apps ein Vorschaubild der zuletzt gezeigten Seite enthalten.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        item(key = "apps") {
            Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Privat öffnen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                for (t in AppTarget.entries) {
                    OutlinedButton(
                        onClick = { if (!AppLaunch.open(ctx, t)) Toast.makeText(ctx, AppLaunchLogic.failureMessage(t), Toast.LENGTH_SHORT).show() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) { Text(t.label) }
                }
            }
        }
        item(key = "folders-head") {
            Text(
                "Private Ordner",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp, bottom = 4.dp).semantics { heading() },
            )
            Text(
                "Diese Ordner samt Unterordnern erscheinen im normalen Betrieb in keiner Dateiliste, Galerie, Bibliothek oder Suche von Orbitly. " +
                    "„Entfernen“ hebt nur die Markierung auf, der Ordner bleibt erhalten.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (folders.isEmpty()) {
            item(key = "folders-empty") { Text("Noch keine privaten Ordner. Tippe auf „Ordner hinzufügen“.", Modifier.padding(vertical = 8.dp)) }
        } else {
            items(folders, key = { "folder:$it" }) { f ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = { PrivateAreas.remove(ctx, f); folders = PrivateAreas.all() },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Markierung entfernen: $f" },
                    ) { Text("Entfernen") }
                }
                HorizontalDivider()
            }
        }
        item(key = "add") {
            OutlinedButton(
                onClick = { pick.launch(null) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp),
            ) { Text("Ordner hinzufügen") }
        }
        item(key = "hide-rules") { HideRulesPanel() }
        item(key = "icon") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp)
                    .heightIn(min = 56.dp)
                    .toggleable(value = iconOn, role = Role.Switch, onValueChange = { on -> PrivateHome.setLauncherIcon(ctx, on); iconOn = on }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Tarn-Symbol zeigen", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Legt in der App-Liste ein zusätzliches Symbol mit dem Namen „Notizen“ an, das direkt hierher führt.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = iconOn, onCheckedChange = null)
            }
        }
        item(key = "clear") {
            OutlinedButton(
                onClick = { confirmClear = true },
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp).heightIn(min = 56.dp),
            ) { Text("Privaten Verlauf löschen") }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Privaten Verlauf löschen?") },
            text = {
                Text(
                    "Gelöscht werden aus dem Privat-Modus: zuletzt gespielt, Fortsetz-Positionen, Meistgenutzt, zuletzt geöffnete Dateien und Ordner, offene Reiter im Dateimanager, Browser-Verlauf" +
                        (if (PrivateBrowser.supportsProfiles()) " und Cookies" else "") + ".\n\n" +
                        "Erhalten bleiben: deine Dateien, private Ordner und Regeln, private Lesezeichen und der normale Verlauf.\n\n" +
                        "Das lässt sich nicht rückgängig machen.",
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    PrivateMode.clearHistory(ctx)
                    PrivateBrowser.wipe()
                    confirmClear = false
                    Toast.makeText(ctx, "Privater Verlauf gelöscht", Toast.LENGTH_SHORT).show()
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } },
        )
    }
}
