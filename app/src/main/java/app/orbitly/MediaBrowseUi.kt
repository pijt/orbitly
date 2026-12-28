package app.orbitly

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** „Ordner abspielen“: direkte Medien des Ordners nach Name sortiert als Playlist. */
private fun playBrowsedFolder(ctx: Context, media: List<FileItem>) {
    val uris = media.mapNotNull { f ->
        runCatching { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(f.path)) }.getOrNull()
    }
    if (uris.isEmpty()) {
        android.widget.Toast.makeText(ctx, "Keine abspielbaren Medien im Ordner.", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    VideoPlayerActivity.start(ctx, uris, 0)
}

private fun playBrowsed(ctx: Context, media: List<FileItem>, tapped: FileItem) {
    try {
        val (list, _) = MediaBrowse.playlist(media, tapped)
        // Einträge, für die keine FileProvider-Uri gebildet werden kann, werden übersprungen statt alles abzubrechen.
        val pairs = list.mapNotNull { f ->
            runCatching { f.path to FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(f.path)) }.getOrNull()
        }
        val idx = pairs.indexOfFirst { it.first == tapped.path }
        if (idx < 0) {
            android.widget.Toast.makeText(ctx, "Diese Datei kann nicht abgespielt werden.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        VideoPlayerActivity.start(ctx, pairs.map { it.second }, idx)
    } catch (e: Exception) {
        android.widget.Toast.makeText(ctx, "Diese Datei kann nicht abgespielt werden.", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Verständlicher Grund, warum ein Ordner nicht gelesen werden kann, mit nächstem Schritt. */
private fun browseErrorText(path: String): String =
    if (StorageLogic.needsShizukuOnDevice(path, android.os.Build.VERSION.SDK_INT)) {
        "Android schützt diesen Ordner. Er lässt sich hier nicht öffnen."
    } else {
        "Der Ordner kann nicht gelesen werden. Prüfe in den Android-Einstellungen, ob Orbitly auf alle Dateien zugreifen darf."
    }

/** „Ordner durchsuchen“: nur navigieren und abspielen, nichts wird zur Bibliothek hinzugefügt oder gespeichert. */
@Composable
fun MediaBrowseScreen(startPath: String? = null, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val volumes = remember { StorageRoots.volumes(ctx) }
    var path by rememberSaveable { mutableStateOf(startPath?.let { given -> StorageLogic.normalize(given) } ?: MediaBrowse.startPath(volumes)) }
    var listing by remember { mutableStateOf(BrowseListing(emptyList(), emptyList())) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val showHidden = remember { MediaFolderFilterStore(ctx).load().showHidden }
    val usage = remember { UsageStore(ctx, "video") }
    fun countFolder(folder: String?) {
        if (!folder.isNullOrBlank()) usage.hit(folder, folder.trimEnd('/').substringAfterLast('/'), "folder")
    }

    LaunchedEffect(path) {
        val p = path
        loading = true
        if (p == null) {
            listing = BrowseListing(volumes.map { FileItem(it.label, it.path, true, 0L, 0L) }, emptyList())
            error = null
        } else {
            val r = withContext(Dispatchers.IO) { LocalFiles.list(p) }
            r.onSuccess { listing = MediaBrowse.listing(it, showHidden); error = null }
                .onFailure { listing = BrowseListing(emptyList(), emptyList()); error = browseErrorText(p) }
        }
        loading = false
    }
    val nav = rememberFileNavController(path ?: "")
    val scrollMemory = remember { FileNavScrollMemory() }
    val listState = rememberLazyListState()
    val go: (String?) -> Unit = { p -> path = p; nav.visit(p ?: "") }
    val goTyped: (String?) -> Unit = { p ->
        if (p != null && StorageLogic.volumeFor(p, volumes.map { it.path }) == null) {
            android.widget.Toast.makeText(ctx, "Dieser Pfad liegt auf keinem Speicher.", android.widget.Toast.LENGTH_LONG).show()
        } else go(p)
    }
    LaunchedEffect(path) { path?.let { FileNavRecentFolders.record(ctx, it) } }
    val firstEntry = listing.folders.firstOrNull() ?: listing.media.firstOrNull()
    val listReady = path != null && firstEntry != null && FileNavLogic.parent(firstEntry.path) == FileNavLogic.clean(path.orEmpty())
    FileNavScrollSync(listState, scrollMemory, FileNavLogic.clean(path.orEmpty()), listReady)
    val back: () -> Unit = {
        if (MediaBrowse.isTop(path, volumes)) onExit() else go(MediaBrowse.parent(path, volumes))
    }
    BackHandler(onBack = back)

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = back) { Text("Zurück") }
            if (listing.media.isNotEmpty()) TextButton(onClick = { countFolder(path); playBrowsedFolder(ctx, listing.media) }) { Text("Ordner abspielen") }
        }
        FileNavBar(
            crumbs = MediaBrowse.breadcrumbs(path, volumes).map { FileNavCrumb(it.label, it.path) },
            currentPath = path.orEmpty(),
            onNavigate = goTyped,
            canBack = nav.history.canBack,
            canForward = nav.history.canForward,
            onBack = { nav.back()?.let { t -> path = t.ifEmpty { null } } },
            onForward = { nav.forward()?.let { t -> path = t.ifEmpty { null } } },
            onUp = if (MediaBrowse.isTop(path, volumes)) null else ({ go(MediaBrowse.parent(path, volumes)) }),
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        if (loading && listing.folders.isEmpty() && listing.media.isEmpty()) {
            Text("Ordner wird geladen …", Modifier.padding(16.dp))
        } else if (error == null && listing.folders.isEmpty() && listing.media.isEmpty()) {
            Text("Keine Ordner oder Medien. Gehe über „Zurück“ oder die Pfadleiste in einen anderen Ordner.", Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            items(listing.folders, key = { "d:" + it.path }) { f ->
                val playFolder: () -> Unit = {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { LocalFiles.list(f.path) }
                        r.onSuccess {
                            countFolder(f.path)
                            playBrowsedFolder(ctx, MediaBrowse.listing(it, showHidden).media)
                        }.onFailure {
                            android.widget.Toast.makeText(ctx, browseErrorText(f.path), android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
                MediaFolderRow(name = f.name, detail = null, newLabel = null, onOpen = { go(f.path) }, onPlay = if (path != null) playFolder else null)
                HorizontalDivider()
            }
            items(listing.media, key = { "f:" + it.path }) { m ->
                Text(
                    m.name, maxLines = 2,
                    modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Abspielen") { countFolder(path); playBrowsed(ctx, listing.media, m) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                )
                HorizontalDivider()
            }
        }
    }
}
