package app.orbitly

import androidx.compose.foundation.layout.heightIn
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Einheit der Dateigrößen-Anzeige. */
enum class FmSizeUnit(val label: String) { AUTO("Automatisch"), KB("KB"), MB("MB"), GB("GB") }

/** Reine Logik, ohne Android. */
object FileSettingsLogic {
    /** Formatiert [bytes] in [unit] (1024er-Schritte); AUTO wählt die passende Einheit. */
    fun formatSize(bytes: Long, unit: FmSizeUnit): String {
        fun f(v: Double, u: String) = (if (v >= 100 || v == Math.floor(v)) "%.0f".format(java.util.Locale.GERMANY, v)
            else "%.1f".format(java.util.Locale.GERMANY, v)) + " " + u
        val b = bytes.coerceAtLeast(0).toDouble()
        return when (unit) {
            FmSizeUnit.KB -> f(b / 1024, "KB")
            FmSizeUnit.MB -> f(b / 1048576, "MB")
            FmSizeUnit.GB -> f(b / 1073741824, "GB")
            FmSizeUnit.AUTO -> when {
                b < 1024 -> f(b, "B")
                b < 1048576 -> f(b / 1024, "KB")
                b < 1073741824 -> f(b / 1048576, "MB")
                else -> f(b / 1073741824, "GB")
            }
        }
    }

    /** Auswahl für die Papierkorb-Aufbewahrung in Tagen; 0 = aus (nichts wird automatisch geleert). */
    val trashRetentionOptions = listOf(0, 7, 14, 30, 60, 90)

    fun trashRetentionLabel(days: Int): String = if (days <= 0) "Aus" else "$days Tage"

    /** Begrenzt einen gespeicherten Wert auf 0..3650. */
    fun clampRetentionDays(days: Int): Int = days.coerceIn(0, 3650)

    /** Ist ein Papierkorb-Eintrag, gelöscht um [deletedAt], bei [days] Tagen Aufbewahrung abgelaufen? Bei days <= 0 nie. */
    fun isTrashExpired(deletedAt: Long, days: Int, now: Long = System.currentTimeMillis()): Boolean =
        days > 0 && deletedAt > 0 && now - deletedAt > days * 86_400_000L

    /** Ordner zuerst (true) oder gemischt (false) sortieren; [sorted] muss bereits nach Schlüssel sortiert sein. */
    fun applyFoldersFirst(sorted: List<FileItem>, foldersFirst: Boolean): List<FileItem> =
        if (foldersFirst) sorted.filter { it.isDir } + sorted.filter { !it.isDir } else sorted
}

/** Lese-Funktionen für die Dateimanager-Einstellungen (Datei fm_prefs, Präfix fm_; teilt Schlüssel mit [FmPrefs]). */
object FileSettings {
    private const val FILE = "fm_prefs"
    private fun p(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Zählt bei jeder Änderung hoch; Compose-Code liest den Wert, um sich neu zu zeichnen. */
    val version = mutableIntStateOf(0)

    /** Nach Änderungen außerhalb dieser Klasse (z. B. [FmPrefs]) aufrufen. */
    fun notifyChanged() { version.intValue = version.intValue + 1 }

    /** Schaltet „Versteckte Dateien“ um und liefert den neuen Wert. */
    fun toggleHidden(c: Context): Boolean {
        val v = !showHidden(c)
        setBool(c, "fm_show_hidden", v)
        return v
    }

    /** Tabs nach Neustart wiederherstellen (Standard an). */
    fun restoreTabs(c: Context): Boolean = p(c).getBoolean("fm_restore_tabs", true)

    fun showHidden(c: Context): Boolean = p(c).getBoolean("fm_show_hidden", false)
    fun trashEnabled(c: Context): Boolean = p(c).getBoolean("fm_trash_enabled", true)
    /** Papierkorb-Aufbewahrung in Tagen (0 = aus, Standard). Das Leeren selbst gehört nicht in diese Klasse. */
    fun trashRetentionDays(c: Context): Int = FileSettingsLogic.clampRetentionDays(p(c).getInt("fm_trash_days", 0))
    internal fun setTrashRetentionDays(c: Context, d: Int) {
        p(c).edit().putInt("fm_trash_days", FileSettingsLogic.clampRetentionDays(d)).apply(); notifyChanged()
    }
    fun confirmDelete(c: Context): Boolean = p(c).getBoolean("fm_confirm_delete", true)
    fun startDir(c: Context): String = p(c).getString("fm_start_dir", "") ?: ""
    fun foldersFirst(c: Context): Boolean = p(c).getBoolean("fm_folders_first", true)
    fun sizeUnit(c: Context): FmSizeUnit =
        runCatching { FmSizeUnit.valueOf(p(c).getString("fm_size_unit", "AUTO") ?: "AUTO") }.getOrDefault(FmSizeUnit.AUTO)
    /** Standardansicht: true = Raster (fm_grid). */
    fun defaultGrid(c: Context): Boolean = FmPrefs.loadGrid(c)
    /** Standardsortierung (fm_sort_key, fm_sort_asc). */
    fun defaultSort(c: Context): FmSort = FmPrefs.loadSort(c)

    internal fun setBool(c: Context, key: String, v: Boolean) { p(c).edit().putBoolean(key, v).apply(); notifyChanged() }
    internal fun setString(c: Context, key: String, v: String) { p(c).edit().putString(key, v).apply(); notifyChanged() }

    /** Hat die App Zugriff auf alle Dateien? (vor Android 11: immer true, dort gilt die normale Speicherberechtigung) */
    fun allFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true

    /** Öffnet die Systemseite „Zugriff auf alle Dateien“; bei Fehler die allgemeinen Einstellungen. */
    fun openAllFilesAccess(c: Context) {
        fun start(i: Intent): Boolean = try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
            catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }
        if (Build.VERSION.SDK_INT >= 30) {
            val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${c.packageName}"))
            if (start(app)) return
            if (start(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))) return
        }
        start(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
private fun FsCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FsHelp(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 48.dp, bottom = 6.dp))
}

