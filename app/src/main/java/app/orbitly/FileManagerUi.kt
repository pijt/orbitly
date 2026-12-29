package app.orbitly

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background as fmBackground
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Reine Logik (ohne Android, per Unit-Test geprüft) ----------

enum class FmSortKey(val label: String) {
    NAME("Name"), DATE("Datum"), SIZE("Größe"), TYPE("Typ"),
    DURATION("Dauer"), RESOLUTION("Auflösung"), ASPECT("Seitenverhältnis"), EXTENSION("Erweiterung"),
    // Erweiterte Sortierung (Abschnitt im Sortier-Menü; gespeichert wird weiterhin der Name des Werts)
    SIMILARITY("Ähnlichkeit zur markierten Datei"), NAME_SIMILAR("Name ähnlich"), BITRATE("Bitrate"),
    DUP_NEIGHBOR("Gleiche Dateien zusammen"), CHECKSUM("Prüfsumme"),
}

data class FmSort(val key: FmSortKey = FmSortKey.NAME, val ascending: Boolean = true)

/** Auswählbare Felder der Infozeile (Datei fm_prefs, Schlüssel fm_info_fields). */
enum class FmInfo(val label: String) {
    SIZE("Größe"), DATE("Datum"), DURATION("Dauer"), RESOLUTION("Auflösung"), PERMS("Rechte"),
}

/** Hilfen für die Mehrfachauswahl (reine Logik; M nutzt sie für Umkehren/Bereich). */
object FmSelection {
    /** Alle Pfade, die nicht gewählt sind. */
    fun invert(all: List<String>, selected: Set<String>): Set<String> = all.filter { it !in selected }.toSet()

    /** Alle Pfade zwischen [from] und [to] (einschließlich, Reihenfolge der Liste). Unbekannte Pfade: leer. */
    fun range(all: List<String>, from: String, to: String): Set<String> {
        val a = all.indexOf(from)
        val b = all.indexOf(to)
        if (a < 0 || b < 0) return emptySet()
        return all.subList(minOf(a, b), maxOf(a, b) + 1).toSet()
    }

    /** Sichtbare Zeile der Liste: Position [index] in der Liste, [offset]/[size] in Pixeln. */
    data class RowBounds(val index: Int, val offset: Int, val size: Int)

    /**
     * Zeilenindex unter Höhe [pos] (Pixel, Listenkoordinaten). Über der ersten sichtbaren Zeile die erste,
     * unter der letzten die letzte (Finger am Rand). Keine sichtbaren Zeilen: null.
     */
    fun hitIndex(rows: List<RowBounds>, pos: Float): Int? {
        if (rows.isEmpty()) return null
        val sorted = rows.sortedBy { it.index }
        val first = sorted.first()
        val last = sorted.last()
        if (pos < first.offset) return first.index
        if (pos >= last.offset + last.size) return last.index
        return sorted.firstOrNull { pos >= it.offset && pos < it.offset + it.size }?.index ?: last.index
    }

    /** Auswahl beim Ziehen: Ausgangsauswahl [base] plus alle Zeilen von [anchor] bis [current] (Indizes). */
    fun dragSelection(all: List<String>, base: Set<String>, anchor: Int, current: Int): Set<String> {
        if (all.isEmpty() || anchor !in all.indices) return base
        val a = anchor
        val b = current.coerceIn(0, all.lastIndex)
        return base + all.subList(minOf(a, b), maxOf(a, b) + 1)
    }

