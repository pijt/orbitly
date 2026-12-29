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
import android.webkit.WebChromeClient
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

    /**
     * Herkunftsseite für einen Download. Wie bei Browsern üblich ohne Anker und Zugangsdaten und nicht von einer
     * verschlüsselten Seite an eine unverschlüsselte Adresse. null = nichts mitsenden.
     */
    fun refererFor(page: String?, target: String): String? {
        val p = page?.trim().orEmpty().substringBefore('#')
        if (!isFetchable(p) || p == target.substringBefore('#')) return null
        if (p.startsWith("https://") && target.startsWith("http://")) return null
        val scheme = p.substringBefore("://")
        val rest = p.substringAfter("://")
        val authority = rest.takeWhile { it != '/' && it != '?' }
        return scheme + "://" + authority.substringAfterLast('@') + rest.substring(authority.length)
    }

    /** Lässt sich ein geschlossener Tab zurückholen? Nie bei privaten Tabs, sonst nur mit echter Adresse. */
    fun canReopen(isPrivate: Boolean, url: String): Boolean = !isPrivate && isFetchable(url)

    /** Zweiter Absturz derselben Seite in kurzer Zeit? Dann nicht wieder von selbst laden (sonst Endlosschleife). */
    fun crashedAgain(last: Long?, now: Long): Boolean = last != null && now - last < 60_000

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

/** Ein Server verlangt Benutzername und Passwort. [answer] wirkt genau einmal; ohne Benutzer heißt es „Abbrechen“. */
class BrowserAuthAsk(
    val owner: BrowserTab,
    val server: String,
    val realm: String,
    val pageUrl: String,
    val insecure: Boolean,
    /** Die zuletzt eingegebenen Zugangsdaten hat der Server abgelehnt. */
    val rejected: Boolean,
    private val onAnswer: (user: String?, password: String?) -> Unit,
) {
    private var done = false

    fun answer(user: String?, password: String?) {
        if (done) return
        done = true
        onAnswer(user, password)
    }

    /** Dieselbe Anmeldung (etwa mehrere Bilder vom selben Server): eine Eingabe genügt. */
    fun sameLogin(o: BrowserAuthAsk): Boolean =
        owner === o.owner && server == o.server && realm == o.realm && pageUrl == o.pageUrl && insecure == o.insecure
}

/** Gerade geschlossener Tab, der sich noch zurückholen lässt. [wasLast]: Er wurde durch die Startseite ersetzt. */
data class BrowserClosedTab(val title: String, val url: String, val position: Int, val wasLast: Boolean)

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

/**
 * Verwaltet die Tabs und reicht die Aktionen an den aktuellen Tab weiter.
 * [tabs] enthält nur Tabs des laufenden Modus. Im Privat-Modus warten die normalen Tabs angehalten in [parked];
 * beim Beenden werden die privaten geschlossen, und die normalen kommen unverändert zurück.
 */
class BrowserController(private val context: Context) {

    val tabs = mutableStateListOf<BrowserTab>()

    /** Modus, zu dem [tabs] gehört. */
    var privateMode by mutableStateOf(PrivateMode.active)
        private set
    private val parked = ArrayList<BrowserTab>()
    private var parkedIndex = 0
    private var paused = false
    private var destroyed = false

    var index by mutableIntStateOf(0)
        private set

    /** Link oder Bild, auf das lange gedrückt wurde (für das Menü). */
    var linkTarget by mutableStateOf<LinkTarget?>(null)

    /** Offene Seitenanfragen (JS-Dialog, Berechtigung); null = keine. */
    var jsDialog by mutableStateOf<BrowserJsDialog?>(null)
        private set
    var permissionAsk by mutableStateOf<BrowserPermissionAsk?>(null)
        private set
    private var jsOwner: BrowserTab? = null
    private var permissionOwner: BrowserTab? = null

    /** Wartende Server-Anmeldungen; die Oberfläche zeigt die erste. */
    private val authAsks = mutableStateListOf<BrowserAuthAsk>()
    val authAsk: BrowserAuthAsk? get() = authAsks.firstOrNull()

    /** Gerade geschlossener Tab; verschwindet nach einigen Sekunden von selbst. */
    var closedTab by mutableStateOf<BrowserClosedTab?>(null)
        private set
    private val forgetClosed = Runnable { closedTab = null }

