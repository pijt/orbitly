package app.orbitly

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.withResumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import android.content.SharedPreferences

/** Dateimanager: lokal, über Shizuku und über Netzwerkverbindungen (FTP, WebDAV). */
class FileManagerActivity : ComponentActivity() {
    /** Von außen gewünschter Ordner, noch ungeprüft; "" = Angabe nicht auflösbar, null = kein Wunsch. */
    private var folderRequest by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        FileClipboard.init(applicationContext)
        // Nach einer Neuerstellung (z. B. Drehen) nicht noch einmal springen
        if (savedInstanceState == null) folderRequest = requestedFolder(intent)
        setContent {
            FloatTheme {
                Surface(Modifier.fillMaxSize()) {
                    FileManagerScreen(
                        onClose = { finish() },
                        folderRequest = folderRequest,
                        onFolderRequestTaken = { folderRequest = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedFolder(intent)?.let { folderRequest = it }
    }

    private fun requestedFolder(i: Intent?): String? {
        if (i == null) return null
        return try {
            if (i.hasExtra(EXTRA_OPEN_FOLDER)) return i.getStringExtra(EXTRA_OPEN_FOLDER).orEmpty()
            if (i.action != Intent.ACTION_VIEW) return null
            val u = i.data ?: return ""
            FileOpenFolderLogic.pathFromUri(u.scheme, u.authority, u.path, u.pathSegments.orEmpty(), LocalFiles.root).orEmpty()
        } catch (e: RuntimeException) {
            "" // fremder Intent mit unlesbaren Extras
        }
    }

    companion object {
        /** String: absoluter Pfad des Ordners, der gezeigt werden soll. Wird geprüft ([FileOpenFolderLogic.resolve]). */
        const val EXTRA_OPEN_FOLDER = "app.orbitly.extra.OPEN_FOLDER"
    }
}

/** Reine Zustandslogik des Dateimanagers (ohne Android, getestet in FileManagerStateLogicTest). */
internal object FileManagerStateLogic {
    /** Reiter als Text: Shizuku (0/1), Netz-ID, Pfad, getrennt durch Tab. */
    fun encodeTab(t: FmTab): String = "${if (t.shizuku) 1 else 0}\t${t.netId ?: ""}\t${t.path}"

    fun decodeTab(raw: String): FmTab? {
        val p = raw.split('\t', limit = 3)
        if (p.size != 3 || p[2].isEmpty() || (p[0] != "0" && p[0] != "1")) return null
        return FmTab(p[0] == "1", p[2], p[1].ifEmpty { null })
    }

    /** Netzwerk-Reiter werden nicht wiederhergestellt (Verbindung kann fehlen). */
    fun restorable(tabs: List<FmTab>): List<FmTab> = tabs.filter { it.netId == null }

    /** Ordner über [path]; null, wenn [path] schon Wurzel ist. */
    fun parent(root: String, path: String): String? {
        val r = root.trimEnd('/')
        val p = path.trimEnd('/')
        if (p.isEmpty() || p == r) return null
        val up = p.substringBeforeLast('/', "")
        return if (up.isEmpty()) "/" else up
    }

    /** Pfad [name] in Ordner [dir] auf einem Server (immer mit "/"). */
    fun joinRemote(dir: String, name: String): String =
        if (dir.endsWith("/")) dir + name else "$dir/$name"

    /** Ordnername für das Entpacken: "a.tar.gz" -> "a", "b.zip" -> "b". */
    fun extractFolderName(archiveName: String): String {
        val stripped = archiveName.removeSuffix(".tar.gz").removeSuffix(".TAR.GZ").removeSuffix(".Tar.Gz")
        val base = if (stripped != archiveName) stripped else archiveName.substringBeforeLast('.', archiveName)
        return base.ifEmpty { archiveName }
    }

    /** Lesezeichen mit [path] um eine Stelle nach oben (-1) oder unten (+1); sonst unverändert. */
    fun moveBookmark(list: List<StorageRoot>, path: String, delta: Int): List<StorageRoot> {
        val i = list.indexOfFirst { it.path == path }
        val j = i + delta
        if (i < 0 || j < 0 || j >= list.size) return list
        return list.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    /** Hat [path] ein Lesezeichen? */
    fun isBookmarked(list: List<StorageRoot>, path: String): Boolean {
        val p = StorageLogic.normalize(path)
        return list.any { it.path == p }
    }

    /** Setzt ein Lesezeichen auf [path] oder entfernt das vorhandene. */
    fun toggleBookmark(list: List<StorageRoot>, path: String): List<StorageRoot> =
        if (isBookmarked(list, path)) StorageLogic.removeBookmark(list, path) else StorageLogic.addBookmark(list, path)

    /** Text der Kontextmenüzeile eines Ordners. */
    fun bookmarkLabel(marked: Boolean): String = if (marked) "Lesezeichen entfernen" else "Als Lesezeichen speichern"

    /** Index des Reiters nach dem Schließen von [closed]. */
    fun currentAfterClose(current: Int, closed: Int, sizeBefore: Int): Int {
        val n = if (closed < current) current - 1 else minOf(current, sizeBefore - 2)
        return n.coerceAtLeast(0)
    }
}

private val TabsSaver = Saver<List<FmTab>, List<String>>(
    save = { it.map(FileManagerStateLogic::encodeTab) },
    restore = { l -> l.mapNotNull(FileManagerStateLogic::decodeTab).ifEmpty { null } },
)
private val SetSaver = Saver<Set<String>, List<String>>(save = { it.toList() }, restore = { it.toSet() })
private val SortSaver = Saver<FmSort, List<String>>(
    save = { listOf(it.key.name, it.ascending.toString()) },
    restore = { l ->
        runCatching { FmSort(FmSortKey.valueOf(l[0]), l[1].toBoolean()) }.getOrNull()
    },
)

private const val OPEN_TABS = "fm_open_tabs"
private const val OPEN_CURRENT = "fm_open_current"

private fun fmPrefs(c: Context) = c.applicationContext.getSharedPreferences("fm_prefs", Context.MODE_PRIVATE)

private fun restoreTabsEnabled(c: Context): Boolean = FileSettings.restoreTabs(c)

private fun savedTabs(c: Context): Pair<List<FmTab>, Int>? {
    if (!restoreTabsEnabled(c)) return null
    val raw = fmPrefs(c).getStringSet(PrivateMode.scopedKey(OPEN_TABS), null) ?: return null
    // Reihenfolge steckt im Präfix "<index>#"
    val tabs = raw.mapNotNull { e ->
        val i = e.substringBefore('#', "").toIntOrNull() ?: return@mapNotNull null
        FileManagerStateLogic.decodeTab(e.substringAfter('#'))?.let { i to it }
    }.sortedBy { it.first }.map { it.second }
    if (tabs.isEmpty()) return null
    return tabs to fmPrefs(c).getInt(PrivateMode.scopedKey(OPEN_CURRENT), 0).coerceIn(0, tabs.size - 1)
}

private fun saveTabs(c: Context, tabs: List<FmTab>, current: Int) {
    val ok = FileManagerStateLogic.restorable(tabs)
    val set = ok.mapIndexed { i, t -> "$i#" + FileManagerStateLogic.encodeTab(t) }.toSet()
    fmPrefs(c).edit().putStringSet(PrivateMode.scopedKey(OPEN_TABS), set).putInt(PrivateMode.scopedKey(OPEN_CURRENT), current.coerceIn(0, (ok.size - 1).coerceAtLeast(0))).apply()
}

private sealed interface FileDialog {
    data class Delete(val items: List<FileItem>) : FileDialog
    data class Rename(val item: FileItem) : FileDialog
    data class Pack(val items: List<FileItem>) : FileDialog
    data class Props(val item: FileItem) : FileDialog
    data class Batch(val items: List<FileItem>) : FileDialog
    data object NewFolder : FileDialog
    data object NewFile : FileDialog
    data object Search : FileDialog
    data object Trash : FileDialog
    data object Net : FileDialog
    /** [dir] = Ordner, in den entpackt wird. */
    data class Extract(val item: FileItem, val dir: String) : FileDialog
    data class ArchiveContents(val item: FileItem, val dir: String) : FileDialog
    /** Archiv vom Server: erst fragen, wohin auf dem Gerät entpackt wird. */
    data class ExtractTarget(val item: FileItem) : FileDialog
    data class PickTarget(val items: List<FileItem>, val move: Boolean) : FileDialog
    data class RenameBookmark(val path: String, val label: String) : FileDialog
    data object Recent : FileDialog
}

/** Offene Rückfrage bei einem Namenskonflikt; [answer] = null bedeutet Abbrechen. */
/** Zwischenablage für Netzwerk-Einträge (Verbindung + Pfade); Dateien aus lokalen Ordnern liegen in [FileClipboard]. */
private class NetClip(val connId: String, val paths: List<String>, val cut: Boolean, val dirs: Set<String>)

private class ConflictRequest(
    val conflict: FileConflict,
    val answer: CompletableDeferred<Pair<ConflictChoice, Boolean>?>,
)

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** Bilder bzw. Medien (Video und Audio) aus [shown], zu denen [path] gehört, in angezeigter Reihenfolge; sonst leer. */
private fun openGroup(shown: List<FileItem>, path: String): List<FileItem> {
    fun kindOf(name: String) = when (val k = OpenType.classify(mimeOf(File(name)), name)) {
        OpenType.Kind.AUDIO -> OpenType.Kind.VIDEO
        else -> k
    }
    val kind = kindOf(File(path).name)
    if (kind != OpenType.Kind.IMAGE && kind != OpenType.Kind.VIDEO) return emptyList()
    return shown.filter { !it.isDir && kindOf(it.name) == kind }
}

/** Öffnet [path] und übergibt die Nachbarn aus [shown] (Einträge desselben Ordners) zum Weiterblättern. */
private suspend fun openWithNeighbours(context: Context, path: String, shown: List<FileItem>) {
    try {
        val file = File(path)
        var index = 0
        var uri: Uri? = null
        val uris = withContext(Dispatchers.IO) {
            val tapped = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            uri = tapped
            val group = openGroup(shown, path)
            index = group.indexOfFirst { it.path == path }
            if (group.size < 2 || index < 0) return@withContext emptyList<Uri>()
            // Nur den Ordner auflösen und die Namen anhängen: FileProvider je Datei zu fragen dauert bei Tausenden Sekunden
            val dir = FileProvider.getUriForFile(context, "${context.packageName}.files", file.parentFile ?: return@withContext emptyList<Uri>())
            group.mapIndexed { i, f -> if (i == index) tapped else dir.buildUpon().appendPath(f.name).build() }
        }
        OpenWith.open(context, uri ?: return, mimeOf(file), chooser = false, siblings = uris, index = index.coerceAtLeast(0))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        toast(context, "Die Datei lässt sich nicht öffnen. Vielleicht wurde sie verschoben oder gelöscht.")
    }
}

/** Öffnet über [OpenWith]: chooser=false = interner Player/Betrachter bzw. gemerkte App, true = „Öffnen mit“. */
private fun openVia(context: Context, path: String, chooser: Boolean) {
    try {
        val file = File(path)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        OpenWith.open(context, uri, mimeOf(file), chooser)
    } catch (e: Exception) {
        toast(context, "Die Datei lässt sich nicht öffnen. Vielleicht wurde sie verschoben oder gelöscht.")
    }
}

private fun mimeOf(file: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.name.substringAfterLast('.', "").lowercase()) ?: "*/*"

/** Ausgewählte Video-/Audiodateien (nur Dateien, in Listenreihenfolge) als Playlist im eigenen Player. */
private fun mediaOf(items: List<FileItem>): List<FileItem> =
    items.filter {
        !it.isDir && OpenType.classify(null, it.name).let { k -> k == OpenType.Kind.VIDEO || k == OpenType.Kind.AUDIO }
    }

/** Teilen: nur Dateien (keine Ordner) über FileProvider. */
private fun shareFiles(context: Context, items: List<FileItem>) {
    val files = items.filter { !it.isDir }.map { File(it.path) }
    if (files.isEmpty()) { toast(context, "Ordner lassen sich nicht teilen. Bitte Dateien auswählen."); return }
    try {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.files", it) })
        val mimes = files.map { mimeOf(it) }.distinct()
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.setType(if (mimes.size == 1) mimes[0] else "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null))
    } catch (e: Exception) {
        toast(context, "Teilen hat nicht geklappt. Vielleicht wurde eine Datei verschoben oder gelöscht.")
    }
}

private fun isMedia(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: return false
    return mime.startsWith("video/") || mime.startsWith("audio/")
}

private fun openEditor(context: Context, path: String) {
    try {
        val file = File(path)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val ext = file.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/*"
        context.startActivity(
            Intent(context, MediaEditorActivity::class.java)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    } catch (e: Exception) {
        toast(context, "Die Datei lässt sich nicht öffnen. Vielleicht wurde sie verschoben oder gelöscht.")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileManagerScreen(onClose: () -> Unit, folderRequest: String?, onFolderRequestTaken: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val netStore = remember { NetConnectionStore(context) }
    // Rückmeldungen als Snackbar (statt Toast), optional mit Aktion (z. B. "Rückgängig")
    val snack = remember { SnackbarHostState() }
    fun note(text: String, actionLabel: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val r = snack.showSnackbar(
                message = text,
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) onAction()
        }
    }

    val startMode = remember { FileHomePrefs.mode(context) }
    val initial = remember { if (FileHomeLogic.useSavedTabs(startMode)) savedTabs(context) else null }
    // Startseite: beim Start (Startmodus „Startseite“) oder über „Start“ / Orte-Menü; schließt beim Öffnen eines Ortes
    var homeOpen by rememberSaveable { mutableStateOf(FileHomeLogic.opensHome(startMode)) }
    var homeIsStart by rememberSaveable { mutableStateOf(FileHomeLogic.opensHome(startMode)) }
    fun closeHome() { homeOpen = false; homeIsStart = false }
    var tabs by rememberSaveable(stateSaver = TabsSaver) {
        mutableStateOf(
            FilePrivateLogic.resetTabs(
                initial?.first ?: listOf(FmTab(false, StorageRoots.startPath(context) ?: LocalFiles.root)),
                if (PrivateMode.active) emptyList() else PrivateAreas.all(),
                StorageRoots.startPath(context) ?: LocalFiles.root,
            ),
        )
    }
    var current by rememberSaveable { mutableStateOf(initial?.second ?: 0) }
    var reload by remember { mutableIntStateOf(0) }
    var privateOn by remember { mutableStateOf(PrivateMode.active) }
    var rawItems by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    // Zuletzt fertig gelesener Reiter: erst dann ist „leer“ wirklich leer und nicht noch „lädt“
    var loadedTab by remember { mutableStateOf<FmTab?>(null) }
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    var selected by rememberSaveable(stateSaver = SetSaver) { mutableStateOf<Set<String>>(emptySet()) }
    var sort by rememberSaveable(stateSaver = SortSaver) { mutableStateOf(FmPrefs.loadLastSort(context)) }
    var grid by rememberSaveable { mutableStateOf(FmPrefs.loadLastGrid(context)) }
    // Einstellungen live: Listener auf fm_prefs zählt hoch, Werte werden neu gelesen
    var settingsTick by remember { mutableIntStateOf(0) }
    val fsVersion = FileSettings.version.intValue
    DisposableEffect(Unit) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key?.startsWith(OPEN_TABS) != true && key?.startsWith(OPEN_CURRENT) != true) settingsTick++
        }
        val p = fmPrefs(context)
        p.registerOnSharedPreferenceChangeListener(l)
        onDispose { p.unregisterOnSharedPreferenceChangeListener(l) }
    }
    val showHidden = remember(settingsTick, fsVersion) { FileSettings.showHidden(context) }
    val foldersFirst = remember(settingsTick, fsVersion) { FileSettings.foldersFirst(context) }
    val trashEnabled = remember(settingsTick, fsVersion) { FileSettings.trashEnabled(context) }
    val confirmDelete = remember(settingsTick, fsVersion) { FileSettings.confirmDelete(context) }
    LaunchedEffect(tabs, current) { saveTabs(context, tabs, current) }
    // Papierkorb-Aufbewahrung: abgelaufene Einträge beim Öffnen des Dateimanagers endgültig löschen
    LaunchedEffect(Unit) {
        val days = FileSettings.trashRetentionDays(context)
        if (days > 0) withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            for (v in StorageRoots.volumes(context)) {
                val old = FileOps.listTrash(StorageLogic.trashDir(v.path))
                    .filter { FileSettingsLogic.isTrashExpired(it.deletedAt, days, now) }
                if (old.isNotEmpty()) FileOps.purge(old)
            }
        }
    }
    var metaTick by remember { mutableIntStateOf(0) }
    var playlist by remember { mutableStateOf<List<FileItem>?>(null) }
    var dupEntries by remember { mutableStateOf<List<FileItem>?>(null) }
    var undoShell by remember { mutableStateOf(false) }
    var placesMenu by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    var pathDialog by remember { mutableStateOf(false) }
    var pathText by remember { mutableStateOf("") }
    var places by remember { mutableStateOf<List<StorageRoot>>(emptyList()) }

    // Laufende Operation (Kopieren/Verschieben/Löschen/ZIP) mit Fortschritt, Konfliktfrage und Rückgängig
    var opTitle by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<OpProgress?>(null) }
    var conflict by remember { mutableStateOf<ConflictRequest?>(null) }
    var undo by remember { mutableStateOf<List<UndoEntry>>(emptyList()) }
    var netClip by remember { mutableStateOf<NetClip?>(null) }
    // Netzwerkdatei wird zum Öffnen geladen; der Zähler macht einen abgebrochenen, noch auslaufenden Versuch wirkungslos
    var netLoading by remember { mutableStateOf<OpProgress?>(null) }
    var netAsk by remember { mutableStateOf<FileItem?>(null) }
    var netJob by remember { mutableStateOf<Job?>(null) }
    var netAttempt by remember { mutableIntStateOf(0) }
    // Suchtreffer: Datei, zu der die Liste rollt und die hervorgehoben bleibt, bis ein anderer Ort geöffnet wird
    var searchHit by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var notifAsked by rememberSaveable { mutableStateOf(false) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val tab = tabs[current]
    val shizukuMode = tab.shizuku
    val netMode = tab.netId != null
    val local = !shizukuMode && !netMode
    val path = tab.path
    LaunchedEffect(local) { if (!local) closeHome() }
    val netSource = remember(tab.netId) { tab.netId?.let { netStore.source(it) } }
    val source: FileSource = when {
        netMode -> netSource ?: LocalFiles
        shizukuMode -> ShizukuFiles
        else -> LocalFiles
    }

    val volumes by produceState<List<StorageRoot>>(emptyList(), reload) {
        value = withContext(Dispatchers.IO) { StorageRoots.volumes(context) }
    }
    // Wurzel für Pfadleiste und „eine Ebene höher“: der Datenträger des Pfads (auch SD-Karte/USB), nicht immer der interne
    val navRoot = if (local) (StorageLogic.volumeFor(path, volumes.map { it.path }) ?: source.root) else source.root

    fun navigate(target: String) {
        searchHit = null
        // Android/data und Android/obb sind nur über Shizuku lesbar (wenn verfügbar)
        val viaShizuku = local && (StorageRoots.sourceForPath(target) === ShizukuFiles ||
            StorageLogic.needsShizukuOnDevice(target, android.os.Build.VERSION.SDK_INT))
        tabs = tabs.toMutableList().also { it[current] = tab.copy(path = target, shizuku = tab.shizuku || viaShizuku) }
        selected = emptySet()
        closeHome()
    }
    // Gesperrter Pfad (auch aus gespeichertem Reiter oder Pfadleiste): in den Shizuku-Modus wechseln, dort steht die Anleitung
    LaunchedEffect(tab) {
        if (local && StorageLogic.needsShizukuOnDevice(path, android.os.Build.VERSION.SDK_INT)) {
            tabs = tabs.toMutableList().also { it[current] = tab.copy(shizuku = true) }
        }
    }
    fun setShizuku(on: Boolean) {
        searchHit = null
        tabs = tabs.toMutableList().also {
            it[current] = FmTab(on, if (on) ShizukuFiles.root else LocalFiles.root)
        }
        selected = emptySet()
        closeHome()
    }
    fun openRoot(root: StorageRoot) {
        searchHit = null
        tabs = tabs.toMutableList().also { it[current] = FmTab(root.viaShizuku, root.path) }
        selected = emptySet()
        closeHome()
    }
    // Von außen übergebener Ordner: merken, bis der Dateizugriff da ist (vorher lässt sich nichts prüfen), dann streng prüfen
    LaunchedEffect(folderRequest) {
        if (folderRequest != null) { pendingFolder = folderRequest; onFolderRequestTaken() }
    }
    LaunchedEffect(pendingFolder, reload) {
        val raw = pendingFolder ?: return@LaunchedEffect
        if (!FileSettings.allFilesAccess()) {
            if (!local) setShizuku(false) // dort steht, wie man den Zugriff erlaubt
            return@LaunchedEffect
        }
        val dir = withContext(Dispatchers.IO) {
            runCatching {
                FileOpenFolderLogic.resolve(
                    raw = raw,
                    volumes = StorageRoots.volumes(context).map { it.path },
                    privateActive = PrivateMode.active,
                    canonical = { File(it).canonicalPath },
                    names = { File(it).list()?.toList() },
                    isDir = { File(it).isDirectory },
                    hidden = { p ->
                        HideRules.isHiddenPath(p) ||
                            PrivateAreas.all().any { PrivateLogic.inside(p.lowercase(), it.lowercase()) }
                    },
                )
            }.getOrNull()
        }
        pendingFolder = null
        if (dir != null) {
            dialog = null
            openRoot(StorageRoot(File(dir).name, dir, RootKind.SCHNELLZUGRIFF))
        } else {
            // Immer derselbe Text: er darf nicht verraten, ob es den Ordner gibt
            note("Der Ordner lässt sich nicht öffnen. Vielleicht wurde er verschoben oder gelöscht.")
        }
    }
    // Verlauf je Reiter (Zurück/Vor, nur lokal) und Scroll-Position je Ordner; Ordner als „zuletzt besucht“ merken
    var navHist by remember { mutableStateOf<Map<Int, FileNavHistory>>(emptyMap()) }
    val navScroll = remember { FileNavScrollMemory() }
    LaunchedEffect(current, path, local) {
        if (local) {
            navHist = navHist + (current to (navHist[current] ?: FileNavHistory()).visit(path))
            FileNavRecentFolders.record(context, path)
        } else if (current in navHist) {
            navHist = navHist - current
        }
    }
    fun navStep(forward: Boolean) {
        val h = navHist[current] ?: return
        val n = if (forward) h.forward() else h.back()
        val target = n.current
        if (n == h || target == null) return
        navHist = navHist + (current to n)
        navigate(target)
    }

    // Privat-Modus hat gewechselt (Knopf "Beenden" oder Beenden im privaten Bereich): Zustand je Modus neu laden
    fun syncPrivate() {
        val now = PrivateMode.active
        if (now == privateOn) return
        privateOn = now
        FileClipboard.init(context)
        netClip = null
        val start = StorageRoots.startPath(context) ?: LocalFiles.root
        val saved = savedTabs(context)
        val base = saved?.first ?: listOf(FmTab(false, start))
        tabs = FilePrivateLogic.resetTabs(base, if (now) emptyList() else PrivateAreas.all(), start)
        current = FilePrivateLogic.clampCurrent(saved?.second ?: 0, tabs.size)
        selected = emptySet()
        dialog = null
        if (!now) FilePrivateStore.clearHistory(context)
        netAttempt++
        netJob?.cancel()
        netLoading = null
        netAsk = null
        reload++
        FileSettings.notifyChanged()
    }
    // Geladene Netzwerkdateien aufräumen; Kopien aus dem Privat-Modus verschwinden mit dessen Ende
    LaunchedEffect(privateOn) {
        withContext(Dispatchers.IO) {
            if (!PrivateMode.active) File(context.cacheDir, FileNetOpenCache.DIR_PRIVATE).deleteRecursively()
            FileNetOpenCache.prune(File(context.cacheDir, FileNetOpenCache.DIR), 0L, System.currentTimeMillis())
        }
    }
    val allowed = when {
        netMode -> true
        shizukuMode -> ShizukuBridge.hasPermission()
        else -> FileSettings.allFilesAccess()
    }
    // Auch bei der Rückkehr aus den Systemeinstellungen: fehlte der Zugriff, gleich neu prüfen
    FilePrivateWatch(onChanged = { syncPrivate(); if (!allowed) reload++ })

    LaunchedEffect(tab, reload, allowed) {
        if (!allowed) {
            rawItems = emptyList()
            error = null
            return@LaunchedEffect
        }
        val lost = tab.netId?.let { netPasswordLostMessage(netStore.passwordState(it)) }
        if (lost != null) {
            rawItems = emptyList()
            error = lost
            loadedTab = tab
            return@LaunchedEffect
        }
        loading = true
        val result = withContext(Dispatchers.IO) { source.list(path) }
        rawItems = result.getOrDefault(emptyList())
        error = result.exceptionOrNull()?.let {
            if (netMode) JobErrorText.network(it)
            else "Vielleicht wurde er verschoben oder gelöscht, oder das System sperrt ihn. Über „▲“ oder „Springen“ kommst du in einen anderen Ordner."
        }
        loadedTab = tab
        loading = false
    }
    LaunchedEffect(placesMenu) {
        if (placesMenu) places = withContext(Dispatchers.IO) { StorageRoots.all(context) }
    }
    // Sortierwerte (Dauer, Auflösung, Seitenverhältnis, Bitrate, Gleiche Dateien zusammen) nur für lokale Dateien:
    // im Hintergrund laden mit Fortschritt, die Liste sortiert sich gedrosselt zwischendurch neu
    var prog by remember { mutableStateOf<FmProgress?>(null) }
    var sortNote by remember { mutableStateOf<String?>(null) }
    var prevSort by remember { mutableStateOf(sort) }
    var chain by remember { mutableStateOf(FmPrefs.loadChain(context)) }
    var prevChain by remember { mutableStateOf(chain) }
    var chainDialog by remember { mutableStateOf(false) }
    val chainOn = FmSortChain.isActive(chain)
    var extScores by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var extHashes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var extJob by remember { mutableStateOf<Job?>(null) }
    var confirmChecksum by remember { mutableStateOf<FmSort?>(null) }
    val cancelFlag = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    LaunchedEffect(sortNote) {
        if (sortNote != null) { kotlinx.coroutines.delay(2500); sortNote = null }
    }
    LaunchedEffect(rawItems, sort.key, chain, local) {
        val keysInUse = if (chainOn) FmSortChain.keys(chain) else listOf(sort.key)
        if (local && keysInUse.any { FmSortExt.needsMeta(it) }) {
            val doneText = if (chainOn) FmSortChain.label(chain) else sort.key.label
            val files = rawItems.filter { !it.isDir }.map { it.path }
            val thr = FmThrottle()
            cancelFlag.set(false)
            prog = FmProgress(0, files.size)
            try {
                FileMeta.preload(
                    files,
                    onDone = { metaTick++; sortNote = FmSortExt.sortedLabel(doneText, files.size) },
                    onProgress = { d, t ->
                        if (thr.shouldEmit(d, t, System.currentTimeMillis())) { prog = FmProgress(d, t); metaTick++ }
                    },
                    isCancelled = { cancelFlag.get() },
                )
            } finally {
                prog = null
            }
        }
    }
    fun cancelSort() {
        cancelFlag.set(true)
        extJob?.cancel()
        extJob = null
        prog = null
        if (chain != prevChain) { chain = prevChain; FmPrefs.saveChain(context, prevChain) }
        if (sort != prevSort) { sort = prevSort; FmPrefs.saveLastSort(context, prevSort); FileSettings.notifyChanged() }
    }
    fun applySort(s: FmSort) {
        if (s.key != sort.key) {
            extJob?.cancel(); extJob = null; prog = null
            prevSort = sort
        }
        sort = s
        FmPrefs.saveLastSort(context, s)
        FileSettings.notifyChanged()
    }
    fun startSimilarity(ref: String) {
        extJob?.cancel(); cancelFlag.set(false)
        val files = rawItems.filter { !it.isDir }.map { it.path }
        extScores = emptyMap()
        val thr = FmThrottle()
        extJob = scope.launch {
            prog = FmProgress(0, files.size)
            val r = withContext(Dispatchers.Default) {
                SimilarFinder.scoreAgainst(
                    ref, files,
                    onProgress = { d, t -> if (thr.shouldEmit(d, t, System.currentTimeMillis())) prog = FmProgress(d, t) },
                    isCancelled = { cancelFlag.get() },
                )
            }
            if (!cancelFlag.get()) { extScores = r; sortNote = FmSortExt.sortedText(FmSortKey.SIMILARITY, files.size) }
            prog = null
        }
    }
    fun startChecksum() {
        extJob?.cancel(); cancelFlag.set(false)
        val paths = FmSortExt.sameSizePaths(rawItems)
        extHashes = emptyMap()
        val thr = FmThrottle()
        val acc = java.util.concurrent.ConcurrentHashMap<String, String>()
        extJob = scope.launch {
            prog = FmProgress(0, paths.size)
            val r = withContext(Dispatchers.IO) {
                FmSortExt.checksums(
                    paths,
                    onProgress = { d, t -> if (thr.shouldEmit(d, t, System.currentTimeMillis())) { prog = FmProgress(d, t); extHashes = acc.toMap() } },
                    isCancelled = { cancelFlag.get() },
                    onItem = { p, h -> acc[p] = h },
                )
            }
            if (!cancelFlag.get()) { extHashes = r; sortNote = FmSortExt.sortedText(FmSortKey.CHECKSUM, paths.size) }
            prog = null
        }
    }
    fun applyChain(new: List<FmCrit>) {
        extJob?.cancel(); extJob = null; prog = null
        prevChain = chain
        prevSort = sort
        chain = new
        FmPrefs.saveChain(context, new)
        if (FmSortChain.isActive(new)) {
            if (new.any { it.key == FmSortKey.SIMILARITY }) {
                val ref = FmSortExt.referenceOf(selected, rawItems)
                if (ref != null) startSimilarity(ref)
            }
            if (new.any { it.key == FmSortKey.CHECKSUM }) confirmChecksum = FmSort(FmSortKey.CHECKSUM, true)
        }
    }
    fun requestSort(s: FmSort) {
        if (chain.isNotEmpty()) { prevChain = chain; chain = emptyList(); FmPrefs.saveChain(context, chain) }
        // Neu berechnen bei Schlüsselwechsel oder erneuter Wahl im Menü (gleiche Richtung); sonst nur Richtung umkehren
        val recompute = s.key != sort.key || s.ascending == sort.ascending
        when {
            s.key == FmSortKey.SIMILARITY && recompute -> {
                if (!local) { note("Das geht nur mit Dateien auf diesem Gerät"); return }
                val ref = FmSortExt.referenceOf(selected, rawItems)
                if (ref == null) { note(FmSortExt.NEED_ONE_FILE); return }
                applySort(s)
                startSimilarity(ref)
            }
            s.key == FmSortKey.CHECKSUM && recompute -> {
                if (!local) { note("Das geht nur mit Dateien auf diesem Gerät"); return }
                confirmChecksum = s
            }
            else -> applySort(s)
        }
    }
    if (chainDialog) {
        FmChainDialog(
            initial = chain,
            onApply = { new ->
                if (new.any { it.key == FmSortKey.SIMILARITY } && FmSortChain.isActive(new) && (!local || FmSortExt.referenceOf(selected, rawItems) == null)) {
                    note(if (!local) "Das geht nur mit Dateien auf diesem Gerät" else FmSortExt.NEED_ONE_FILE)
                } else if (new.any { it.key == FmSortKey.CHECKSUM } && FmSortChain.isActive(new) && !local) {
                    note("Das geht nur mit Dateien auf diesem Gerät")
                } else {
                    chainDialog = false
                    applyChain(new)
                }
            },
            onReset = { chainDialog = false; applyChain(emptyList()) },
            onDismiss = { chainDialog = false },
        )
    }
    confirmChecksum?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmChecksum = null },
            title = { Text("Nach Prüfsumme sortieren?") },
            text = { Text("Die Prüfsumme (SHA-256) liest jede betroffene Datei komplett und kann lange dauern. Es werden nur Dateien gleicher Größe geprüft; Dateien mit gleicher Prüfsumme stehen danach nebeneinander, alle übrigen am Ende.") },
            confirmButton = { TextButton(onClick = { confirmChecksum = null; if (!chainOn) applySort(s); startChecksum() }) { Text("Starten") } },
            dismissButton = { TextButton(onClick = { confirmChecksum = null }) { Text("Abbrechen") } },
        )
    }
    var items by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    LaunchedEffect(rawItems, sort, chain, showHidden, foldersFirst, metaTick, extScores, extHashes) {
        items = withContext(Dispatchers.Default) {
            val metric: (FileItem) -> Long? = when (sort.key) {
                FmSortKey.DURATION -> ({ f: FileItem -> FileMeta.durationMsCached(f.path) })
                FmSortKey.RESOLUTION -> ({ f: FileItem ->
                    FileMeta.cached(f.path)?.let { i ->
                        val w = i.width
                        val h = i.height
                        if (w != null && h != null) FmLogic.pixels(w, h) else null
                    }
                })
                FmSortKey.ASPECT -> ({ f: FileItem ->
                    FileMeta.cached(f.path)?.let { i ->
                        val w = i.width
                        val h = i.height
                        if (w != null && h != null) FmLogic.aspect(w, h) else null
                    }
                })
                else -> ({ _: FileItem -> null })
            }
            val ext = FmSortData(
                meta = { p -> FileMeta.cached(p)?.let { FmMetaVals(it.durationMs, it.width, it.height, it.bitrate) } },
                scores = extScores,
                checksums = extHashes,
            )
            val visible = rawItems.filterHidden(showHidden)
            if (foldersFirst) {
                FmLogic.sort(visible, sort, metric, ext, chain)
            } else {
                // Ordner und Dateien gemischt: Ordner für die Sortierung wie Dateien behandeln
                val byPath = visible.associateBy { it.path }
                FmLogic.sort(visible.map { it.copy(isDir = false) }, sort, metric, ext, chain).mapNotNull { byPath[it.path] }
            }
        }
    }

    fun runAction(block: () -> String?) {
        scope.launch {
            val message = withContext(Dispatchers.IO) { block() }
            if (message != null) note(message)
            selected = emptySet()
            reload++
        }
    }

    /** Macht die zuletzt gemerkten Änderungen (Verschieben, Papierkorb, Umbenennen) rückgängig. */
    fun doUndo() {
        val entries = undo
        if (entries.isEmpty()) return
        undo = emptyList()
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                if (undoShell) FileOps.undoShell(entries) else FileOps.undo(entries)
            }
            note(
                if (r.errors.isEmpty()) "Rückgängig gemacht: ${r.done}"
                else "Rückgängig: ${r.done}. ${JobErrorText.summary(r.errors)}",
            )
            reload++
        }
    }

    fun report(r: OpResult, verb: String) {
        val text = buildString {
            append("$verb: ${r.done}")
            if (r.skipped > 0) append(", übersprungen ${r.skipped}")
            if (r.errors.isNotEmpty()) append(". ${JobErrorText.summary(r.errors)}")
        }
        if (r.undo.isNotEmpty()) note(text, "Rückgängig") { doUndo() } else note(text)
    }

    /** Fragt ab Android 13 einmal je Seite nach POST_NOTIFICATIONS, wenn die Erlaubnis fehlt (beim ersten Job). */
    fun ensureNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !notifAsked &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifAsked = true
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Konfliktfrage für Aufgaben der Job-Schicht: Dialog, solange die Seite lebt, sonst nummerieren (nichts wird überschrieben). */
    fun jobResolver(): suspend (FileConflict) -> ConflictChoice {
        val resolver = ConflictResolver { c ->
            val answer = CompletableDeferred<Pair<ConflictChoice, Boolean>?>()
            conflict = ConflictRequest(c, answer)
            val r = answer.await()
            conflict = null
            r
        }
        val activity = context as? android.app.Activity
        return { c ->
            if (activity != null && (activity.isFinishing || activity.isDestroyed)) ConflictChoice.RENAME
            else resolver.resolve(c)
        }
    }

    /** Startet eine lokale Dateioperation über [Jobs.submit]; Ergebnis, Rückgängig und Neuladen wie bei [runOp]. */
    fun runJob(title: String, verb: String, keepUndo: Boolean = false, work: JobWork) {
        ensureNotifications()
        if (!keepUndo) undo = emptyList()
        undoShell = false
        Jobs.submit(context, JobKind.FILE, title, work) { info, out ->
            conflict = null
            if (out == null) {
                note("Abgebrochen")
            } else {
                val r = out.payload as? OpResult
                if (r != null) {
                    report(r, verb)
                    if (r.undo.isNotEmpty()) undo = undo + r.undo
                } else {
                    note(out.message)
                }
            }
            selected = emptySet()
            reload++
        }
    }

    /**
     * Führt [block] als Hintergrund-Operation aus (Vordergrunddienst [FileOpService] mit Benachrichtigung);
     * der Fortschrittsdialog liest [progress], Abbruch über [FileOpTracker.cancel].
     */
    fun runOp(title: String, verb: String, block: suspend CoroutineScope.() -> OpResult) {
        opTitle = title
        progress = null
        undo = emptyList()
        val started = FileOpService.launch(
            context,
            title,
            { forward ->
                coroutineScope {
                    // Fortschritt der Oberfläche an Tracker/Benachrichtigung weitergeben
                    val fwd = launch { snapshotFlow { progress }.collect { p -> if (p != null) forward(p) } }
                    try {
                        block()
                    } finally {
                        fwd.cancel()
                    }
                }
            },
            onDone = { r ->
                opTitle = null
                progress = null
                conflict = null
                if (r == null) {
                    note("Abgebrochen")
                } else {
                    report(r, verb)
                    if (r.undo.isNotEmpty()) undo = r.undo
                }
                selected = emptySet()
                reload++
            },
        )
        if (!started) {
            opTitle = null
            note("Es läuft noch eine andere Aufgabe. Bitte warte, bis sie fertig ist.")
        }
    }

    /** Netzwerk-Übertragung: Hochladen (lokale Zwischenablage), Herunterladen oder Server -> Server über den Cache. */
    fun startNetTransfer() {
        val nc = netClip
        val localPaths = FileClipboard.items
        val localCut = FileClipboard.cut
        val targetConnId = tab.netId
        val destDir = path
        val destNames = rawItems.map { it.name }.toSet()
        val resolver = ConflictResolver { c ->
            val answer = CompletableDeferred<Pair<ConflictChoice, Boolean>?>()
            conflict = ConflictRequest(c, answer)
            val r = answer.await()
            conflict = null
            r
        }
        val upload = targetConnId != null
        val sources: List<String> = if (nc != null) nc.paths else localPaths
        if (sources.isEmpty()) return
        val move = if (nc != null) nc.cut else localCut
        runOp(if (move) "Verschieben" else "Kopieren", if (move) "Verschoben" else "Kopiert") {
            var done = 0
            var skipped = 0
            val errors = ArrayList<String>()
            val fromConn = nc?.let { netStore.get(it.connId) }
            val fromPw = nc?.let { netStore.password(it.connId) }.orEmpty()
            val toConn = targetConnId?.let { netStore.get(it) }
            val toPw = targetConnId?.let { netStore.password(it) }.orEmpty()
            if ((nc != null && fromConn == null) || (upload && toConn == null)) {
                return@runOp OpResult(0, 0, listOf("Verbindung nicht gefunden"), emptyList())
            }
            val total = sources.size
            sources.forEachIndexed { index, src ->
                if (!isActive) throw CancellationException("Abgebrochen")
                val name = src.trimEnd('/').substringAfterLast('/')
                val srcIsDir = if (nc != null) src in nc.dirs else File(src).isDirectory
                if (srcIsDir) {
                    skipped++
                    errors.add("$name: Ordner werden im Netzwerk nicht übertragen")
                    return@forEachIndexed
                }
                // Zielname und Konflikt
                var targetName = name
                val exists = if (upload) targetName in destNames else File(destDir, targetName).exists()
                if (exists) {
                    val targetPath = if (upload) FileManagerStateLogic.joinRemote(destDir, name) else File(destDir, name).path
                    when (resolver.resolve(FileConflict(src, targetPath, false))) {
                        ConflictChoice.SKIP -> { skipped++; return@forEachIndexed }
                        ConflictChoice.REPLACE -> Unit
                        ConflictChoice.RENAME -> targetName = FileNaming.unique(name) {
                            if (upload) it in destNames else File(destDir, it).exists()
                        }
                    }
                }
                val onProg: (Long, Long) -> Unit = { d, t -> progress = OpProgress(d, t, name, index, total) }
                val cancelled: () -> Boolean = { !isActive }
                val result: Result<Unit> = when {
                    // lokal -> Server
                    nc == null && toConn != null -> NetFileSources.upload(
                        toConn, File(src), FileManagerStateLogic.joinRemote(destDir, targetName),
                        onProg, cancelled, toPw,
                    )
                    // Server -> lokal
                    nc != null && fromConn != null && !upload -> NetFileSources.download(
                        fromConn, src, File(destDir, targetName), onProg, cancelled, fromPw,
                    )
                    // Server -> Server über eine Cache-Datei
                    nc != null && fromConn != null && toConn != null -> {
                        val tmp = File.createTempFile("fmnet", ".part", context.cacheDir)
                        try {
                            NetFileSources.download(fromConn, src, tmp, onProg, cancelled, fromPw).mapCatching {
                                NetFileSources.upload(
                                    toConn, tmp, FileManagerStateLogic.joinRemote(destDir, targetName),
                                    onProg, cancelled, toPw,
                                ).getOrThrow()
                            }
                        } finally {
                            tmp.delete()
                        }
                    }
                    else -> Result.failure(IllegalStateException("Nicht unterstützt"))
                }
                val failure = result.exceptionOrNull()
                if (failure is NetFileSources.CancelledException) throw CancellationException("Abgebrochen")
                if (failure != null) {
                    errors.add("$name: ${JobErrorText.network(failure)}")
                } else {
                    done++
                    if (move) {
                        val err = if (nc != null) netStore.source(nc.connId)?.delete(src) else LocalFiles.delete(src)
                        if (err != null) errors.add("$name: $err")
                    }
                }
            }
            // Ausgeschnittenes erst nach fehlerfreier Übertragung vergessen, sonst wäre ein neuer Versuch nicht möglich
            if (move && errors.isEmpty()) {
                netClip = null
                FileClipboard.clear()
            }
            OpResult(done, skipped, errors, emptyList())
        }
    }

    /** Fügt den Inhalt der Datei-Zwischenablage in den aktuellen Ordner ein. */
    fun startPaste(destDir: String? = null) {
        if (destDir == null && (netMode || (netClip != null && !shizukuMode))) {
            startNetTransfer()
            return
        }
        if (FileClipboard.isEmpty()) return
        val dest = destDir ?: path
        val shell = shizukuMode
        val move = FileClipboard.cut
        val resolver = ConflictResolver { c ->
            val answer = CompletableDeferred<Pair<ConflictChoice, Boolean>?>()
            conflict = ConflictRequest(c, answer)
            val r = answer.await()
            conflict = null
            r
        }
        undoShell = shell
        if (!shell) {
            // Lokal: Job-Schicht (Benachrichtigung, Liste, Abbruch)
            val sources = FileClipboard.items.toList()
            val work = FileJobs.copyMove(sources, dest, move, jobResolver())
            runJob(if (move) "Verschieben" else "Kopieren", if (move) "Verschoben" else "Kopiert") { ctx ->
                val o = work(ctx)
                // Wie FileOps.pasteClipboard: Ausschneiden leert die Zwischenablage nur ohne Fehler
                if (move && (o.payload as? OpResult)?.errors?.isEmpty() == true) FileClipboard.clear()
                o
            }
            return
        }
        runOp(if (move) "Verschieben" else "Kopieren", if (move) "Verschoben" else "Kopiert") {
            FileOps.pasteClipboard(
                destDir = dest,
                shell = shell,
                resolve = { c -> resolver.resolve(c) },
                onProgress = { progress = it },
            )
        }
    }

    fun startTrash(list: List<FileItem>) {
        val roots = StorageRoots.volumes(context).map { it.path }
        val groups = list.groupBy { StorageLogic.trashDir(StorageLogic.volumeFor(it.path, roots) ?: LocalFiles.root) }
        var first = true
        for ((dir, group) in groups) {
            runJob("Papierkorb", "In den Papierkorb", keepUndo = !first) { FileJobs.trash(group.map { it.path }, dir)(it) }
            first = false
        }
    }

    /** Entpackt [item] in einen Unterordner von [dir] (intoFolder) oder direkt in [dir]; Konflikte per Dialog. */
    fun startExtract(item: FileItem, dir: String, intoFolder: Boolean, names: Set<String>? = null) {
        val resolver = ConflictResolver { c ->
            val answer = CompletableDeferred<Pair<ConflictChoice, Boolean>?>()
            conflict = ConflictRequest(c, answer)
            val r = answer.await()
            conflict = null
            r
        }
        val target = if (intoFolder) {
            val folder = FileNaming.unique(FileManagerStateLogic.extractFolderName(item.name)) { File(dir, it).exists() }
            File(dir, folder)
        } else {
            File(dir)
        }
        val activity = context as? android.app.Activity
        runJob("Entpacken", if (dir == path) "Entpackt" else "Nach „${File(dir).name}“ entpackt") {
            FileJobs.extract(
                File(item.path), target, names,
                onConflict = { f ->
                    // Läuft im IO-Thread des Jobs: auf die Antwort des Dialogs warten (Seite weg: nummerieren)
                    if (activity != null && (activity.isFinishing || activity.isDestroyed)) ConflictAction.RENAME
                    else when (runBlocking { resolver.resolve(FileConflict(item.path, f.path, f.isDirectory)) }) {
                        ConflictChoice.SKIP -> ConflictAction.SKIP
                        ConflictChoice.REPLACE -> ConflictAction.REPLACE
                        ConflictChoice.RENAME -> ConflictAction.RENAME
                    }
                },
            )(it)
        }
    }

    fun startZip(list: List<FileItem>, target: File) {
        runJob("ZIP erstellen", "Gepackt") { FileJobs.zip(list.map { File(it.path) }, target)(it) }
    }

    /** Löschen ohne Rückfrage-Dialog (Einstellung „Beim Löschen bestätigen“ aus). */
    fun deleteNow(list: List<FileItem>) {
        if (local && trashEnabled && list.none { StorageLogic.isInTrash(it.path) }) startTrash(list)
        else if (local) runJob("Löschen", "Gelöscht") { FileJobs.deletePermanently(source, list.map { it.path })(it) }
        else runOp("Löschen", "Gelöscht") { FileOps.deletePermanently(source, list.map { it.path }) }
    }

    /** Öffnet eine lokale Datei; [shown] = Einträge ihres Ordners zum Weiterblättern. Archive führen zum Entpacken. */
    fun openLocal(filePath: String, shown: List<FileItem> = emptyList()) {
        FmRecents.record(context, filePath)
        val f = File(filePath)
        if (FmLogic.isArchive(f.name)) {
            dialog = FileDialog.Extract(FileItem(f.name, filePath, false, 0L, 0L), f.parent ?: path)
        } else {
            scope.launch { openWithNeighbours(context, filePath, shown) }
        }
    }

    /** Lädt eine Netzwerkdatei in den Zwischenspeicher und öffnet die Kopie; [confirmed] = Größe wurde bestätigt. */
    fun openRemote(item: FileItem, confirmed: Boolean = false) {
        val netId = tab.netId ?: return
        netJob?.cancel()
        netAttempt++
        val attempt = netAttempt
        netJob = scope.launch {
            try {
                val root = File(context.cacheDir, if (PrivateMode.active) FileNetOpenCache.DIR_PRIVATE else FileNetOpenCache.DIR)
                val conn = withContext(Dispatchers.IO) { netStore.get(netId) }
                if (conn == null) {
                    note("Diese Verbindung gibt es nicht mehr. Bitte unter „Netzwerk“ neu anlegen.")
                    return@launch
                }
                val known = withContext(Dispatchers.IO) { FileNetOpenCache.cached(root, conn, item, System.currentTimeMillis()) }
                if (known == null && !confirmed && FileNetOpenCache.needsQuestion(item.size)) {
                    netAsk = item
                    return@launch
                }
                val file = known ?: run {
                    netLoading = OpProgress(0L, item.size, item.name, 0, 0)
                    withContext(Dispatchers.IO) {
                        FileNetOpenCache.prune(root, item.size, System.currentTimeMillis())
                        val meter = SpeedMeter()
                        var last = 0L
                        FileNetOpenCache.fetch(root, conn, item, System.currentTimeMillis()) { part ->
                            NetFileSources.download(
                                conn, item.path, part,
                                progress = { done, total ->
                                    if (!confirmed && FileNetOpenCache.needsQuestion(maxOf(done, total))) {
                                        throw FileNetOpenCache.TooBigUnasked(total)
                                    }
                                    val now = System.currentTimeMillis()
                                    if (now - last >= 200L) {
                                        last = now
                                        val speed = meter.update(done)
                                        if (netAttempt == attempt) {
                                            netLoading = OpProgress(done, if (total > 0L) total else item.size, item.name, 0, 0, speed)
                                        }
                                    }
                                },
                                isCancelled = { !isActive },
                                password = netStore.password(netId).orEmpty(),
                            )
                        }
                    }
                }
                if (netAttempt != attempt) return@launch
                netLoading = null
                // App inzwischen im Hintergrund: Android verwirft den Start dann stillschweigend, also bis zur Rückkehr warten
                (context as? ComponentActivity)?.lifecycle?.withResumed { }
                if (FmLogic.isArchive(file.name)) {
                    dialog = FileDialog.ExtractTarget(FileItem(file.name, file.path, false, file.length(), 0L))
                } else {
                    if (OpenType.classify(mimeOf(file), file.name) == OpenType.Kind.TEXT) {
                        toast(context, "Kopie vom Server: Änderungen lassen sich hier nicht speichern.")
                    }
                    openWithNeighbours(context, file.path, emptyList())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileNetOpenCache.TooBigUnasked) {
                if (netAttempt == attempt) netAsk = item.copy(size = e.size)
            } catch (e: Exception) {
                if (netAttempt == attempt) note("„${item.name}“ lässt sich nicht öffnen. ${JobErrorText.network(e)}")
            } finally {
                if (netAttempt == attempt) netLoading = null
            }
        }
    }

    val actions = FmItemActions(
        onOpen = { item ->
            when {
                item.isDir -> navigate(item.path)
                local -> openLocal(item.path, items)
                shizukuMode -> note("Zum Öffnen die Datei zuerst über „⋮“ nach Download/Orbitly kopieren.")
                else -> openRemote(item)
            }
        },
        onCopy = { list ->
            if (netMode) {
                FileClipboard.clear()
                netClip = NetClip(tab.netId.orEmpty(), list.map { it.path }, false, list.filter { it.isDir }.map { it.path }.toSet())
            } else {
                netClip = null
                FileClipboard.set(list.map { it.path }, false)
            }
            selected = emptySet()
        },
        onCut = { list ->
            if (netMode) {
                FileClipboard.clear()
                netClip = NetClip(tab.netId.orEmpty(), list.map { it.path }, true, list.filter { it.isDir }.map { it.path }.toSet())
            } else {
                netClip = null
                FileClipboard.set(list.map { it.path }, true)
            }
            selected = emptySet()
        },
        onDelete = { if (confirmDelete) dialog = FileDialog.Delete(it) else deleteNow(it) },
        onRename = if (local || netMode) ({ dialog = FileDialog.Rename(it) }) else null,
        onEdit = if (local) ({ item -> if (!item.isDir && isMedia(item.name)) openEditor(context, item.path) }) else null,
        onCopyOut = if (shizukuMode) ({ item ->
            runAction {
                ShizukuFiles.copyOut(item.path) ?: run {
                    null.also { note("Kopiert nach Download/Orbitly") }
                }
            }
        }) else null,
        onProperties = if (local || shizukuMode) ({ dialog = FileDialog.Props(it) }) else null,
        onZip = if (local) ({ dialog = FileDialog.Pack(it) }) else null,
        onExtract = if (local) ({ item -> dialog = FileDialog.Extract(item, path) }) else null,
        onOpenWith = if (local) ({ item -> openVia(context, item.path, chooser = true) }) else null,
        onShare = if (local) ({ list -> shareFiles(context, list) }) else null,
        canEdit = { !it.isDir && isMedia(it.name) },
        isBookmarked = { FileManagerStateLogic.isBookmarked(StorageRoots.bookmarks(context), it.path) },
        onBookmark = if (!netMode) ({ item ->
            val before = StorageRoots.bookmarks(context)
            val mode = PrivateMode.active
            val removed = FileManagerStateLogic.isBookmarked(before, item.path)
            StorageRoots.saveBookmarks(context, FileManagerStateLogic.toggleBookmark(before, item.path))
            if (removed) {
                note("Lesezeichen entfernt: ${item.name}", "Rückgängig") {
                    // Nur im selben Modus: die Speicher für Normal- und Privat-Modus sind getrennt
                    if (PrivateMode.active == mode) StorageRoots.saveBookmarks(context, before)
                }
            } else {
                note("Lesezeichen gespeichert: ${item.name}. Du findest es unter „Orte“.")
            }
        }) else null,
        onTogglePrivate = if (local && privateOn) ({ item ->
            if (FilePrivateLogic.isMarked(item.path, PrivateAreas.all())) PrivateAreas.remove(context, item.path)
            else PrivateAreas.add(context, item.path)
            reload++
        }) else null,
    )

    BackHandler {
        val up = FileManagerStateLogic.parent(navRoot, path)
        when {
            homeOpen && local -> if (homeIsStart) onClose() else closeHome()
            selected.isNotEmpty() -> selected = emptySet()
            up != null -> navigate(up)
            tabs.size > 1 -> {
                val newCurrent = FileManagerStateLogic.currentAfterClose(current, current, tabs.size)
                navHist = FileNavLogic.histories(navHist, current)
                tabs = tabs.toMutableList().also { it.removeAt(current) }
                current = newCurrent
                selected = emptySet()
            }
            else -> onClose()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FmHeadArea(share = 0.25f) {
            if (privateOn) {
                FilePrivateBar(onLeave = { PrivateMode.leaveAndClean(context); syncPrivate() })
            }
            // Freier Speicher des Datenträgers des aktuellen Reiters (im Hintergrund gemessen)
            val usage by produceState<String?>(null, path, local, reload) {
                value = if (!local) null else withContext(Dispatchers.IO) {
                    runCatching {
                        val roots = StorageRoots.volumes(context).map { it.path }
                        val st = StatFs(StorageLogic.volumeFor(path, roots) ?: Environment.getExternalStorageDirectory().path)
                        FileHomeLogic.freeText(
                            Formatter.formatFileSize(context, st.availableBlocksLong * st.blockSizeLong),
                            Formatter.formatFileSize(context, st.blockCountLong * st.blockSizeLong),
                        )
                    }.getOrNull()
                }
            }
            val newTab: () -> Unit = {
                tabs = tabs + tab
                current = tabs.size - 1
                selected = emptySet()
            }
            // Bei nur einem Reiter entfällt die Reiterleiste (der Ordner steht in der Pfadleiste), „+“ rückt nach oben.
            // Auf der Startseite bleibt sie: Antippen führt zurück zum Ordner.
            val showTabs = tabs.size > 1 || (homeOpen && local)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Dateien", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    usage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                if (!showTabs) FmNewTabButton(newTab)
                TextButton(onClick = onClose) { Text("Schließen") }
            }

            if (showTabs) FmTabBar(
                tabs = tabs,
                current = current,
                onSelect = { current = it; selected = emptySet(); searchHit = null; closeHome() },
                onClose = { i ->
                    val newCurrent = FileManagerStateLogic.currentAfterClose(current, i, tabs.size)
                    navHist = FileNavLogic.histories(navHist, i)
                    tabs = tabs.toMutableList().also { it.removeAt(i) }
                    current = newCurrent
                    selected = emptySet()
                },
                onNew = newTab,
                volumes = volumes,
            )

            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(selected = local, onClick = { setShizuku(false) }, label = { Text("Lokal") })
                FilterChip(selected = shizukuMode, onClick = { setShizuku(true) }, label = { Text("Shizuku") })
                FilterChip(selected = netMode, onClick = { dialog = FileDialog.Net }, label = { Text("Netzwerk") })
                Box {
                    OutlinedButton(onClick = { placesMenu = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Orte") }
                    DropdownMenu(expanded = placesMenu, onDismissRequest = { placesMenu = false }) {
                        if (local) {
                            DropdownMenuItem(
                                text = { Text("Startseite") },
                                onClick = { placesMenu = false; selected = emptySet(); homeOpen = true },
                            )
                            HorizontalDivider()
                        }
                        places.forEach { root ->
                            DropdownMenuItem(
                                text = { Text(root.label) },
                                onClick = { placesMenu = false; openRoot(root) },
                            )
                        }
                        if (local) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Zuletzt geöffnet …") },
                                onClick = { placesMenu = false; dialog = FileDialog.Recent },
                            )
                        }
                        if (!netMode) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Pfad eingeben …") },
                                onClick = { placesMenu = false; pathText = path; pathDialog = true },
                            )
                            DropdownMenuItem(
                                text = { Text(if (showHidden) "Versteckte Dateien ausblenden" else "Versteckte Dateien zeigen") },
                                onClick = { placesMenu = false; FileSettings.toggleHidden(context) },
                            )
                            HorizontalDivider()
                            val here = StorageLogic.normalize(path)
                            val bookmarked = places.any { it.kind == RootKind.LESEZEICHEN && it.path == here }
                            if (bookmarked) {
                                val mark = places.first { it.kind == RootKind.LESEZEICHEN && it.path == here }
                                DropdownMenuItem(
                                    text = { Text("Lesezeichen umbenennen") },
                                    onClick = {
                                        placesMenu = false
                                        dialog = FileDialog.RenameBookmark(here, mark.label)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Lesezeichen nach oben") },
                                    onClick = {
                                        placesMenu = false
                                        StorageRoots.saveBookmarks(
                                            context,
                                            FileManagerStateLogic.moveBookmark(StorageRoots.bookmarks(context), here, -1),
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Lesezeichen nach unten") },
                                    onClick = {
                                        placesMenu = false
                                        StorageRoots.saveBookmarks(
                                            context,
                                            FileManagerStateLogic.moveBookmark(StorageRoots.bookmarks(context), here, 1),
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Lesezeichen entfernen") },
                                    onClick = {
                                        placesMenu = false
                                        StorageRoots.saveBookmarks(
                                            context,
                                            StorageLogic.removeBookmark(StorageRoots.bookmarks(context), here),
                                        )
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Aktuellen Ordner als Lesezeichen") },
                                    onClick = {
                                        placesMenu = false
                                        StorageRoots.saveBookmarks(
                                            context,
                                            StorageLogic.addBookmark(StorageRoots.bookmarks(context), here),
                                        )
                                        note("Lesezeichen gespeichert: ${File(here).name.ifEmpty { here }}")
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (shizukuMode) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { navigate(ShizukuFiles.root) }) { Text("Speicher") }
                    OutlinedButton(onClick = { navigate(ShizukuFiles.root + "/Android/data") }) { Text("Android/data") }
                    OutlinedButton(onClick = { navigate(ShizukuFiles.root + "/Android/obb") }) { Text("Android/obb") }
                }
                // Nur an der Wurzel: in Unterordnern zählt der Platz für die Liste
                if (path == ShizukuFiles.root) Text(
                    "Interne App-Daten (/data/data) kann Shizuku nicht öffnen, dafür wäre Root nötig.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (!allowed) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (shizukuMode) "Shizuku ist noch nicht bereit" else "Zugriff auf Dateien fehlt",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    if (shizukuMode) {
                        ShizukuGuide.message(ShizukuGuide.state(ShizukuBridge.isAvailable(), ShizukuBridge.hasPermission()))
                    } else {
                        "Damit du hier deine Ordner siehst, braucht Orbitly den „Zugriff auf alle Dateien“. Tippe auf „Erlauben“, schalte den Zugriff ein und komm dann zurück."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val shState = ShizukuGuide.state(ShizukuBridge.isAvailable(), ShizukuBridge.hasPermission())
                    OutlinedButton(onClick = {
                        if (shizukuMode) {
                            if (shState == ShizukuState.BERECHTIGUNG_FEHLT) {
                                ShizukuBridge.requestPermission()
                            } else {
                                val launch = context.packageManager.getLaunchIntentForPackage(ShizukuGuide.PACKAGE)
                                if (launch != null) {
                                    context.startActivity(launch)
                                } else {
                                    note("Shizuku ist nicht installiert. Bitte die Shizuku-App installieren.")
                                }
                            }
                        } else {
                            FileSettings.openAllFilesAccess(context)
                        }
                    }) { Text(if (shizukuMode) ShizukuGuide.actionLabel(shState) else "Erlauben") }
                    OutlinedButton(onClick = { reload++ }) { Text("Neu prüfen") }
                }
            }
            SnackbarHost(snack)
            return@Column
        }

        if (homeOpen && local) {
            FileHome(
                onOpenFolder = { openRoot(it) },
                onOpenFile = { openLocal(it) },
                onOpenFileFolder = { navigate(File(it).parent ?: it) },
                modifier = Modifier.weight(1f),
            )
            SnackbarHost(snack)
            return@Column
        }

        val navH = navHist[current]
        FmHeadArea(share = 0.28f) {
            FileNavBar(
                crumbs = FileNavLogic.crumbs(navRoot, path, if (local) StorageLogic.labelFor(navRoot, volumes) else "Speicher"),
                currentPath = path,
                onNavigate = { target -> target?.let { navigate(it) } },
                canBack = local && navH?.canBack == true,
                canForward = local && navH?.canForward == true,
                onBack = { navStep(forward = false) },
                onForward = { navStep(forward = true) },
                onUp = FileManagerStateLogic.parent(navRoot, path)?.let { up -> val goUp: () -> Unit = { navigate(up) }; goUp },
                allowTyping = !netMode,
                showJumps = local,
            )

            // Bleibt auch bei aktiver Auswahl: die Liste springt nicht unter dem Finger, und „Ähnlichkeit“ braucht eine gewählte Datei
            FmSortBar(
                sort = sort,
                onSort = { requestSort(it) },
                chain = chain,
                onChain = { chainDialog = true },
                grid = grid,
                onGrid = { grid = it; FmPrefs.saveLastGrid(context, it); FileSettings.notifyChanged() },
            )

            // Laufende und fertige Aufgaben: gehören zum begrenzten Kopf, sonst verdrängen sie bei großer Schrift die Liste
            JobListBar()
        }

        val hiddenN = rawItems.hiddenCount()
        val nomedia = rawItems.hasNomedia()
        // Platz für den Ladebalken immer freihalten, sonst springt die Liste bei jedem Laden
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "Ordner wird geladen" })
        }
        prog?.let { p ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(FmSortExt.evaluatedText(p.done, p.total), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { cancelSort() }) { Text("Abbrechen") }
                }
                LinearProgressIndicator(progress = { FmSortExt.fraction(p.done, p.total) }, modifier = Modifier.fillMaxWidth())
            }
        }
        sortNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }

        val footer: (@Composable () -> Unit)? = if ((!showHidden && hiddenN > 0) || nomedia) {
            {
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    if (!showHidden && hiddenN > 0) {
                        FlowRow {
                            Text(FmLogic.hiddenText(hiddenN), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 16.dp))
                            TextButton(onClick = { FileSettings.toggleHidden(context) }) { Text("Zeigen") }
                        }
                    }
                    if (nomedia) {
                        Text(
                            "Dieser Ordner enthält .nomedia: Galerie und Medienbibliothek ignorieren ihn.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        } else {
            null
        }
        when (FmLogic.listState(loadedTab == tab, error != null, rawItems.size, hiddenN, showHidden)) {
            FmListState.ERROR -> FmListHint(
                title = if (netMode) "Der Server-Ordner lässt sich nicht öffnen" else "Der Ordner lässt sich nicht öffnen",
                text = error,
                modifier = Modifier.weight(1f),
                actionLabel = "Erneut versuchen",
                onAction = { reload++ },
            )
            FmListState.EMPTY -> FmListHint(
                title = "Dieser Ordner ist leer",
                text = when {
                    local -> "Unten kannst du einen Ordner oder eine Datei anlegen."
                    netMode -> "Unten kannst du einen Ordner anlegen."
                    else -> null
                },
                modifier = Modifier.weight(1f),
            )
            FmListState.ONLY_HIDDEN -> FmListHint(
                title = "Hier gibt es nur Verstecktes",
                text = FmLogic.hiddenText(hiddenN) + ".",
                modifier = Modifier.weight(1f),
                actionLabel = "Zeigen",
                onAction = { FileSettings.toggleHidden(context) },
            )
            FmListState.LOADING, FmListState.CONTENT -> FmFileList(
                items = items,
                grid = grid,
                selected = selected,
                actions = actions,
                onToggle = { item ->
                    selected = if (item.path in selected) selected - item.path else selected + item.path
                },
                modifier = Modifier.weight(1f),
                thumbs = local,
                navMemory = navScroll,
                navKey = path,
                onSelectionChange = { selected = it },
                extraInfo = { f -> if (sort.key == FmSortKey.SIMILARITY || (chainOn && chain.any { it.key == FmSortKey.SIMILARITY })) FmSortExt.similarityText(extScores[f.path]) else null },
                footer = footer,
                highlight = searchHit,
            )
        }

        SnackbarHost(snack)

        // Einfügen-Leiste (blendet sich bei leerer Datei-Zwischenablage aus)
        val nc = netClip
        if (nc != null && !shizukuMode) {
            Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        FileClipboard.countLabel(nc.paths.size) + if (nc.cut) " (ausgeschnitten)" else " (kopiert)",
                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                    )
                    Row {
                        TextButton(onClick = { netClip = null }) { Text("Abbrechen") }
                        TextButton(onClick = { startPaste() }) { Text("Einfügen") }
                    }
                }
            }
        } else {
            // Netz-Tab mit lokaler Zwischenablage: Einfügen lädt hoch
            PasteBar(onPaste = { startPaste() }, onCancel = FileClipboard::clear)
        }

        // Aktionsleiste unten: mit einer Hand erreichbar
        if (selected.isNotEmpty()) {
            val chosen = items.filter { it.path in selected }
            FmSelectionBar(
                count = chosen.size,
                total = items.size,
                onAll = { selected = items.map { it.path }.toSet() },
                onNone = { selected = emptySet() },
                onCopy = { actions.onCopy(chosen) },
                onCut = { actions.onCut(chosen) },
                onDelete = { actions.onDelete(chosen) },
                onZip = actions.onZip?.let { f -> { f(chosen) } },
                editable = true,
                onRename = if (local) ({ dialog = FileDialog.Batch(chosen) }) else null,
                onInvert = { selected = FmSelection.invert(items.map { it.path }, selected) },
                onRange = { selected = FmSelection.fillBetween(items.map { it.path }, selected) },
                more = if (local) buildList {
                    if (mediaOf(chosen).isNotEmpty()) add(FmMoreAction("Abspielen (${mediaOf(chosen).size})") { playlist = mediaOf(chosen) })
                    if (chosen.size == 1 && !chosen[0].isDir) add(FmMoreAction("Öffnen mit") { openVia(context, chosen[0].path, chooser = true) })
                    add(FmMoreAction("Duplikate finden") { dupEntries = chosen })
                    if (chosen.size == 1) add(FmMoreAction("Eigenschaften") { dialog = FileDialog.Props(chosen[0]) })
                } else emptyList(),
                direct = if (local) listOf(
                    FmMoreAction("Verschieben nach…") { dialog = FileDialog.PickTarget(chosen, true) },
                    FmMoreAction("Kopieren nach…") { dialog = FileDialog.PickTarget(chosen, false) },
                    FmMoreAction("Teilen") { shareFiles(context, chosen) },
                ) else emptyList(),
            )
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tap = Modifier.heightIn(min = 48.dp)
                if (local) OutlinedButton(onClick = { homeOpen = true }, modifier = tap) { Text("Start") }
                OutlinedButton(onClick = { dialog = FileDialog.Search }, modifier = tap) { Text("Suchen") }
                if (local || netMode) {
                    OutlinedButton(onClick = { dialog = FileDialog.NewFolder }, modifier = tap) { Text("Neuer Ordner") }
                }
                if (local) {
                    OutlinedButton(onClick = { dialog = FileDialog.NewFile }, modifier = tap) { Text("Neue Datei") }
                }
                if (local) OutlinedButton(onClick = { dialog = FileDialog.Trash }, modifier = tap) { Text("Papierkorb") }
                if (undo.isNotEmpty()) {
                    OutlinedButton(onClick = { doUndo() }, modifier = tap) { Text("Rückgängig") }
                }
                Box {
                    OutlinedButton(onClick = { toolsMenu = true }, modifier = tap) { Text("Mehr") }
                    DropdownMenu(expanded = toolsMenu, onDismissRequest = { toolsMenu = false }) {
                        if (local && mediaOf(items).size >= 2) {
                            DropdownMenuItem(text = { Text("Alle abspielen") }, onClick = { toolsMenu = false; playlist = mediaOf(items) })
                        }
                        if (local) DropdownMenuItem(text = { Text("Duplikate finden") }, onClick = { toolsMenu = false; dupEntries = items })
                        DropdownMenuItem(text = { Text("Neu laden") }, onClick = { toolsMenu = false; reload++ })
                    }
                }
            }
        }
    }

    // --- Fortschritt und Konflikte ---
    opTitle?.let { title ->
        OpProgressDialog(
            title = title,
            progress = progress,
            onCancel = {
                conflict?.answer?.complete(null)
                FileOpTracker.cancel()
            },
        )
    }
    netLoading?.let { p ->
        OpProgressDialog(
            title = "Datei wird geladen",
            progress = p,
            onCancel = {
                netAttempt++
                netJob?.cancel()
                netLoading = null
            },
        )
    }
    netAsk?.let { item ->
        AlertDialog(
            onDismissRequest = { netAsk = null },
            title = { Text("Große Datei laden?") },
            text = {
                Text(
                    (if (item.size > 0L) "„${item.name}“ ist ${ProgressFormat.bytes(item.size)} groß" else "„${item.name}“ ist groß") +
                        " und wird zum Öffnen erst vollständig geladen. Das kann dauern und mobile Daten verbrauchen.",
                )
            },
            confirmButton = { TextButton(onClick = { netAsk = null; openRemote(item, confirmed = true) }) { Text("Laden") } },
            dismissButton = { TextButton(onClick = { netAsk = null }) { Text("Abbrechen") } },
        )
    }
    conflict?.let { req ->
        ConflictDialog(
            conflict = req.conflict,
            onChoice = { choice, forAll -> req.answer.complete(choice to forAll) },
            onCancel = { req.answer.complete(null) },
        )
    }

    // --- Dialoge ---
    if (pathDialog) {
        AlertDialog(
            onDismissRequest = { pathDialog = false },
            title = { Text("Pfad eingeben") },
            text = {
                OutlinedTextField(
                    value = pathText,
                    onValueChange = { pathText = it },
                    singleLine = true,
                    label = { Text("z. B. /storage/emulated/0/Android/data") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pathDialog = false
                    val target = StorageLogic.canonicalStorage(pathText.trim())
                    if (target.startsWith("/")) navigate(target) else note("Pfad muss mit / beginnen")
                }) { Text("Öffnen") }
            },
            dismissButton = { TextButton(onClick = { pathDialog = false }) { Text("Abbrechen") } },
        )
    }
    dupEntries?.let { entries ->
        DuplicateFinderDialog(
            entries = entries,
            reloadTick = reload,
            onShow = { item ->
                dupEntries = null
                navigate(item.path.substringBeforeLast('/').ifEmpty { "/" })
            },
            onDelete = { list -> if (confirmDelete) dialog = FileDialog.Delete(list) else deleteNow(list) },
            onMoveOrCopy = { list, move -> dialog = FileDialog.PickTarget(list, move) },
            onPlay = { list -> playlist = list },
            onDismiss = { dupEntries = null },
        )
    }
    playlist?.let { list -> MediaPlaylistDialog(initial = list, onDismiss = { playlist = null }) }
    when (val d = dialog) {
        is FileDialog.Delete -> {
            val canTrash = local && trashEnabled && d.items.none { StorageLogic.isInTrash(it.path) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Löschen?") },
                text = {
                    Text(
                        if (canTrash) {
                            if (d.items.size == 1) "„${d.items[0].name}“ in den Papierkorb legen (wiederherstellbar) oder endgültig löschen?"
                            else "${d.items.size} Einträge in den Papierkorb legen (wiederherstellbar) oder endgültig löschen?"
                        } else {
                            if (d.items.size == 1) "„${d.items[0].name}“ wird endgültig gelöscht. Das lässt sich nicht rückgängig machen."
                            else "${d.items.size} Einträge werden endgültig gelöscht. Das lässt sich nicht rückgängig machen."
                        },
                    )
                },
                confirmButton = {
                    FlowRow {
                        if (canTrash) {
                            TextButton(onClick = {
                                dialog = null
                                startTrash(d.items)
                            }) { Text("Papierkorb") }
                        }
                        TextButton(onClick = {
                            dialog = null
                            if (local) runJob("Löschen", "Gelöscht") { FileJobs.deletePermanently(source, d.items.map { it.path })(it) }
                            else runOp("Löschen", "Gelöscht") { FileOps.deletePermanently(source, d.items.map { it.path }) }
                        }) { Text(if (canTrash) "Endgültig löschen" else "Löschen") }
                    }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Abbrechen") } },
            )
        }
        is FileDialog.Rename -> NameDialog(
            title = "Umbenennen",
            initial = d.item.name,
            fileName = true,
            renaming = true,
            onOk = { name ->
                dialog = null
                val netId = tab.netId
                if (netId != null) {
                    runAction {
                        val conn = netStore.get(netId)
                        val clean = name.trim()
                        FileNaming.validate(clean) ?: if (conn == null) "Verbindung nicht gefunden" else {
                            val to = FileManagerStateLogic.joinRemote(
                                d.item.path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }, clean,
                            )
                            NetFileSources.rename(conn, d.item.path, to, netStore.password(netId).orEmpty())
                                .exceptionOrNull()?.let { "Umbenennen hat nicht geklappt. ${JobErrorText.network(it)}" }
                        }
                    }
                } else {
                    val oldPath = d.item.path
                    val newPath = File(File(oldPath).parentFile, name.trim()).path
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) { FileOps.rename(oldPath, name) }
                        selected = emptySet()
                        if (problem != null) {
                            note(problem)
                        } else {
                            undo = listOf(UndoEntry(oldPath, newPath))
                            undoShell = shizukuMode
                            note("Umbenannt in „${name.trim()}“", "Rückgängig") { doUndo() }
                        }
                        reload++
                    }
                }
            },
            onCancel = { dialog = null },
        )
        FileDialog.NewFolder -> NameDialog(
            title = "Neuer Ordner",
            initial = "",
            onOk = { name ->
                dialog = null
                val parent = path
                val netId = tab.netId
                if (netId != null) {
                    runAction {
                        val conn = netStore.get(netId)
                        val clean = name.trim()
                        FileNaming.validate(clean) ?: if (conn == null) "Verbindung nicht gefunden" else {
                            NetFileSources.mkdir(
                                conn, FileManagerStateLogic.joinRemote(parent, clean), netStore.password(netId).orEmpty(),
                            ).exceptionOrNull()?.let { "Der Ordner wurde nicht angelegt. ${JobErrorText.network(it)}" }
                        }
                    }
                } else {
                    runAction { FileOps.newFolder(parent, name) }
                }
            },
            onCancel = { dialog = null },
        )
        FileDialog.NewFile -> NameDialog(
            title = "Neue Datei",
            initial = "",
            onOk = { name ->
                dialog = null
                val parent = path
                runAction { FileOps.newFile(parent, name) }
            },
            onCancel = { dialog = null },
        )
        is FileDialog.Pack -> NameDialog(
            title = "ZIP-Archiv erstellen",
            initial = (if (d.items.size == 1) d.items[0].name.substringBeforeLast('.', d.items[0].name) else "Archiv") + ".zip",
            onOk = { raw ->
                dialog = null
                val name = raw.trim().let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
                val target = File(path, name)
                scope.launch {
                    val problem = FileNaming.validate(name)
                        ?: if (withContext(Dispatchers.IO) { target.exists() }) "Name existiert schon" else null
                    if (problem != null) note(problem) else startZip(d.items, target)
                }
            },
            onCancel = { dialog = null },
        )
        is FileDialog.Props -> FilePropsDialog(d.item, shizuku = shizukuMode) { dialog = null }
        is FileDialog.Batch -> BatchRenameDialog(
            dir = path,
            items = d.items,
            otherNames = rawItems.filter { o -> d.items.none { it.path == o.path } }.map { it.name },
            onFinished = { message ->
                dialog = null
                note(message)
                selected = emptySet()
                reload++
            },
            onDismiss = { dialog = null },
            onUndo = { undo = it; undoShell = false },
        )
        FileDialog.Search -> FileSearchDialog(
            source = source,
            startPath = path,
            onOpen = { item ->
                dialog = null
                navigate(if (item.isDir) item.path else item.path.substringBeforeLast('/').ifEmpty { "/" })
                if (!item.isDir) {
                    searchHit = item.path
                    if (!showHidden && item.name.startsWith(".")) {
                        note("„${item.name}“ ist eine versteckte Datei.", "Zeigen") { if (!FileSettings.showHidden(context)) FileSettings.toggleHidden(context) }
                    }
                }
            },
            onDismiss = { dialog = null },
        )
        FileDialog.Trash -> {
            var trashTick by remember { mutableIntStateOf(0) }
            val trashPath = remember(path) {
                val vols = StorageRoots.volumes(context).map { it.path }
                StorageLogic.trashDir(StorageLogic.volumeFor(path, vols) ?: LocalFiles.root)
            }
            // null = wird noch gelesen: der Dialog erscheint erst danach, sonst stünde kurz „leer“ da
            val trashEntries by produceState<List<TrashEntry>?>(null, trashTick) {
                value = withContext(Dispatchers.IO) { FileOps.listTrash(trashPath) }
            }
            trashEntries?.let { list ->
                TrashDialog(
                    entries = list,
                    onRestore = { chosen ->
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { FileOps.restore(chosen) }
                            report(r, "Wiederhergestellt")
                            trashTick++
                            reload++
                        }
                    },
                    onPurge = { chosen ->
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { FileOps.purge(chosen) }
                            report(r, "Endgültig gelöscht")
                            trashTick++
                        }
                    },
                    onEmpty = {
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { FileOps.emptyTrash(trashPath) }
                            report(r, "Papierkorb geleert")
                            trashTick++
                        }
                    },
                    onDismiss = { dialog = null },
                )
            }
        }
        is FileDialog.Extract -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Entpacken") },
            text = {
                Column {
                    Text(d.item.name)
                    TextButton(onClick = { dialog = null; startExtract(d.item, d.dir, true) }) {
                        Text("In Ordner „${FileManagerStateLogic.extractFolderName(d.item.name)}“")
                    }
                    TextButton(onClick = { dialog = null; startExtract(d.item, d.dir, false) }) {
                        Text(if (d.dir == path) "In aktuellen Ordner" else "Direkt in „${File(d.dir).name}“")
                    }
                    if (!d.item.name.endsWith(".gz", true) || d.item.name.endsWith(".tar.gz", true)) {
                        TextButton(onClick = { dialog = FileDialog.ArchiveContents(d.item, d.dir) }) { Text("Inhalt wählen…") }
                    }
                }
            },
            // Die drei Aktionen stehen untereinander: nebeneinander wurden sie auf schmalen Displays abgeschnitten.
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Abbrechen") } },
        )
        is FileDialog.ArchiveContents -> ArchiveContentsDialog(
            archive = File(d.item.path),
            onExtract = { names -> dialog = null; startExtract(d.item, d.dir, true, names) },
            onDismiss = { dialog = null },
        )
        is FileDialog.ExtractTarget -> {
            val pickPlaces by produceState<List<FmPlace>>(emptyList()) {
                value = withContext(Dispatchers.IO) {
                    StorageRoots.all(context)
                        .filter { it.kind != RootKind.PAPIERKORB && it.kind != RootKind.SHIZUKU }
                        .map { FmPlace(it.label, it.path) }
                }
            }
            FmFolderPicker(
                source = LocalFiles,
                startPath = StorageRoots.startPath(context) ?: LocalFiles.root,
                places = pickPlaces,
                title = "Wohin entpacken?",
                onPick = { dest -> dialog = FileDialog.Extract(d.item, dest) },
                onDismiss = { dialog = null },
            )
        }
        is FileDialog.PickTarget -> {
            val pickPlaces by produceState<List<FmPlace>>(emptyList()) {
                value = withContext(Dispatchers.IO) {
                    StorageRoots.all(context)
                        .filter { it.kind != RootKind.PAPIERKORB }
                        .map { FmPlace(it.label, it.path) }
                }
            }
            FmFolderPicker(
                source = source,
                startPath = path,
                places = pickPlaces,
                blocked = d.items.filter { it.isDir }.map { it.path },
                title = if (d.move) "Verschieben nach…" else "Kopieren nach…",
                onPick = { dest ->
                    dialog = null
                    FileClipboard.set(d.items.map { it.path }, d.move)
                    netClip = null
                    startPaste(dest)
                },
                onDismiss = { dialog = null },
            )
        }
        FileDialog.Recent -> FmRecentDialog(
            onOpenFile = { p -> dialog = null; openLocal(p) },
            onOpenFolder = { p -> dialog = null; navigate(File(p).parent ?: p) },
            onDismiss = { dialog = null },
        )
        is FileDialog.RenameBookmark -> NameDialog(
            title = "Lesezeichen umbenennen",
            initial = d.label,
            fileName = false,
            renaming = false,
            onOk = { name ->
                dialog = null
                StorageRoots.saveBookmarks(
                    context,
                    StorageLogic.renameBookmark(StorageRoots.bookmarks(context), d.path, name),
                )
            },
            onCancel = { dialog = null },
        )
        FileDialog.Net -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Netzwerk") },
            text = {
                Box(Modifier.fillMaxWidth().height(420.dp)) {
                    NetConnectionsScreen(
                        onOpen = { conn ->
                            dialog = null
                            tabs = tabs.toMutableList().also { it[current] = FmTab(false, "/", conn.id) }
                            selected = emptySet()
                        },
                    )
                }
            },
            confirmButton = { TextButton(onClick = { dialog = null }) { Text("Schließen") } },
        )
        null -> Unit
    }
}

