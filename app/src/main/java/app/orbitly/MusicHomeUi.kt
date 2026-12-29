package app.orbitly

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Einstieg für Musik: Bibliothek (Titel, Alben, Interpreten, Ordner), Zuletzt gespielt, gespeicherte Listen, Mini-Player.
 * Abgespielt wird über [VideoPlayerActivity.start]; Hintergrundwiedergabe und Benachrichtigung bleiben beim bestehenden [PlaybackService].
 */
class MusicHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        // „Öffnen mit“ für Audio (Alias MusicLauncher): Datei direkt im Player starten, keine Zwischenseite.
        val data = intent?.data
        if (savedInstanceState == null && intent?.action == Intent.ACTION_VIEW && data != null) {
            val title = PlayerHomeLogic.displayTitle(null, data.toString())
            PlayerRecents(this).record(RecentItem(data.toString(), title, false))
            VideoPlayerActivity.start(this, listOf(data), 0)
            finish()
            return
        }
        setContent { FloatTheme { Surface(Modifier.fillMaxSize()) { MusicHomeScreen() } } }
    }
}

private fun musicPermission(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasMusicPermission(ctx: Context): Boolean =
    ContextCompat.checkSelfPermission(ctx, musicPermission()) == PackageManager.PERMISSION_GRANTED

private fun musicActivity(ctx: Context): android.app.Activity? {
    var c: Context? = ctx
    while (c is ContextWrapper) { if (c is android.app.Activity) return c; c = c.baseContext }
    return null
}

/** Startet die Wiedergabe über den bestehenden Player und merkt den ersten Titel in „Zuletzt gespielt“. */
private fun playTracks(ctx: Context, tracks: List<MusicTrack>, index: Int, shuffle: Boolean) {
    val (list, start) = MusicLogic.playRequest(tracks, index, shuffle) ?: return
    val first = list[start]
    PlayerRecents(ctx).record(RecentItem(first.uri, first.title, false))
    VideoPlayerActivity.start(ctx, list.map { Uri.parse(it.uri) }, start)
}

private fun playRecents(ctx: Context, items: List<RecentItem>, index: Int) {
    if (items.isEmpty()) return
    PlayerRecents(ctx).record(items[index])
    VideoPlayerActivity.start(ctx, items.map { Uri.parse(it.uri) }, index)
}

private fun playSaved(ctx: Context, l: SavedPlaylist, shuffle: Boolean) {
    val r = MusicLogic.resolvePaths(l.paths) { File(it).isFile }
    val uris = r.existing.mapNotNull {
        runCatching { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(it)) }.getOrNull()
    }
    if (uris.isEmpty()) {
        Toast.makeText(ctx, "In „${l.name}“ gibt es keine abspielbaren Dateien mehr.", Toast.LENGTH_LONG).show()
        return
    }
    if (r.missing > 0) Toast.makeText(ctx, MusicLogic.missingText(r.missing), Toast.LENGTH_LONG).show()
    VideoPlayerActivity.start(ctx, if (shuffle) uris.shuffled() else uris, 0)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MusicHomeScreen() {
    val ctx = LocalContext.current
    val prefs = remember { MusicPrefs(ctx) }
    val recentsStore = remember { PlayerRecents(ctx) }
    val usage = remember { UsageStore(ctx, "music") }
    var topUsed by remember { mutableStateOf(usage.top(8)) }
    var granted by remember { mutableStateOf(hasMusicPermission(ctx)) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var recents by remember { mutableStateOf(recentsStore.load().filter { !it.isVideo }) }
    var lists by remember { mutableStateOf<List<SavedPlaylist>>(emptyList()) }
    var sort by remember { mutableStateOf(prefs.sort) }
    var shuffle by remember { mutableStateOf(prefs.shuffle) }
    var startPref by remember { mutableStateOf(prefs.startView) }
    var background by remember { mutableStateOf(PlayerStore(ctx).backgroundAudio) }
    var showOptions by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var viewName by rememberSaveable { mutableStateOf(MusicLogic.startView(prefs.startView, recents.isNotEmpty()).name) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    val view = MusicView.valueOf(viewName)

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        val act = musicActivity(ctx)
        val rationale = act != null && androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(act, musicPermission())
        denied = MediaLibrary.permanentlyDenied(true, ok, rationale)
    }

    // Nach Rückkehr: Recht, Zuletzt, Listen und Bibliothek neu lesen.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                granted = hasMusicPermission(ctx)
                recents = recentsStore.load().filter { !it.isVideo }
                lists = runCatching { PlaylistStore(ctx).load() }.getOrDefault(emptyList())
                topUsed = usage.top(8)
                reload++
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(granted, reload) {
        if (!granted) { tracks = emptyList(); loaded = false; return@LaunchedEffect }
        tracks = withContext(Dispatchers.IO) { MusicQuery.query(ctx.contentResolver) }
        loaded = true
    }

    val known = remember(tracks) { tracks.associateBy { it.uri } }
    val sortedAll = remember(tracks, sort) { MusicLogic.sortTracks(tracks, sort) }
    val hits = remember(sortedAll, query) { MusicLogic.filter(sortedAll, query) }
    val groups = remember(tracks, view) {
        when (view) {
            MusicView.ALBUMS -> MusicLogic.albums(tracks)
            MusicView.ARTISTS -> MusicLogic.artists(tracks)
            MusicView.FOLDERS -> MusicLogic.folders(tracks)
            else -> emptyList()
        }
    }
    val searching = MusicLogic.showsSearchResults(query)
    val openGroup = groups.firstOrNull { it.key == openKey }
    // Album, Interpret oder Ordner gibt es nicht mehr: zurück zur Übersicht, sonst täte die Zurück-Taste scheinbar nichts.
    LaunchedEffect(loaded, groups, openKey) {
        if (loaded && openKey != null && groups.none { it.key == openKey }) openKey = null
    }
    // Scroll-Position der Übersicht bleibt erhalten, wenn man aus einem Album usw. zurückkommt.
    val groupListState = rememberSaveable(view, saver = LazyListState.Saver) { LazyListState() }

    var mini by remember { mutableStateOf<MiniState?>(null) }
    val knownNow by rememberUpdatedState(known)
    LaunchedEffect(Unit) {
        while (true) { mini = readMini(ctx, knownNow); delay(500) }
    }
    // Nur Titel und Zustand, nicht die laufende Position: sonst würde die Liste zweimal je Sekunde neu gezeichnet.
    val now by remember { derivedStateOf { mini?.let { m -> m.uri?.let { u -> NowPlaying(u, m.playing) } } } }

    val imeInsets = WindowInsets.ime
    val density = LocalDensity.current
    val keyboardOpen by remember(imeInsets, density) { derivedStateOf { imeInsets.getBottom(density) > 0 } }

    BackHandler(enabled = openKey != null || searching || view != MusicView.RECENT) {
        when (AppNavLogic.backStep(selecting = false, searching = searching, inSublevel = openKey != null, onStartView = view == MusicView.RECENT)) {
            AppNavBackStep.LEAVE_SEARCH -> query = ""
            AppNavBackStep.LEAVE_SUBLEVEL -> openKey = null
            AppNavBackStep.TO_START_VIEW -> viewName = MusicView.RECENT.name
            else -> Unit
        }
    }

    val setSort: (MusicSort) -> Unit = { s -> sort = s; prefs.sort = s }
    val play: (List<MusicTrack>, Int) -> Unit = { list, i ->
        list.getOrNull(i)?.let { usage.hit(it.uri, it.title, "TRACK") }
        playTracks(ctx, list, i, shuffle)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        // Bricht um, wenn Titel und Knöpfe nicht nebeneinander passen (schmales Display, große Schrift).
        FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
            Text(
                "Musik", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).align(androidx.compose.ui.Alignment.CenterVertically).semantics { heading() }.privateEntry(androidx.compose.ui.platform.LocalContext.current),
            )
            AppNavMoreApps(current = AppTarget.MUSIC_PLAYER)
            TextButton(
                onClick = { showOptions = true },
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
            ) { Text("Optionen") }
        }
        if (granted) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                label = { Text("Musik suchen") },
                placeholder = { Text("Titel, Interpret, Album", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = if (query.isEmpty()) null else {
                    {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "Suche leeren" },
                        ) { Text("✕") }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 56.dp),
            )
            ScrollableTabRow(selectedTabIndex = view.ordinal, edgePadding = 8.dp) {
                MusicView.entries.forEach { v ->
                    Tab(
                        selected = v == view,
                        onClick = { viewName = v.name; openKey = null; query = "" },
                        modifier = Modifier.heightIn(min = 48.dp),
                        text = { Text(v.label) },
                    )
                }
            }
        }

        val swipeViews = MusicView.entries
        Column(
            Modifier.weight(1f).appNavSwipe(
                enabled = granted && !searching && openKey == null,
                // viewName statt view: die Wischgeste behält ihre erste Funktion und sähe sonst eine veraltete Ansicht.
                onPrev = { AppNavLogic.neighbour(MusicView.valueOf(viewName).ordinal, swipeViews.size, -1)?.let { viewName = swipeViews[it].name; query = "" } },
                onNext = { AppNavLogic.neighbour(MusicView.valueOf(viewName).ordinal, swipeViews.size, 1)?.let { viewName = swipeViews[it].name; query = "" } },
            )
        ) {
            when {
                !granted -> MusicPermissionHint(denied, onAllow = { launcher.launch(musicPermission()) }, onSettings = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                })
                searching && !loaded -> MusicLoading()
                searching -> MusicTrackList(
                    header = if (hits.size == 1) "1 Treffer" else "${hits.size} Treffer",
                    tracks = hits, sort = sort, onSort = setSort, onPlay = play, shuffle = shuffle, now = now,
                    emptyText = "Keine Treffer für „${query.trim()}“. Prüfe die Schreibweise oder suche nach einem kürzeren Wort.",
                )
                view == MusicView.RECENT -> MusicRecentList(recents, known = known, now = now, onPlay = { i -> playRecents(ctx, recents, i) }) {
                    MediaRow(title = "Meistgenutzt", items = topUsed, key = { u -> "u:" + u.kind + u.key }) { u ->
                        UsageTile(
                            icon = when (u.kind) { "ALBUMS" -> "\uD83D\uDCBF"; "ARTISTS" -> "\uD83C\uDFA4"; "FOLDERS" -> "\uD83D\uDCC1"; "LIST" -> "\u2630"; else -> "\u266A" },
                            label = u.label,
                            count = u.count,
                            onClick = {
                                val saved = if (u.kind == "LIST") lists.firstOrNull { it.name == u.key } else null
                                val track = if (u.kind == "TRACK") known[u.key] else null
                                val groupExists = when (u.kind) {
                                    "ALBUMS" -> MusicLogic.albums(tracks).any { it.key == u.key }
                                    "ARTISTS" -> MusicLogic.artists(tracks).any { it.key == u.key }
                                    "FOLDERS" -> MusicLogic.folders(tracks).any { it.key == u.key }
                                    else -> false
                                }
                                when {
                                    saved != null -> playSaved(ctx, saved, shuffle)
                                    track != null -> play(listOf(track), 0)
                                    groupExists -> { viewName = u.kind; openKey = u.key }
                                    u.kind != "LIST" && !loaded ->
                                        Toast.makeText(ctx, "Die Musik wird noch gelesen. Bitte gleich noch einmal antippen.", Toast.LENGTH_SHORT).show()
                                    else -> Toast.makeText(ctx, "„${u.label}“ gibt es auf diesem Gerät nicht mehr.", Toast.LENGTH_LONG).show()
                                }
                            },
                        )
                    }
                }
                view == MusicView.TRACKS -> {
                    if (!loaded) MusicLoading()
                    else MusicTrackList(
                        header = MusicLogic.countLine(sortedAll), tracks = sortedAll, sort = sort, onSort = setSort,
                        onPlay = play, shuffle = shuffle, now = now, emptyText = MUSIC_EMPTY,
                    )
                }
                view == MusicView.LISTS -> MusicSavedLists(lists, onPlay = { usage.hit(it.name, it.name, "LIST"); playSaved(ctx, it, shuffle) })
                openGroup != null -> {
                    TextButton(
                        onClick = { openKey = null },
                        modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                    ) { Text("‹ Zurück zu ${view.label}") }
                    MusicTrackList(
                        header = "${openGroup.title} · ${MusicLogic.countLine(openGroup.tracks)}",
                        tracks = openGroup.tracks, sort = null, onSort = {}, onPlay = play, shuffle = shuffle, now = now,
                        emptyText = "Keine Titel.",
                    )
                }
                else -> {
                    if (!loaded) MusicLoading()
                    else if (groups.isEmpty()) Text(MUSIC_EMPTY, Modifier.padding(16.dp))
                    else LazyColumn(Modifier.fillMaxSize(), state = groupListState) {
                        items(groups, key = { it.key }) { g ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .clickable(onClickLabel = "${g.title} öffnen") { usage.hit(g.key, g.title, view.name); openKey = g.key }
                                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text(g.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    g.subtitle + " · " + MusicLogic.countLine(g.tracks),
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }

        // Beim Tippen der Suche braucht die Trefferliste den Platz über der Tastatur.
        if (!keyboardOpen) MusicMiniPlayer(state = { mini })
    }

    if (showOptions) {
        MusicOptionsDialog(
            startPref = startPref, shuffle = shuffle, background = background,
            onStart = { startPref = it; prefs.startView = it },
            onShuffle = { shuffle = it; prefs.shuffle = it },
            onBackground = { background = it; PlayerStore(ctx).backgroundAudio = it },
            onClose = { showOptions = false },
        )
    }
}

private const val MUSIC_EMPTY =
    "Auf diesem Gerät wurde keine Musik gefunden. Kopiere Musikdateien auf das Gerät, zum Beispiel in den Ordner „Music“, und öffne die Musik-App dann erneut."

@Composable
private fun MusicLoading() {
    Text("Musik wird gelesen …", Modifier.padding(16.dp))
}

@Composable
private fun MusicPermissionHint(denied: Boolean, onAllow: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Um deine Musik anzuzeigen, braucht die App Zugriff auf die Audiodateien auf diesem Gerät.", style = MaterialTheme.typography.bodyLarge)
        if (denied) {
            Text("Der Zugriff ist zurzeit nicht erlaubt. Öffne die App-Einstellungen, tippe auf „Berechtigungen“ und erlaube den Zugriff auf Musik und Audio.")
            Button(onClick = onSettings, modifier = Modifier.heightIn(min = 48.dp)) { Text("App-Einstellungen öffnen") }
        } else {
            Button(onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp)) { Text("Zugriff erlauben") }
        }
    }
}

/** Liste von Titeln mit „Alle abspielen“, optionaler Sortierung und Kopfzeile. [sort] = null: keine Sortierauswahl. */
@Composable
private fun MusicTrackList(
    header: String,
    tracks: List<MusicTrack>,
    sort: MusicSort?,
    onSort: (MusicSort) -> Unit,
    onPlay: (List<MusicTrack>, Int) -> Unit,
    shuffle: Boolean,
    now: NowPlaying?,
    emptyText: String,
) {
    if (tracks.isEmpty()) { Text(emptyText, Modifier.padding(16.dp)); return }
    var menu by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        // Kopf scrollt mit, damit auf niedrigen Displays Platz für die Titel bleibt.
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(header, Modifier.padding(vertical = 4.dp).semantics { heading() }, style = MaterialTheme.typography.bodyMedium)
                if (sort != null) {
                    Box {
                        TextButton(onClick = { menu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Sortierung: ${sort.key.label} ${if (sort.ascending) "aufsteigend" else "absteigend"}")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            MusicSortKey.entries.forEach { k ->
                                DropdownMenuItem(
                                    text = { Text(k.label + if (k == sort.key) " ✓" else "") },
                                    onClick = { menu = false; onSort(sort.copy(key = k)) },
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = k == sort.key },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (sort.ascending) "Absteigend sortieren" else "Aufsteigend sortieren") },
                                onClick = { menu = false; onSort(sort.copy(ascending = !sort.ascending)) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
                Button(
                    onClick = { onPlay(tracks, 0) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 48.dp),
                ) { Text(if (shuffle) "Alle zufällig abspielen" else "Alle abspielen") }
            }
        }
        items(tracks.size, key = { tracks[it].uri }) { i ->
            val t = tracks[i]
            val state = now?.takeIf { it.uri == t.uri }?.playing
            Row(
                Modifier.fillMaxWidth()
                    .clickable(onClickLabel = "Abspielen") { onPlay(tracks, i) }
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    MusicRowTitle(t.title, current = state != null)
                    Text(
                        MusicLogic.withState(MusicLogic.trackSubtitle(t), state),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (t.durationMs > 0) Text(MediaLibrary.formatDuration(t.durationMs), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

/** Titel einer Listenzeile; der aktuelle Titel ist fett (den Zustand nennt die zweite Zeile). */
@Composable
private fun MusicRowTitle(title: String, current: Boolean) {
    Text(
        title, maxLines = 2, overflow = TextOverflow.Ellipsis,
        fontWeight = if (current) FontWeight.Bold else null, style = MaterialTheme.typography.bodyLarge,
    )
}

/** „Zuletzt“: [top] (Meistgenutzt) steht über der Liste und scrollt mit. */
@Composable
private fun MusicRecentList(
    recents: List<RecentItem>,
    known: Map<String, MusicTrack>,
    now: NowPlaying?,
    onPlay: (Int) -> Unit,
    top: @Composable () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "top") { top() }
        if (recents.isEmpty()) {
            item(key = "empty") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(PlayerHomeLogic.RECENT_EMPTY, style = MaterialTheme.typography.bodyLarge)
                    Text("Spiele einen Titel aus „Titel“, „Alben“, „Interpreten“ oder „Ordner“ ab. Er erscheint dann hier.", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            item(key = "resume") {
                Button(
                    onClick = { onPlay(0) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
                ) { Text("Weiter: ${known[recents[0].uri]?.title ?: recents[0].title}", maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            items(recents.size, key = { recents[it].uri }) { i ->
                val r = recents[i]
                val state = now?.takeIf { it.uri == r.uri }?.playing
                val line = MusicLogic.withState(known[r.uri]?.artist, state)
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(onClickLabel = "Abspielen") { onPlay(i) }
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    MusicRowTitle(known[r.uri]?.title ?: r.title, current = state != null)
                    if (line.isNotEmpty()) Text(line, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun MusicSavedLists(lists: List<SavedPlaylist>, onPlay: (SavedPlaylist) -> Unit) {
    if (lists.isEmpty()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Noch keine gespeicherten Wiedergabelisten.", style = MaterialTheme.typography.bodyLarge)
            Text("Listen legst du in der Medienbibliothek unter Wiedergabelisten an.", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(lists, key = { it.name }) { l ->
            Column(
                Modifier.fillMaxWidth()
                    .clickable(onClickLabel = "${l.name} abspielen") { onPlay(l) }
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(l.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(if (l.paths.size == 1) "1 Datei" else "${l.paths.size} Dateien", style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

private data class MiniState(
    val uri: String?,
    val title: String,
    val artist: String?,
    val playing: Boolean,
    val posMs: Long,
    val durMs: Long,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
)

/** Aktueller Titel für die Markierung in den Listen. */
private data class NowPlaying(val uri: String, val playing: Boolean)

private fun readMini(ctx: Context, known: Map<String, MusicTrack>): MiniState? = runCatching {
    val engine = VideoPlayerActivity.current ?: return null
    // Privat-Modus gerade beendet: nichts mehr anzeigen, der Dienst beendet die Wiedergabe gleich.
    if (engine.keeper?.privateEnded == true) return null
    val p = engine.player
    val item = p.currentMediaItem ?: return null
    val uri = item.localConfiguration?.uri?.toString()
    val track = uri?.let { known[it] }
    MiniState(
        uri = uri,
        title = MusicLogic.miniTitle(if (track != null) null else PlaybackTitles.of(ctx, p, outsideApp = false), uri, known),
        artist = track?.artist,
        playing = PlaybackLogic.showsPause(p),
        posMs = p.currentPosition,
        durMs = p.duration.takeIf { it > 0 } ?: 0L,
        hasPrevious = p.hasPreviousMediaItem(),
        hasNext = p.hasNextMediaItem(),
    )
}.getOrNull()

/** Leiste unten: Titel, Fortschritt, Vorheriger / Wiedergabe-Pause / Nächster. Nur sichtbar, solange der Player eine Wiedergabe hält.
 * [state] wird erst hier gelesen, damit die laufende Position nur diese Leiste neu zeichnet. */
@Composable
private fun MusicMiniPlayer(state: () -> MiniState?) {
    val st = state() ?: return
    val ctx = LocalContext.current
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            // Zierde für TalkBack: die Position steht schon im Sprechtext der Zeile darunter.
            LinearProgressIndicator(
                progress = { MusicLogic.progress(st.posMs, st.durMs) },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
            )
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                Column(
                    Modifier.weight(1f)
                        .clickable(onClickLabel = "Player öffnen") {
                            ctx.startActivity(
                                Intent(ctx, VideoPlayerActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        .heightIn(min = 56.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Mini-Player: " + MusicLogic.miniSpoken(st.title, st.artist, st.playing, st.posMs, st.durMs)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(st.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(MusicLogic.withState(st.artist, st.playing), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                MiniButton("⏮", "Vorheriger Titel", enabled = st.hasPrevious) { VideoPlayerActivity.current?.player?.seekToPreviousMediaItem() }
                MiniButton(if (st.playing) "⏸" else "▶", MusicLogic.playLabel(st.playing)) {
                    VideoPlayerActivity.current?.player?.let { PlaybackLogic.toggle(it) }
                }
                MiniButton("⏭", "Nächster Titel", enabled = st.hasNext) { VideoPlayerActivity.current?.player?.seekToNextMediaItem() }
            }
        }
    }
}

@Composable
private fun MiniButton(glyph: String, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        // Mindestgröße statt fester Größe, damit das Symbol bei großer Schrift nicht abgeschnitten wird.
        modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).semantics { contentDescription = description },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) { Text(glyph, style = MaterialTheme.typography.titleLarge) }
}

@Composable
private fun MusicOptionsDialog(
    startPref: MusicStartView,
    shuffle: Boolean,
    background: Boolean,
    onStart: (MusicStartView) -> Unit,
    onShuffle: (Boolean) -> Unit,
    onBackground: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fertig") } },
        title = { Text("Optionen") },
        text = {
            LazyColumn {
                item { Text("Startansicht", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() }) }
                items(MusicStartView.entries.toList(), key = { it.name }) { o ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = o == startPref, role = Role.RadioButton, onClick = { onStart(o) }),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = o == startPref, onClick = null)
                        Text(o.label + if (o == MusicStartView.AUTO) " (Zuletzt, sonst Titel)" else "", Modifier.padding(start = 8.dp))
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(value = shuffle, role = Role.Switch, onValueChange = onShuffle),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Zufällige Wiedergabe")
                            Text("Beim Abspielen wird der Rest der Liste gemischt.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = shuffle, onCheckedChange = null)
                    }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(value = background, role = Role.Switch, onValueChange = onBackground),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Hintergrundwiedergabe")
                            Text("Musik läuft weiter, wenn du den Player oder die App verlässt; die Benachrichtigung mit Steuerung bleibt.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = background, onCheckedChange = null)
                    }
                }
            }
        },
    )
}