    /** Auswahl-Dialog „Browserdaten löschen“ offen. */
    var clearDialogOpen by mutableStateOf(false)

    private var storedSession by mutableStateOf<List<String>?>(null)

    /** Beim letzten Beenden offene (normale) Tabs; null = nichts anzubieten, so auch im Privat-Modus. */
    val pendingSession: List<String>? get() = if (privateMode) null else storedSession

    private val main = Handler(Looper.getMainLooper())

    /** Zeigt einen JS-Dialog. Ein zweiter, während einer offen ist, wird abgelehnt (Seite blockiert nicht). */
    fun showJsDialog(request: BrowserJsDialog, owner: BrowserTab? = null) {
        if (jsDialog != null) {
            request.onResult(false, null)
            return
        }
        jsOwner = owner
        jsDialog = request
    }

    fun answerJsDialog(ok: Boolean, text: String?) {
        val d = jsDialog ?: return
        jsDialog = null
        jsOwner = null
        d.onResult(ok, text)
    }

    fun askPermission(request: BrowserPermissionAsk, owner: BrowserTab? = null) {
        if (permissionAsk != null) {
            request.onDecision(false)
            return
        }
        permissionOwner = owner
        permissionAsk = request
    }

    fun answerPermission(allow: Boolean) {
        val p = permissionAsk ?: return
        permissionAsk = null
        permissionOwner = null
        p.onDecision(allow)
    }

    fun askAuth(request: BrowserAuthAsk) { authAsks.add(request) }

    /** Meldet mit den eingegebenen Daten an. Sie gehen nur an den Server und werden hier nicht behalten. */
    fun answerAuth(user: String, password: String) {
        val first = authAsk ?: return
        val same = authAsks.filter { it.sameLogin(first) }
        authAsks.removeAll(same)
        same.forEach { it.answer(user, password) }
    }

    /** Abbrechen gilt für alle wartenden Anmeldungen des Tabs, damit die Seite nicht reihenweise nachfragt. */
    fun cancelAuth() { authAsk?.let { cancelAuthOf(it.owner) } }

    private fun cancelAuthOf(tab: BrowserTab) {
        val own = authAsks.filter { it.owner === tab }
        authAsks.removeAll(own)
        own.forEach { it.answer(null, null) }
    }

    /** Beendet offene Rückfragen eines Tabs, der verschwindet. */
    private fun dropAsks(tab: BrowserTab) {
        if (jsOwner === tab) answerJsDialog(false, null)
        if (permissionOwner === tab) answerPermission(false)
        cancelAuthOf(tab)
    }

    /** Die Seitenanzeige von [tab] ist abgestürzt; der Tab ersetzt sie selbst. */
    fun onTabCrashed(tab: BrowserTab) {
        dropAsks(tab)
        if (tabs.getOrNull(index) !== tab) return
        hideCustomView(notifyWeb = false)
        linkTarget = null
        barsVisible = true
    }

    private val modeListener: (Boolean) -> Unit = { on ->
        if (Looper.myLooper() == Looper.getMainLooper()) switchMode(on) else main.post { switchMode(on) }
    }

    /** Wechselt den Tab-Satz: Jeder Tab bleibt in dem Modus, in dem er entstand. */
    private fun switchMode(on: Boolean) {
        if (destroyed || on == privateMode) return
        closeTransient()
        if (on) {
            parked.addAll(tabs)
            parkedIndex = index
            parked.forEach { it.pause() }
            privateMode = true
            tabs.clear()
            tabs.add(createTab())
            index = 0
        } else {
            val closing = tabs.toList()
            privateMode = false
            tabs.clear()
            if (parked.isEmpty()) tabs.add(createTab()) else tabs.addAll(parked)
            index = parkedIndex.coerceIn(0, tabs.lastIndex)
            parked.clear()
            parkedIndex = 0
            if (!paused) tabs.forEach { it.resume() }
            closing.forEach { it.destroy() }
        }
        BrowserStore.modeChanged()
    }