    /**
     * Rollschritt in Pixeln beim Ziehen am Rand: negativ nahe dem oberen, positiv nahe dem unteren Rand
     * (je näher am Rand, desto schneller, höchstens [maxStep]); sonst 0.
     */
    fun autoscrollDelta(pos: Float, viewportHeight: Float, edge: Float, maxStep: Float): Float {
        if (edge <= 0f || viewportHeight <= 0f) return 0f
        return when {
            pos < edge -> -maxStep * ((edge - pos) / edge).coerceIn(0f, 1f)
            pos > viewportHeight - edge -> maxStep * ((pos - (viewportHeight - edge)) / edge).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    /** Füllt die Lücken zwischen dem ersten und letzten gewählten Eintrag. */
    fun fillBetween(all: List<String>, selected: Set<String>): Set<String> {
        val idx = all.indices.filter { all[it] in selected }
        if (idx.size < 2) return selected
        return selected + all.subList(idx.first(), idx.last() + 1)
    }
}

data class FmCrumb(val label: String, val path: String)

/** Was der Listenbereich zeigt: Laden, Fehler, leerer Ordner, nur versteckte Einträge oder die Einträge. */
enum class FmListState { LOADING, ERROR, EMPTY, ONLY_HIDDEN, CONTENT }

object FmLogic {
    private val ARCHIVE_EXTENSIONS = setOf("zip", "tar", "gz", "tgz")

    /** true, wenn [ArchiveTools] die Datei entpacken kann (nach Endung: zip, tar, gz, tgz). */
    fun isArchive(name: String): Boolean = extension(name) in ARCHIVE_EXTENSIONS

    fun extension(name: String): String =
        if (name.startsWith(".") && name.indexOf('.', 1) < 0) "" else name.substringAfterLast('.', "").lowercase()

    /** Sortiert nach [sort]; Ordner stehen immer zuerst. Gleiche Werte: nach Name. */
    fun sort(items: List<FileItem>, sort: FmSort, metric: (FileItem) -> Long? = { null }, ext: FmSortData = FmSortData.EMPTY, chain: List<FmCrit> = emptyList()): List<FileItem> {
        val byName = compareBy<FileItem> { it.name.lowercase() }.thenBy { it.name }
        if (FmSortChain.isActive(chain)) return FmSortChain.sort(items, chain, ext)
        if (FmSortExt.isExtended(sort.key)) return FmSortExt.sort(items, sort, ext, byNameOrder(sort.ascending, byName))
        val main: Comparator<FileItem> = when (sort.key) {
            FmSortKey.NAME -> byName
            FmSortKey.DATE -> compareBy<FileItem> { it.modified }.then(byName)
            FmSortKey.SIZE -> compareBy<FileItem> { it.size }.then(byName)
            FmSortKey.TYPE -> compareBy<FileItem> { typeRank(it.name) }.thenBy { extension(it.name) }.then(byName)
            FmSortKey.EXTENSION -> compareBy<FileItem> { extension(it.name) }.then(byName)
            FmSortKey.SIMILARITY, FmSortKey.NAME_SIMILAR, FmSortKey.BITRATE, FmSortKey.DUP_NEIGHBOR, FmSortKey.CHECKSUM -> byName // siehe FmSortExt
            FmSortKey.DURATION, FmSortKey.RESOLUTION, FmSortKey.ASPECT -> byName // Werte unten, Dateien ohne Wert ans Ende
        }
        val dir = if (sort.ascending) main else main.reversed()
        val folders = items.filter { it.isDir }.sortedWith(if (sort.key == FmSortKey.NAME || sort.key == FmSortKey.DATE) dir else byNameOrder(sort.ascending, byName))
        val plain = items.filter { !it.isDir }
        if (sort.key == FmSortKey.DURATION || sort.key == FmSortKey.RESOLUTION || sort.key == FmSortKey.ASPECT) {
            val (with, without) = plain.partition { metric(it) != null }
            val byValue = compareBy<FileItem> { metric(it) ?: 0L }.then(byName)
            return folders + with.sortedWith(if (sort.ascending) byValue else byValue.reversed()) + without.sortedWith(byName)
        }
        return folders + plain.sortedWith(dir)
    }

    /** Typ-Gruppe für die Sortierung nach "Typ": Bilder, Videos, Audio, Dokumente, Archive, APK, Rest. */
    fun typeRank(name: String): Int = when (FileSearchLogic.typeOf(name, false)) {
        SearchType.IMAGE -> 0
        SearchType.VIDEO -> 1
        SearchType.AUDIO -> 2
        SearchType.DOCUMENT -> 3
        SearchType.ARCHIVE -> 4
        SearchType.APK -> 5
        else -> 6
    }

    /** Kachelgröße (dp) in sinnvollen Grenzen. */
    fun clampGridSize(dp: Int): Int = dp.coerceIn(64, 160)

    /** Rechte als "rwx"-Text (fehlendes Recht = "-"). */
    fun permText(r: Boolean, w: Boolean, x: Boolean): String =
        (if (r) "r" else "-") + (if (w) "w" else "-") + (if (x) "x" else "-")

    /** Beschreibung einer Zeile für TalkBack: Art, Name, Infozeile, Auswahlzustand. */
    fun rowDescription(name: String, isDir: Boolean, info: String, selected: Boolean): String =
        listOf(if (isDir) "Ordner" else "Datei", name, info.trim(), if (selected) "ausgewählt" else "")
            .filter { it.isNotBlank() }.joinToString(", ")

    /** "1 Eintrag" / "n Einträge". */
    fun entryCountText(n: Int): String = if (n == 1) "1 Eintrag" else "$n Einträge"

    /**
     * Infozeile aus den gewählten [fields]; fehlende Werte (null) entfallen.
     * [sizeText] ist bei Ordnern der Eintragszähler (siehe [entryCountText]).
     */
    fun infoLine(
        fields: Set<FmInfo>,
        sizeText: String?,
        dateText: String?,
        durationText: String? = null,
        resolutionText: String? = null,
        permText: String? = null,
    ): String = listOfNotNull(
        durationText.takeIf { FmInfo.DURATION in fields },
        resolutionText.takeIf { FmInfo.RESOLUTION in fields },
        sizeText.takeIf { FmInfo.SIZE in fields },
        dateText.takeIf { FmInfo.DATE in fields },
        permText.takeIf { FmInfo.PERMS in fields },
    ).filter { it.isNotBlank() }.joinToString("  ")

    /** Sortierwert Seitenverhältnis: Breite geteilt durch Höhe, mal 10000 (Hochformat < 10000 < Querformat). */
    fun aspect(width: Int, height: Int): Long =
        if (height <= 0) 0L else width.toLong() * 10000L / height.toLong()

    /** Sortierwert Auflösung: Pixelzahl (Breite x Höhe). */
    fun pixels(width: Int, height: Int): Long = width.toLong() * height.toLong()

    /** Zustand des Listenbereichs. [loaded]: der aktuelle Ordner wurde schon gelesen; [total]/[hidden]: Einträge insgesamt/versteckt. */
    fun listState(loaded: Boolean, hasError: Boolean, total: Int, hidden: Int, showHidden: Boolean): FmListState = when {
        !loaded -> FmListState.LOADING
        hasError -> FmListState.ERROR
        total == 0 -> FmListState.EMPTY
        !showHidden && hidden >= total -> FmListState.ONLY_HIDDEN
        else -> FmListState.CONTENT
    }

    /** "1 versteckter Eintrag ausgeblendet" / "n versteckte Einträge ausgeblendet". */
    fun hiddenText(n: Int): String =
        if (n == 1) "1 versteckter Eintrag ausgeblendet" else "$n versteckte Einträge ausgeblendet"

    /** Beschriftung eines Reiters: Name des Datenträgers an seiner Wurzel (nicht "0"), sonst der Ordnername. */
    fun tabTitle(tab: FmTab, volumes: List<StorageRoot>): String {
        val p = StorageLogic.normalize(tab.path)
        val name = p.substringAfterLast('/').ifEmpty { "/" }
        if (tab.netId != null) return if (name == "/") "Netzwerk" else "Netzwerk: $name"
        val label = volumes.firstOrNull { StorageLogic.normalize(it.path) == p }?.label ?: name
        return if (tab.shizuku) "Shizuku: $label" else label
    }

    /** "m:ss" bzw. "h:mm:ss". */
    fun formatDuration(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 500) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
    }

    // Ordner haben keine Größe/Endung: dort nach Name ordnen.
    private fun byNameOrder(ascending: Boolean, byName: Comparator<FileItem>) = if (ascending) byName else byName.reversed()

    /** Pfadleiste: Wurzel zuerst, dann jeder Unterordner. Liegt [path] außerhalb von [root], ab "/". */
    fun breadcrumbs(root: String, path: String, rootLabel: String = "Speicher"): List<FmCrumb> {
        val r = root.trimEnd('/')
        val p = path.trimEnd('/')
        val result = ArrayList<FmCrumb>()
        if (r.isNotEmpty() && (p == r || p.startsWith("$r/"))) {
            result += FmCrumb(rootLabel.ifBlank { "Speicher" }, r)
            var acc = r
            p.removePrefix(r).split('/').filter { it.isNotEmpty() }.forEach {
                acc = "$acc/$it"
                result += FmCrumb(it, acc)
            }
        } else {
            result += FmCrumb("/", "/")
            var acc = ""
            p.split('/').filter { it.isNotEmpty() }.forEach {
                acc = "$acc/$it"
                result += FmCrumb(it, acc)
            }
        }
        return result
    }
}

/** Ordner-Wähler: Ziel „Ort“ (Name + Pfad), z. B. Speicher oder Lesezeichen. */
data class FmPlace(val label: String, val path: String)

/** Reine Logik des Ordner-Wählers. */
object FmFolderPickerLogic {
    /** Nur Ordner, ohne versteckte (außer [showHidden]), nach Name sortiert. */
    fun foldersOnly(items: List<FileItem>, showHidden: Boolean = false): List<FileItem> =
        items.filter { it.isDir && (showHidden || !it.name.startsWith(".")) }
            .sortedWith(compareBy<FileItem> { it.name.lowercase() }.thenBy { it.name })

