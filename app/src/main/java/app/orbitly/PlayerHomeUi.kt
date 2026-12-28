package app.orbitly

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Startansicht des einzeln startbaren Players (Launcher-Eintrag „Orbitly Player“), nur für Video.
 * Das Startverhalten (Startansicht, Bibliothek, zuletzt gespieltes Video, Datei öffnen) steht in [PlayerHomePrefs].
 */
class PlayerHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.load(this)
        var autoOpenFile = false
        // Nur beim ersten Start, nicht nach Drehen: sonst würde die Auswahl bzw. das Video erneut starten.
        if (savedInstanceState == null) {
            val recents = PlayerRecents(this).load()
            when (val target = PlayerHomeLogic.startTarget(PlayerHomePrefs(this).startMode, recents)) {
                is StartTarget.ShowHome -> Unit
                is StartTarget.Library -> startActivity(Intent(this, MediaLibraryActivity::class.java))
                is StartTarget.OpenFile -> autoOpenFile = true
                is StartTarget.Resume -> {
                    val at = PlayerHomeLogic.resumePoint(target.item, PlayerStore(this).allPositions())
                    playRecent(this, target.item, startMs = at)
                }
            }
        }
        setContent { FloatTheme { Surface(Modifier.fillMaxSize()) { PlayerHomeScreen(autoOpenFile = autoOpenFile) } } }
    }
}

private fun displayName(ctx: Context, uri: Uri): String? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()

private fun playRecent(ctx: Context, item: RecentItem, startMs: Long = 0L) {
    UsageStore(ctx, "video").hit(item.uri, item.title, "file")
    VideoPlayerActivity.start(context = ctx, uris = listOf(Uri.parse(item.uri)), index = 0, startMs = startMs)
}

/** Ein Bild aus dem Video an der gemerkten Position; null, wenn nicht lesbar (Stream, Berechtigung fehlt). */
private fun loadFrame(ctx: Context, uri: String, positionMs: Long): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(ctx, Uri.parse(uri))
        retriever.getScaledFrameAtTime(positionMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/** Vorschau; reine Dekoration, TalkBack liest den Titel an anderer Stelle. */
@Composable
private fun VideoPreview(uri: String, positionMs: Long, modifier: Modifier) {
    val ctx = LocalContext.current
    val frame by produceState<Bitmap?>(initialValue = null, uri, positionMs) {
        value = if (PlayerHomeLogic.canPreview(uri)) withContext(Dispatchers.IO) { loadFrame(ctx, uri, positionMs) } else null
    }
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF222222)).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = frame
        if (bitmap != null) {
            Image(bitmap = bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text("\u25B6", color = Color.White)
        }
    }
}

