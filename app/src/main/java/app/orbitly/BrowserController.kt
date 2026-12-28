package app.orbitly

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URLEncoder

/** Reine Logik für Leisten sparen (ohne Android, testbar). */
object BarLogic {
    const val SCROLL_THRESHOLD = 8

    /** Neue Sichtbarkeit nach einer Scrollbewegung: runter blendet aus, hoch oder ganz oben ein. */
    fun nextVisible(current: Boolean, scrollY: Int, oldScrollY: Int, threshold: Int = SCROLL_THRESHOLD): Boolean {
        if (scrollY <= 0) return true
        val dy = scrollY - oldScrollY
        return when {
            dy > threshold -> false
            dy < -threshold -> true
            else -> current
        }
    }

    /** Tableiste nur bei mehr als einem Tab, oder wenn der Schalter es immer verlangt. */
    fun showTabBar(tabCount: Int, always: Boolean): Boolean = tabCount > 1 || always

    /** Sind Adress- und Werkzeugleiste sichtbar? Vollbild-Lesemodus blendet sie immer aus. */
    fun barsShown(visible: Boolean, autohide: Boolean, fullscreen: Boolean): Boolean =
        !fullscreen && (!autohide || visible)
}

/** Auswahl für „Browserdaten löschen“. */
data class ClearOptions(
    val history: Boolean = false,
    val cookies: Boolean = false,
    val cache: Boolean = false,
    val siteData: Boolean = false,
) {
    val any: Boolean get() = history || cookies || cache || siteData
}

/** Reine Hilfslogik der Browser-Bedienung (ohne Android, testbar). */
object BrowserLogic {
    const val MAX_SESSION_TABS = 10

    /** Tab-Adressen für die Sitzung: nur http(s), ohne Doppelte, höchstens 10. */
    fun sessionUrls(urls: List<String>): List<String> =
        urls.map { it.trim() }
            .filter { (it.startsWith("http://") || it.startsWith("https://")) && !it.contains('\n') }
            .distinct()
            .take(MAX_SESSION_TABS)

    fun encodeSession(urls: List<String>): String = sessionUrls(urls).joinToString("\n")

    fun decodeSession(raw: String?): List<String> = if (raw.isNullOrBlank()) emptyList() else sessionUrls(raw.split('\n'))