    /** Übergeordneter Ordner; null bei "/" oder leerem Pfad. */
    fun parentOf(path: String): String? {
        val t = path.trimEnd('/')
        if (t.isEmpty()) return null
        val i = t.lastIndexOf('/')
        return if (i <= 0) "/" else t.substring(0, i)
    }

    /** false, wenn [path] einer der [blocked] Pfade ist oder darin liegt (z. B. Ordner in sich selbst verschieben). */
    fun canPick(path: String, blocked: Collection<String>): Boolean {
        val p = path.trimEnd('/')
        return blocked.none { b ->
            val x = b.trimEnd('/')
            p == x || p.startsWith("$x/")
        }
    }
}

/** Ein Reiter: Quelle (lokal/Shizuku/Netzwerkverbindung [netId]) und aktueller Pfad. */
data class FmTab(val shizuku: Boolean, val path: String, val netId: String? = null)

/**
 * Merkt Sortierung und Ansicht (eigene Datei, Präfix fm_).
 * [loadSort]/[loadGrid] sind die Standardwerte (Einstellungen, [FileSettings.defaultSort]); "zuletzt benutzt"
 * liegt getrennt in fm_last_*: [loadLastSort]/[loadLastGrid] fallen auf die Standardwerte zurück.
 */
object FmPrefs {
    private const val FILE = "fm_prefs"
    private fun p(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun parseSortKey(name: String?, default: FmSortKey = FmSortKey.NAME): FmSortKey =
        runCatching { FmSortKey.valueOf(name ?: "") }.getOrDefault(default)

    fun loadSort(c: Context): FmSort {
        val p = p(c)
        return FmSort(parseSortKey(p.getString("fm_sort_key", "NAME")), p.getBoolean("fm_sort_asc", true))
    }
    fun saveSort(c: Context, s: FmSort) {
        p(c).edit().putString("fm_sort_key", s.key.name).putBoolean("fm_sort_asc", s.ascending).apply()
        FileSettings.notifyChanged()
    }
    /** Mehrstufige Sortierung (fm_sort_chain, "KEY:A,KEY:D"); leer/ein Glied = einfache Sortierung. */
    fun loadChain(c: Context): List<FmCrit> = FmSortChain.parse(p(c).getString("fm_sort_chain", null))
    fun saveChain(c: Context, chain: List<FmCrit>) {
        p(c).edit().putString("fm_sort_chain", FmSortChain.serialize(chain)).apply()
        FileSettings.notifyChanged()
    }
    fun loadGrid(c: Context): Boolean = p(c).getBoolean("fm_grid", false)
    fun saveGrid(c: Context, grid: Boolean) {
        p(c).edit().putBoolean("fm_grid", grid).apply()
        FileSettings.notifyChanged()
    }

    /** Zuletzt benutzte Sortierung; beim ersten Start (noch nichts gemerkt) die Standardsortierung. */
    fun loadLastSort(c: Context): FmSort {
        val p = p(c)
        if (!p.contains("fm_last_sort_key")) return loadSort(c)
        return FmSort(parseSortKey(p.getString("fm_last_sort_key", null)), p.getBoolean("fm_last_sort_asc", true))
    }
    fun saveLastSort(c: Context, s: FmSort) {
        p(c).edit().putString("fm_last_sort_key", s.key.name).putBoolean("fm_last_sort_asc", s.ascending).apply()
        FileSettings.notifyChanged()
    }
    fun loadLastGrid(c: Context): Boolean {
        val p = p(c)
        return if (p.contains("fm_last_grid")) p.getBoolean("fm_last_grid", false) else loadGrid(c)
    }
    fun saveLastGrid(c: Context, grid: Boolean) {
        p(c).edit().putBoolean("fm_last_grid", grid).apply()
        FileSettings.notifyChanged()
    }
    /** "Zurücksetzen": zuletzt benutzte Werte vergessen, es gelten wieder die Standardwerte. */
    fun resetLast(c: Context) {
        p(c).edit().remove("fm_last_sort_key").remove("fm_last_sort_asc").remove("fm_last_grid").apply()
        FileSettings.notifyChanged()
    }

    /** Kachelgröße im Raster in dp (fm_grid_size, Standard 96, 64..160). */
    fun loadGridSize(c: Context): Int = FmLogic.clampGridSize(p(c).getInt("fm_grid_size", 96))
    fun saveGridSize(c: Context, dp: Int) {
        p(c).edit().putInt("fm_grid_size", FmLogic.clampGridSize(dp)).apply()
        FileSettings.notifyChanged()
    }

    private const val INFO_DEFAULT = "SIZE,DATE,DURATION"
    fun parseInfoFields(raw: String?): Set<FmInfo> =
        (raw ?: INFO_DEFAULT).split(',').mapNotNull { n -> runCatching { FmInfo.valueOf(n.trim()) }.getOrNull() }.toSet()

    /** Gewählte Felder der Infozeile (fm_info_fields, Standard Größe, Datum, Dauer). */
    fun loadInfoFields(c: Context): Set<FmInfo> = parseInfoFields(p(c).getString("fm_info_fields", null))
    fun saveInfoFields(c: Context, fields: Set<FmInfo>) {
        p(c).edit().putString("fm_info_fields", fields.joinToString(",") { it.name }).apply()
        FileSettings.notifyChanged()
    }
}

// ---------- Oberfläche ----------

/** Aktionen auf einem oder mehreren Einträgen. Optionale (null) werden im Menü nicht angezeigt. */
class FmItemActions(
    val onOpen: (FileItem) -> Unit,
    val onCopy: (List<FileItem>) -> Unit,
    val onCut: (List<FileItem>) -> Unit,
    val onDelete: (List<FileItem>) -> Unit,
    val onRename: ((FileItem) -> Unit)?,
    val onEdit: ((FileItem) -> Unit)?,
    val onCopyOut: ((FileItem) -> Unit)?,
    /** Paket 13 (Eigenschaften) */
    val onProperties: ((FileItem) -> Unit)? = null,
    /** Paket 12 (Archive): Auswahl zu ZIP */
    val onZip: ((List<FileItem>) -> Unit)? = null,
    /** Paket 12: ZIP/TAR/GZ entpacken */
    val onExtract: ((FileItem) -> Unit)? = null,
    /** "Öffnen mit" (nur Dateien) */
    val onOpenWith: ((FileItem) -> Unit)? = null,
    /** "Teilen" (nur Dateien) */
    val onShare: ((List<FileItem>) -> Unit)? = null,
    /** Lesezeichen setzen bzw. entfernen (nur Ordner) */
    val onBookmark: ((FileItem) -> Unit)? = null,
    /** Hat der Ordner schon ein Lesezeichen? Bestimmt den Text der Menüzeile. */
    val isBookmarked: (FileItem) -> Boolean = { false },
    /** Lässt sich die Datei im Medien-Editor öffnen? Sonst entfällt „Komprimieren / Schneiden“. */
    val canEdit: (FileItem) -> Boolean = { true },
    /** "Pfad kopieren"; null = Pfad direkt in die Zwischenablage legen */
    val onCopyPath: ((FileItem) -> Unit)? = null,
    /** "Als privat markieren" / "Nicht mehr privat" (nur Ordner, nur im Privat-Modus) */
    val onTogglePrivate: ((FileItem) -> Unit)? = null,
)

internal fun copyPathToClipboard(context: Context, path: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("Pfad", path))
    android.widget.Toast.makeText(context, "Pfad kopiert", android.widget.Toast.LENGTH_SHORT).show()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FmTabBar(tabs: List<FmTab>, current: Int, onSelect: (Int) -> Unit, onClose: (Int) -> Unit, onNew: () -> Unit, volumes: List<StorageRoot> = emptyList()) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        tabs.forEachIndexed { i, tab ->
            val title = FmLogic.tabTitle(tab, volumes)
            FilterChip(
                selected = i == current,
                onClick = { onSelect(i) },
                label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)) },
            )
            // Eigene 48-dp-Fläche neben dem Reiter: im Reiter selbst traf man leicht daneben
            if (tabs.size > 1) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button) { onClose(i) }
                        .semantics { contentDescription = "Reiter schließen: $title" },
                    contentAlignment = Alignment.Center,
                ) { Text("✕") }
            }
        }
        FmNewTabButton(onNew)
    }
}

