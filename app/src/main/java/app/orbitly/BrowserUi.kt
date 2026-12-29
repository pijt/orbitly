package app.orbitly

import android.view.View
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Schalterzeile: die ganze Zeile ist antippbar und wird als ein Schalter vorgelesen. */
@Composable
fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Knopf einer Leiste; [desc] ist der vorgelesene Name, wenn [label] nur ein Zeichen ist. */
@Composable
private fun BarButton(label: String, enabled: Boolean = true, desc: String? = null, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        // Symbol-Knöpfe auf 48 dp begrenzen, sonst bleibt auf schmalen Displays kein Platz für die Adresse.
        modifier = if (desc != null) Modifier.widthIn(min = 48.dp).semantics { contentDescription = desc } else Modifier,
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) { Text(label, maxLines = 1) }
}

/** Kompaktes Eingabefeld der Leisten (48 dp hoch) mit Platzhalter und Knopf zum Leeren. */
@Composable
private fun BarTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    modifier: Modifier = Modifier,
    showClear: Boolean = false,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.semantics { contentDescription = placeholder },
        decorationBox = { inner ->
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .padding(start = 12.dp, end = if (showClear) 0.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            placeholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                }
                if (showClear) BarButton("✕", desc = "Eingabe leeren") { onValueChange("") }
            }
        },
    )
}

