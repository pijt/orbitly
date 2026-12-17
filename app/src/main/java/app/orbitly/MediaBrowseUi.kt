package app.orbitly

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
        android.widget.Toast.makeText(ctx, "Abspielen nicht möglich: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
    }
}

/** „Ordner durchsuchen“: nur navigieren und abspielen, nichts wird zur Bibliothek hinzugefügt oder gespeichert. */
@Composable
fun MediaBrowseScreen(startPath: String? = null, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val volumes = remember { StorageRoots.volumes(ctx) }
    var path by remember { mutableStateOf(startPath?.let { given -> StorageLogic.normalize(given) } ?: MediaBrowse.startPath(volumes)) }
    var listing by remember { mutableStateOf(BrowseListing(emptyList(), emptyList())) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val showHidden = remember { MediaFolderFilterStore(ctx).load().showHidden }
    val usage = remember { UsageStore(ctx, "video") }
    fun countFolder(folder: String?) {
        if (!folder.isNullOrBlank()) usage.hit(folder, folder.trimEnd('/').substringAfterLast('/'), "folder")
    }

    LaunchedEffect(path) {
        val p = path
        if (p == null) {
            listing = BrowseListing(volumes.map { FileItem(it.label, it.path, true, 0L, 0L) }, emptyList())
            error = null
        } else {
            val r = withContext(Dispatchers.IO) { LocalFiles.list(p) }
            r.onSuccess { listing = MediaBrowse.listing(it, showHidden); error = null }
                .onFailure { listing = BrowseListing(emptyList(), emptyList()); error = it.message ?: "Ordner nicht lesbar" }
        }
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
        if (error == null && listing.folders.isEmpty() && listing.media.isEmpty()) {
            Text("Keine Ordner oder Medien. Gehe über „Zurück“ oder die Pfadleiste in einen anderen Ordner.", Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(listing.folders, key = { "d:" + it.path }) { f ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(
                        f.name, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f).clickable { go(f.path) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                    if (path != null) TextButton(onClick = {
                        scope.launch {
                            countFolder(f.path)
                            val r = withContext(Dispatchers.IO) { LocalFiles.list(f.path) }
                            playBrowsedFolder(ctx, r.getOrNull()?.let { MediaBrowse.listing(it, showHidden).media }.orEmpty())
                        }
                    }) { Text("Ordner abspielen") }
                }
                HorizontalDivider()
            }
            items(listing.media, key = { "f:" + it.path }) { m ->
                Text(
                    m.name, maxLines = 2,
                    modifier = Modifier.fillMaxWidth().clickable { countFolder(path); playBrowsed(ctx, listing.media, m) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                )
                HorizontalDivider()
            }
        }
    }
}
