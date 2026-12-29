package app.orbitly

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Verlauf (Zurück/Vor) für Hosts ohne eigenen Zustand, z. B. Ordner-Wähler und „Ordner durchsuchen“.
 * Der Dateimanager führt je Reiter einen eigenen [FileNavHistory].
 */
class FileNavController(start: String) {
    var history by mutableStateOf(FileNavHistory.start(start))
        private set

    fun visit(path: String) { history = history.visit(path) }

    /** Ziel nach „Zurück“ oder null. */
    fun back(): String? {
        val h = history.back()
        if (h == history) return null
        history = h
        return h.current
    }

    /** Ziel nach „Vor“ oder null. */
    fun forward(): String? {
        val h = history.forward()
        if (h == history) return null
        history = h
        return h.current
    }
}

@Composable
fun rememberFileNavController(start: String): FileNavController = remember { FileNavController(start) }

@Composable
private fun FileNavButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = if (label.length > 1) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
            maxLines = 1,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
    }
}

/**
 * Gemeinsame Navigationsleiste für Ordner: Zurück, Vor, eine Ebene höher, „✎ Pfad“ (Pfad eintippen),
 * „Springen ⌄“ (Speicher, Favoriten, Zuletzt besucht) und darunter die Pfadleiste. Reicht die Breite nicht
 * (schmales Display, große Schrift), rücken die beiden beschrifteten Knöpfe in eine eigene Zeile.
 * [crumbs] mit Pfad null = Speicher-Übersicht; [onNavigate] erhält dann null.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun FileNavBar(
    crumbs: List<FileNavCrumb>,
    currentPath: String,
    onNavigate: (String?) -> Unit,
    canBack: Boolean,
    canForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onUp: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Pfad eintippen erlauben (nicht bei Netzwerk-Reitern). */
    allowTyping: Boolean = true,
    /** Schnellsprung-Menü zeigen (nur für lokale Ordner). */
    showJumps: Boolean = true,
) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    // Ordner gewechselt: ein noch offenes Eingabefeld zeigte sonst den alten Pfad
    LaunchedEffect(currentPath) { editing = false }
    val places by produceState<List<FmPlace>>(emptyList(), menu) {
        if (menu) value = withContext(Dispatchers.IO) {
            StorageRoots.all(context)
                .filter { it.kind != RootKind.PAPIERKORB && it.kind != RootKind.SHIZUKU }
                .map { FmPlace(it.label, it.path) }
        }
    }
    val recents by produceState<List<FmPlace>>(emptyList(), menu, currentPath, places) {
        if (menu) value = withContext(Dispatchers.IO) {
            FileNavLogic.recentJumps(FileNavRecentFolders.load(context), currentPath, places)
        }
    }
    val open: () -> Unit = {
        val target = FileNavLogic.resolveTyped(text, currentPath)
        editing = false
        if (target != null) onNavigate(target)
    }

    Column(modifier.fillMaxWidth()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileNavButton("◀", "Zurück zum vorigen Ordner", canBack, onBack)
                FileNavButton("▶", "Vor zum nächsten Ordner", canForward, onForward)
                FileNavButton("▲", "Zum übergeordneten Ordner", onUp != null, { onUp?.invoke() })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (allowTyping) FileNavButton("✎ Pfad", "Pfad eintippen", true, {
                    text = currentPath
                    editing = !editing
                })
                if (showJumps) Box {
                    FileNavButton("Springen ⌄", "Schnellsprung", true, { menu = true })
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Springen zu", style = MaterialTheme.typography.labelMedium) }, onClick = {}, enabled = false)
                        places.forEach { pl ->
                            DropdownMenuItem(text = { Text(pl.label, maxLines = 1) }, onClick = { menu = false; onNavigate(pl.path) })
                        }
                        if (recents.isNotEmpty()) {
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Zuletzt besucht", style = MaterialTheme.typography.labelMedium) }, onClick = {}, enabled = false)
                            recents.forEach { pl ->
                                DropdownMenuItem(
                                    text = { Column { Text(pl.label, maxLines = 1); Text(pl.path, style = MaterialTheme.typography.labelSmall, maxLines = 1) } },
                                    onClick = { menu = false; onNavigate(pl.path) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (editing) {
            // Feld über die ganze Breite, Knöpfe darunter: nebeneinander blieb auf schmalen Displays kaum Platz zum Tippen
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Pfad") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { open() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = { editing = false }) { Text("Abbrechen") }
                    TextButton(onClick = open, enabled = text.isNotBlank()) { Text("Öffnen") }
                }
            }
        } else {
            val scroll = rememberScrollState()
            LaunchedEffect(currentPath, crumbs.size) { delay(50); scroll.scrollTo(Int.MAX_VALUE) }
            Row(Modifier.fillMaxWidth().horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                crumbs.forEachIndexed { i, c ->
                    if (i > 0) Text("›", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        c.label,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .combinedClickable(
                                onClick = { onNavigate(c.path) },
                                onLongClickLabel = "Pfad kopieren",
                                onLongClick = { c.path?.let { copyPathToClipboard(context, it) } },
                            )
                            .padding(horizontal = 10.dp, vertical = 14.dp)
                            .semantics { role = Role.Button; contentDescription = "Zu Ordner ${c.label} wechseln" },
                    )
                }
            }
        }
    }
}

/**
 * Wiederherstellung der Scroll-Position je Ordner (Liste). [ready] = die Einträge gehören zu [key]
 * (sonst stünde noch der alte Ordner in der Liste); erst dann wird gesprungen und mitgeschrieben.
 * [target] >= 0: statt zur gemerkten Position zu diesem Eintrag rollen (Suchtreffer).
 */
@Composable
fun FileNavScrollSync(state: LazyListState, memory: FileNavScrollMemory, key: String, ready: Boolean, target: Int = -1) {
    LaunchedEffect(key, ready, target) {
        if (!ready) return@LaunchedEffect
        val saved = memory.get(key)
        if (target >= 0) state.scrollToItem(target) else state.scrollToItem(saved?.first ?: 0, saved?.second ?: 0)
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .collect { (i, o) -> memory.save(key, i, o) }
    }
}

/** Wie [FileNavScrollSync] für die Kachelansicht. */
@Composable
fun FileNavScrollSync(state: LazyGridState, memory: FileNavScrollMemory, key: String, ready: Boolean, target: Int = -1) {
    LaunchedEffect(key, ready, target) {
        if (!ready) return@LaunchedEffect
        val saved = memory.get(key)
        if (target >= 0) state.scrollToItem(target) else state.scrollToItem(saved?.first ?: 0, saved?.second ?: 0)
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .collect { (i, o) -> memory.save(key, i, o) }
    }
}