/** Knopf „+“ (neuer Reiter): in der Reiterleiste, bei nur einem Reiter in der Titelzeile. */
@Composable
fun FmNewTabButton(onNew: () -> Unit) {
    TextButton(onClick = onNew, modifier = Modifier.semantics { contentDescription = "Neuer Reiter" }.then(TapHeight)) { Text("+") }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FmBreadcrumbBar(root: String, path: String, onNavigate: (String) -> Unit, rootLabel: String = "Speicher") {
    val context = LocalContext.current
    val crumbs = remember(root, path, rootLabel) { FmLogic.breadcrumbs(root, path, rootLabel) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, c ->
            if (i > 0) Text("›", style = MaterialTheme.typography.bodyMedium)
            Text(
                c.label,
                maxLines = 1,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .combinedClickable(onClick = { onNavigate(c.path) }, onLongClick = { copyPathToClipboard(context, c.path) })
                    .padding(horizontal = 10.dp, vertical = 14.dp)
                    .semantics { role = Role.Button; contentDescription = "Zu Ordner ${c.label} wechseln" },
            )
        }
    }
}

@Composable
fun FmSortBar(
    sort: FmSort,
    onSort: (FmSort) -> Unit,
    grid: Boolean,
    onGrid: (Boolean) -> Unit,
    chain: List<FmCrit> = emptyList(),
    onChain: () -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    val chainOn = FmSortChain.isActive(chain)
    val sortDesc = if (chainOn) "Mehrstufig sortiert, ändern" else "Sortiert nach ${sort.key.label}, ${if (sort.ascending) "aufsteigend" else "absteigend"}, ändern"
    // Scrollbar: bei großer Schrift oder langer Sortierkette passen die Knöpfe nicht nebeneinander
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        Box {
            TextButton(onClick = { open = true }, modifier = TapHeight.semantics { contentDescription = sortDesc }) {
                Text(
                    if (chainOn) "Sortieren: ${FmSortChain.label(chain)}"
                    else "Sortieren: ${sort.key.label} ${if (sort.ascending) "↑" else "↓"}",
                )
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                FmSortKey.values().filter { !FmSortExt.isExtended(it) }.forEach { k ->
                    DropdownMenuItem(
                        text = { Text(k.label + if (!chainOn && k == sort.key) "  ✓" else "") },
                        onClick = { open = false; onSort(sort.copy(key = k)) },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Erweiterte Sortierung …" + if (!chainOn && FmSortExt.isExtended(sort.key)) "  ✓" else "") },
                    onClick = { open = false; advanced = true },
                )
                DropdownMenuItem(
                    text = { Text("Mehrstufige Sortierung …" + if (chainOn) "  ✓" else "") },
                    onClick = { open = false; onChain() },
                )
                HorizontalDivider()
                // Beide Richtungen mit Haken: ein einzelner Eintrag „Absteigend“ ließ offen, ob er Zustand oder Aktion ist
                listOf(true to "Aufsteigend", false to "Absteigend").forEach { (asc, label) ->
                    DropdownMenuItem(
                        text = { Text(label + if (!chainOn && asc == sort.ascending) "  ✓" else "") },
                        onClick = { open = false; if (chainOn || asc != sort.ascending) onSort(sort.copy(ascending = asc)) },
                    )
                }
            }
            DropdownMenu(expanded = advanced, onDismissRequest = { advanced = false }) {
                FmSortExt.ADVANCED.forEach { k ->
                    DropdownMenuItem(
                        text = { Text(k.label + if (!chainOn && k == sort.key) "  ✓" else "") },
                        // Ähnlichkeit: höchster Wert zuerst (absteigend)
                        onClick = { advanced = false; onSort(FmSort(k, ascending = k != FmSortKey.SIMILARITY)) },
                    )
                }
            }
        }
        TextButton(onClick = { onGrid(!grid) }, modifier = TapHeight.semantics { contentDescription = if (grid) "Als Liste anzeigen" else "Als Raster anzeigen" }) { Text(if (grid) "Liste" else "Raster") }
        SettingsJumpButton(SettingsSection.FILES)
        val context = LocalContext.current
        var infoOpen by remember { mutableStateOf(false) }
        Box {
            TextButton(onClick = { infoOpen = true }, modifier = TapHeight) { Text("Ansicht") }
            DropdownMenu(expanded = infoOpen, onDismissRequest = { infoOpen = false }) {
                val fields = FmPrefs.loadInfoFields(context)
                FileSettings.version.intValue // Neuzeichnen bei Änderung
                FmInfo.values().forEach { f ->
                    DropdownMenuItem(
                        text = { Text("Info: ${f.label}" + if (f in fields) "  ✓" else "") },
                        onClick = { FmPrefs.saveInfoFields(context, if (f in fields) fields - f else fields + f) },
                    )
                }
                if (grid) {
                    HorizontalDivider()
                    listOf("Kleine Kacheln" to 72, "Mittlere Kacheln" to 96, "Große Kacheln" to 128).forEach { (t, v) ->
                        DropdownMenuItem(
                            text = { Text(t + if (FmPrefs.loadGridSize(context) == v) "  ✓" else "") },
                            onClick = { FmPrefs.saveGridSize(context, v) },
                        )
                    }
                }
            }
        }
    }
}

