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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** Knopf „Jetzt vergessen“ mit Rückfrage und Rückmeldung. */
@Composable
fun ForgetNowButton(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { ask = true },
        enabled = !busy,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) { Text(if (busy) "Wird vergessen …" else "Jetzt vergessen") }
    if (ask) {
        // Text gilt auch für die normalen Einstellungen: neutral halten.
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("Jetzt vergessen?") },
            text = {
                Text(
                    "Gelöscht werden Einträge zu ausgeblendeten Dateien, Ordnern und Webseiten aus: zuletzt gespielt, Fortsetz-Positionen, " +
                        "gemerkte Ton- und Untertitelspuren, Meistgenutzt, zuletzt geöffnete Dateien und Ordner, Browser-Verlauf " +
                        "und Zwischenablage-Verlauf (dort auch angeheftete).\n\n" +
                        "Erhalten bleiben: die Dateien selbst, Lesezeichen und alle übrigen Einträge.\n\n" +
                        "Das lässt sich nicht rückgängig machen.",
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    ask = false
                    busy = true
                    Forget.purgeAsync(ctx) { n ->
                        busy = false
                        val msg = when (n) {
                            Forget.FAILED -> "Vergessen hat nicht geklappt. Bitte versuche es noch einmal."
                            0 -> "Nichts zu vergessen."
                            1 -> "1 Eintrag vergessen."
                            else -> "$n Einträge vergessen."
                        }
                        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Vergessen") }
            },
            dismissButton = { TextButton(onClick = { ask = false }) { Text("Abbrechen") } },
        )
    }
}

/** Einstellungen: Bereich „Vergessen“ mit dem Knopf „Jetzt vergessen“. Kein Hinweis auf den versteckten Bereich. */
@Composable
fun ForgetSettingsPanel() {
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Vergessen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Entfernt Einträge zu ausgeblendeten Dateien, Ordnern und Webseiten aus allen Verläufen von Orbitly. Die Dateien selbst bleiben erhalten.",
            style = MaterialTheme.typography.bodySmall,
        )
        ForgetNowButton()
    }
}

/** Privater Bereich: Sichtbarkeitsregeln (Dateien, Namensmuster, Webseiten), Auto-Vergessen und „Jetzt vergessen“. */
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
                Toast.makeText(
                    ctx,
                    "Diese Datei lässt sich nicht ausblenden. Wähle sie in der Auswahl über den Gerätespeicher statt über „Zuletzt“, „Bilder“ oder „Downloads“.",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                HideRules.addFile(ctx, path)
                rules = HideRules.current()
            }
        }
    }

    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Im normalen Betrieb ausblenden", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Text(
            "Was zu einer Regel passt, zeigt Orbitly im normalen Betrieb in keiner Liste und keinem Verlauf. Die Dateien werden dabei nicht verändert, " +
                "andere Apps zeigen sie weiter. „Entfernen“ löscht nur die Regel, nie die Datei.",
            style = MaterialTheme.typography.bodySmall,
        )

        RuleBlock(
            title = "Einzelne Dateien",
            hint = "Wird die Datei umbenannt oder verschoben, gilt die Regel nicht mehr.",
            items = rules.files,
            onRemove = { HideRules.removeFile(ctx, it); rules = HideRules.current() },
            addLabel = "Datei hinzufügen",
            onAddClick = { pickFile.launch(arrayOf("*/*")) },
        )
        RuleBlock(
            title = "Dateinamen-Muster",
            hint = "Beispiele:\n" +
                "geheim – alles mit „geheim“ im Namen\n" +
                ".mkv – alles, was auf .mkv endet\n" +
                "Urlaub*.jpg – Urlaub1.jpg, Urlaub-Strand.jpg …\n" +
                "* steht für beliebig viele Zeichen, ? für genau eines. Groß- und Kleinschreibung ist egal.",
            items = rules.patterns,
            onRemove = { HideRules.removePattern(ctx, it); rules = HideRules.current() },
            addLabel = "Muster hinzufügen",
            onAddText = { HideRules.addPattern(ctx, it); rules = HideRules.current() },
            describe = { HideRulesLogic.describePattern(it) },
            isBroad = { HideRulesLogic.isBroadPattern(it) },
            broadText = "Das Muster ist sehr weit gefasst. Orbitly blendet dann im normalen Betrieb sehr viele oder alle Dateien aus, " +
                "und „Vergessen“ löscht deren Einträge aus den Verläufen.",
        )
        RuleBlock(
            title = "Webseiten",
            hint = "Beispiel: beispiel.de – gilt auch für www.beispiel.de und alle anderen Adressen davor. Betrifft Verlauf, Lesezeichen und Vorschläge im Browser.",
            items = rules.domains,
            onRemove = { HideRules.removeDomain(ctx, it); rules = HideRules.current() },
            addLabel = "Webseite hinzufügen",
            onAddText = { HideRules.addDomain(ctx, it); rules = HideRules.current() },
            isValid = { HideRulesLogic.isValidDomain(it) },
            invalidText = "Das ist keine Webadresse. Gib sie so ein: beispiel.de",
            isBroad = { HideRulesLogic.isBroadDomain(it) },
            broadText = "Ohne Punkt trifft die Regel alle Webseiten mit dieser Endung. Orbitly blendet sie im normalen Betrieb aus, " +
                "und „Vergessen“ löscht sie aus dem Browser-Verlauf.",
        )

        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .heightIn(min = 56.dp)
                .toggleable(value = auto, role = Role.Switch, onValueChange = { on -> HideRules.setAutoForget(ctx, on); auto = on }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Beim Verlassen automatisch vergessen", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Löscht beim Beenden des Privat-Modus und bei jedem Start von Orbitly alles, was zu deinen Regeln und privaten Ordnern passt, " +
                        "aus den normalen Verläufen. Dateien, Lesezeichen und der private Verlauf bleiben.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = auto, onCheckedChange = null)
        }
        ForgetNowButton()
    }
}

