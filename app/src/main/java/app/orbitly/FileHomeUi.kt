package app.orbitly

import android.content.Intent
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun HomeHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp).semantics { heading() },
    )
}

/** Eine antippbare Zeile, mindestens 48 dp hoch, als ein Element für Screenreader. */
@Composable
private fun HomeRow(title: String, subtitle: String?, description: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Startseite des Dateimanagers: Favoriten (Lesezeichen), Speicherorte, Zuletzt geöffnete Dateien, Schnellzugriffe.
 * Welche Abschnitte erscheinen, steht in [FileHomePrefs]. Nur lokale Orte.
 */
@Composable
fun FileHome(
    onOpenFolder: (StorageRoot) -> Unit,
    onOpenFile: (String) -> Unit,
    onOpenFileFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val tick = FileSettings.version.intValue
    val sections = FmHomeSection.values().associateWith { FileHomePrefs.sectionOn(context, it) }
    val data by produceState<HomeData?>(null, tick) {
        value = withContext(Dispatchers.IO) {
            val volumes = StorageRoots.volumes(context)
            HomeData(
                favorites = StorageRoots.bookmarks(context),
                volumes = volumes.map { v ->
                    val free = runCatching {
                        val st = StatFs(v.path)
                        FileHomeLogic.freeText(
                            Formatter.formatFileSize(context, st.availableBlocksLong * st.blockSizeLong),
                            Formatter.formatFileSize(context, st.blockCountLong * st.blockSizeLong),
                        )
                    }.getOrNull()
                    v to free
                },
                recent = FileHomeLogic.recentRows(FmRecents.existing(FmRecents.load(context)) { File(it).isFile }),
                quick = StorageRoots.quickAccess(context),
            )
        }
    }
    val d = data
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 4.dp),
    ) {
        Text("Startseite", style = MaterialTheme.typography.titleMedium, modifier = Modifier.privateEntry(context).semantics { heading() })
        if (d == null) {
            Text("Wird geladen …", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        if (sections.values.none { it }) {
            Text("Alle Abschnitte der Startseite sind ausgeschaltet. In den Einstellungen unter „Dateien“ lassen sie sich wieder einschalten.")
        }
        if (sections.getValue(FmHomeSection.FAVORITES)) {
            HomeHeading(FmHomeSection.FAVORITES.label)
            if (d.favorites.isEmpty()) {
                Text(
                    "Noch keine Favoriten. So geht es: bei einem Ordner auf „⋮“ tippen, dann „Als Lesezeichen speichern“.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            d.favorites.forEach { r ->
                HomeRow(r.label, r.path, "Favorit ${r.label}, Ordner ${r.path}") { onOpenFolder(r) }
            }
        }
        if (sections.getValue(FmHomeSection.PLACES)) {
            HomeHeading(FmHomeSection.PLACES.label)
            d.volumes.forEach { (r, free) ->
                HomeRow(r.label, free, "Speicherort ${r.label}" + (free?.let { ", $it" } ?: "")) { onOpenFolder(r) }
            }
        }
        if (sections.getValue(FmHomeSection.RECENT)) {
            HomeHeading(FmHomeSection.RECENT.label)
            if (d.recent.isEmpty()) Text("Noch keine Dateien geöffnet.", style = MaterialTheme.typography.bodySmall)
            d.recent.forEach { r ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        HomeRow(r.name, r.folder, "Zuletzt geöffnet: ${r.name}, in ${r.folder}") { onOpenFile(r.path) }
                    }
                    TextButton(
                        onClick = { onOpenFileFolder(r.path) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = "Ordner von ${r.name} öffnen" },
                    ) { Text("Ordner") }
                }
            }
        }
        if (sections.getValue(FmHomeSection.QUICK)) {
            HomeHeading(FmHomeSection.QUICK.label)
            if (d.quick.isEmpty()) Text("Keine Standardordner gefunden.", style = MaterialTheme.typography.bodySmall)
            d.quick.forEach { r ->
                HomeRow(r.label, null, "Schnellzugriff ${r.label}") { onOpenFolder(r) }
            }
        }
        HomeHeading(FileHomeLogic.RECOVER_HEADING)
        HomeRow(
            FileHomeLogic.RECOVER_LABEL,
            FileHomeLogic.RECOVER_HINT,
            "${FileHomeLogic.RECOVER_LABEL}. ${FileHomeLogic.RECOVER_HINT}",
        ) {
            context.startActivity(Intent(context, RecoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private data class HomeData(
    val favorites: List<StorageRoot>,
    val volumes: List<Pair<StorageRoot, String?>>,
    val recent: List<FmHomeRecent>,
    val quick: List<StorageRoot>,
)