    /** Alles, was über der Seite liegt und vom bisherigen Tab-Satz stammt. */
    private fun closeTransient() {
        hideCustomView()
        answerJsDialog(false, null)
        answerPermission(false)
        while (authAsk != null) cancelAuth()
        clearDialogOpen = false
        linkTarget = null
        sheet = 0
        panelOpen = false
        closeFind()
        barsVisible = true
        forgetClosedTab()
    }

    private fun createTab(started: Boolean = false): BrowserTab =
        BrowserTab(context, this, isPrivate = privateMode, started = started).also { wire(it) }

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
                authAsk != null -> { cancelAuth(); return true }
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

    /** Eine Seite schließt ihren Tab selbst (window.close()); dafür gibt es kein „Rückgängig“. */
    fun closeTab(tab: BrowserTab) {
        val i = tabs.indexOf(tab)
        if (i >= 0) close(i, canUndo = false)
    }

    fun onScroll(scrollY: Int, oldScrollY: Int) {
        barsVisible = BarLogic.nextVisible(barsVisible, scrollY, oldScrollY)
    }

    fun showBars() { barsVisible = true }

    private fun wire(tab: BrowserTab) {
        // Geparkte Tabs (anderer Modus) dürfen nichts einblenden: ihre Anfragen gelten als abgelehnt.
        tab.onShowCustom = { v, cb -> if (tab in tabs) onShowCustomView(v, cb) else cb.onCustomViewHidden() }
        tab.onHideCustom = { if (tab in tabs) onHideCustomView() }
        tab.onClose = { closeTab(tab) }
        // Seitenanfragen von Paket N. onFileChooser bleibt ungesetzt: der Tab startet dann selbst die FileChooserActivity.
        tab.onJsDialog = dialog@{ req ->
            if (tab !in tabs) {
                req.finish(false)
                return@dialog
            }
            val type = when (req.kind) {
                JsDialogRequest.Kind.ALERT -> BrowserJsDialog.ALERT
                JsDialogRequest.Kind.CONFIRM -> BrowserJsDialog.CONFIRM
                JsDialogRequest.Kind.PROMPT -> BrowserJsDialog.PROMPT
            }
            showJsDialog(BrowserJsDialog(type, req.url, req.message, req.defaultValue) { ok, text -> req.finish(ok, text) }, tab)
        }
        tab.onPermission = { req ->
            if (tab in tabs) askPermission(BrowserPermissionAsk(req.origin, req.labels) { allow -> req.answer(allow) }, tab)
            else req.answer(false)
        }
        tab.onAuth = { req -> if (tab in tabs) askAuth(req) else req.answer(null, null) }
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
        tabs.add(createTab())
        val saved = BrowserLogic.decodeSession(sessionPrefs().getString(SESSION_KEY, null))
        if (saved.isNotEmpty()) storedSession = saved
        PrivateMode.addListener(modeListener)
    }

    private fun sessionPrefs() = context.applicationContext.getSharedPreferences("orbitly_browser", Context.MODE_PRIVATE)

    /** Merkt die Adressen der normalen Tabs, nie die der privaten. Solange eine alte Sitzung zur Auswahl steht, wird sie nicht überschrieben. */
    fun saveSession() {
        if (storedSession != null) return
        val urls = (if (privateMode) parked else tabs).filter { !it.isPrivate }.map { it.currentUrl }
        sessionPrefs().edit().putString(SESSION_KEY, BrowserLogic.encodeSession(urls)).apply()
    }

    /** Öffnet die gemerkten Tabs (der erste ersetzt den leeren Start-Tab). */
    fun restoreSession() {
        val urls = pendingSession ?: return
        storedSession = null
        urls.forEachIndexed { i, url -> if (i == 0 && tabs.size == 1) current.load(url) else newTab(url) }
    }

    fun dismissSession() {
        storedSession = null
        saveSession()
    }

