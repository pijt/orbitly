package app.orbitly

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures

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

class PrivateHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        PrivateMode.enter()
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    PrivateHomeScreen(onLeave = { PrivateBrowser.wipe(); PrivateMode.leave(); Forget.purgeOnLeave(applicationContext); finish() })
                }
            }
        }
    }
}

@Composable
fun PrivateHomeScreen(onLeave: () -> Unit) {
    val ctx = LocalContext.current
    var folders by remember { mutableStateOf(PrivateAreas.all()) }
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
                Toast.makeText(ctx, "Dieser Ordner kann nicht als privat markiert werden.", Toast.LENGTH_LONG).show()
            } else {
                PrivateAreas.add(ctx, path)
                folders = PrivateAreas.all()
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Privat", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(
                    "Privat-Modus aktiv. Verlauf, Fortsetz-Positionen und Meistgenutzt werden getrennt gespeichert und tauchen im normalen Betrieb nicht auf.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item(key = "apps") {
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (t in AppTarget.entries) {
                    Button(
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
                "Diese Ordner erscheinen im normalen Betrieb in keiner Dateiliste, Galerie, Bibliothek oder Suche. Nur im Privat-Modus sind sie sichtbar.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (folders.isEmpty()) {
            item(key = "folders-empty") { Text("Noch keine privaten Ordner.", Modifier.padding(vertical = 8.dp)) }
        } else {
            items(folders, key = { it }) { f ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { PrivateAreas.remove(ctx, f); folders = PrivateAreas.all() }) { Text("Entfernen") }
                }
                HorizontalDivider()
            }
        }
        item(key = "add") {
            OutlinedButton(
                onClick = { pick.launch(null) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 8.dp),
            ) { Text("Ordner hinzufügen") }
        }
        item(key = "hide-rules") { HideRulesPanel() }
        item(key = "icon") {
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tarn-Icon im Launcher", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Zeigt ein zusätzliches Icon mit dem Namen „Notizen“, das direkt hierher führt.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = iconOn, onCheckedChange = { on -> PrivateHome.setLauncherIcon(ctx, on); iconOn = on })
            }
        }
        item(key = "clear") {
            OutlinedButton(
                onClick = { confirmClear = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 24.dp),
            ) { Text("Privaten Verlauf löschen") }
        }
        item(key = "leave") {
            Button(
                onClick = onLeave,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 8.dp),
            ) { Text("Privat-Modus beenden") }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Privaten Verlauf löschen?") },
            text = { Text("Zuletzt gespielt, Fortsetz-Positionen, Meistgenutzt und zuletzt geöffnete Dateien des Privat-Modus werden gelöscht.") },
            confirmButton = {
                TextButton(onClick = { PrivateMode.clearHistory(ctx); PrivateBrowser.wipe(); confirmClear = false }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } },
        )
    }
}