/** Mindesthöhe für Tippflächen (48 dp). */
private val TapHeight = Modifier.defaultMinSize(minHeight = 48.dp)

/** Eintrag im "Mehr"-Menü der Kontextleiste. */
class FmMoreAction(val label: String, val onClick: () -> Unit)

/**
 * Kontextleiste bei aktiver Mehrfachauswahl. Obere Zeile immer sichtbar: Anzahl, Alle/Keine, Mehr, Abbrechen
 * (bricht bei großer Schrift um). Untere Zeile scrollbar: Kopieren, Ausschneiden, abgesetzt Löschen, dann [direct].
 * Seltenere Aktionen stehen im Menü "Mehr" ([more] plus Umkehren, Bereich, Umbenennen, ZIP).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FmSelectionBar(
    count: Int,
    total: Int,
    onAll: () -> Unit,
    onNone: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit,
    onZip: (() -> Unit)?,
    editable: Boolean,
    onRename: (() -> Unit)? = null,
    /** Auswahl umkehren */
    onInvert: (() -> Unit)? = null,
    /** Lücken zwischen erstem und letztem gewählten Eintrag füllen */
    onRange: (() -> Unit)? = null,
    /** Weitere Einträge für das Menü "Mehr" */
    more: List<FmMoreAction> = emptyList(),
    /** Weitere Knöpfe der unteren Zeile (z. B. „Verschieben nach…“) */
    direct: List<FmMoreAction> = emptyList(),
) {
    var moreOpen by remember { mutableStateOf(false) }
    val any = count > 0
    Column(Modifier.fillMaxWidth()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "$count ausgewählt",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = if (count < total) onAll else onNone,
                    modifier = TapHeight.semantics { contentDescription = if (count < total) "Alle auswählen" else "Auswahl aufheben" },
                ) { Text(if (count < total) "Alle" else "Keine") }
                Box {
                    TextButton(onClick = { moreOpen = true }, enabled = any, modifier = TapHeight) { Text("Mehr") }
                    DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                        if (onInvert != null) DropdownMenuItem(text = { Text("Auswahl umkehren") }, onClick = { moreOpen = false; onInvert() })
                        if (onRange != null && count >= 2) DropdownMenuItem(text = { Text("Alles dazwischen auswählen") }, onClick = { moreOpen = false; onRange() })
                        if (onRename != null) DropdownMenuItem(text = { Text("Umbenennen") }, onClick = { moreOpen = false; onRename() })
                        if (onZip != null) DropdownMenuItem(text = { Text("Als ZIP packen") }, onClick = { moreOpen = false; onZip() })
                        if (more.isNotEmpty()) HorizontalDivider()
                        more.forEach { m -> DropdownMenuItem(text = { Text(m.label) }, onClick = { moreOpen = false; m.onClick() }) }
                    }
                }
                TextButton(onClick = onNone, modifier = TapHeight) { Text("Abbrechen") }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (editable) {
                TextButton(onClick = onCopy, enabled = any, modifier = TapHeight) { Text("Kopieren") }
                TextButton(onClick = onCut, enabled = any, modifier = TapHeight) { Text("Ausschneiden") }
            }
            TextButton(
                onClick = onDelete,
                enabled = any,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.padding(horizontal = 16.dp).then(TapHeight),
            ) { Text("Löschen") }
            direct.forEach { d -> TextButton(onClick = d.onClick, enabled = any, modifier = TapHeight) { Text(d.label) } }
        }
    }
}

/** Hinweis anstelle der Liste (leer, nur Verstecktes, Fehler): was los ist und was man tun kann. Scrollt bei großer Schrift. */
@Composable
fun FmListHint(title: String, text: String?, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: () -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (actionLabel != null) OutlinedButton(onClick = onAction, modifier = TapHeight) { Text(actionLabel) }
    }
}

private fun infoText(context: Context, item: FileItem, fields: Set<FmInfo>, duration: Long?, extra: FmExtra?): String {
    val date = if (item.modified > 0) {
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(item.modified))
    } else {
        null
    }
    val size = if (item.isDir) {
        extra?.count?.let { FmLogic.entryCountText(it) } ?: "Ordner"
    } else {
        FileSettingsLogic.formatSize(item.size, FileSettings.sizeUnit(context))
    }
    return FmLogic.infoLine(
        fields, size, date,
        durationText = duration?.let { FmLogic.formatDuration(it) },
        resolutionText = extra?.resolution?.let { "${it.first}x${it.second}" },
        permText = extra?.perms,
    )
}

