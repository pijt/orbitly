package app.orbitly

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.roundToInt

/** Abschnitte der Browser-Einstellungen (Sprungziele und Suchbegriffe). */
val BrowserSettingsGroups = listOf(
    SettingsGroup("darstellung", "Darstellung", listOf("textgröße", "zoom", "desktop", "suchmaschine", "startseite", "homepage", "google", "duckduckgo")),
    SettingsGroup("leisten", "Leisten & Platz", listOf("kompakt", "ausblenden", "scrollen", "vollbild", "tab-leiste", "tabs")),
    SettingsGroup("inhalte", "Inhalte", listOf("werbeblocker", "adblock", "filterliste", "übersetzen", "sprache")),
    SettingsGroup("datenschutz", "Datenschutz", listOf("cookies", "drittanbieter")),
    SettingsGroup("downloads", "Downloads", listOf("download", "ordner", "pfad", "fragen", "speicherort")),
)

/** Einstellungen des Browsers auf dem Startscreen. [jumpTo] ist die Id eines Abschnitts aus [BrowserSettingsGroups]. */
@Composable
fun BrowserSettingsSection(jumpTo: String? = null) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var updating by remember { mutableStateOf(false) }

    val find = rememberSettingsFind(BrowserSettingsGroups, jumpTo)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSearchField(find)
        SettingsGroupBlock(find, "darstellung") {
        SectionTitle("Darstellung")
        Text("Textgröße: ${BrowserSettings.textZoom} %", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = BrowserSettings.textZoom.toFloat(),
            onValueChange = { BrowserSettings.updateTextZoom(it.roundToInt()) },
            valueRange = 50f..200f,
        )
        ToggleRow("Desktop-Ansicht standardmäßig", BrowserSettings.desktopDefault) {
            BrowserSettings.updateDesktopDefault(it)
        }
        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Suchmaschine: ${BrowserSettings.engine.label}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                SearchEngine.values().forEach { engine ->
                    DropdownMenuItem(
                        text = { Text(engine.label) },
                        onClick = {
                            BrowserSettings.updateEngine(engine)
                            menu = false
                        },
                    )
                }
            }
        }
        var customText by remember { mutableStateOf(BrowserSettings.customSearch) }
        val customValid = customText.isBlank() || BrowserSettings.isValidSearchTemplate(customText.trim())
        OutlinedTextField(
            value = customText,
            onValueChange = {
                customText = it
                if (it.isBlank() || BrowserSettings.isValidSearchTemplate(it.trim())) BrowserSettings.updateCustomSearch(it)
            },
            label = { Text("Eigene Suchmaschine (https://…/?q=%s, leer = aus)") },
            isError = !customValid,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = BrowserSettings.homepage,
            onValueChange = { BrowserSettings.updateHomepage(it) },
            label = { Text("Startseite (leer = Suchmaschine)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        }
        SettingsGroupBlock(find, "leisten") {
        SectionTitle("Leisten & Platz")
        ToggleRow("Kompakte Leisten", BrowserSettings.compact) { BrowserSettings.updateCompact(it) }
        ToggleRow("Leisten beim Scrollen ausblenden", BrowserSettings.autohideBars) { BrowserSettings.updateAutohideBars(it) }
        ToggleRow("Vollbild beim Lesen", BrowserSettings.fullscreenReading) { BrowserSettings.updateFullscreenReading(it) }
        ToggleRow("Tab-Leiste immer anzeigen", BrowserSettings.tabsAlways) { BrowserSettings.updateTabsAlways(it) }

        }
        SettingsGroupBlock(find, "inhalte") {
        SectionTitle("Inhalte")
        ToggleRow("Werbeblocker standardmäßig an", BrowserSettings.adblockDefault) {
            BrowserSettings.updateAdblockDefault(it)
        }
        OutlinedButton(
            enabled = !updating,
            onClick = {
                updating = true
                status = "Lade Filterliste …"
                AdBlocker.update(context) {
                    status = it
                    updating = false
                }
            },
        ) { Text("Filterliste aktualisieren (${AdBlocker.count} Einträge)") }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = BrowserSettings.translateLang,
            onValueChange = { BrowserSettings.updateTranslateLang(it.trim().lowercase()) },
            label = { Text("Übersetzen in (Sprachcode, z. B. de, en)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        }
        SettingsGroupBlock(find, "datenschutz") {
        SectionTitle("Datenschutz")
        ToggleRow("Drittanbieter-Cookies erlauben", BrowserSettings.thirdPartyCookies) {
            BrowserSettings.updateThirdPartyCookies(it)
        }

        }
        SettingsGroupBlock(find, "downloads") {
        SectionTitle("Downloads")
        val defaultDir = Downloader.defaultDir()
        Text(
            "Aktueller Ordner: " + BrowserSettings.downloadDir.ifBlank { defaultDir },
            style = MaterialTheme.typography.bodySmall,
        )
        var dirText by remember { mutableStateOf(BrowserSettings.downloadDir) }
        var picker by remember { mutableStateOf(false) }
        val dirValid = dirText.isBlank() || DownloadTargetLogic.cleanDir(dirText) != null
        OutlinedTextField(
            value = dirText,
            onValueChange = {
                dirText = it
                if (it.isBlank() || DownloadTargetLogic.cleanDir(it) != null) BrowserSettings.updateDownloadDir(it)
            },
            label = { Text("Download-Ordner (Pfad, leer = Standard)") },
            isError = !dirValid,
            supportingText = if (dirValid) null else ({ Text("Bitte einen absoluten Pfad angeben, z. B. /storage/emulated/0/Download") }),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ordner wählen …") }
            OutlinedButton(onClick = {
                dirText = ""
                BrowserSettings.updateDownloadDir("")
            }) { Text("Standard") }
        }
        ToggleRow("Vor jedem Download fragen", BrowserSettings.askBeforeDownload) {
            BrowserSettings.updateAskBeforeDownload(it)
        }
        if (picker) {
            FmFolderPicker(
                source = LocalFiles,
                startPath = DownloadTargetLogic.existingAncestor(
                    DownloadTargetLogic.cleanDir(dirText) ?: defaultDir,
                    { File(it).isDirectory },
                ),
                onPick = {
                    dirText = it
                    BrowserSettings.updateDownloadDir(it)
                    picker = false
                },
                onDismiss = { picker = false },
                title = "Download-Ordner wählen",
            )
        }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}
