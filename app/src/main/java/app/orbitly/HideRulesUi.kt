package app.orbitly

import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Knopf „Jetzt vergessen“ mit Rückmeldung. */
@Composable
fun ForgetNowButton(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = {
            busy = true
            Forget.purgeAsync(ctx) { n ->
                busy = false
                Toast.makeText(ctx, if (n == 0) "Nichts zu vergessen." else "$n Einträge vergessen.", Toast.LENGTH_SHORT).show()
            }
        },
        enabled = !busy,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text("Jetzt vergessen") }
}

/** Einstellungen: Bereich „Vergessen“ mit dem Knopf „Jetzt vergessen“. */
@Composable
fun ForgetSettingsPanel() {
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Vergessen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Entfernt aus Verläufen und Merkern alle Einträge, die zu den Sichtbarkeitsregeln des privaten Bereichs gehören " +
                "(zuletzt gespielt, Fortsetz-Positionen, Meistgenutzt, zuletzt geöffnete Dateien, Browser- und Zwischenablageverlauf). " +
                "Der private Verlauf bleibt unberührt.",
            style = MaterialTheme.typography.bodySmall,
        )
        ForgetNowButton()
    }
}

/** Privater Bereich: Sichtbarkeitsregeln (Dateien, Namensmuster, Domains), Auto-Vergessen und „Jetzt vergessen“. */
@Composable
fun HideRulesPanel() {
    val ctx = LocalContext.current
    HideRules.init(ctx)
    var rules by remember { mutableStateOf(HideRules.current()) }
    var auto by remember { mutableStateOf(HideRules.autoForget(ctx)) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val path = runCatching {
                PrivateLogic.fromTreeDocId(
                    DocumentsContract.getDocumentId(uri),
                    android.os.Environment.getExternalStorageDirectory().absolutePath,
                )
            }.getOrNull()
            if (path == null) {
                Toast.makeText(ctx, "Diese Datei kann nicht als unsichtbar markiert werden.", Toast.LENGTH_LONG).show()
            } else {
                HideRules.addFile(ctx, path)
                rules = HideRules.current()
            }
        }
    }

    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Im Normalbetrieb unsichtbar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Treffer erscheinen im normalen Betrieb in keiner Liste und keinem Verlauf, in keiner Orbitly-App. Nur im Privat-Modus sind sie sichtbar.",
            style = MaterialTheme.typography.bodySmall,
        )

        RuleBlock(
            title = "Einzelne Dateien",
            hint = null,
            items = rules.files,
            onRemove = { HideRules.removeFile(ctx, it); rules = HideRules.current() },
            addLabel = "Datei hinzufügen",
            onAddClick = { pickFile.launch(arrayOf("*/*")) },
        )
        RuleBlock(
            title = "Dateinamen-Muster",
            hint = "Mit * oder ?: ganzer Name (z. B. *.private.mp4). Mit Punkt am Anfang: Endung (z. B. .mkv). Sonst: Namensteil.",
            items = rules.patterns,
            onRemove = { HideRules.removePattern(ctx, it); rules = HideRules.current() },
            addLabel = "Muster hinzufügen",
            onAddText = { HideRules.addPattern(ctx, it); rules = HideRules.current() },
        )
        RuleBlock(
            title = "Browser-Domains",
            hint = "Gilt auch für Unterdomains (z. B. beispiel.de).",
            items = rules.domains,
            onRemove = { HideRules.removeDomain(ctx, it); rules = HideRules.current() },
            addLabel = "Domain hinzufügen",
            onAddText = { HideRules.addDomain(ctx, it); rules = HideRules.current() },
        )

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Beim Verlassen automatisch vergessen", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Entfernt beim Beenden des Privat-Modus und beim Start der App alle Treffer aus Verläufen und Merkern.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = auto, onCheckedChange = { on -> HideRules.setAutoForget(ctx, on); auto = on })
        }
        ForgetNowButton()
    }
}

@Composable
private fun RuleBlock(
    title: String,
    hint: String?,
    items: List<String>,
    onRemove: (String) -> Unit,
    addLabel: String,
    onAddClick: (() -> Unit)? = null,
    onAddText: ((String) -> Unit)? = null,
) {
    var text by remember { mutableStateOf("") }
    Column(Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall)
        if (items.isEmpty()) Text("Noch keine Einträge.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        for (item in items) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { onRemove(item) }) { Text("Entfernen") }
            }
            HorizontalDivider()
        }
        if (onAddText != null) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(title) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        OutlinedButton(
            onClick = {
                if (onAddClick != null) onAddClick()
                else if (onAddText != null && text.isNotBlank()) { onAddText(text); text = "" }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(top = 8.dp),
        ) { Text(addLabel) }
    }
}