@Composable
private fun RuleBlock(
    title: String,
    hint: String,
    items: List<String>,
    onRemove: (String) -> Unit,
    addLabel: String,
    onAddClick: (() -> Unit)? = null,
    onAddText: ((String) -> Unit)? = null,
    describe: (String) -> String = { "" },
    isValid: (String) -> Boolean = { true },
    invalidText: String = "",
    isBroad: (String) -> Boolean = { false },
    broadText: String = "",
) {
    var text by rememberSaveable { mutableStateOf("") }
    var askBroad by remember { mutableStateOf(false) }
    val broad = text.isNotBlank() && isValid(text) && isBroad(text)
    val invalid = text.isNotBlank() && !isValid(text)

    fun submit() {
        when {
            onAddText == null || text.isBlank() || invalid -> Unit
            broad -> askBroad = true
            else -> { onAddText(text); text = "" }
        }
    }

    Column(Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
        Text(hint, style = MaterialTheme.typography.bodySmall)
        if (items.isEmpty()) Text("Noch keine Einträge.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        for (item in items) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item, style = MaterialTheme.typography.bodyMedium)
                    if (isBroad(item)) {
                        Text("Achtung: sehr weit gefasst", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    onClick = { onRemove(item) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Regel entfernen: $item" },
                ) { Text("Entfernen") }
            }
            HorizontalDivider()
        }
        if (onAddText != null) {
            val note = when {
                invalid -> invalidText
                broad -> listOf(describe(text), "Achtung: sehr weit gefasst.").filter { it.isNotEmpty() }.joinToString(" ")
                text.isNotBlank() -> describe(text)
                else -> ""
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                isError = invalid || broad,
                label = { Text(title) },
                supportingText = if (note.isEmpty()) null else ({ Text(note) }),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        OutlinedButton(
            onClick = { if (onAddClick != null) onAddClick() else submit() },
            enabled = onAddClick != null || (text.isNotBlank() && !invalid),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp),
        ) { Text(addLabel) }
    }
    if (askBroad && onAddText != null) {
        AlertDialog(
            onDismissRequest = { askBroad = false },
            title = { Text("„${text.trim()}“ wirklich hinzufügen?") },
            text = { Text(broadText, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { askBroad = false; onAddText(text); text = "" }) { Text("Trotzdem hinzufügen") }
            },
            dismissButton = { TextButton(onClick = { askBroad = false }) { Text("Abbrechen") } },
        )
    }
}
