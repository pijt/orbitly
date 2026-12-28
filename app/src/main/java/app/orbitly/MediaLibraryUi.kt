package app.orbitly

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.content.Context as Ctx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Medienbibliothek wie die MX-Player-Startseite: Ordner → Videos/Audio. */
class MediaLibraryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        val positions = PlayerStore(this).allPositions()
        setContent { FloatTheme { Surface(Modifier.fillMaxSize()) { MediaLibraryScreen(positions) } } }
    }
}

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

private fun hasFullMediaPermission(ctx: Ctx): Boolean =
    mediaPermissions().all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

/** Android 14: Nutzer hat nur „ausgewählte Fotos und Videos“ freigegeben. */
private fun hasPartialMediaAccess(ctx: Ctx): Boolean =
    Build.VERSION.SDK_INT >= 34 && !hasFullMediaPermission(ctx) &&
        ContextCompat.checkSelfPermission(ctx, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") ==
        PackageManager.PERMISSION_GRANTED

private fun hasMediaPermission(ctx: Ctx): Boolean = hasFullMediaPermission(ctx) || hasPartialMediaAccess(ctx)

private fun requestPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 34) mediaPermissions() + "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
    else mediaPermissions()

private fun findActivity(ctx: Ctx): android.app.Activity? {
    var c: Ctx? = ctx
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

private fun openAppSettings(ctx: Ctx) {
    val i = android.content.Intent(
        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:" + ctx.packageName),
    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(i) }.onFailure {
        runCatching {
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

private const val PREFS = "medialib"

private fun libPrefs(ctx: Ctx) = ctx.getSharedPreferences(PREFS, Ctx.MODE_PRIVATE)

private fun loadRecent(ctx: Ctx): List<String> =
    libPrefs(ctx).getString("recent", "").orEmpty().split('\n').filter { it.isNotBlank() }

private fun playEntry(ctx: Ctx, folders: List<MediaFolder>, e: MediaEntry, onRecent: (String) -> Unit) {
    val (list, idx) = MediaLibrary.folderPlaylist(folders, e)
    PlayerRecents(ctx).record(RecentItem(e.uri, e.title, e.isVideo))
    playMedia(ctx, list.map { Uri.parse(it.uri) }, idx) { onRecent(e.uri) }
}

/** „Ordner abspielen“: alle Medien des Ordners in der Reihenfolge der Liste als Playlist (lange Listen übergibt VideoPlayerActivity.start per PlaylistHandoff). */
private fun playFolder(ctx: Ctx, folder: MediaFolder, onRecent: (String) -> Unit) {
    val list = MediaFolderFilter.folderPlayAll(folder)
    if (list.isEmpty()) return
    PlayerRecents(ctx).record(RecentItem(list[0].uri, list[0].title, list[0].isVideo))
    playMedia(ctx, list.map { Uri.parse(it.uri) }, 0, onRecent)
}

private fun playMedia(ctx: Ctx, uris: List<Uri>, idx: Int, onRecent: (String) -> Unit) {
    uris.getOrNull(idx)?.let { onRecent(it.toString()) }
    VideoPlayerActivity.start(ctx, uris, idx)
}

@Composable
fun MediaLibraryScreen(positions: Map<String, Long> = emptyMap()) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasMediaPermission(ctx)) }
    var partial by remember { mutableStateOf(hasPartialMediaAccess(ctx)) }
    var denied by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var pos by remember { mutableStateOf(positions) }
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(MediaKind.ALL) }
    var allEntries by remember { mutableStateOf<List<MediaEntry>>(emptyList()) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(MediaSort.decode(libPrefs(ctx).getString("sort", null))) }
    var view by rememberSaveable { mutableStateOf(0) } // 0 Ordner, 1 Dateien, 2 Zuletzt
    var recent by remember { mutableStateOf(loadRecent(ctx)) }
    var showUrl by remember { mutableStateOf(false) }
    var showFilter by remember { mutableStateOf(false) }
    var filterCfg by remember { mutableStateOf(MediaFolderFilterStore(ctx).load()) }
    val onRecent: (String) -> Unit = { u ->
        recent = MediaLibrary.pushRecent(recent, u)
        libPrefs(ctx).edit().putString("recent", recent.joinToString("\n")).apply()
    }
    val setSort: (MediaSort) -> Unit = { s ->
        sort = s
        libPrefs(ctx).edit().putString("sort", s.encode()).apply()
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasMediaPermission(ctx)
        partial = hasPartialMediaAccess(ctx)
        val act = findActivity(ctx)
        val rationale = act != null && requestPermissions().any {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(act, it)
        }
        denied = MediaLibrary.permanentlyDenied(true, granted, rationale)
    }

    // Nach Rückkehr (onResume): Recht, Liste und Fortschritt neu lesen
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                granted = hasMediaPermission(ctx)
                partial = hasPartialMediaAccess(ctx)
                pos = PlayerStore(ctx).allPositions()
                reload++
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    // Neue Medien: MediaStore-Änderungen melden (kurz gebündelt) und Liste neu lesen
    DisposableEffect(granted) {
        if (!granted) return@DisposableEffect onDispose { }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val reloadRun = Runnable { reload++ }
        val obs = object : android.database.ContentObserver(h) {
            override fun onChange(selfChange: Boolean) {
                h.removeCallbacks(reloadRun)
                h.postDelayed(reloadRun, 800)
            }
        }
        val r = ctx.contentResolver
        r.registerContentObserver(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, obs)
        r.registerContentObserver(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, obs)
        onDispose {
            h.removeCallbacks(reloadRun)
            r.unregisterContentObserver(obs)
        }
    }

    LaunchedEffect(granted, reload, filterCfg) {
        if (granted) {
            val entries = withContext(Dispatchers.IO) { loadFilteredEntries(ctx, filterCfg) }
            allEntries = entries
            loaded = true
        }
    }
    val allFolders = remember(allEntries, sort, pos) {
        MediaLibrary.group(allEntries, System.currentTimeMillis() / 1000, pos, sort = sort)
    }
    val folders = remember(allFolders, kind, query) { MediaLibrary.filterFolders(allFolders, kind, query) }

    androidx.activity.compose.BackHandler(enabled = openKey != null) { openKey = null }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        val open = folders.firstOrNull { it.key == openKey }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                open?.name ?: "Medienbibliothek",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(16.dp).semantics { heading() },
            )
            if (open == null) AppNavMoreApps(current = null)
        }
        if (open == null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Aktive Ansicht mit ● markiert; Trefferfläche mindestens 48 dp hoch.
                listOf(0 to "Ordner", 1 to "Dateien", 2 to "Zuletzt", 3 to "Ordner durchsuchen").forEach { (v, label) ->
                    LibraryChoice(label = label, chosen = view == v, onClick = { view = v })
                }
                TextButton(onClick = { showUrl = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Netzwerk-Stream") }
                TextButton(onClick = { showFilter = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ordner-Filter") }
            }
        }
        // Vor dem return unten: Die Knöpfe sind auch in „Ordner durchsuchen“ sichtbar.
        if (showUrl) StreamDialog(ctx, onRecent) { showUrl = false }
        if (showFilter) MediaFolderFilterDialog(allFolders.map { it.key }, { showFilter = false }) { filterCfg = it }
        if (open == null && view == 3) {
            MediaBrowseScreen { view = 0 }
            return@Column
        }
        if (!granted) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp)) {
                Text("Für die Bibliothek wird der Zugriff auf Videos und Audio benötigt.")
                if (denied) {
                    Text("Der Zugriff wurde dauerhaft abgelehnt. Bitte in den App-Einstellungen erlauben.")
                    TextButton(onClick = { openAppSettings(ctx) }) { Text("App-Einstellungen") }
                } else {
                    TextButton(onClick = { launcher.launch(requestPermissions()) }) { Text("Zugriff erlauben") }
                }
            }
            return@Column
        }
        // Eigene Scrollposition je Ansicht und Ordner. Die Bedienzeilen scrollen mit, damit im Querformat Platz für die Liste bleibt.
        val listState = rememberSaveable(view, open?.key, saver = LazyListState.Saver) { LazyListState() }
        val shownItems = remember(open, view, allFolders, folders, sort, recent) {
            when {
                open != null -> open.items
                view == 1 -> MediaLibrary.flatten(folders, sort)
                view == 2 -> MediaLibrary.recentItems(folders, recent)
                else -> emptyList()
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            item(key = "bedienung") {
                Column {
                    if (open != null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                        TextButton(onClick = { openKey = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Zurück") }
                        TextButton(onClick = { playFolder(ctx, open, onRecent) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Ordner abspielen") }
                    }
                    LibraryControls(
                        sort = sort, onSort = setSort,
                        query = query, onQuery = { query = it },
                        kind = kind, onKind = { kind = it },
                    )
                    if (partial) Text(
                        "Nur ausgewählte Medien sind freigegeben. Für die ganze Bibliothek unter App-Einstellungen alle Medien erlauben.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    val filtered = query.isNotBlank() || kind != MediaKind.ALL
                    val hint = when {
                        !loaded -> "Medien werden geladen …"
                        folders.isEmpty() && filtered -> "Keine Medien gefunden. Ändere den Suchbegriff oder die Auswahl oben."
                        folders.isEmpty() -> "Keine Medien gefunden. Prüfe unter „Ordner-Filter“, ob Ordner ausgeschlossen sind, oder nutze „Ordner durchsuchen“."
                        open == null && view == 2 && shownItems.isEmpty() && filtered -> "Nichts davon wurde zuletzt gespielt. Ändere den Suchbegriff oder die Auswahl oben."
                        open == null && view == 2 && shownItems.isEmpty() -> "Hier ist noch nichts. Gespielte Dateien erscheinen unter „Zuletzt“."
                        else -> null
                    }
                    if (hint != null) Text(hint, Modifier.padding(16.dp))
                    if (shownItems.isNotEmpty()) Text(
                        "Antippen spielt ab, lange tippen öffnet mit einer anderen App.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            if (open == null && view == 0) {
                items(folders, key = { "o:" + it.key }) { f ->
                    MediaFolderRow(
                        name = f.name,
                        detail = if (f.items.size == 1) "1 Medium" else "${f.items.size} Medien",
                        newLabel = if (f.newCount > 0) "Neu: ${f.newCount}" else null,
                        onOpen = { openKey = f.key },
                        onPlay = { playFolder(ctx, f, onRecent) },
                    )
                    HorizontalDivider()
                }
            } else {
                items(shownItems, key = { "m:" + it.entry.uri }) { item ->
                    LibraryItemRow(ctx, item) { playEntry(ctx, allFolders, item.entry, onRecent) }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** Knopf einer Auswahlreihe: sichtbar mit ● markiert, für TalkBack als „ausgewählt“ gemeldet. */
@Composable
private fun LibraryChoice(label: String, chosen: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).semantics { selected = chosen; contentDescription = label },
    ) { Text(if (chosen) "● $label" else label) }
}

/** Sortieren, Suchen und Medienart. */
@Composable
private fun LibraryControls(
    sort: MediaSort, onSort: (MediaSort) -> Unit,
    query: String, onQuery: (String) -> Unit,
    kind: MediaKind, onKind: (MediaKind) -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MediaSortKey.values().forEach { k ->
            val on = sort.key == k
            TextButton(
                onClick = { onSort(if (on) sort.copy(ascending = !sort.ascending) else MediaSort(k, true)) },
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    selected = on
                    contentDescription = "Sortieren nach " + k.label + if (on) (if (sort.ascending) ", aufsteigend" else ", absteigend") else ""
                },
            ) {
                Text(k.label + if (on) (if (sort.ascending) " ↑" else " ↓") else "")
            }
        }
    }
    OutlinedTextField(
        query, onQuery, singleLine = true, label = { Text("Suchen") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MediaKind.values().forEach { k -> LibraryChoice(label = k.label, chosen = kind == k, onClick = { onKind(k) }) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryItemRow(ctx: Context, item: MediaItemView, onPlay: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().combinedClickable(
            onClickLabel = "Abspielen",
            onClick = onPlay,
            onLongClickLabel = "Mit anderer App öffnen",
            // Lange tippen: „Öffnen mit“ (System-Chooser)
            onLongClick = {
                OpenWith.open(ctx, Uri.parse(item.entry.uri), if (item.entry.isVideo) "video/*" else "audio/*", true)
            },
        ).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            MediaThumb(ctx, item.entry)
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)) {
                Text(item.entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val info = MediaLibrary.infoLine(item.entry)
                if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall)
            }
            Text(MediaLibrary.formatDuration(item.entry.durationMs), style = MaterialTheme.typography.bodySmall)
        }
        if (item.isNew) Text("Neu", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
        if (item.progress > 0f) LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    }
}

@Composable
private fun StreamDialog(ctx: Context, onRecent: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Netzwerk-Stream öffnen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    url, { url = it; error = false }, singleLine = true, isError = error, label = { Text("Internetadresse") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                    if (!t.isNullOrBlank()) { url = t.trim(); error = false }
                }) { Text("Einfügen") }
                if (error) Text("Das ist keine gültige Adresse. Sie beginnt zum Beispiel mit https:// und enthält keine Leerzeichen.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val u = MediaLibrary.normalizeStreamUrl(url)
                if (u == null) error = true else {
                    onDismiss()
                    PlayerRecents(ctx).record(RecentItem(u, PlayerHomeLogic.titleFromUri(u), true))
                    playMedia(ctx, listOf(Uri.parse(u)), 0) { }
                }
            }) { Text("Öffnen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Vorschaubild: erst [Thumbs] (Pfad), sonst Thumbnail des MediaStore (z. B. Album-Cover); sonst Platzhalter. */
@Composable
private fun MediaThumb(ctx: Context, e: MediaEntry) {
    val bmp by produceState<android.graphics.Bitmap?>(null, e.uri) {
        value = withContext(Dispatchers.IO) {
            val fromPath = if (e.dataPath.isNotEmpty()) {
                Thumbs.load(ctx, FileItem(e.title, e.dataPath, false, e.sizeBytes, e.dateAddedSec), 160)
            } else null
            fromPath ?: runCatching {
                ctx.contentResolver.loadThumbnail(Uri.parse(e.uri), android.util.Size(160, 160), null)
            }.getOrNull()
        }
    }
    Box(Modifier.size(width = 72.dp, height = 48.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        bmp?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}