/** Gibt den Fokus an den Fensterrahmen zurück; sonst käme die Zurück-Taste nach einer Texteingabe dort nicht mehr an. */
private fun focusWindowFrame(view: View) {
    var p = view.parent
    while (p is View) {
        if (p.isFocusableInTouchMode) { p.requestFocus(); break }
        p = p.parent
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(browser: BrowserController, modifier: Modifier = Modifier) {
    var field by remember { mutableStateOf(browser.currentUrl) }
    var typing by remember { mutableStateOf(false) }

    var editing by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    // Während der Eingabe überschreibt die Seite den Text nicht; danach steht wieder die echte Adresse da.
    LaunchedEffect(browser.currentUrl, editing) {
        if (!editing) { field = browser.currentUrl; typing = false }
    }
    val hostView = LocalView.current
    // Eingabe beenden: Tastatur zu, Fokus zurück an den Fensterrahmen (sonst käme die Zurück-Taste dort nicht mehr an).
    fun endEditing() {
        focus.clearFocus()
        editing = false
        typing = false
        focusWindowFrame(hostView)
    }
    fun go(input: String) {
        browser.sheet = 0
        endEditing()
        browser.load(input)
    }
    // Auch nach einem Moduswechsel (neuer Tab-Satz) und nach einem Absturz der Seitenanzeige (neue WebView).
    LaunchedEffect(browser.current, browser.webView) { browser.startIfNeeded() }
    // Angefangene Eingaben gehören zum alten Modus und bleiben nicht in der Adressleiste stehen.
    LaunchedEffect(browser.privateMode) {
        if (editing) endEditing()
        field = browser.currentUrl
        typing = false
    }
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
    // Ausgeblendete Leisten beenden die Eingabe, sonst blieben die übrigen Knöpfe danach verborgen.
    LaunchedEffect(shown) { if (!shown) editing = false }
    val addressOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go)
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
                    if (!editing) {
                        BarButton("←", browser.canGoBack, desc = "Seite zurück") { browser.sheet = 0; browser.goBack() }
                        if (browser.canGoForward) {
                            BarButton("→", desc = "Seite vor") { browser.sheet = 0; browser.goForward() }
                        }
                    }
                    BarTextField(
                        value = field,
                        onValueChange = { field = it; typing = true },
                        placeholder = "Adresse oder Suche",
                        keyboardOptions = addressOptions,
                        keyboardActions = KeyboardActions(onGo = { go(field) }),
                        modifier = Modifier.weight(1f).onFocusChanged { editing = it.isFocused },
                        showClear = editing && field.isNotEmpty(),
                    )
                    if (editing) {
                        BarButton("Abbrechen") { endEditing() }
                    } else {
                        ReloadButton(browser)
                        BookmarkButton(browser, bookmarked)
                        BarButton("⋮", desc = "Menü") { browser.panelOpen = !browser.panelOpen }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    BarButton("←", browser.canGoBack, desc = "Seite zurück") { browser.sheet = 0; browser.goBack() }
                    BarButton("→", browser.canGoForward, desc = "Seite vor") { browser.sheet = 0; browser.goForward() }
                    ReloadButton(browser)
                    BookmarkButton(browser, bookmarked)
                    BarButton("⋮", desc = "Menü") { browser.panelOpen = !browser.panelOpen }
                }
            }

            // Schnellzugriff: Tabs, Suchen, Lesezeichen, Verlauf, Desktop, Zoom.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarButton("Tabs ${browser.tabs.size}", desc = "Tab-Übersicht, ${browser.tabs.size} offen") { browser.openTabOverview() }
                BarButton("Auf Seite suchen") {
                    browser.sheet = 0
                    if (browser.findOpen) browser.closeFind() else browser.findOpen = true
                }
                BarButton("Lesezeichen") { browser.sheet = if (browser.sheet == 1) 0 else 1 }
                BarButton("Verlauf") { browser.sheet = if (browser.sheet == 2) 0 else 2 }
                BarButton(if (browser.site.desktop) "Desktop ✓" else "Desktop", browser.host.isNotBlank()) { browser.toggleDesktop() }
                BarButton("A−", desc = "Text verkleinern") { browser.zoomStep(false) }
                BarButton("${browser.zoom} %", desc = "Textgröße ${browser.zoom} Prozent, zurücksetzen") { browser.resetZoom() }
                BarButton("A+", desc = "Text vergrößern") { browser.zoomStep(true) }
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
                    label = { Text("Adresse oder Suche") },
                    keyboardOptions = addressOptions,
                    keyboardActions = KeyboardActions(onGo = { go(field) }),
                    trailingIcon = if (editing && field.isNotEmpty()) {
                        { BarButton("✕", desc = "Eingabe leeren") { field = ""; typing = true } }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .onFocusChanged { editing = it.isFocused }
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
                                    .clickable { go(e.url) }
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
                        BarTextField(
                            value = browser.findText,
                            onValueChange = onChange,
                            placeholder = "Auf der Seite suchen",
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { browser.findNext(true) }),
                            modifier = Modifier.weight(1f),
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
                        if (browser.findTotal > 0) "${browser.findActive + 1}/${browser.findTotal}" else if (browser.findText.isEmpty()) "" else "0 Treffer",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BarButton("↑", browser.findTotal > 0, desc = "Voriger Treffer") { browser.findNext(false) }
                    BarButton("↓", browser.findTotal > 0, desc = "Nächster Treffer") { browser.findNext(true) }
                    BarButton("✕", desc = "Suche schließen") { browser.closeFind() }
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
                Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
                    Text(
                        "Letzte Sitzung mit ${pending.size} ${if (pending.size == 1) "Tab" else "Tabs"} wiederherstellen?",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { browser.dismissSession() }) { Text("Verwerfen") }
                        TextButton(onClick = { browser.restoreSession() }) { Text("Wiederherstellen") }
                    }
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
                    key(browser.webView) {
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
                        // Eigener Hintergrund, damit der Knopf auf jeder Seite zu erkennen ist.
                        Surface(
                            Modifier.align(Alignment.TopEnd).padding(4.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        ) {
                            BarButton("▾", desc = "Vollbild beenden") { browser.fullscreen = false; browser.showBars() }
                        }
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
                        .semantics { contentDescription = "Leisten einblenden" }
                        .clickable { browser.showBars() }
                        .pointerInput(Unit) { detectVerticalDragGestures { _, _ -> browser.showBars() } },
                )
            }

            browser.closedTab?.let { ClosedTabBar(browser, it, Modifier.align(Alignment.BottomCenter)) }

            // Einstellungs-Panel überlagert die Seite.
            if (browser.panelOpen && !browser.fullscreen && shown) {
                SettingsPanel(browser, Modifier.align(Alignment.TopCenter))
            }
        }
    }
    BrowserDialogs(browser)
    }
}