/** Archiv-Inhalt ohne Entpacken anzeigen und einzelne Einträge zum Teil-Entpacken wählen. */
@Composable
private fun ArchiveContentsDialog(archive: File, onExtract: (Set<String>) -> Unit, onDismiss: () -> Unit) {
    val entries by produceState<Result<List<ArchiveEntry>>?>(null, archive) {
        value = withContext(Dispatchers.IO) { runCatching { ArchiveTools.list(archive) } }
    }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Inhalt wählen") },
        text = {
            val r = entries
            when {
                r == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                r.isFailure -> Text(r.exceptionOrNull()?.message ?: "Archiv nicht lesbar", color = MaterialTheme.colorScheme.error)
                else -> androidx.compose.foundation.lazy.LazyColumn(Modifier.height(320.dp)) {
                    itemsIndexed(r.getOrThrow().take(2000)) { _, e ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { chosen = if (e.name in chosen) chosen - e.name else chosen + e.name },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = e.name in chosen, onCheckedChange = null)
                            Text(e.name, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = { onExtract(chosen) }) { Text("Auswahl entpacken") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/**
 * Teil des Kopfes über der Dateiliste. Bei großer Schrift oder niedrigem Fenster (quer) wird er in der Höhe begrenzt
 * und scrollt für sich, sonst bliebe für die Liste weniger als eine Zeile übrig.
 */
@Composable
private fun FmHeadArea(share: Float, content: @Composable () -> Unit) {
    val cfg = LocalConfiguration.current
    val tight = cfg.fontScale > 1.3f || cfg.screenHeightDp < 480
    val limit = if (tight) Modifier.heightIn(max = (cfg.screenHeightDp * share).dp).verticalScroll(rememberScrollState()) else Modifier
    Column(limit.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
}
