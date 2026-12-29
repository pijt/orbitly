package app.orbitly

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val THUMB_PX = 320

private val SetSaver = Saver<Set<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it.toSet() },
)

/**
 * Galerie-Startseite: Alben, Alle, Zuletzt; Sortierung; Mehrfachauswahl (Teilen/Löschen mit Rückfrage).
 * Der Zustand der Ansicht (Auswahl, Album, Ansicht) überlebt Drehen. Laden, Rechte und Intents liegen in der Activity.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryScreen(
    media: List<GalleryItem>,
    loading: Boolean,
    startView: GalleryView,
    sort: MediaSort,
    showHidden: Boolean,
    filterActive: Boolean,
    partialAccess: Boolean,
    trash: Boolean,
    onSortChange: (MediaSort) -> Unit,
    onStartViewChange: (GalleryView) -> Unit,
    onShowHiddenChange: (Boolean) -> Unit,
    onOpen: (item: GalleryItem, visible: List<GalleryItem>) -> Unit,
    onShare: (List<GalleryItem>) -> Unit,
    onDelete: (List<GalleryItem>) -> Unit,
    onMoreAccess: () -> Unit,
    onClose: () -> Unit,
) {
    var viewName by rememberSaveable { mutableStateOf(startView.name) }
    var albumKey by rememberSaveable { mutableStateOf<String?>(null) }
    val usageCtx = androidx.compose.ui.platform.LocalContext.current
    val usage = remember { UsageStore(usageCtx, "gallery") }
    var selected by rememberSaveable(stateSaver = SetSaver) { mutableStateOf(emptySet<String>()) }
    var confirmDelete by remember { mutableStateOf<List<GalleryItem>?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var optionsMenu by remember { mutableStateOf(false) }

    val view = GalleryView.values().firstOrNull { it.name == viewName } ?: GalleryView.ALBUMS
    val selecting = selected.isNotEmpty()
    val inAlbumList = view == GalleryView.ALBUMS && albumKey == null
    val albums = remember(media, sort) { GalleryLogic.albums(items = media, sort = sort) }
    val visible = remember(media, sort, view, albumKey) {
        if (inAlbumList) emptyList()
        else GalleryLogic.itemsFor(view = view, items = media, sort = sort, albumKey = albumKey)
    }
    val albumName = albums.firstOrNull { it.key == albumKey }?.name

    // Nach dem Neuladen nur noch vorhandene Dateien ausgewählt lassen; fehlt das Album, zurück zur Albumliste.
    LaunchedEffect(media) {
        selected = GalleryLogic.pruneSelection(selected = selected, items = media)
        if (albumKey != null && albums.none { it.key == albumKey }) albumKey = null
    }

    BackHandler(enabled = selecting || albumKey != null || view != startView) {
        when (AppNavLogic.backStep(selecting = selecting, searching = false, inSublevel = albumKey != null, onStartView = view == startView)) {
            AppNavBackStep.END_SELECTION -> selected = emptySet()
            AppNavBackStep.LEAVE_SUBLEVEL -> albumKey = null
            AppNavBackStep.TO_START_VIEW -> viewName = startView.name
            else -> Unit
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        // --- Kopfzeile ---
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                selecting -> {
                    BarButton(text = "Abbrechen", description = "Auswahl beenden", onClick = { selected = emptySet() })
                    Text(
                        GalleryLogic.selectionTitle(selected.size),
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                albumKey != null -> {
                    BarButton(text = "Zurück", description = "Zurück zu den Alben", onClick = { albumKey = null })
                    Text(
                        albumName ?: "Album",
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    SortButton(sort = sort, open = sortMenu, onOpenChange = { sortMenu = it }, onSortChange = onSortChange)
                }
                else -> {
                    BarButton(text = "Zurück", description = "Galerie schließen", onClick = onClose)
                    Text(
                        "Galerie",
                        modifier = Modifier.weight(1f).semantics { heading() }.privateEntry(androidx.compose.ui.platform.LocalContext.current),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                    )
                }
            }
        }

        // --- Aktionen in eigener Zeile: bricht bei schmalem Display oder großer Schrift um, statt Titel und Anzahl zu verdrängen ---
        if (selecting) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BarButton(
                    text = "Alle auswählen",
                    description = "Alle ${visible.size} sichtbaren auswählen",
                    onClick = { selected = GalleryLogic.selectAll(visible) },
                )
                BarButton(
                    text = "Teilen",
                    description = "Auswahl teilen",
                    onClick = { onShare(visible.filter { it.uri in selected }) },
                )
                Spacer(Modifier.size(16.dp))
                BarButton(
                    text = "Löschen",
                    description = "Auswahl löschen",
                    danger = true,
                    onClick = {
                        val items = visible.filter { it.uri in selected }
                        // Ab Android 11 fragt das System selbst und „Rückgängig“ holt alles zurück: keine zweite Rückfrage.
                        if (trash) {
                            selected = emptySet()
                            onDelete(items)
                        } else {
                            confirmDelete = items
                        }
                    },
                )
            }
        } else if (albumKey == null) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                if (view != GalleryView.RECENT) SortButton(sort = sort, open = sortMenu, onOpenChange = { sortMenu = it }, onSortChange = onSortChange)
                AppNavMoreApps(current = AppTarget.GALLERY)
                Box {
                    BarButton(
                        text = "Optionen",
                        description = "Galerie-Optionen",
                        onClick = { optionsMenu = true },
                    )
                    DropdownMenu(expanded = optionsMenu, onDismissRequest = { optionsMenu = false }) {
                        OptionItem(
                            text = "Startansicht: Alben",
                            on = startView == GalleryView.ALBUMS,
                            onClick = { onStartViewChange(GalleryView.ALBUMS); optionsMenu = false },
                        )
                        OptionItem(
                            text = "Startansicht: Alle",
                            on = startView == GalleryView.ALL,
                            onClick = { onStartViewChange(GalleryView.ALL); optionsMenu = false },
                        )
                        OptionItem(
                            text = "Versteckte Ordner zeigen",
                            on = showHidden,
                            onClick = { onShowHiddenChange(!showHidden); optionsMenu = false },
                        )
                    }
                }
            }
        }

        // --- Ansichten (nicht in einem Album und nicht beim Auswählen) ---
        if (!selecting && albumKey == null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (v in GalleryView.values()) {
                    FilterChip(
                        selected = v == view,
                        onClick = { viewName = v.name },
                        label = { Text(v.label) },
                        modifier = Modifier.heightIn(min = 48.dp).semantics {
                            contentDescription = "${v.label}-Ansicht"
                        },
                    )
                }
            }
        }

        if (partialAccess) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Nur ein Teil der Medien ist freigegeben.",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                BarButton(text = "Mehr freigeben", description = "Mehr Medien freigeben", onClick = onMoreAccess)
            }
        }

        // --- Inhalt ---
        val shown = if (inAlbumList) null else visible
        val swipeViews = GalleryView.values()
        // Position in Albumliste und Ansichten merken: Zurück aus einem Album landet wieder an derselben Stelle.
        val gridStates = rememberSaveableStateHolder()
        fun swipeTo(delta: Int) {
            val current = swipeViews.indexOfFirst { it.name == viewName }.coerceAtLeast(0)
            AppNavLogic.neighbour(current, swipeViews.size, delta)?.let { viewName = swipeViews[it].name }
        }
        Box(
            Modifier.fillMaxSize().appNavSwipe(
                enabled = !selecting && albumKey == null,
                onPrev = { swipeTo(-1) },
                onNext = { swipeTo(1) },
            )
        ) {
        when {
            loading && media.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.semantics { contentDescription = "Lädt" })
            }
            (inAlbumList && albums.isEmpty()) || (shown != null && shown.isEmpty()) -> Box(
                Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        GalleryLogic.emptyText(view = view, inAlbum = albumKey != null, filterActive = filterActive),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                    val hint = GalleryLogic.emptyHint(inAlbum = albumKey != null, filterActive = filterActive, partialAccess = partialAccess)
                    if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                val count = if (inAlbumList) {
                    GalleryLogic.countLabel(
                        images = albums.sumOf { it.imageCount },
                        videos = albums.sumOf { it.videoCount },
                    )
                } else {
                    GalleryLogic.countLabel(images = visible.count { it.isImage }, videos = visible.count { !it.isImage })
                }
                Text(
                    count,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                gridStates.SaveableStateProvider("${view.name}|${albumKey.orEmpty()}") {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(GalleryLogic.CELL_MIN_DP.dp),
                        state = rememberLazyGridState(),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (inAlbumList) {
                            val topAlbums = usage.top(8, "ALBUM").filter { u -> albums.any { it.key == u.key } }
                            if (topAlbums.isNotEmpty()) {
                                item(key = "top-albums", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                                    MediaRow(title = "Meistgenutzt", items = topAlbums, key = { u -> "u:" + u.key }) { u ->
                                        UsageTile(
                                            icon = "\uD83D\uDDBC",
                                            label = u.label,
                                            count = u.count,
                                            onClick = { usage.hit(u.key, u.label, "ALBUM"); albumKey = u.key },
                                        )
                                    }
                                }
                            }
                            items(albums, key = { it.key }) { album ->
                                AlbumCell(album = album, onClick = { usage.hit(album.key, album.name, "ALBUM"); albumKey = album.key })
                            }
                        } else {
                            items(visible, key = { it.uri }) { item ->
                                val isSel = item.uri in selected
                                MediaCell(
                                    item = item,
                                    selecting = selecting,
                                    isSelected = isSel,
                                    onClick = {
                                        if (selecting) selected = GalleryLogic.toggle(selected = selected, uri = item.uri)
                                        else onOpen(item, visible)
                                    },
                                    onLongClick = { selected = GalleryLogic.toggle(selected = selected, uri = item.uri) },
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }

    val toDelete = confirmDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(GalleryLogic.deleteTitle(toDelete.size)) },
            text = { Text(GalleryLogic.deleteMessage(items = toDelete, trash = trash)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = null
                        selected = emptySet()
                        onDelete(toDelete)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Löschen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
            },
        )
    }
}

@Composable
private fun BarButton(text: String, description: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = if (danger) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors(),
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = description },
    ) { Text(text, maxLines = 1) }
}

@Composable
private fun SortButton(sort: MediaSort, open: Boolean, onOpenChange: (Boolean) -> Unit, onSortChange: (MediaSort) -> Unit) {
    Box {
        BarButton(
            text = "Sortieren",
            description = "Sortierung: ${GalleryLogic.sortLabel(sort)}. Ändern",
            onClick = { onOpenChange(true) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { onOpenChange(false) }) {
            for (k in GalleryLogic.SORT_KEYS) {
                val current = sort.key == k
                DropdownMenuItem(
                    text = { Text(if (current) GalleryLogic.sortLabel(sort) else GalleryLogic.sortKeyLabel(k)) },
                    onClick = {
                        onSortChange(GalleryLogic.pickSort(current = sort, key = k))
                        onOpenChange(false)
                    },
                    trailingIcon = { if (current) Text("✓", modifier = Modifier.clearAndSetSemantics { }) },
                    modifier = Modifier.semantics {
                        this.selected = current
                        if (current) stateDescription = "aktuell, nochmal tippen kehrt die Richtung um"
                    },
                )
            }
        }
    }
}

@Composable
private fun OptionItem(text: String, on: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        trailingIcon = { if (on) Text("✓", modifier = Modifier.clearAndSetSemantics { }) },
        modifier = Modifier.semantics { stateDescription = if (on) "ein" else "aus" },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaCell(
    item: GalleryItem,
    selecting: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(4.dp))
            .combinedClickable(
                onClickLabel = if (selecting) (if (isSelected) "Abwählen" else "Auswählen") else "Öffnen",
                role = Role.Button,
                onLongClickLabel = "Auswahl starten",
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics {
                contentDescription = GalleryLogic.itemDescription(item)
                if (selecting) {
                    this.selected = isSelected
                    stateDescription = if (isSelected) "ausgewählt" else "nicht ausgewählt"
                }
            },
    ) {
        GalleryThumb(item = item, modifier = Modifier.fillMaxSize())
        if (!item.isImage) {
            Text(
                "▶ " + MediaLibrary.formatDuration(item.entry.durationMs),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .background(Color(0x99000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .clearAndSetSemantics { },
                color = Color.White,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        if (isSelected) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)))
        }
        if (selecting) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(24.dp)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary else Color(0x66000000),
                        CircleShape,
                    )
                    .border(2.dp, Color.White, CircleShape)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) Text("✓", color = MaterialTheme.colorScheme.onPrimary, fontSize = 14.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumCell(album: GalleryAlbum, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .combinedClickable(onClickLabel = "Album öffnen", role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = GalleryLogic.albumDescription(album) },
    ) {
        GalleryThumb(item = album.cover, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(4.dp)))
        Spacer(Modifier.height(2.dp))
        Text(
            album.name,
            modifier = Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            GalleryLogic.countLabel(album.imageCount, album.videoCount),
            modifier = Modifier.clearAndSetSemantics { },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Vorschaubild; bis es da ist (oder wenn das System keins liefert) eine graue Fläche. Vorlesen übernimmt die Kachel. */
@Composable
private fun GalleryThumb(item: GalleryItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bmp by remember(item.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.uri) {
        bmp = withContext(Dispatchers.IO) {
            Thumbs.loadMedia(
                context = context.applicationContext,
                uri = android.net.Uri.parse(item.uri),
                sizePx = THUMB_PX,
                version = item.entry.dateAddedSec,
            )
        }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

/** Hinweis, wenn das Medienrecht fehlt. */
@Composable
fun GalleryPermissionPrompt(permanentlyDenied: Boolean, onRequest: () -> Unit, onOpenSettings: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Galerie", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(12.dp))
        Text(
            if (permanentlyDenied) "Der Zugriff auf Fotos und Videos ist abgelehnt. Er lässt sich in den App-Einstellungen erlauben."
            else "Für die Galerie braucht die App Zugriff auf Fotos und Videos.",
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(16.dp))
        if (permanentlyDenied) {
            Button(onClick = onOpenSettings, modifier = Modifier.heightIn(min = 48.dp)) { Text("App-Einstellungen öffnen") }
        } else {
            Button(onClick = onRequest, modifier = Modifier.heightIn(min = 48.dp)) { Text("Zugriff erlauben") }
        }
        TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Schließen") }
    }
}