/** Hinweis nach dem Schließen eines Tabs; verschwindet nach einigen Sekunden von selbst. */
@Composable
private fun ClosedTabBar(browser: BrowserController, closed: BrowserClosedTab, modifier: Modifier) {
    Surface(
        modifier.fillMaxWidth().padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(8.dp),
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Tab geschlossen: ${closed.title}",
                Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = { browser.undoClose() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Rückgängig", color = MaterialTheme.colorScheme.inversePrimary)
            }
        }
    }
}

@Composable
private fun ReloadButton(browser: BrowserController) {
    val loading = browser.progress < 100
    BarButton(if (loading) "✕" else "⟳", desc = if (loading) "Laden abbrechen" else "Neu laden") { browser.reloadOrStop() }
}

@Composable
private fun BookmarkButton(browser: BrowserController, bookmarked: Boolean) {
    BarButton(
        if (bookmarked) "★" else "☆",
        desc = if (bookmarked) "Lesezeichen entfernen" else "Lesezeichen setzen",
    ) { browser.toggleBookmark() }
}

/** Menü (⋮): scrollt bei wenig Platz und ist nach Seite, Browser und Seiteneinstellungen gegliedert. */
@Composable
private fun SettingsPanel(browser: BrowserController, modifier: Modifier) {
    val panelCtx = LocalContext.current
    val hasPage = browser.host.isNotBlank()
    // Jede Aktion schließt das Menü, damit ihr Ergebnis zu sehen ist.
    fun act(action: () -> Unit) { browser.panelOpen = false; action() }
    Surface(modifier.fillMaxWidth(), tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (hasPage) browser.host else "Keine Seite geöffnet",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = { browser.panelOpen = false }) { Text("Schließen") }
            }
            PanelGroup("Diese Seite") {
                PanelButton("Teilen", hasPage) { act { browser.shareCurrent() } }
                PanelButton("Adresse kopieren", hasPage) { act { browser.copyText(browser.currentUrl) } }
                PanelButton("Auf Seite suchen", hasPage) { act { browser.sheet = 0; browser.findOpen = true } }
                PanelButton("Übersetzen", hasPage) { act { browser.translate() } }
                PanelButton("Herunterladen", hasPage) { act { browser.downloadCurrent() } }
                PanelButton("Medien (${browser.media.size})") { act { browser.sheet = 3 } }
                PanelButton("Vollbild") { act { browser.fullscreen = true } }
            }
            PanelGroup("Browser") {
                PanelButton("Lesezeichen") { act { browser.sheet = 1 } }
                PanelButton("Verlauf") { act { browser.sheet = 2 } }
                PanelButton("Downloads") {
                    act {
                        panelCtx.startActivity(
                            android.content.Intent(panelCtx, DownloadsActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                PanelButton("Browser-Einstellungen") { act { SettingsJump.open(panelCtx, SettingsSection.BROWSER, "darstellung") } }
            }
            PanelTitle(if (hasPage) "Einstellungen nur für ${browser.host}" else "Einstellungen für die Seite")
            ToggleRow("Werbeblocker (${browser.blockedCount} blockiert)", browser.site.adblock, enabled = hasPage) {
                browser.updateSite(browser.site.copy(adblock = it))
            }
            ToggleRow("JavaScript (die meisten Seiten brauchen es)", browser.site.javascript, enabled = hasPage) {
                browser.updateSite(browser.site.copy(javascript = it))
            }
            ToggleRow("Desktop-Ansicht", browser.site.desktop, enabled = hasPage) {
                browser.updateSite(browser.site.copy(desktop = it))
            }
            ToggleRow("Dunkle Ansicht", browser.site.dark, enabled = hasPage) {
                browser.updateSite(browser.site.copy(dark = it))
            }
            PanelButton("Auf Standard zurücksetzen", hasPage) { browser.resetSite() }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            // Abgesetzt von den harmlosen Aktionen.
            PanelButton("Browserdaten löschen") { act { browser.clearDialogOpen = true } }
        }
    }
}

@Composable
private fun PanelTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp).semantics { heading() },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelGroup(title: String, content: @Composable () -> Unit) {
    PanelTitle(title)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun PanelButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) { Text(label) }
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineDialog(onDismiss: () -> Unit, buttons: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            Modifier.padding(16.dp).widthIn(max = 480.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(16.dp)) {
                // Langer Inhalt scrollt, die Knöpfe bleiben immer sichtbar.
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) { buttons() }
            }
        }
    }
}