/** Abschnitte der Dateimanager-Einstellungen (Sprungziele und Suchbegriffe). */
val FileSettingsGroups = listOf(
    SettingsGroup("zugriff", "Zugriff auf alle Dateien", listOf("berechtigung", "speicher", "erlaubnis", "systemseite")),
    SettingsGroup("versteckt", "Versteckte Dateien", listOf("punkt", "unsichtbar")),
    SettingsGroup("ansicht", "Ansicht", listOf("raster", "liste", "ordner zuerst", "standardansicht")),
    SettingsGroup("tabs", "Tabs", listOf("wiederherstellen", "neustart")),
    SettingsGroup("papierkorb", "Papierkorb", listOf("löschen", "bestätigen", "leeren", "endgültig")),
    SettingsGroup("sortierung", "Sortierung", listOf("standardsortierung", "aufsteigend", "absteigend", "name", "datum")),
    SettingsGroup("einheit", "Größen-Einheit", listOf("kb", "mb", "byte", "dateigröße")),
    SettingsGroup("startverhalten", "Startverhalten", listOf("startseite", "favoriten", "zuletzt", "schnellzugriff", "speicherorte", "beim öffnen")),
    SettingsGroup("start", "Start-Ordner", listOf("hauptspeicher", "pfad", "beim öffnen")),
)