/** Zusatzwerte der Infozeile (im IO-Thread ermittelt). */
private class FmExtra(val count: Int?, val resolution: Pair<Int, Int>?, val perms: String?)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FmFileList(
    items: List<FileItem>,
    grid: Boolean,
    selected: Set<String>,
    actions: FmItemActions,
    onToggle: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
    /** Vorschaubilder nur für lokale Pfade; sonst nur das Typ-Symbol. */
    thumbs: Boolean = true,
    /** Kachelgröße in dp; null = Einstellung fm_grid_size */
    gridSizeDp: Int? = null,
    /**
     * Wenn gesetzt: Bereichsauswahl in der Listenansicht (Long-Press, dann ziehen; am Rand rollt die Liste).
     * Erhält die neue Gesamtauswahl. Dann öffnet langes Tippen auf einen gewählten Eintrag kein Menü mehr (Menü: "⋮").
     */
    onSelectionChange: ((Set<String>) -> Unit)? = null,
    /** Zusätzlicher Text der Infozeile je Eintrag (z. B. "87 % ähnlich"); null = nichts. */
    extraInfo: (FileItem) -> String? = { null },
    /** Scroll-Positionen je Ordner merken; null = nicht merken. Zusammen mit [navKey] (Pfad des angezeigten Ordners). */
    navMemory: FileNavScrollMemory? = null,
    navKey: String? = null,
    /** Hinweise am Ende der Liste (z. B. ausgeblendete Einträge); null = keine. */
    footer: (@Composable () -> Unit)? = null,
    /** Pfad eines Suchtreffers: dorthin rollen und ihn hervorheben; null = keiner. Braucht [navMemory] und [navKey]. */
    highlight: String? = null,
) {
    val context = LocalContext.current
    val version = FileSettings.version.intValue
    val size = gridSizeDp ?: remember(version) { FmPrefs.loadGridSize(context) }
    val fields = remember(version) { FmPrefs.loadInfoFields(context) }
    val selecting = selected.isNotEmpty()
    // Die Einträge gehören zum Ordner [navKey], wenn ihr Elternordner dem Schlüssel entspricht (sonst steht noch der alte Ordner da)
    val navReady = navMemory != null && navKey != null && items.isNotEmpty() &&
        FileNavLogic.parent(items.first().path) == FileNavLogic.clean(navKey)
    val hitIndex = remember(items, highlight) { if (highlight == null) -1 else items.indexOfFirst { it.path == highlight } }
    if (grid) {
        val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        val gridDragged by gridState.interactionSource.collectIsDraggedAsState()
        val target = fmHitTarget(highlight, hitIndex, gridDragged)
        if (navMemory != null && navKey != null) FileNavScrollSync(gridState, navMemory, FileNavLogic.clean(navKey), navReady, target)
        LazyVerticalGrid(columns = GridCells.Adaptive(size.dp), modifier = modifier, state = gridState) {
            gridItems(items, key = { it.path }) { item ->
                FmEntry(item, true, item.path in selected, selected, selecting, actions, onToggle, thumbs, thumbs, fields, extraInfo = extraInfo, isHit = item.path == highlight)
            }
            if (footer != null) item(key = "fm_footer", span = { GridItemSpan(maxLineSpan) }) { footer() }
        }
    } else {
        val listState = rememberLazyListState()
        val listDragged by listState.interactionSource.collectIsDraggedAsState()
        val target = fmHitTarget(highlight, hitIndex, listDragged)
        if (navMemory != null && navKey != null) FileNavScrollSync(listState, navMemory, FileNavLogic.clean(navKey), navReady, target)
        val curItems by rememberUpdatedState(items)
        val curSelected by rememberUpdatedState(selected)
        val curChange by rememberUpdatedState(onSelectionChange)
        var dragY by remember { mutableStateOf<Float?>(null) }
        val anchor = remember { mutableIntStateOf(-1) }
        var base by remember { mutableStateOf<Set<String>>(emptySet()) }
        val edgePx = with(LocalDensity.current) { 56.dp.toPx() }
        val stepPx = with(LocalDensity.current) { 18.dp.toPx() }

        fun rows() = listState.layoutInfo.visibleItemsInfo.map { FmSelection.RowBounds(it.index, it.offset, it.size) }
        fun applyDrag(y: Float) {
            val cur = FmSelection.hitIndex(rows(), y) ?: return
            if (anchor.intValue < 0) return
            curChange?.invoke(FmSelection.dragSelection(curItems.map { it.path }, base, anchor.intValue, cur))
        }

        val dragging = dragY != null
        LaunchedEffect(dragging) {
            while (dragY != null) {
                val y = dragY ?: break
                val d = FmSelection.autoscrollDelta(y, listState.layoutInfo.viewportSize.height.toFloat(), edgePx, stepPx)
                if (d != 0f) listState.scrollBy(d)
                applyDrag(y)
                delay(16)
            }
        }
        val dragMod = if (onSelectionChange != null) {
            Modifier.pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        base = curSelected
                        anchor.intValue = FmSelection.hitIndex(rows(), off.y) ?: -1
                        dragY = off.y
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        dragY = change.position.y
                    },
                    onDragEnd = { dragY = null },
                    onDragCancel = { dragY = null },
                )
            }
        } else {
            Modifier
        }
        LazyColumn(modifier.then(dragMod), state = listState) {
            items(items, key = { it.path }) { item ->
                FmEntry(
                    item, false, item.path in selected, selected, selecting, actions, onToggle, thumbs, thumbs, fields,
                    dragSelect = onSelectionChange != null, extraInfo = extraInfo, isHit = item.path == highlight,
                )
                HorizontalDivider()
            }
            if (footer != null) item(key = "fm_footer") { footer() }
        }
    }
}

/**
 * Rollziel für den Suchtreffer. Folgt ihm, wenn die Liste sich neu sortiert, aber nur bis zum ersten Wischen:
 * danach bleibt der Wert stehen, damit die Liste nicht unter dem Finger wegspringt.
 */
@Composable
private fun fmHitTarget(highlight: String?, index: Int, dragged: Boolean): Int {
    val state = remember(highlight) { intArrayOf(-1, 1) } // [Ziel, folgt noch]
    if (dragged) state[1] = 0
    if (state[1] == 1 && index >= 0) state[0] = index
    return state[0]
}