@Composable
private fun DialogTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

/** Server-Anmeldung. Ein Tipp daneben schließt sie nicht, damit keine Eingabe verloren geht. */
@Composable
private fun AuthDialog(browser: BrowserController, ask: BrowserAuthAsk) {
    // Bewusst nur remember: Zugangsdaten sollen in keinem gespeicherten Zustand landen.
    var user by remember(ask) { mutableStateOf("") }
    var password by remember(ask) { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val view = LocalView.current
    fun leave(action: () -> Unit) {
        focus.clearFocus()
        focusWindowFrame(view)
        action()
    }
    fun send() { if (user.isNotBlank()) leave { browser.answerAuth(user, password) } }
    InlineDialog(
        onDismiss = {},
        buttons = {
            TextButton(onClick = { leave { browser.cancelAuth() } }) { Text("Abbrechen") }
            TextButton(enabled = user.isNotBlank(), onClick = { send() }) { Text("Anmelden") }
        },
        content = {
            DialogTitle("Anmeldung nötig")
            if (ask.rejected) {
                Text(BrowserTexts.AUTH_REJECTED, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Text(BrowserTexts.authText(ask.server, ask.pageUrl), style = MaterialTheme.typography.bodyMedium)
            if (!BrowserTexts.authSameHost(ask.server, ask.pageUrl)) {
                Text(BrowserTexts.AUTH_FOREIGN, style = MaterialTheme.typography.bodyMedium)
            }
            if (ask.insecure) {
                Text(BrowserTexts.AUTH_INSECURE, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedTextField(
                value = user,
                onValueChange = { user = it },
                singleLine = true,
                label = { Text("Benutzername") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                singleLine = true,
                label = { Text("Passwort") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { send() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(BrowserTexts.AUTH_NOT_SAVED, style = MaterialTheme.typography.bodySmall)
        },
    )
}

/** Dialoge: Browserdaten löschen, Server-Anmeldung, JS-Meldungen und Berechtigungsfragen der Seite. */
@Composable
private fun BrowserDialogs(browser: BrowserController) {
    val js = browser.jsDialog
    val perm = browser.permissionAsk
    val auth = browser.authAsk
    when {
        js != null -> {
            var text by remember(js) { mutableStateOf(js.defaultValue) }
            InlineDialog(
                onDismiss = { browser.answerJsDialog(js.type == BrowserJsDialog.ALERT, null) },
                buttons = {
                    if (js.type != BrowserJsDialog.ALERT) {
                        TextButton(onClick = { browser.answerJsDialog(false, null) }) { Text("Abbrechen") }
                    }
                    TextButton(onClick = { browser.answerJsDialog(true, if (js.type == BrowserJsDialog.PROMPT) text else null) }) { Text("OK") }
                },
                content = {
                    DialogTitle("Meldung von: ${BrowserTexts.siteName(js.url)}")
                    Text(js.message, style = MaterialTheme.typography.bodyMedium)
                    if (js.type == BrowserJsDialog.PROMPT) {
                        OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                },
            )
        }
        perm != null -> InlineDialog(
            onDismiss = { browser.answerPermission(false) },
            buttons = {
                TextButton(onClick = { browser.answerPermission(false) }) { Text("Ablehnen") }
                TextButton(onClick = { browser.answerPermission(true) }) { Text("Erlauben") }
            },
            content = {
                DialogTitle("Zugriff erlauben?")
                Text(BrowserTexts.permissionText(perm.origin, perm.what), style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Erlaube das nur, wenn du der Seite vertraust. Android fragt danach eventuell noch einmal nach.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
        )
        auth != null -> AuthDialog(browser, auth)
        browser.clearDialogOpen -> {
            var history by remember { mutableStateOf(false) }
            var cookies by remember { mutableStateOf(false) }
            var cache by remember { mutableStateOf(true) }
            var siteData by remember { mutableStateOf(false) }
            val opts = ClearOptions(history, cookies, cache, siteData)
            InlineDialog(
                onDismiss = { browser.clearDialogOpen = false },
                buttons = {
                    TextButton(onClick = { browser.clearDialogOpen = false }) { Text("Abbrechen") }
                    TextButton(enabled = opts.any, onClick = { browser.clearBrowserData(opts) }) { Text("Löschen") }
                },
                content = {
                    DialogTitle("Browserdaten löschen")
                    Text("Das lässt sich nicht rückgängig machen. Lesezeichen bleiben erhalten.", style = MaterialTheme.typography.bodyMedium)
                    CheckRow("Gesamter Verlauf", history) { history = it }
                    CheckRow("Cookies (meldet dich bei Seiten ab)", cookies) { cookies = it }
                    CheckRow("Zwischengespeicherte Bilder und Dateien", cache) { cache = it }
                    CheckRow("Von Seiten gespeicherte Daten und Formulareingaben", siteData) { siteData = it }
                },
            )
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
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
    var deleting by remember { mutableStateOf<BrowserEntry?>(null) }
    val version = BrowserStore.version
    val folders = remember(version) { if (bookmarks) BrowserStore.bookmarkFolders() else emptyList() }
    // Der gewählte Ordner kann durch Löschen oder Umbenennen verschwinden: dann wieder alle zeigen.
    LaunchedEffect(folders) { if (folder != null && folder !in folders) folder = null }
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
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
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
                when {
                    filter.isNotBlank() -> "Nichts gefunden. Versuche ein kürzeres Suchwort."
                    bookmarks -> "Noch keine Lesezeichen. Öffne eine Seite und tippe oben auf ☆."
                    else -> "Noch kein Verlauf. Besuchte Seiten erscheinen hier."
                },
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
                        onClick = { if (bookmarks) deleting = e else BrowserStore.deleteHistory(e.id) },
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
        InlineDialog(
            onDismiss = { editing = null },
            buttons = {
                TextButton(onClick = { editing = null }) { Text("Abbrechen") }
                TextButton(onClick = {
                    BrowserStore.renameBookmark(edit.id, newTitle.ifBlank { edit.url })
                    BrowserStore.setBookmarkFolder(edit.id, newFolder)
                    editing = null
                }) { Text("Speichern") }
            },
            content = {
                DialogTitle("Lesezeichen bearbeiten")
                OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newFolder, onValueChange = { newFolder = it }, singleLine = true, label = { Text("Ordner (leer = keiner)") }, modifier = Modifier.fillMaxWidth())
            },
        )
    }
    val del = deleting
    if (del != null) {
        InlineDialog(
            onDismiss = { deleting = null },
            buttons = {
                TextButton(onClick = { deleting = null }) { Text("Abbrechen") }
                TextButton(onClick = { BrowserStore.removeBookmark(del.url); deleting = null }) { Text("Löschen") }
            },
            content = {
                DialogTitle("Lesezeichen löschen?")
                Text(del.title.ifBlank { del.url }, style = MaterialTheme.typography.bodyMedium)
            },
        )
    }
    }
}

@Composable
private fun TabOverview(browser: BrowserController, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Tabs (${browser.tabs.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            TextButton(onClick = onBack) { Text("Zurück") }
        }
        OutlinedButton(
            onClick = { browser.newTab(); onBack() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 4.dp),
        ) { Text("Neuer Tab") }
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
                        .semantics { contentDescription = "Tab ${i + 1}: $name"; selected = sel }
                        .clickable { browser.select(i); onBack() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text((if (sel) "Aktiv · " else "") + BrowserLogic.tabSubtitle(tab.currentUrl), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                    TabCloseButton(name) { browser.close(i) }
                }
                HorizontalDivider()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaSheet(browser: BrowserController, onBack: () -> Unit) {
    val urls = browser.media
    Column(
        Modifier
            .fillMaxSize()
            .padding(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Erkannte Medien (${urls.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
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
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        url.substringBefore('?').substringAfterLast('/').ifBlank { url },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { browser.playMedia(url) }) { Text("Abspielen") }
                        val dash = url.contains(".mpd", ignoreCase = true)
                        if (!dash) OutlinedButton(onClick = { browser.downloadUrl(url) }) { Text("Herunterladen") }
                        OutlinedButton(onClick = { browser.copyText(url) }) { Text("Adresse kopieren") }
                    }
                    if (url.contains(".mpd", ignoreCase = true)) {
                        Text("Dieser Stream lässt sich nur abspielen, nicht herunterladen.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