/** Einstellungsbereich des Dateimanagers; speichert sofort. [jumpTo] ist die Id aus [FileSettingsGroups]. */
@Composable
fun FileSettingsPanel(jumpTo: String? = null) {
    val c = LocalContext.current
    var hidden by remember { mutableStateOf(FileSettings.showHidden(c)) }
    var grid by remember { mutableStateOf(FileSettings.defaultGrid(c)) }
    var sort by remember { mutableStateOf(FileSettings.defaultSort(c)) }
    var trash by remember { mutableStateOf(FileSettings.trashEnabled(c)) }
    var confirm by remember { mutableStateOf(FileSettings.confirmDelete(c)) }
    var first by remember { mutableStateOf(FileSettings.foldersFirst(c)) }
    var unit by remember { mutableStateOf(FileSettings.sizeUnit(c)) }
    var start by remember { mutableStateOf(FileSettings.startDir(c)) }
    var restore by remember { mutableStateOf(FileSettings.restoreTabs(c)) }
    var allFiles by remember { mutableStateOf(FileSettings.allFilesAccess()) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) allFiles = FileSettings.allFilesAccess()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    var trashDays by remember { mutableStateOf(FileSettings.trashRetentionDays(c)) }
    var daysMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var unitMenu by remember { mutableStateOf(false) }
    var startMode by remember { mutableStateOf(FileHomePrefs.mode(c)) }
    var startModeMenu by remember { mutableStateOf(false) }
    val homeOn = remember { mutableStateMapOf<FmHomeSection, Boolean>().also { m -> FmHomeSection.values().forEach { m[it] = FileHomePrefs.sectionOn(c, it) } } }

    val find = rememberSettingsFind(FileSettingsGroups, jumpTo)
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Dateimanager", style = MaterialTheme.typography.titleMedium)
        SettingsSearchField(find)
        SettingsGroupBlock(find, "zugriff", spacing = 4.dp) {
        Text(
            if (allFiles) "Zugriff auf alle Dateien: erteilt" else "Zugriff auf alle Dateien: nicht erteilt",
            style = MaterialTheme.typography.bodyMedium,
        )
        FsHelp("Ohne diesen Zugriff sieht der Dateimanager nur Medien und App-Ordner, nicht alle Ordner des Speichers.")
        if (!allFiles) OutlinedButton(onClick = { FileSettings.openAllFilesAccess(c) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Systemseite öffnen") }
        }
        SettingsGroupBlock(find, "versteckt", spacing = 4.dp) {
        FsCheck("Versteckte Dateien zeigen", hidden) { hidden = it; FileSettings.setBool(c, "fm_show_hidden", it) }
        FsHelp("Zeigt Dateien und Ordner, deren Name mit einem Punkt beginnt.")
        }
        SettingsGroupBlock(find, "ansicht", spacing = 4.dp) {
        FsCheck("Standardansicht: Raster", grid) { grid = it; FmPrefs.saveGrid(c, it); FileSettings.notifyChanged() }
        FsHelp("Gilt beim ersten Start und nach dem Zurücksetzen; sonst gilt die zuletzt gewählte Ansicht.")
        FsCheck("Ordner zuerst", first) { first = it; FileSettings.setBool(c, "fm_folders_first", it) }
        FsHelp("Ordner stehen vor den Dateien, unabhängig von der Sortierung.")
        }
        SettingsGroupBlock(find, "tabs", spacing = 4.dp) {
        FsCheck("Tabs nach Neustart wiederherstellen", restore) { restore = it; FileSettings.setBool(c, "fm_restore_tabs", it) }
        FsHelp("Beim nächsten Öffnen erscheinen die zuletzt offenen Tabs wieder.")
        }
        SettingsGroupBlock(find, "papierkorb", spacing = 4.dp) {
        FsCheck("Papierkorb verwenden", trash) { trash = it; FileSettings.setBool(c, "fm_trash_enabled", it) }
        FsHelp("Gelöschtes wandert in den Papierkorb des Datenträgers; aus, löscht endgültig.")
        OutlinedButton(onClick = { daysMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Papierkorb leeren nach: ${FileSettingsLogic.trashRetentionLabel(trashDays)}") }
        DropdownMenu(expanded = daysMenu, onDismissRequest = { daysMenu = false }) {
            FileSettingsLogic.trashRetentionOptions.forEach { d ->
                DropdownMenuItem(text = { Text(FileSettingsLogic.trashRetentionLabel(d)) }, onClick = {
                    trashDays = d; FileSettings.setTrashRetentionDays(c, d); daysMenu = false
                })
            }
        }
        FsHelp("Aus (Standard): nichts wird automatisch gelöscht. Sonst werden Einträge nach der gewählten Zeit endgültig entfernt.")
        FsCheck("Beim Löschen bestätigen", confirm) { confirm = it; FileSettings.setBool(c, "fm_confirm_delete", it) }
        FsHelp("Fragt vor dem Löschen nach.")

        }
        SettingsGroupBlock(find, "sortierung", spacing = 4.dp) {
        OutlinedButton(onClick = { sortMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Standardsortierung: ${sort.key.label} ${if (sort.ascending) "aufsteigend" else "absteigend"}")
        }
        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
            FmSortKey.values().filter { FmSortExt.usableAsDefault(it) }.forEach { k ->
                DropdownMenuItem(text = { Text(k.label) }, onClick = {
                    sort = sort.copy(key = k); FmPrefs.saveSort(c, sort); FileSettings.notifyChanged(); sortMenu = false
                })
            }
            DropdownMenuItem(
                text = { Text(if (sort.ascending) "Richtung: aufsteigend" else "Richtung: absteigend") },
                onClick = { sort = sort.copy(ascending = !sort.ascending); FmPrefs.saveSort(c, sort); FileSettings.notifyChanged(); sortMenu = false },
            )
        }

        }
        SettingsGroupBlock(find, "einheit", spacing = 4.dp) {
        OutlinedButton(onClick = { unitMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Größen-Einheit: ${unit.label}") }
        DropdownMenu(expanded = unitMenu, onDismissRequest = { unitMenu = false }) {
            FmSizeUnit.values().forEach { u ->
                DropdownMenuItem(text = { Text(u.label) }, onClick = {
                    unit = u; FileSettings.setString(c, "fm_size_unit", u.name); unitMenu = false
                })
            }
        }

        }
        SettingsGroupBlock(find, "startverhalten", spacing = 4.dp) {
        OutlinedButton(onClick = { startModeMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Beim Öffnen: ${startMode.label}") }
        DropdownMenu(expanded = startModeMenu, onDismissRequest = { startModeMenu = false }) {
            FmStartMode.values().forEach { m ->
                DropdownMenuItem(text = { Text(m.label) }, onClick = {
                    startMode = m; FileHomePrefs.setMode(c, m); startModeMenu = false
                })
            }
        }
        FsHelp(startMode.help)
        Text("Abschnitte der Startseite", style = MaterialTheme.typography.bodyMedium)
        FmHomeSection.values().forEach { sec ->
            FsCheck(sec.label, homeOn[sec] == true) { homeOn[sec] = it; FileHomePrefs.setSection(c, sec, it) }
        }
        }
        SettingsGroupBlock(find, "start", spacing = 4.dp) {
        OutlinedTextField(
            value = start,
            onValueChange = { start = it; FileSettings.setString(c, "fm_start_dir", it.trim()) },
            label = { Text("Start-Ordner (leer = Hauptspeicher)") },
            supportingText = { Text("Ist der Ordner nicht vorhanden, öffnet der Hauptspeicher.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        }
    }
}