    /** Nur http(s) lässt sich als Bild herunterladen und teilen. */
    fun isFetchable(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    /** Stabiler Dateiname im Cache für eine Bildadresse. */
    fun imageCacheName(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val ext = path.substringAfterLast('.', "").lowercase().takeIf { it in IMAGE_EXT } ?: "jpg"
        return "bild_" + (url.hashCode().toLong() and 0xffffffffL).toString(16) + "." + ext
    }

    fun imageMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    const val ZOOM_MIN = 50
    const val ZOOM_MAX = 300
    const val ZOOM_STEP = 10

    fun clampZoom(percent: Int): Int = percent.coerceIn(ZOOM_MIN, ZOOM_MAX)

    /** Nächster Zoomwert in 10-%-Schritten, auf das Raster gerundet und begrenzt auf 50–300 %. */
    fun nextZoom(current: Int, up: Boolean): Int {
        val c = clampZoom(current)
        val next = if (up) (c / ZOOM_STEP + 1) * ZOOM_STEP else ((c + ZOOM_STEP - 1) / ZOOM_STEP - 1) * ZOOM_STEP
        return clampZoom(next)
    }

    /** Untere Zeile der Tab-Übersicht: Adresse ohne Schema, sonst Hinweis auf leeren Tab. */
    fun tabSubtitle(url: String): String =
        url.substringAfter("://").trimEnd('/').ifBlank { "Leer" }

    /** Desktop-Ansicht umschalten, ohne die übrigen Einstellungen der Seite zu ändern. */
    fun toggleDesktop(site: SiteSettings): SiteSettings = site.copy(desktop = !site.desktop)

    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
}

/** Anfrage einer Seite: alert/confirm/prompt. Die Oberfläche zeigt sie und ruft [onResult] genau einmal. */
class BrowserJsDialog(
    val type: Int,
    val url: String,
    val message: String,
    val defaultValue: String,
    val onResult: (ok: Boolean, text: String?) -> Unit,
) {
    companion object {
        const val ALERT = 0
        const val CONFIRM = 1
        const val PROMPT = 2
    }
}

/** Rückfrage: Seite will auf Kamera, Mikrofon, Standort o. Ä. zugreifen. */
class BrowserPermissionAsk(
    val origin: String,
    val what: List<String>,
    val onDecision: (allow: Boolean) -> Unit,
)

/** Reine Zurück-Logik: was soll ein Zurück als Nächstes tun? */
enum class BackStep { CUSTOM_VIEW, LINK_MENU, SHEET, PANEL, FIND, WEB_BACK, CLOSE_TAB, NONE }

object BackLogic {
    fun next(
        customView: Boolean,
        linkMenu: Boolean,
        sheet: Int,
        panel: Boolean,
        find: Boolean,
        canGoBack: Boolean,
        tabCount: Int,
    ): BackStep = when {
        customView -> BackStep.CUSTOM_VIEW
        linkMenu -> BackStep.LINK_MENU
        sheet != 0 -> BackStep.SHEET
        panel -> BackStep.PANEL
        find -> BackStep.FIND
        canGoBack -> BackStep.WEB_BACK
        tabCount > 1 -> BackStep.CLOSE_TAB
        else -> BackStep.NONE
    }
}

/**
 * Leisten-Schalter. Liest dieselbe Datei wie BrowserSettings (Schlüssel browser_compact,
 * browser_autohide_bars, browser_fullscreen_reading, browser_tabs_always), mit Paket 2 abgestimmt.
 */
object BarPrefs {
    private fun s(c: Context): BrowserSettings { BrowserSettings.load(c); return BrowserSettings }
    fun compact(c: Context) = s(c).compact
    fun autohide(c: Context) = s(c).autohideBars
    fun fullscreenReading(c: Context) = s(c).fullscreenReading
    fun tabsAlways(c: Context) = s(c).tabsAlways
}

/** Verwaltet die Tabs und reicht die Aktionen an den aktuellen Tab weiter. */
class BrowserController(private val context: Context) {

    val tabs = mutableStateListOf<BrowserTab>()

    var index by mutableIntStateOf(0)
        private set

    /** Link oder Bild, auf das lange gedrückt wurde (für das Menü). */
    var linkTarget by mutableStateOf<LinkTarget?>(null)

    /** Offene Seitenanfragen (JS-Dialog, Berechtigung); null = keine. */
    var jsDialog by mutableStateOf<BrowserJsDialog?>(null)
        private set
    var permissionAsk by mutableStateOf<BrowserPermissionAsk?>(null)
        private set

    /** Auswahl-Dialog „Browserdaten löschen“ offen. */
    var clearDialogOpen by mutableStateOf(false)

    /** Beim letzten Beenden offene Tabs; null = nichts anzubieten. */
    var pendingSession by mutableStateOf<List<String>?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())

    /** Zeigt einen JS-Dialog. Ein zweiter, während einer offen ist, wird abgelehnt (Seite blockiert nicht). */
    fun showJsDialog(request: BrowserJsDialog) {
        if (jsDialog != null) {
            request.onResult(false, null)
            return
        }
        jsDialog = request
    }

    fun answerJsDialog(ok: Boolean, text: String?) {
        val d = jsDialog ?: return
        jsDialog = null
        d.onResult(ok, text)
    }

    fun askPermission(request: BrowserPermissionAsk) {
        if (permissionAsk != null) {
            request.onDecision(false)
            return
        }
        permissionAsk = request
    }

    fun answerPermission(allow: Boolean) {
        val p = permissionAsk ?: return
        permissionAsk = null
        p.onDecision(allow)
    }

    /** Leisten durch Scrollen sichtbar (wird von den Tabs gesetzt). */
    var barsVisible by mutableStateOf(true)
        private set