    /** Löscht die gewählten Browserdaten. Verlauf und Cookies nur, wenn ausdrücklich gewählt. */
    fun clearBrowserData(opts: ClearOptions) {
        if (opts.history) BrowserStore.clearHistory()
        // Cookies und Seitendaten nur im Modus der offenen Tabs löschen; der andere Modus bleibt unberührt.
        if (opts.cookies) current.clearCookies()
        if (opts.cache) tabs.forEach { it.webView.clearCache(true) }
        if (opts.siteData) {
            current.clearSiteStorage()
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
        val tab = createTab()
        tabs.add(tab)
        index = tabs.lastIndex
        tab.load(url ?: BrowserSettings.startUrl())
    }

    private fun tooManyTabs() =
        Toast.makeText(context, "Es sind schon $MAX_TABS Tabs offen. Schließe zuerst einen Tab.", Toast.LENGTH_LONG).show()

    private fun noPage() = Toast.makeText(context, "Es ist keine Seite geöffnet.", Toast.LENGTH_SHORT).show()

    /** Neues Fenster, das eine Seite öffnen will (zum Beispiel Link mit target=_blank). */
    fun openPopup(message: Message, opener: BrowserTab) {
        if (opener !in tabs) return
        if (tabs.size >= MAX_TABS) {
            tooManyTabs()
            return
        }
        val tab = createTab(started = true)
        tabs.add(tab)
        index = tabs.lastIndex
        val transport = message.obj as WebView.WebViewTransport
        transport.webView = tab.webView
        message.sendToTarget()
    }

    fun select(i: Int) {
        if (i in tabs.indices) { if (i != index) hideCustomView(); index = i; barsVisible = true }
    }

    fun close(i: Int, canUndo: Boolean = true) {
        if (i !in tabs.indices) return
        dropAsks(tabs[i])
        if (canUndo) rememberClosed(tabs[i], i)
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

    private fun rememberClosed(tab: BrowserTab, position: Int) {
        forgetClosedTab()
        val url = tab.currentUrl
        val wasLast = tabs.size == 1
        if (!BrowserLogic.canReopen(tab.isPrivate, url)) return
        if (wasLast && BrowserTexts.sameAddress(url, BrowserSettings.startUrl())) return
        closedTab = BrowserClosedTab(tab.title, url, position, wasLast)
        main.postDelayed(forgetClosed, UNDO_MS)
    }

    private fun forgetClosedTab() {
        main.removeCallbacks(forgetClosed)
        closedTab = null
    }

    /** Holt den zuletzt geschlossenen Tab an seine alte Stelle zurück; die Seite wird neu geladen. */
    fun undoClose() {
        val c = closedTab ?: return
        if (c.wasLast && tabs.size == 1) {
            forgetClosedTab()
            current.load(c.url)
            return
        }
        if (tabs.size >= MAX_TABS) {
            tooManyTabs()
            return
        }
        forgetClosedTab()
        hideCustomView()
        val tab = createTab()
        val at = c.position.coerceIn(0, tabs.size)
        tabs.add(at, tab)
        index = at
        barsVisible = true
        tab.load(c.url)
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
        Downloader.enqueue(
            context, url, webView.settings.userAgentString, null, null,
            referer = BrowserLogic.refererFor(currentUrl, url), isPrivate = current.isPrivate,
        )
    }

    /** Spielt eine erkannte Medienadresse im eigenen Player ab (auch Streams wie m3u8). */
    fun playMedia(url: String) {
        val audio = AUDIO_REGEX.containsMatchIn(url)
        OpenWith.open(context, Uri.parse(url), if (audio) "audio/*" else "video/*", false)
    }

    fun pause() {
        paused = true
        saveSession()
        tabs.forEach { it.pause() }
    }

    fun resume() {
        paused = false
        tabs.forEach { it.resume() }
    }

    fun destroy() {
        saveSession()
        destroyed = true
        PrivateMode.removeListener(modeListener)
        forgetClosedTab()
        hideCustomView()
        while (authAsk != null) cancelAuth()
        jsDialog?.let { it.onResult(false, null) }
        jsDialog = null
        permissionAsk?.let { it.onDecision(false) }
        permissionAsk = null
        (tabs + parked).forEach { it.destroy() }
        tabs.clear()
        parked.clear()
    }

    companion object {
        const val TAB_SHEET = 4
        private const val MAX_TABS = 10
        private const val UNDO_MS = 8_000L
        private const val SESSION_KEY = "session_tabs"
        private const val MAX_IMAGE_BYTES = 25L * 1024 * 1024
        private val IO = Executors.newSingleThreadExecutor()
        private val AUDIO_REGEX = Regex("""\.(mp3|m4a|aac|ogg|opus|flac|wav)(\?|#|$)""", RegexOption.IGNORE_CASE)
    }
}
