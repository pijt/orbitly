package app.orbitly

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun BarButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) { Text(label) }
}

@Composable
fun BrowserScreen(browser: BrowserController, modifier: Modifier = Modifier) {
    var field by remember { mutableStateOf(browser.currentUrl) }
    var typing by remember { mutableStateOf(false) }

    LaunchedEffect(browser.currentUrl) { field = browser.currentUrl; typing = false }
    LaunchedEffect(Unit) { browser.startIfNeeded() }
    val bookmarked = remember(BrowserStore.version, browser.currentUrl) {
        BrowserStore.isBookmarked(browser.currentUrl)
    }

    val ctx = LocalContext.current
    val compact = BarPrefs.compact(ctx)
    val autohide = BarPrefs.autohide(ctx)
    val tabsAlways = BarPrefs.tabsAlways(ctx)
    val shown = BarLogic.barsShown(browser.barsVisible, autohide, browser.fullscreen)
    val tabBar = BarLogic.showTabBar(browser.tabs.size, tabsAlways)
    val sheet = browser.sheet
    val suggestions = remember(field, typing, BrowserStore.version) {
        if (typing) BrowserStore.suggestions(field.trim(), 5) else emptyList()
    }

    // Vollbild-Video der Seite: vollflächig, ohne Leisten.
    val custom = browser.customView
    if (custom != null) {
        Box(modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { _ ->
                    (custom.parent as? ViewGroup)?.removeView(custom)
                    custom
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        return
    }

    Box(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        if (shown) {
            if (compact) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarButton("←", browser.canGoBack) { browser.sheet = 0; browser.goBack() }
                    BarButton("→", browser.canGoForward) { browser.sheet = 0; browser.goForward() }
                    BasicTextField(
                        value = field,
                        onValueChange = { field = it; typing = true },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { typing = false; browser.sheet = 0; browser.load(field) }),
                        modifier = Modifier
                            .weight(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    BarButton(if (browser.progress < 100) "✕" else "⟳") { browser.reloadOrStop() }
                    BarButton(if (bookmarked) "★" else "☆") { browser.toggleBookmark() }
                    BarButton("⋮") { browser.panelOpen = !browser.panelOpen }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    BarButton("←", browser.canGoBack) { browser.sheet = 0; browser.goBack() }
                    BarButton("→", browser.canGoForward) { browser.sheet = 0; browser.goForward() }
                    BarButton(if (browser.progress < 100) "✕" else "⟳") { browser.reloadOrStop() }
                    BarButton(if (bookmarked) "★" else "☆") { browser.toggleBookmark() }
                    BarButton("⋮") { browser.panelOpen = !browser.panelOpen }
                }
            }

            // Schnellzugriff: Tabs, Suchen, Lesezeichen, Verlauf, Desktop, Zoom.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarButton("Tabs ${browser.tabs.size}") { browser.openTabOverview() }
                BarButton("Suchen") {
                    browser.sheet = 0
                    if (browser.findOpen) browser.closeFind() else browser.findOpen = true
                }
                BarButton("Lesezeichen") { browser.sheet = if (browser.sheet == 1) 0 else 1 }
                BarButton("Verlauf") { browser.sheet = if (browser.sheet == 2) 0 else 2 }
                BarButton(if (browser.site.desktop) "Desktop ✓" else "Desktop", browser.host.isNotBlank()) { browser.toggleDesktop() }
                BarButton("A−") { browser.zoomStep(false) }
                BarButton("${browser.zoom}%") { browser.resetZoom() }
                BarButton("A+") { browser.zoomStep(true) }
            }

            if (tabBar) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    browser.tabs.forEachIndexed { i, tab ->
                        val sel = i == browser.index
                        val tabName = tab.title.ifBlank { "Neuer Tab" }
                        if (compact) {
                            Row(
                                Modifier
                                    .heightIn(min = 48.dp)
                                    .background(
                                        if (sel) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .semantics { contentDescription = "Tab ${i + 1}: $tabName" + if (sel) ", aktiv" else "" }
                                    .clickable { browser.sheet = 0; browser.select(i) }
                                    .padding(start = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(tabName.take(12), maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                TabCloseButton(tabName) { browser.close(i) }
                            }
                        } else {
                            FilterChip(
                                selected = sel,
                                onClick = { browser.sheet = 0; browser.select(i) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { contentDescription = "Tab ${i + 1}: $tabName" + if (sel) ", aktiv" else "" },
                                label = { Text(tabName.take(16), maxLines = 1) },
                                trailingIcon = { TabCloseButton(tabName) { browser.close(i) } },
                            )
                        }
                    }
                    TextButton(
                        onClick = { browser.sheet = 0; browser.newTab() },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Neuer Tab" },
                        contentPadding = PaddingValues(horizontal = if (compact) 4.dp else 8.dp),
                    ) { Text("+") }
                }
            }

            if (!compact) {
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it; typing = true },
                    singleLine = true,
                    placeholder = { Text("Adresse oder Suche") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { typing = false; browser.sheet = 0; browser.load(field) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                )
            }

            if (suggestions.isNotEmpty()) {
                Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp), tonalElevation = 3.dp, shape = RoundedCornerShape(8.dp)) {
                    Column {
                        suggestions.forEach { e ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { typing = false; browser.sheet = 0; browser.load(e.url) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(e.title.ifBlank { e.url }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(e.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // Seitensuche gehört zum ausblendbaren Leistenblock.
            if (browser.findOpen) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val onChange: (String) -> Unit = {
                        browser.findText = it
                        browser.find(it)
                    }
                    if (compact) {
                        BasicTextField(
                            value = browser.findText,
                            onValueChange = onChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { browser.findNext(true) }),
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    } else {
                        OutlinedTextField(
                            value = browser.findText,
                            onValueChange = onChange,
                            singleLine = true,
                            placeholder = { Text("Auf der Seite suchen") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { browser.findNext(true) }),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        if (browser.findTotal > 0) "${browser.findActive + 1}/${browser.findTotal}" else "0",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BarButton("↑") { browser.findNext(false) }
                    BarButton("↓") { browser.findNext(true) }
                    BarButton("✕") { browser.closeFind() }
                }
            }
        }
        if (browser.progress < 100 && !browser.fullscreen) {
            LinearProgressIndicator(
                progress = { browser.progress / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val pending = browser.pendingSession
        if (pending != null && sheet == 0) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), tonalElevation = 3.dp, shape = RoundedCornerShape(8.dp)) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Letzte Sitzung mit ${pending.size} ${if (pending.size == 1) "Tab" else "Tabs"} wiederherstellen?",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { browser.restoreSession() }) { Text("Öffnen") }
                    TextButton(onClick = { browser.dismissSession() }) { Text("Verwerfen") }
                }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (sheet) {
                0 -> {
                    key(browser.current) {
                        AndroidView(
                            factory = { _ ->
                                val wv = browser.webView
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                wv
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    browser.linkTarget?.let { LinkMenu(browser, it) }
                    if (browser.fullscreen) {
                        TextButton(
                            onClick = { browser.fullscreen = false; browser.showBars() },
                            modifier = Modifier.align(Alignment.TopEnd),
                        ) { Text("▾") }
                    }
                }
                1 -> EntrySheet("Lesezeichen", true, browser) { browser.sheet = 0 }
                2 -> EntrySheet("Verlauf", false, browser) { browser.sheet = 0 }
                BrowserController.TAB_SHEET -> TabOverview(browser) { browser.sheet = 0 }
                else -> MediaSheet(browser) { browser.sheet = 0 }
            }

            // Einblende-Streifen: Leisten sind per Auto-Hide weg, Tippen oder Ziehen holt sie zurück.
            if (!shown && autohide && !browser.fullscreen) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(14.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                        .pointerInput(Unit) { detectTapGestures { browser.showBars() } }
                        .pointerInput(Unit) { detectVerticalDragGestures { _, _ -> browser.showBars() } },
                )
            }

            // Einstellungs-Panel überlagert die Seite.
            if (browser.panelOpen && !browser.fullscreen && shown) {
                SettingsPanel(browser, Modifier.align(Alignment.TopCenter))
            }
        }
    }
    BrowserDialogs(browser)
    }
}

@Composable
private fun SettingsPanel(browser: BrowserController, modifier: Modifier) {
    val panelCtx = LocalContext.current
    Surface(modifier.fillMaxWidth(), tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                if (browser.host.isBlank()) "Keine Seite geladen" else "Einstellungen für ${browser.host}",
                style = MaterialTheme.typography.titleSmall,
            )
            ToggleRow("Werbeblocker (${browser.blockedCount} blockiert)", browser.site.adblock) {
                browser.updateSite(browser.site.copy(adblock = it))
            }
            ToggleRow("JavaScript", browser.site.javascript) {
                browser.updateSite(browser.site.copy(javascript = it))
            }
            ToggleRow("Desktop-Ansicht", browser.site.desktop) {
                browser.updateSite(browser.site.copy(desktop = it))
            }
            ToggleRow("Dunkle Ansicht", browser.site.dark) {
                browser.updateSite(browser.site.copy(dark = it))
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { browser.translate() }) { Text("Übersetzen") }
                OutlinedButton(onClick = { browser.downloadCurrent() }) { Text("Herunterladen") }
                OutlinedButton(onClick = { browser.resetSite() }) { Text("Zurücksetzen") }
            }
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { browser.findOpen = true; browser.panelOpen = false }) { Text("Suchen") }
                OutlinedButton(onClick = { browser.sheet = 1; browser.panelOpen = false }) { Text("Lesezeichen") }
                OutlinedButton(onClick = { browser.sheet = 2; browser.panelOpen = false }) { Text("Verlauf") }
                OutlinedButton(onClick = { browser.sheet = 3; browser.panelOpen = false }) { Text("Medien (${browser.media.size})") }
            }
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { browser.copyText(browser.currentUrl) }) { Text("Adresse kopieren") }
                OutlinedButton(onClick = { browser.shareCurrent() }) { Text("Teilen") }
                OutlinedButton(onClick = { browser.fullscreen = true; browser.panelOpen = false }) { Text("Vollbild") }
                OutlinedButton(onClick = { browser.clearDialogOpen = true; browser.panelOpen = false }) { Text("Browserdaten löschen") }
                OutlinedButton(onClick = {
                    browser.panelOpen = false
                    panelCtx.startActivity(
                        android.content.Intent(panelCtx, DownloadsActivity::class.java)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }) { Text("Downloads") }
                SettingsJumpButton(SettingsSection.BROWSER, "darstellung")
            }
        }
    }
}

@Composable
private fun LinkMenu(browser: BrowserController, target: LinkTarget) {
    Box {
        DropdownMenu(expanded = true, onDismissRequest = { browser.linkTarget = null }) {
            fun item(label: String, action: () -> Unit) = label to action
            val items = if (target.isImage) {
                listOf(
                    item("Bild teilen") { browser.shareImage(target.url) },
                    item("Im Betrachter öffnen") { browser.openImageInViewer(target.url) },
                    item("Adresse kopieren") { browser.copyText(target.url) },
                    item("Adresse teilen") { browser.shareLink(target.url) },
                    item("Herunterladen") { browser.downloadUrl(target.url) },
                )
            } else {
                listOf(
                    item("In neuem Tab öffnen") { browser.newTab(target.url) },
                    item("Link teilen") { browser.shareLink(target.url) },
                    item("Adresse kopieren") { browser.copyText(target.url) },
                    item("Herunterladen") { browser.downloadUrl(target.url) },
                )
            }
            items.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        browser.linkTarget = null
                        action()
                    },
                )
            }
        }
    }
}