    /** Vollbild-Lesemodus (Leisten ganz aus). */
    var fullscreen by mutableStateOf(false)

    /** 0 Seite, 1 Lesezeichen, 2 Verlauf, 3 Medien, 4 Tab-Übersicht. */
    var sheet by mutableIntStateOf(0)

    /** Einstellungs-Panel offen. */
    var panelOpen by mutableStateOf(false)

    /** Seitensuche offen und Suchtext. */
    var findOpen by mutableStateOf(false)
    var findText by mutableStateOf("")

    /** Vollbild-Video der Seite (von der WebView geliefert); die Oberfläche zeigt sie vollflächig. */
    var customView by mutableStateOf<View?>(null)
        private set
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    /**
     * Hook für den Fenster-Besitzer: true = ein Vollbild-Video läuft (Fenster darf sich auf die ganze Fläche
     * ausdehnen), false = zurück. Wird bei jedem Wechsel auf dem Hauptthread aufgerufen.
     */
    var onVideoFullscreen: ((Boolean) -> Unit)? = null

    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            runCatching { callback.onCustomViewHidden() }
            return
        }
        // Die View darf noch an einem alten Elternteil hängen (zweites Vollbild derselben Seite).
        (view.parent as? ViewGroup)?.removeView(view)
        customView = view
        customCallback = callback
        onVideoFullscreen?.invoke(true)
    }

    fun onHideCustomView() = hideCustomView(notifyWeb = false)

    /** Schließt das Vollbild-Video; wiederholtes Aufrufen ist harmlos. */
    fun hideCustomView(notifyWeb: Boolean = true) {
        val view = customView
        val cb = customCallback
        customView = null
        customCallback = null
        // Aus der Oberfläche lösen, sonst scheitert die nächste Anzeige mit "already has a parent".
        (view?.parent as? ViewGroup)?.removeView(view)
        if (notifyWeb) runCatching { cb?.onCustomViewHidden() }
        if (view != null) onVideoFullscreen?.invoke(false)
    }

    fun closeFind() {
        findOpen = false
        findText = ""
        if (tabs.isNotEmpty()) find("")
    }

    /**
     * Zurück-Taste/-Geste: Vollbild-Video, Menü, Blatt, Panel, Suchleiste schließen,
     * dann Seite zurück, dann Tab schließen. false = nichts mehr zu tun (Fenster darf schließen).
     */
    fun handleBack(): Boolean {
        // Offene Rückfragen liegen über allem außer dem Vollbild-Video; Zurück heißt dort „Abbrechen“ bzw. „Ablehnen“.
        if (customView == null) {
            val js = jsDialog
            when {
                js != null -> { answerJsDialog(js.type == BrowserJsDialog.ALERT, null); return true }
                permissionAsk != null -> { answerPermission(false); return true }
                clearDialogOpen -> { clearDialogOpen = false; return true }
            }
        }
        return when (
            BackLogic.next(
                customView != null, linkTarget != null, sheet, panelOpen, findOpen,
                canGoBack, tabs.size,
            )
        ) {
            BackStep.CUSTOM_VIEW -> { hideCustomView(); true }
            BackStep.LINK_MENU -> { linkTarget = null; true }
            BackStep.SHEET -> { sheet = 0; true }
            BackStep.PANEL -> { panelOpen = false; true }
            BackStep.FIND -> { closeFind(); true }
            BackStep.WEB_BACK -> { goBack(); true }
            BackStep.CLOSE_TAB -> { close(index); true }
            BackStep.NONE -> false
        }
    }

    /** Schließt einen bestimmten Tab (zum Beispiel per window.close()). */
    fun closeTab(tab: BrowserTab) {
        val i = tabs.indexOf(tab)
        if (i >= 0) close(i)
    }

    fun onScroll(scrollY: Int, oldScrollY: Int) {
        barsVisible = BarLogic.nextVisible(barsVisible, scrollY, oldScrollY)
    }

    fun showBars() { barsVisible = true }

    private fun wire(tab: BrowserTab) {
        tab.onShowCustom = { v, cb -> onShowCustomView(v, cb) }
        tab.onHideCustom = { onHideCustomView() }
        tab.onClose = { closeTab(tab) }
        // Seitenanfragen von Paket N. onFileChooser bleibt ungesetzt: der Tab startet dann selbst die FileChooserActivity.
        tab.onJsDialog = { req ->
            val type = when (req.kind) {
                JsDialogRequest.Kind.ALERT -> BrowserJsDialog.ALERT
                JsDialogRequest.Kind.CONFIRM -> BrowserJsDialog.CONFIRM
                JsDialogRequest.Kind.PROMPT -> BrowserJsDialog.PROMPT
            }
            showJsDialog(BrowserJsDialog(type, req.url, req.message, req.defaultValue) { ok, text -> req.finish(ok, text) })
        }
        tab.onPermission = { req ->
            askPermission(BrowserPermissionAsk(req.origin, req.labels) { allow -> req.answer(allow) })
        }
    }

    val current: BrowserTab get() = tabs[index]

    val webView: WebView get() = current.webView
    val currentUrl: String get() = current.currentUrl
    val pageTitle: String get() = current.pageTitle
    val progress: Int get() = current.progress
    val canGoBack: Boolean get() = current.canGoBack
    val canGoForward: Boolean get() = current.canGoForward
    val host: String get() = current.host
    val site: SiteSettings get() = current.site
    val blockedCount: Int get() = current.blockedCount
    val findActive: Int get() = current.findActive
    val findTotal: Int get() = current.findTotal
    val media: List<String> get() = current.media

    init {
        BrowserSettings.load(context)
        AdBlocker.load(context)
        BrowserStore.init(context)
        fullscreen = BarPrefs.fullscreenReading(context)
        tabs.add(BrowserTab(context, this).also { wire(it) })
        val saved = BrowserLogic.decodeSession(sessionPrefs().getString(SESSION_KEY, null))
        if (saved.isNotEmpty()) pendingSession = saved
    }

    private fun sessionPrefs() = context.applicationContext.getSharedPreferences("orbitly_browser", Context.MODE_PRIVATE)

    /** Merkt die offenen Tab-Adressen. Solange eine alte Sitzung zur Auswahl steht, wird sie nicht überschrieben. */
    fun saveSession() {
        if (pendingSession != null) return
        val urls = tabs.map { it.currentUrl }
        sessionPrefs().edit().putString(SESSION_KEY, BrowserLogic.encodeSession(urls)).apply()
    }

    /** Öffnet die gemerkten Tabs (der erste ersetzt den leeren Start-Tab). */
    fun restoreSession() {
        val urls = pendingSession ?: return
        pendingSession = null
        urls.forEachIndexed { i, url -> if (i == 0 && tabs.size == 1) current.load(url) else newTab(url) }
    }

    fun dismissSession() {
        pendingSession = null
        saveSession()
    }

    /** Löscht die gewählten Browserdaten. Verlauf und Cookies nur, wenn ausdrücklich gewählt. */
    fun clearBrowserData(opts: ClearOptions) {
        if (opts.history) BrowserStore.clearHistory()
        if (opts.cookies) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        if (opts.cache) tabs.forEach { it.webView.clearCache(true) }
        if (opts.siteData) {
            WebStorage.getInstance().deleteAllData()
            val db = WebViewDatabase.getInstance(context)
            db.clearFormData()
            @Suppress("DEPRECATION")
            db.clearHttpAuthUsernamePassword()
        }
        clearDialogOpen = false
        Toast.makeText(context, "Browserdaten gelöscht", Toast.LENGTH_SHORT).show()
    }

    /** Bild im Hintergrund in den Cache laden (höchstens 25 MB) und dann auf dem Hauptthread weitermachen. */
    private fun fetchImage(url: String, then: (File) -> Unit) {
        if (!BrowserLogic.isFetchable(url)) {
            Toast.makeText(context, "Dieses Bild kann nicht geladen werden", Toast.LENGTH_SHORT).show()
            return
        }
        val ua = webView.settings.userAgentString
        val referer = currentUrl
        IO.execute {
            val file = runCatching {
                val dir = File(context.cacheDir, "browser_bilder").apply { mkdirs() }
                val out = File(dir, BrowserLogic.imageCacheName(url))
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", ua)
                if (referer.startsWith("http")) conn.setRequestProperty("Referer", referer)
                try {
                    if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                    conn.inputStream.use { input ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_IMAGE_BYTES) error("zu groß")
                                o.write(buf, 0, n)
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                out
            }.getOrNull()
            main.post {
                if (file == null) Toast.makeText(context, "Bild konnte nicht geladen werden", Toast.LENGTH_SHORT).show() else then(file)
            }
        }
    }

    /** Teilt die Bilddatei (nicht nur die Adresse). */
    fun shareImage(url: String) = fetchImage(url) { f ->
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).setType(BrowserLogic.imageMime(f.name))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Lädt das Bild in den Cache und öffnet es im eigenen Betrachter. */
    fun openImageInViewer(url: String) = fetchImage(url) { f ->
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        val view = Intent(context, ViewerActivity::class.java)
            .setDataAndType(uri, BrowserLogic.imageMime(f.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(view)
    }

    /** Teilt eine Adresse als Text (Link teilen). */
    fun shareLink(url: String) {
        if (url.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Lesezeichen als HTML-Datei erzeugen und zum Speichern/Senden teilen. */
    fun exportBookmarks() {
        val dir = File(context.cacheDir, "browser_export").apply { mkdirs() }
        val f = File(dir, "lesezeichen.html")
        f.writeText(BrowserStore.exportBookmarksHtml())
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).setType("text/html")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Importiert HTML-Lesezeichen aus dem Text der Zwischenablage. */
    fun importBookmarksFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = runCatching { cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
        val n = if (text.isNullOrBlank()) 0 else BrowserStore.importBookmarksHtml(text)
        val msg = if (n > 0) "$n Lesezeichen importiert" else "Keine neuen Lesezeichen gefunden. Kopiere zuerst den Inhalt einer exportierten Lesezeichen-Datei."
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    fun startIfNeeded() = current.startIfNeeded()

    fun load(input: String) = current.load(input)

    fun reloadOrStop() = current.reloadOrStop()

    fun goBack() = current.goBack()

    fun goForward() = current.goForward()

    fun updateSite(value: SiteSettings) = current.updateSite(value)

    fun resetSite() = current.resetSite()

    fun find(query: String) = current.find(query)

    /** Seitenzoom des aktuellen Tabs. */
    val zoom: Int get() = current.zoom
    fun zoomStep(up: Boolean) = current.zoomStep(up)
    fun resetZoom() = current.resetZoom()

    /** Desktop-Ansicht der aktuellen Seite umschalten (lädt neu). */
    fun toggleDesktop() = updateSite(BrowserLogic.toggleDesktop(site))

    /** Tab-Übersicht (Blatt 4) öffnen. */
    fun openTabOverview() { panelOpen = false; sheet = TAB_SHEET }

    fun findNext(forward: Boolean) = current.findNext(forward)

    fun newTab(url: String? = null) {
        if (tabs.size >= MAX_TABS) {
            tooManyTabs()
            return
        }
        val tab = BrowserTab(context, this)
        wire(tab)
        tabs.add(tab)
        index = tabs.lastIndex
        tab.load(url ?: BrowserSettings.startUrl())
    }

    private fun tooManyTabs() =
        Toast.makeText(context, "Es sind schon $MAX_TABS Tabs offen. Schließe zuerst einen Tab.", Toast.LENGTH_LONG).show()

    private fun noPage() = Toast.makeText(context, "Es ist keine Seite geöffnet.", Toast.LENGTH_SHORT).show()

    /** Neues Fenster, das eine Seite öffnen will (zum Beispiel Link mit target=_blank). */
    fun openPopup(message: Message) {
        if (tabs.size >= MAX_TABS) {
            tooManyTabs()
            return
        }
        val tab = BrowserTab(context, this, started = true)
        wire(tab)
        tabs.add(tab)
        index = tabs.lastIndex
        val transport = message.obj as WebView.WebViewTransport
        transport.webView = tab.webView
        message.sendToTarget()
    }

    fun select(i: Int) {
        if (i in tabs.indices) { if (i != index) hideCustomView(); index = i; barsVisible = true }
    }

    fun close(i: Int) {
        if (i !in tabs.indices) return
        if (tabs.size == 1) {
            resetLastTab()
            return
        }
        if (i == index) hideCustomView()
        val removed = tabs.removeAt(i)
        removed.destroy()
        index = when {
            i < index -> index - 1
            else -> index.coerceAtMost(tabs.lastIndex)
        }
    }

    /** Letzter Tab: Verlauf, Medien und alle Oberflächen-Zustände zurücksetzen, Startseite laden. */
    private fun resetLastTab() {
        hideCustomView()
        linkTarget = null
        sheet = 0
        panelOpen = false
        closeFind()
        barsVisible = true
        val tab = current
        tab.webView.stopLoading()
        tab.webView.clearHistory()
        tab.media.clear()
        tab.load(BrowserSettings.startUrl())
    }

    fun toggleBookmark() {
        val url = currentUrl
        if (url.isBlank()) return
        if (BrowserStore.isBookmarked(url)) {
            BrowserStore.removeBookmark(url)
            Toast.makeText(context, "Lesezeichen entfernt", Toast.LENGTH_SHORT).show()
        } else {
            BrowserStore.addBookmark(pageTitle.ifBlank { host }, url)
            Toast.makeText(context, "Lesezeichen gesetzt", Toast.LENGTH_SHORT).show()
        }
    }

    fun copyText(text: String) {
        if (text.isBlank()) { noPage(); return }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Adresse", text))
        Toast.makeText(context, "Kopiert", Toast.LENGTH_SHORT).show()
    }

    fun shareCurrent() {
        val url = currentUrl
        if (url.isBlank()) { noPage(); return }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Übersetzt die aktuelle Seite über Google Übersetzer. */
    fun translate() {
        val url = currentUrl
        if (!url.startsWith("http")) { noPage(); return }
        val target = BrowserSettings.translateLang.ifBlank { "de" }
        current.load(
            "https://translate.google.com/translate?sl=auto&tl=$target&u=" + URLEncoder.encode(url, "UTF-8"),
        )
    }

    fun downloadCurrent() = downloadUrl(currentUrl)

    fun downloadUrl(url: String) {
        if (url.isBlank()) { noPage(); return }
        Downloader.enqueue(context, url, webView.settings.userAgentString, null, null)
    }

    /** Spielt eine erkannte Medienadresse im eigenen Player ab (auch Streams wie m3u8). */
    fun playMedia(url: String) {
        val audio = AUDIO_REGEX.containsMatchIn(url)
        OpenWith.open(context, Uri.parse(url), if (audio) "audio/*" else "video/*", false)
    }

    fun pause() {
        saveSession()
        tabs.forEach { it.pause() }
    }

    fun resume() = tabs.forEach { it.resume() }

    fun destroy() {
        saveSession()
        hideCustomView()
        jsDialog?.let { it.onResult(false, null) }
        jsDialog = null
        permissionAsk?.let { it.onDecision(false) }
        permissionAsk = null
        tabs.forEach { it.destroy() }
        tabs.clear()
    }

    companion object {
        const val TAB_SHEET = 4
        private const val MAX_TABS = 10
        private const val SESSION_KEY = "session_tabs"
        private const val MAX_IMAGE_BYTES = 25L * 1024 * 1024
        private val IO = Executors.newSingleThreadExecutor()
        private val AUDIO_REGEX = Regex("""\.(mp3|m4a|aac|ogg|opus|flac|wav)(\?|#|$)""", RegexOption.IGNORE_CASE)
    }
}