/** Ein Eintrag: Tippen öffnet (oder wählt bei aktiver Auswahl), langes Tippen startet Auswahl/Kontextmenü. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FmEntry(
    item: FileItem,
    grid: Boolean,
    isSelected: Boolean,
    selected: Set<String>,
    selecting: Boolean,
    actions: FmItemActions,
    onToggle: (FileItem) -> Unit,
    thumbs: Boolean,
    showDuration: Boolean,
    fields: Set<FmInfo>,
    /** Bereichsauswahl per Ziehen aktiv: Long-Press auf gewählten Eintrag öffnet kein Menü. */
    dragSelect: Boolean = false,
    extraInfo: (FileItem) -> String? = { null },
    /** Suchtreffer: farblich und mit Text hervorgehoben. */
    isHit: Boolean = false,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    // Gewählte Einträge sind farblich hinterlegt, nicht nur mit Haken markiert.
    val tint by animateColorAsState(
        when {
            isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            isHit -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
            else -> androidx.compose.ui.graphics.Color.Transparent
        },
        label = "fmSelected",
    )
    var menu by remember { mutableStateOf(false) }
    var menuMore by remember { mutableStateOf(false) }
    val wantDuration = showDuration && FmInfo.DURATION in fields
    val duration by produceState<Long?>(
        initialValue = if (wantDuration && !item.isDir) FileMeta.durationMsCached(item.path) else null,
        item.path, wantDuration,
    ) {
        if (wantDuration && !item.isDir && FileMeta.isMedia(item.name)) {
            value = withContext(Dispatchers.IO) { FileMeta.durationMs(item.path) }
        }
    }
    val needExtra = showDuration && (FmInfo.RESOLUTION in fields || FmInfo.PERMS in fields || (item.isDir && FmInfo.SIZE in fields))
    val extra by produceState<FmExtra?>(null, item.path, needExtra, fields) {
        if (!needExtra) return@produceState
        value = withContext(Dispatchers.IO) {
            val f = java.io.File(item.path)
            FmExtra(
                count = if (item.isDir) f.list()?.size else null,
                resolution = if (FmInfo.RESOLUTION in fields && !item.isDir && (FileMeta.isMedia(item.name) || FileMeta.isImage(item.name))) FileMeta.resolution(item.path) else null,
                perms = if (FmInfo.PERMS in fields) FmLogic.permText(f.canRead(), f.canWrite(), f.canExecute()) else null,
            )
        }
    }
    val info = listOfNotNull(if (isHit) "Suchtreffer" else null, extraInfo(item), infoText(context, item, fields, duration, extra).ifBlank { null }).joinToString("  ")
    // Tippen öffnet (bzw. wählt); langes Tippen wählt direkt, bei aktiver Auswahl öffnet es das Kontextmenü.
    val click = Modifier.combinedClickable(
        onClick = { if (selecting) onToggle(item) else actions.onOpen(item) },
        onLongClickLabel = if (isSelected && !dragSelect) "Menü öffnen" else if (isSelected) null else "Auswählen",
        onLongClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (dragSelect) {
                if (!isSelected) onToggle(item)
            } else if (selecting && isSelected) menu = true else if (!isSelected) onToggle(item) else menu = true
        },
    )
    val rowDesc = FmLogic.rowDescription(item.name, item.isDir, info, isSelected)
    val describe = Modifier.semantics(mergeDescendants = true) {
        contentDescription = rowDesc
        this.selected = isSelected
    }
    Box(Modifier.fmBackground(tint)) {
        if (grid) {
            Column(
                click.then(describe).padding(6.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (thumbs) FileThumb(item, size = 56.dp) else FileTypeIcon(item.name, item.isDir, size = 56.dp)
                Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                if (info.isNotEmpty()) Text(info, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                if (selecting) Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.padding(6.dp))
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    click.then(describe).weight(1f).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Die ganze Zeile schaltet um; ein eigener Haken wäre für TalkBack ein zweites, namenloses Element
                    if (selecting) Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    if (thumbs) FileThumb(item, size = 44.dp) else FileTypeIcon(item.name, item.isDir, size = 44.dp)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(
                            item.name + if (item.isLink) "  ↪ Link" else "",
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(info, style = MaterialTheme.typography.labelSmall)
                    }
                }
                TextButton(
                    onClick = { menu = true },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Menü für ${item.name}" },
                ) { Text("⋮") }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            // Kurz halten, damit „Löschen“ ohne Scrollen sichtbar bleibt; Seltenes steht unter „Mehr …“
            DropdownMenuItem(text = { Text(if (isSelected) "Auswahl aufheben" else "Auswählen") }, onClick = { menu = false; onToggle(item) })
            if (!item.isDir) actions.onOpenWith?.let { f -> DropdownMenuItem(text = { Text("Öffnen mit") }, onClick = { menu = false; f(item) }) }
            if (!item.isDir) actions.onShare?.let { f -> DropdownMenuItem(text = { Text("Teilen") }, onClick = { menu = false; f(listOf(item)) }) }
            actions.onExtract?.let { f ->
                if (!item.isDir && FmLogic.isArchive(item.name)) {
                    DropdownMenuItem(text = { Text("Entpacken") }, onClick = { menu = false; f(item) })
                }
            }
            actions.onCopyOut?.let { f ->
                DropdownMenuItem(text = { Text("Nach Download/Orbitly kopieren") }, onClick = { menu = false; f(item) })
            }
            if (item.isDir) actions.onBookmark?.let { f ->
                DropdownMenuItem(
                    text = { Text(FileManagerStateLogic.bookmarkLabel(actions.isBookmarked(item))) },
                    onClick = { menu = false; f(item) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Kopieren") }, onClick = { menu = false; actions.onCopy(listOf(item)) })
            DropdownMenuItem(text = { Text("Ausschneiden") }, onClick = { menu = false; actions.onCut(listOf(item)) })
            actions.onRename?.let { f -> DropdownMenuItem(text = { Text("Umbenennen") }, onClick = { menu = false; f(item) }) }
            DropdownMenuItem(text = { Text("Mehr …") }, onClick = { menu = false; menuMore = true })
            HorizontalDivider()
            // Löschen zuletzt, abgesetzt
            DropdownMenuItem(
                text = { Text("Löschen", color = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; actions.onDelete(listOf(item)) },
            )
        }
        DropdownMenu(expanded = menuMore, onDismissRequest = { menuMore = false }) {
            actions.onProperties?.let { f -> DropdownMenuItem(text = { Text("Eigenschaften") }, onClick = { menuMore = false; f(item) }) }
            DropdownMenuItem(
                text = { Text("Pfad kopieren") },
                onClick = { menuMore = false; actions.onCopyPath?.invoke(item) ?: copyPathToClipboard(context, item.path) },
            )
            actions.onZip?.let { f -> DropdownMenuItem(text = { Text("Als ZIP packen") }, onClick = { menuMore = false; f(listOf(item)) }) }
            if (actions.canEdit(item)) actions.onEdit?.let { f ->
                DropdownMenuItem(text = { Text("Komprimieren / Schneiden") }, onClick = { menuMore = false; f(item) })
            }
            if (item.isDir) actions.onTogglePrivate?.let { f ->
                FilePrivateLogic.menuLabel(PrivateMode.active, FilePrivateLogic.isMarked(item.path, PrivateAreas.all()))?.let { label ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menuMore = false; f(item) })
                }
            }
        }
    }
}

/**
 * Ordner-Wähler (für „Kopieren/Verschieben nach…“): Orte/Lesezeichen als Schnellwahl, darunter die Ordner
 * des aktuellen Pfads. [blocked]: Pfade, in die nicht gewählt werden darf (z. B. die zu verschiebenden Ordner
 * samt Unterordnern). [onPick] erhält den gewählten Ordner.
 */
@Composable
fun FmFolderPicker(
    source: FileSource,
    startPath: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    places: List<FmPlace> = emptyList(),
    blocked: Collection<String> = emptyList(),
    title: String = "Zielordner wählen",
    confirmLabel: String = "Hier wählen",
) {
    val context = LocalContext.current
    var path by remember { mutableStateOf(startPath) }
    var folders by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val nav = rememberFileNavController(startPath)
    val scrollMemory = remember { FileNavScrollMemory() }
    val listState = rememberLazyListState()
    val local = source === LocalFiles
    val volumes = remember { if (local) StorageRoots.volumes(context) else emptyList() }
    val navRoot = if (local) (StorageLogic.volumeFor(path, volumes.map { it.path }) ?: source.root) else source.root
    val go: (String) -> Unit = { p -> path = p; nav.visit(p) }

    LaunchedEffect(path) {
        loading = true
        val r = withContext(Dispatchers.IO) { source.list(path) }
        folders = FmFolderPickerLogic.foldersOnly(r.getOrDefault(emptyList()))
        error = r.exceptionOrNull()?.let { it.message ?: "Ordner nicht lesbar" }
        loading = false
    }
    val listReady = !loading && folders.isNotEmpty() && FileNavLogic.parent(folders.first().path) == FileNavLogic.clean(path)
    FileNavScrollSync(listState, scrollMemory, FileNavLogic.clean(path), listReady)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (places.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        places.forEach { pl ->
                            FilterChip(selected = path == pl.path, onClick = { go(pl.path) }, label = { Text(pl.label, maxLines = 1) })
                        }
                    }
                }
                FileNavBar(
                    crumbs = FileNavLogic.crumbs(navRoot, path, StorageLogic.labelFor(navRoot, volumes)),
                    currentPath = path,
                    onNavigate = { p -> p?.let(go) },
                    canBack = nav.history.canBack,
                    canForward = nav.history.canForward,
                    onBack = { nav.back()?.let { path = it } },
                    onForward = { nav.forward()?.let { path = it } },
                    onUp = FmFolderPickerLogic.parentOf(path)?.let { parent -> val up: () -> Unit = { go(parent) }; up },
                    allowTyping = local,
                    showJumps = local,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                LazyColumn(Modifier.heightIn(max = 320.dp), state = listState) {
                    FmFolderPickerLogic.parentOf(path)?.let { parent ->
                        item(key = "..") {
                            Text(
                                "↑ Eine Ebene höher",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { go(parent) }
                                    .semantics { contentDescription = "Eine Ebene höher"; role = Role.Button }
                                    .padding(vertical = 14.dp),
                            )
                        }
                    }
                    items(folders, key = { it.path }) { f ->
                        Text(
                            f.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = FmFolderPickerLogic.canPick(f.path, blocked)) { go(f.path) }
                                .semantics { contentDescription = "Ordner ${f.name}"; role = Role.Button }
                                .padding(vertical = 14.dp),
                        )
                    }
                    if (!loading && folders.isEmpty() && error == null) {
                        item(key = "empty") { Text("Keine Unterordner", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = FmFolderPickerLogic.canPick(path, blocked), onClick = {
                if (local) FileNavRecentFolders.record(context, path)
                onPick(path)
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Dialog "Mehrstufige Sortierung": geordnete Liste von Kriterien mit Richtung, Priorität per Pfeil, Hinzufügen/Entfernen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FmChainDialog(
    initial: List<FmCrit>,
    onApply: (List<FmCrit>) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var chain by remember { mutableStateOf(initial) }
    var addOpen by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mehrstufige Sortierung") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (chain.isEmpty()) Text("Noch kein Kriterium.", style = MaterialTheme.typography.bodySmall)
                chain.forEachIndexed { i, c ->
                    // Knöpfe unter dem Namen: nebeneinander blieb für den Namen auf schmalen Displays kein Platz
                    Text("${i + 1}. ${c.key.label}", modifier = Modifier.padding(top = 8.dp))
                    FlowRow {
                        TextButton(
                            onClick = { chain = FmSortChain.move(chain, i, -1) }, enabled = i > 0,
                            modifier = Modifier.semantics { contentDescription = "${c.key.label} nach oben" },
                        ) { Text("↑") }
                        TextButton(
                            onClick = { chain = FmSortChain.move(chain, i, 1) }, enabled = i < chain.lastIndex,
                            modifier = Modifier.semantics { contentDescription = "${c.key.label} nach unten" },
                        ) { Text("↓") }
                        TextButton(
                            onClick = { chain = FmSortChain.toggle(chain, i) },
                            modifier = Modifier.semantics { contentDescription = "${c.key.label}: ${if (c.ascending) "aufsteigend" else "absteigend"}, Richtung umkehren" },
                        ) { Text(if (c.ascending) "aufsteigend" else "absteigend") }
                        TextButton(
                            onClick = { chain = FmSortChain.remove(chain, i) },
                            modifier = Modifier.semantics { contentDescription = "${c.key.label} entfernen" },
                        ) { Text("Entfernen") }
                    }
                }
                Box {
                    TextButton(onClick = { addOpen = true }, enabled = FmSortChain.available(chain).isNotEmpty()) { Text("Kriterium hinzufügen") }
                    DropdownMenu(expanded = addOpen, onDismissRequest = { addOpen = false }) {
                        FmSortChain.available(chain).forEach { k ->
                            DropdownMenuItem(text = { Text(k.label) }, onClick = { addOpen = false; chain = FmSortChain.add(chain, k) })
                        }
                    }
                }
                TextButton(onClick = onReset) { Text("Zurücksetzen auf einfache Sortierung") }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(chain) }) { Text("Anwenden") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