@Composable
private fun TabCloseButton(tabName: String, onClose: () -> Unit) {
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClick = onClose)
            .semantics { contentDescription = "Tab schließen: $tabName" },
        contentAlignment = Alignment.Center,
    ) { Text("✕", style = MaterialTheme.typography.labelSmall) }
}

/** Eigener Dialog innerhalb der Oberfläche (ein echtes Dialogfenster wäre im Overlay unsicher). */
@Composable
private fun InlineDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            Modifier.padding(24.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** Dialoge: Browserdaten löschen, JS-Meldungen und Berechtigungsfragen der Seite. */
@Composable
private fun BrowserDialogs(browser: BrowserController) {
    val js = browser.jsDialog
    val perm = browser.permissionAsk
    when {
        js != null -> {
            var text by remember(js) { mutableStateOf(js.defaultValue) }
            val who = js.url.substringAfter("://").substringBefore('/').ifBlank { "Seite" }
            InlineDialog(onDismiss = { browser.answerJsDialog(js.type == BrowserJsDialog.ALERT, null) }) {
                Text("Meldung von $who", style = MaterialTheme.typography.titleSmall)
                Text(js.message, style = MaterialTheme.typography.bodyMedium)
                if (js.type == BrowserJsDialog.PROMPT) {
                    OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (js.type != BrowserJsDialog.ALERT) {
                        TextButton(onClick = { browser.answerJsDialog(false, null) }) { Text("Abbrechen") }
                    }
                    TextButton(onClick = { browser.answerJsDialog(true, if (js.type == BrowserJsDialog.PROMPT) text else null) }) { Text("OK") }
                }
            }
        }
        perm != null -> InlineDialog(onDismiss = { browser.answerPermission(false) }) {
            Text("Zugriff erlauben?", style = MaterialTheme.typography.titleSmall)
            Text(
                "${perm.origin.ifBlank { "Die Seite" }} möchte zugreifen auf: ${perm.what.joinToString(", ")}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { browser.answerPermission(false) }) { Text("Ablehnen") }
                TextButton(onClick = { browser.answerPermission(true) }) { Text("Erlauben") }
            }
        }
        browser.clearDialogOpen -> {
            var history by remember { mutableStateOf(false) }
            var cookies by remember { mutableStateOf(false) }
            var cache by remember { mutableStateOf(true) }
            var siteData by remember { mutableStateOf(false) }
            val opts = ClearOptions(history, cookies, cache, siteData)
            InlineDialog(onDismiss = { browser.clearDialogOpen = false }) {
                Text("Browserdaten löschen", style = MaterialTheme.typography.titleSmall)
                CheckRow("Verlauf", history) { history = it }
                CheckRow("Cookies (meldet dich bei Seiten ab)", cookies) { cookies = it }
                CheckRow("Cache", cache) { cache = it }
                CheckRow("Website-Daten (lokaler Speicher, Formulardaten)", siteData) { siteData = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { browser.clearDialogOpen = false }) { Text("Abbrechen") }
                    TextButton(enabled = opts.any, onClick = { browser.clearBrowserData(opts) }) { Text("Löschen") }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun EntrySheet(title: String, bookmarks: Boolean, browser: BrowserController, onBack: () -> Unit) {
    var filter by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<BrowserEntry?>(null) }
    val version = BrowserStore.version
    val folders = remember(version) { if (bookmarks) BrowserStore.bookmarkFolders() else emptyList() }
    val entries = remember(version, filter, folder) {
        val all = if (bookmarks) BrowserStore.bookmarks(filter) else BrowserStore.history(filter, 300)
        val f = folder
        if (bookmarks && f != null) all.filter { it.folder == f } else all
    }
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Zurück") }
        }
        if (bookmarks) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { browser.exportBookmarks() }) { Text("Exportieren (HTML)") }
                TextButton(onClick = { browser.importBookmarksFromClipboard() }) { Text("Importieren (Zwischenablage)") }
            }
            if (folders.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(selected = folder == null, onClick = { folder = null }, label = { Text("Alle") },
                        modifier = Modifier.heightIn(min = 48.dp))
                    folders.forEach { f ->
                        FilterChip(selected = folder == f, onClick = { folder = f }, label = { Text(f, maxLines = 1) },
                            modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
            }
        }
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            placeholder = { Text("Suchen") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (entries.isEmpty()) {
            Text(
                if (filter.isBlank()) "Noch nichts vorhanden." else "Nichts gefunden.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(entries, key = { it.id }) { e ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable {
                            browser.load(e.url)
                            onBack()
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            e.title.ifBlank { e.url },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            if (bookmarks && e.folder.isNotBlank()) "${e.folder} · ${e.url}" else e.url,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (bookmarks) {
                        TextButton(
                            onClick = { editing = e },
                            modifier = Modifier.semantics { contentDescription = "Lesezeichen bearbeiten: ${e.title.ifBlank { e.url }}" },
                        ) { Text("✎") }
                    }
                    TextButton(
                        onClick = { if (bookmarks) BrowserStore.removeBookmark(e.url) else BrowserStore.deleteHistory(e.id) },
                        modifier = Modifier.semantics { contentDescription = "Löschen: ${e.title.ifBlank { e.url }}" },
                    ) { Text("✕") }
                }
                HorizontalDivider()
            }
        }
    }
    val edit = editing
    if (edit != null) {
        var newTitle by remember(edit) { mutableStateOf(edit.title) }
        var newFolder by remember(edit) { mutableStateOf(edit.folder) }
        InlineDialog(onDismiss = { editing = null }) {
            Text("Lesezeichen bearbeiten", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = newFolder, onValueChange = { newFolder = it }, singleLine = true, label = { Text("Ordner (leer = keiner)") }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { editing = null }) { Text("Abbrechen") }
                TextButton(onClick = {
                    BrowserStore.renameBookmark(edit.id, newTitle.ifBlank { edit.url })
                    BrowserStore.setBookmarkFolder(edit.id, newFolder)
                    editing = null
                }) { Text("Speichern") }
            }
        }
    }
    }
}