@Composable
private fun ContinueCard(item: RecentItem, positionMs: Long, onContinue: () -> Unit, onFromStart: () -> Unit) {
    val label = PlayerHomeLogic.resumeLabel(positionMs, item.durationMs)
    val fraction = PlayerHomeLogic.progressFraction(positionMs, item.durationMs)
    Surface(
        tonalElevation = 2.dp,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(12.dp).semantics { isTraversalGroup = true }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                VideoPreview(item.uri, positionMs, Modifier.size(width = 128.dp, height = 72.dp))
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                    Text(PlayerHomeLogic.CONTINUE_LABEL, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Fortschritt " + (fraction * 100).toInt() + " Prozent" },
                )
            }
            val buttons: @Composable (Modifier) -> Unit = { mainModifier ->
                Button(
                    onClick = onContinue,
                    modifier = mainModifier.heightIn(min = 56.dp).semantics { contentDescription = (if (positionMs > 0L) "Fortsetzen: " else "Abspielen: ") + item.title },
                ) { Text(if (positionMs > 0L) "Fortsetzen" else "Abspielen") }
                if (positionMs > 0L) {
                    OutlinedButton(
                        onClick = onFromStart,
                        modifier = Modifier.heightIn(min = 56.dp).semantics { contentDescription = "Von vorn abspielen: " + item.title },
                    ) { Text("Von vorn") }
                }
            }
            if (mediaLargeFont()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.fillMaxWidth()) }
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun RecentRow(item: RecentItem, positionMs: Long, onPlay: () -> Unit) {
    val fraction = PlayerHomeLogic.progressFraction(positionMs, item.durationMs)
    Column(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = "Abspielen", onClick = onPlay)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = PlayerHomeLogic.rowDescription(item, positionMs) },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(item.title, maxLines = 2, style = MaterialTheme.typography.bodyLarge)
        Text(
            if (positionMs > 0L) PlayerHomeLogic.resumeLabel(positionMs, item.durationMs) else "Video",
            style = MaterialTheme.typography.bodySmall,
        )
        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerHomeScreen(autoOpenFile: Boolean = false) {
    val ctx = LocalContext.current
    val recents = remember { PlayerRecents(ctx) }
    val store = remember { PlayerStore(ctx) }
    var recent by remember { mutableStateOf(recents.load()) }
    var positions by remember { mutableStateOf(store.allPositions()) }
    val usage = remember { UsageStore(ctx, "video") }
    var topUsed by remember { mutableStateOf(usage.top(8)) }
    var browse by rememberSaveable { mutableStateOf(false) }
    var browseStart by rememberSaveable { mutableStateOf<String?>(null) }
    var showFilter by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    val resumeOn = remember { PlayerSettings.resumeEnabled(ctx) }
    val volumes = remember { runCatching { StorageRoots.volumes(ctx) }.getOrDefault(emptyList()) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) { recent = recents.load(); positions = store.allPositions(); topUsed = usage.top(8) }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // Dauerhaften Lesezugriff merken, damit der Eintrag in „Zuletzt gespielt“ später noch klappt.
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = displayName(ctx, uri)
            val mime = ctx.contentResolver.getType(uri)
            val title = PlayerHomeLogic.displayTitle(name, uri.toString())
            if (!PlayerHomeLogic.isPlayable(mime, title)) {
                Toast.makeText(ctx, "Das ist keine Video- oder Audiodatei. Bitte wähle eine andere Datei.", Toast.LENGTH_LONG).show()
            } else {
                val item = RecentItem(uri.toString(), title, PlayerHomeLogic.isVideo(mime, title))
                recents.record(item)
                recent = recents.load()
                playRecent(ctx, item)
            }
        }
    }
    LaunchedEffect(autoOpenFile) {
        if (autoOpenFile) openFile.launch(PlayerHomeLogic.OPEN_MIME_TYPES)
    }

    if (browse) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            MediaBrowseScreen(startPath = browseStart, onExit = { browse = false; browseStart = null })
        }
        return
    }

    val videos = PlayerHomeLogic.videosOnly(recent)
    val continueItem = PlayerHomeLogic.continueItem(recent)

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
        item(key = "head") {
            // Bricht um, wenn Titel und Knöpfe nicht nebeneinander passen (schmales Display, große Schrift).
            FlowRow(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Orbitly Player",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(vertical = 16.dp).semantics { heading() }.privateEntry(ctx),
                )
                AppNavMoreApps(current = AppTarget.VIDEO_PLAYER, modifier = Modifier.align(Alignment.CenterVertically))
                TextButton(
                    onClick = { showOptions = true },
                    modifier = Modifier.align(Alignment.CenterVertically).heightIn(min = 48.dp).semantics { contentDescription = "Optionen: Startverhalten und Einhandbedienung" },
                ) { Text("Optionen") }
            }
        }
        if (continueItem != null) {
            item(key = "continue") {
                val at = PlayerHomeLogic.resumePoint(continueItem, positions)
                ContinueCard(
                    item = continueItem,
                    positionMs = at,
                    onContinue = { playRecent(ctx, continueItem, startMs = at) },
                    onFromStart = { playRecent(ctx, continueItem, startMs = 0L) },
                )
            }
        }
        val others = videos.filter { it.uri != continueItem?.uri }
        val resumables = others.filter { v -> (positions[v.uri] ?: 0L) > 0L }.take(10)
        if (resumables.isNotEmpty()) {
            item(key = "row-resume") {
                MediaRow(title = "Weiter ansehen", items = resumables, key = { v -> "r:" + v.uri }) { v ->
                    val at = PlayerHomeLogic.resumePoint(v, positions)
                    MediaCard(
                        title = v.title,
                        subtitle = PlayerHomeLogic.resumeLabel(at, v.durationMs),
                        progress = PlayerHomeLogic.progressFraction(at, v.durationMs),
                        onClick = { playRecent(ctx, v, startMs = at) },
                    ) { VideoPreview(v.uri, at, Modifier.fillMaxSize()) }
                }
            }
        }
        if (topUsed.isNotEmpty()) {
            item(key = "row-top") {
                MediaRow(title = "Meistgenutzt", items = topUsed, key = { u -> "u:" + u.kind + u.key }) { u ->
                    UsageTile(
                        icon = if (u.kind == "folder") "\uD83D\uDCC1" else "\u25B6",
                        label = u.label,
                        count = u.count,
                        onClick = {
                            if (u.kind == "folder") { browseStart = u.key; browse = true }
                            else playRecent(ctx, RecentItem(u.key, u.label, true))
                        },
                    )
                }
            }
        }
        if (videos.isEmpty()) {
            item(key = "recent-head") {
                Text(
                    PlayerHomeLogic.RECENT_LABEL,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(16.dp).semantics { heading() },
                )
            }
            item(key = "recent-empty") {
                Column {
                    Text(PlayerHomeLogic.RECENT_EMPTY, modifier = Modifier.padding(horizontal = 16.dp))
                    Text(
                        "Tippe auf \u201EDatei \u00F6ffnen\u201C, um ein Video abzuspielen. Gespielte Videos erscheinen hier.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
        } else {
            item(key = "row-recent") {
                MediaRow(title = PlayerHomeLogic.RECENT_LABEL, items = videos, key = { v -> "z:" + v.uri }) { v ->
                    val at = if (resumeOn) PlayerHomeLogic.resumePoint(v, positions) else 0L
                    MediaCard(
                        title = v.title,
                        subtitle = if (at > 0L) PlayerHomeLogic.resumeLabel(at, v.durationMs) else "Video",
                        progress = PlayerHomeLogic.progressFraction(at, v.durationMs),
                        onClick = { playRecent(ctx, v) },
                    ) { VideoPreview(v.uri, at, Modifier.fillMaxSize()) }
                }
            }
        }
        items(PlayerHomeLogic.Entry.entries.toList(), key = { entry -> "entry:" + entry.name }) { e ->
            val action = {
                when (e) {
                    PlayerHomeLogic.Entry.OPEN_FILE -> openFile.launch(PlayerHomeLogic.OPEN_MIME_TYPES)
                    PlayerHomeLogic.Entry.LIBRARY -> ctx.startActivity(Intent(ctx, MediaLibraryActivity::class.java))
                    PlayerHomeLogic.Entry.BROWSE -> { browseStart = null; browse = true }
                    PlayerHomeLogic.Entry.FOLDER_FILTER -> showFilter = true
                }
            }
            val mod = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp)
            // Hauptaktion „Datei öffnen“ hervorgehoben (bei vorhandenem Video darunter), die übrigen umrandet.
            if (e == PlayerHomeLogic.Entry.OPEN_FILE && continueItem == null) Button(onClick = action, modifier = mod) { Text(e.label) }
            else OutlinedButton(onClick = action, modifier = mod) { Text(e.label) }
        }
        if (volumes.isNotEmpty()) {
            item(key = "volumes") {
                Column(Modifier.padding(top = 8.dp)) {
                    Text(
                        PlayerHomeLogic.QUICK_LABEL,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { heading() },
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        volumes.forEach { volume ->
                            OutlinedButton(
                                onClick = { browseStart = volume.path; browse = true },
                                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Ordner durchsuchen: " + volume.label },
                            ) { Text(volume.label) }
                        }
                    }
                }
            }
        }
    }
    if (showFilter) MediaFolderFilterDialog(emptyList(), { showFilter = false }) { }
    if (showOptions) {
        AlertDialog(
            onDismissRequest = { showOptions = false },
            confirmButton = { TextButton(onClick = { showOptions = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fertig") } },
            title = { Text("Optionen") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { PlayerStartOptions() } },
        )
    }
}