@Composable
private fun TabOverview(browser: BrowserController, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Tabs (${browser.tabs.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { browser.newTab(); onBack() }) { Text("Neuer Tab") }
            TextButton(onClick = onBack) { Text("Zurück") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(browser.tabs.size) { i ->
                val tab = browser.tabs[i]
                val sel = i == browser.index
                val name = tab.title
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .background(if (sel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, RoundedCornerShape(8.dp))
                        .semantics { contentDescription = "Tab ${i + 1}: $name" + if (sel) ", aktiv" else "" }
                        .clickable { browser.select(i); onBack() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(BrowserLogic.tabSubtitle(tab.currentUrl), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                    TabCloseButton(name) { browser.close(i) }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun MediaSheet(browser: BrowserController, onBack: () -> Unit) {
    val urls = browser.media
    Column(
        Modifier
            .fillMaxSize()
            .padding(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Erkannte Medien (${urls.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Zurück") }
        }
        if (urls.isEmpty()) {
            Text(
                "Noch nichts erkannt. Starte ein Video oder Audio auf der Seite, dann erscheint es hier.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(urls, key = { it }) { url ->
                val stream = url.contains(".m3u8", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        url.substringBefore('?').substringAfterLast('/').ifBlank { url },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { browser.playMedia(url) }) { Text("Abspielen") }
                        val dash = url.contains(".mpd", ignoreCase = true)
                        if (!dash) OutlinedButton(onClick = { browser.downloadUrl(url) }) { Text(if (stream) "Stream laden" else "Laden") }
                        OutlinedButton(onClick = { browser.copyText(url) }) { Text("Adresse") }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
