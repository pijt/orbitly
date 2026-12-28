package app.orbitly

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.net.http.SslError
import android.widget.Toast
import android.util.Base64
import androidx.core.content.ContextCompat
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class LinkTarget(val url: String, val isImage: Boolean)

/** JS-Dialog der Seite (alert/confirm/prompt). O zeigt ihn an und ruft genau einmal [finish]. */
class JsDialogRequest(
    val kind: Kind,
    val url: String,
    val message: String,
    val defaultValue: String,
    private val onFinish: (ok: Boolean, text: String?) -> Unit,
) {
    enum class Kind { ALERT, CONFIRM, PROMPT }

    private var done = false

    /** [ok] = Bestätigt; [text] nur bei PROMPT. Mehrfachaufruf wird ignoriert. */
    fun finish(ok: Boolean, text: String? = null) {
        if (done) return
        done = true
        onFinish(ok, text)
    }
}

/** Rechteanfrage der Seite (Kamera, Mikrofon, Standort). O fragt nach und ruft genau einmal [answer]. */
class WebPermissionRequest(
    val origin: String,
    /** Klartext, z. B. "Kamera", "Mikrofon", "Standort". */
    val labels: List<String>,
    private val onAnswer: (allow: Boolean) -> Unit,
) {
    private var done = false

    fun answer(allow: Boolean) {
        if (done) return
        done = true
        onAnswer(allow)
    }
}

/** Ein Tab: eine WebView mit eigenem Zustand. */
class BrowserTab(
    private val context: Context,
    private val controller: BrowserController,
    private var started: Boolean = false,
) {
    val webView: WebView = WebView(context).also { PrivateBrowser.apply(it, context) }

    var currentUrl by mutableStateOf("")
        private set
    var pageTitle by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(100)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canGoForward by mutableStateOf(false)
        private set
    var host by mutableStateOf("")
        private set
    var site by mutableStateOf(SiteSettings(true, true, false))
        private set
    var blockedCount by mutableIntStateOf(0)
        private set
    var findActive by mutableIntStateOf(0)
        private set
    var findTotal by mutableIntStateOf(0)
        private set

    /** Medienadressen (Video, Audio, Streams), die die Seite geladen hat. */
    val media = mutableStateListOf<String>()

    /** Vollbild-Video: B setzt diese Hooks im Controller. */
    var onShowCustom: ((View, WebChromeClient.CustomViewCallback) -> Unit)? = null
    var onHideCustom: (() -> Unit)? = null

    /**
     * Dateiauswahl der Seite (`<input type=file>`). O darf den Hook setzen und die Anfrage selbst
     * bedienen (Rückgabe true, Ergebnis über [callback]; null = abgebrochen). Ohne Hook oder bei
     * Rückgabe false startet der Tab die transparente [FileChooserActivity].
     */
    var onFileChooser: ((acceptTypes: Array<String>, multiple: Boolean, callback: (Array<Uri>?) -> Unit) -> Boolean)? = null

    /** JS-Dialoge: O zeigt an. Ohne Hook: alert wird bestätigt, confirm/prompt abgelehnt. */
    var onJsDialog: ((JsDialogRequest) -> Unit)? = null

    /** Rechteanfragen: O fragt den Nutzer. Ohne Hook: abgelehnt. */
    var onPermission: ((WebPermissionRequest) -> Unit)? = null

    /** Seite wird über https geladen (für Schloss/Hinweis in O). */
    val isSecure: Boolean get() = isSecureUrl(currentUrl)

    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** `window.close()` der Seite (Popup-Tabs): B schließt den Tab. */
    var onClose: (() -> Unit)? = null

    init {
        webView.setOnScrollChangeListener { _, _, y, _, oldY -> controller.onScroll(y, oldY) }
    }

    val title: String get() = pageTitle.ifBlank { host.ifBlank { "Neuer Tab" } }

    @Volatile
    private var adblockOn = true
    private var defaultUa = ""
    private val main = Handler(Looper.getMainLooper())

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return false
            val scheme = uri.scheme ?: return false
            if (scheme == "http" || scheme == "https") {
                if (request.isForMainFrame) {
                    failedUrl = null
                    mainRequest = uri.toString()
                }
                val uaBefore = view?.settings?.userAgentString
                applyFor(uri.host)
                // Host-Wechsel (z. B. Weiterleitung) ändert die Desktop-Ansicht: Anfrage mit dem
                // passenden User-Agent neu starten. Ohne Änderung kein erneutes Laden (keine Schleife).
                if (view != null && request.isForMainFrame && request.method == "GET" &&
                    uaBefore != view.settings.userAgentString
                ) {
                    view.loadUrl(uri.toString())
                    return true
                }
                return false
            }
            if (scheme == "about" || scheme == "blob" || scheme == "data") return false
            // Fremde Schemes (mailto:, tel:, market: ...) nur nach echter Nutzergeste; sonst ignorieren.
            if (scheme != "intent" && request.hasGesture()) {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { toast("Für diesen Link ist keine passende App installiert.") }
            } else if (request.hasGesture()) {
                toast("Dieser Link führt in eine andere App und kann hier nicht geöffnet werden.")
            }
            return true
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            if (request == null) return null
            if (request.isForMainFrame) {
                mainRequest = request.url.toString()
                return null
            }
            val url = request.url
            val h = url.host ?: return null
            if (adblockOn && AdBlocker.isBlocked(h)) {
                main.post { blockedCount++ }
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            val text = url.toString()
            if (MEDIA_REGEX.containsMatchIn(text)) {
                main.post { if (text !in media && media.size < 50) media.add(text) }
            } else if (looksLikeMediaRequest(request.requestHeaders) && request.method == "GET" &&
                (url.scheme == "http" || url.scheme == "https")
            ) {
                probeContentType(text, request.requestHeaders)
            }
            return null
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            blockedCount = 0
            media.clear()
            currentUrl = url ?: ""
            applyFor(url?.let { Uri.parse(it).host })
            syncNav()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            progress = 100
            syncNav()
            if (site.dark && site.javascript) view?.evaluateJavascript(DARK_JS, null)
            if (url != null && url.startsWith("http") && failedUrl == null) BrowserStore.addHistory(view?.title ?: "", url)
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (view == null || request == null || !request.isForMainFrame) return
            showError(request.url.toString(), BrowserTexts.errorPage(error?.errorCode ?: 0, error?.description?.toString()))
        }

        /** Ungültiges Zertifikat: immer abbrechen, nie fortsetzen. Für die Hauptseite folgt eine Erklärung statt einer leeren Seite. */
        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            handler?.cancel()
            val url = error?.url ?: return
            if (BrowserTexts.sameAddress(url, mainRequest)) {
                main.post { showError(url, BrowserTexts.certificatePage(error.primaryError)) }
            }
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            currentUrl = url ?: currentUrl
            syncNav()
        }
    }

    /** Zuletzt angeforderte Hauptseite (auch vom Netz-Thread gesetzt), um Zertifikatsfehler zuzuordnen. */
    @Volatile
    private var mainRequest: String? = null

    /** Adresse hinter der gerade gezeigten Fehlerseite; null = normale Seite. */
    private var failedUrl: String? = null

    private fun showError(url: String, page: BrowserTexts.ErrorPage) {
        failedUrl = url
        webView.loadDataWithBaseURL(url, errorPageHtml(url, page.hint, page.title), "text/html", "utf-8", url)
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    private fun permissionMissing(labels: List<String>) =
        toast("Android erlaubt Orbitly keinen Zugriff auf: ${labels.joinToString(", ")}. Ändern kannst du das in den Android-Einstellungen unter Apps › Orbitly.")

    /** Neu laden; auf einer Fehlerseite die eigentliche Adresse, nicht die Fehlerseite selbst. */
    private fun reloadPage() {
        val failed = failedUrl
        if (failed != null) load(failed) else webView.reload()
    }

    private val probed = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Fragt den Content-Type einer wahrscheinlichen Medienanfrage (Range-/Accept-Kopf) getrennt
     * im Hintergrund ab (Range 0-0). Die eigentliche Anfrage wird nie blockiert oder verändert.
     */
    private fun probeContentType(url: String, headers: Map<String, String>?) {
        if (probed.size > 200 || !probed.add(url)) return
        PROBE_POOL.execute {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.setRequestProperty("Range", "bytes=0-0")
                headers?.get("User-Agent")?.let { conn.setRequestProperty("User-Agent", it) }
                headers?.get("Referer")?.let { conn.setRequestProperty("Referer", it) }
                CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
                val type = conn.contentType
                conn.disconnect()
                if (isMediaContentType(type)) {
                    main.post { if (url !in media && media.size < 50) media.add(url) }
                }
            } catch (_: Exception) {
            }
        }
    }

    private val chrome = object : WebChromeClient() {
        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            val cb = onShowCustom
            if (view == null || callback == null || cb == null) {
                callback?.onCustomViewHidden()
                return
            }
            cb(view, callback)
        }

        override fun onHideCustomView() {
            onHideCustom?.invoke()
        }

        override fun onCloseWindow(window: WebView?) {
            onClose?.invoke()
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            progress = newProgress
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            pageTitle = title ?: ""
        }

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            params: FileChooserParams?,
        ): Boolean {
            if (filePathCallback == null) return false
            // Eine ältere, noch offene Anfrage muss beendet werden, sonst hängt die Seite.
            fileCallback?.onReceiveValue(null)
            fileCallback = filePathCallback
            val deliver: (Array<Uri>?) -> Unit = { uris ->
                if (fileCallback === filePathCallback) fileCallback = null
                filePathCallback.onReceiveValue(uris)
            }
            val accept = params?.acceptTypes ?: emptyArray()
            val multiple = params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
            if (onFileChooser?.invoke(accept, multiple, deliver) == true) return true
            return try {
                FileChooserActivity.start(context, params, deliver)
                true
            } catch (_: Exception) {
                deliver(null)
                true
            }
        }

        private fun jsDialog(kind: JsDialogRequest.Kind, url: String?, message: String?, def: String?, result: android.webkit.JsResult?, prompt: android.webkit.JsPromptResult?): Boolean {
            val hook = onJsDialog
            if (hook == null) {
                if (kind == JsDialogRequest.Kind.ALERT) result?.confirm() else {
                    result?.cancel()
                    prompt?.cancel()
                }
                return true
            }
            hook(
                JsDialogRequest(kind, url ?: "", message ?: "", def ?: "") { ok, text ->
                    when (kind) {
                        JsDialogRequest.Kind.ALERT -> result?.confirm()
                        JsDialogRequest.Kind.CONFIRM -> if (ok) result?.confirm() else result?.cancel()
                        JsDialogRequest.Kind.PROMPT -> if (ok) prompt?.confirm(text ?: "") else prompt?.cancel()
                    }
                },
            )
            return true
        }

        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
            jsDialog(JsDialogRequest.Kind.ALERT, url, message, null, result, null)

        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
            jsDialog(JsDialogRequest.Kind.CONFIRM, url, message, null, result, null)

        override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult?): Boolean =
            jsDialog(JsDialogRequest.Kind.PROMPT, url, message, defaultValue, null, result)

        override fun onPermissionRequest(request: PermissionRequest?) {
            if (request == null) return
            val hook = onPermission
            val wanted = request.resources.filter { it in WEB_TO_ANDROID }
            if (hook == null || wanted.isEmpty()) {
                request.deny()
                return
            }
            hook(
                WebPermissionRequest(request.origin.toString(), wanted.map { WEB_LABEL.getValue(it) }) { allow ->
                    if (!allow) {
                        request.deny()
                        return@WebPermissionRequest
                    }
                    // Fehlende Android-Rechte (Kamera/Mikrofon) jetzt anfragen, dann erst freigeben.
                    val perms = BrowserPermLogic.androidFor(
                        wanted, PermissionRequest.RESOURCE_VIDEO_CAPTURE, PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                    )
                    BrowserPermissionActivity.request(context, perms) { res ->
                        main.post {
                            val granted = wanted.filter { r ->
                                WEB_TO_ANDROID.getValue(r).all { res[it] == true }
                            }
                            if (granted.size < wanted.size) permissionMissing((wanted - granted.toSet()).map { WEB_LABEL.getValue(it) })
                            if (granted.isEmpty()) request.deny() else request.grant(granted.toTypedArray())
                        }
                    }
                },
            )
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
            if (origin == null || callback == null) return
            val hook = onPermission
            if (hook == null) {
                callback.invoke(origin, false, false)
                return
            }
            hook(
                WebPermissionRequest(origin, listOf("Standort")) { allow ->
                    if (!allow) {
                        callback.invoke(origin, false, false)
                        return@WebPermissionRequest
                    }
                    BrowserPermissionActivity.request(
                        context,
                        listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION),
                    ) { res ->
                        main.post {
                            val ok = BrowserPermLogic.locationGranted(res)
                            if (!ok) permissionMissing(listOf("Standort"))
                            callback.invoke(origin, ok, false)
                        }
                    }
                },
            )
        }

        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
            if (resultMsg == null) return false
            controller.openPopup(resultMsg)
            return true
        }
    }

    init {
        val s = webView.settings
        defaultUa = s.userAgentString
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.allowFileAccess = false
        s.setSupportMultipleWindows(true)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.textZoom = BrowserSettings.textZoom
        webView.webViewClient = client
        webView.webChromeClient = chrome
        webView.addJavascriptInterface(BlobBridge(), "AbdBlob")
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                webView.evaluateJavascript(blobFetchJs(url, name, mimeType ?: ""), null)
                return@setDownloadListener
            }
            Downloader.enqueue(context, url, userAgent, contentDisposition, mimeType, webView.url)
        }
        webView.setFindListener { active, total, _ ->
            findActive = active
            findTotal = total
        }
        webView.setOnLongClickListener {
            val result = webView.hitTestResult
            val extra = result.extra
            when (result.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE,
                WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE,
                -> if (extra != null) {
                    controller.linkTarget = LinkTarget(extra, false)
                    true
                } else {
                    false
                }
                WebView.HitTestResult.IMAGE_TYPE -> if (extra != null) {
                    controller.linkTarget = LinkTarget(extra, true)
                    true
                } else {
                    false
                }
                else -> false
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
    }

    /** JS-Brücke für blob:/data:-Downloads; die Seite kann sie ebenfalls aufrufen, daher Größenlimit. */
    private inner class BlobBridge {
        @JavascriptInterface
        fun save(base64: String?, name: String?, mime: String?) {
            if (base64 == null || base64.length > MAX_BLOB_BASE64) {
                main.post { toast("Die Datei ist leer oder zu groß und wurde nicht gespeichert.") }
                return
            }
            val bytes = try {
                Base64.decode(base64, Base64.DEFAULT)
            } catch (_: IllegalArgumentException) {
                main.post { toast("Die Datei konnte nicht gelesen werden und wurde nicht gespeichert.") }
                return
            }
            val fileName = (name ?: "").ifBlank { "download" }
            // Läuft schon auf dem JS-Brücken-Thread (nicht Hauptthread): Schreiben darf hier blockieren; Name bereinigt saveBytes.
            Downloader.saveBytes(context, bytes, fileName, mime)
        }
    }

    private fun syncNav() {
        canGoBack = webView.canGoBack()
        canGoForward = webView.canGoForward()
    }

    private fun applyFor(rawHost: String?) {
        val key = (rawHost ?: "").lowercase().removePrefix("www.")
        host = key
        val st = BrowserSettings.siteFor(key)
        site = st
        adblockOn = st.adblock
        val s = webView.settings
        s.javaScriptEnabled = st.javascript
        s.userAgentString = if (st.desktop) DESKTOP_UA else defaultUa
        s.textZoom = zoom
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, BrowserSettings.thirdPartyCookies)
    }

    fun startIfNeeded() {
        if (started) return
        started = true
        load(BrowserSettings.startUrl())
    }

    fun load(input: String) {
        started = true
        failedUrl = null
        val url = BrowserSettings.resolveInput(input)
        applyFor(Uri.parse(url).host)
        webView.loadUrl(url)
    }

    fun reloadOrStop() {
        if (progress < 100) webView.stopLoading() else reloadPage()
    }

    fun goBack() {
        if (webView.canGoBack()) { failedUrl = null; webView.goBack() }
    }

    fun goForward() {
        if (webView.canGoForward()) { failedUrl = null; webView.goForward() }
    }

    fun updateSite(value: SiteSettings) {
        if (host.isBlank()) return
        BrowserSettings.setSite(host, value)
        applyFor(host)
        reloadPage()
    }

    fun resetSite() {
        if (host.isBlank()) return
        BrowserSettings.resetSite(host)
        applyFor(host)
        reloadPage()
    }

    fun find(query: String) {
        if (query.isEmpty()) {
            webView.clearMatches()
            findActive = 0
            findTotal = 0
        } else {
            webView.findAllAsync(query)
        }
    }

    fun findNext(forward: Boolean) = webView.findNext(forward)

    /** Seitenzoom nur für diesen Tab (null = Vorgabe aus den Browser-Einstellungen). Wird nicht gespeichert. */
    var zoomOverride by mutableStateOf<Int?>(null)
        private set

    val zoom: Int get() = zoomOverride ?: BrowserSettings.textZoom

    fun setZoom(percent: Int) {
        val z = BrowserLogic.clampZoom(percent)
        zoomOverride = z
        webView.settings.textZoom = z
    }

    fun zoomStep(up: Boolean) = setZoom(BrowserLogic.nextZoom(zoom, up))

    fun resetZoom() {
        zoomOverride = null
        webView.settings.textZoom = BrowserSettings.textZoom
    }

    fun pause() = webView.onPause()

    fun resume() = webView.onResume()

    fun destroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        webView.removeJavascriptInterface("AbdBlob")
        webView.stopLoading()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    companion object {
        private const val MAX_BLOB_BASE64 = 100 * 1024 * 1024

        private val WEB_TO_ANDROID = mapOf(
            PermissionRequest.RESOURCE_VIDEO_CAPTURE to listOf(android.Manifest.permission.CAMERA),
            PermissionRequest.RESOURCE_AUDIO_CAPTURE to listOf(android.Manifest.permission.RECORD_AUDIO),
        )
        private val WEB_LABEL = mapOf(
            PermissionRequest.RESOURCE_VIDEO_CAPTURE to "Kamera",
            PermissionRequest.RESOURCE_AUDIO_CAPTURE to "Mikrofon",
        )

        internal fun isSecureUrl(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

        internal fun htmlEscape(s: String): String = buildString {
            for (c in s) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }

        /** JS-String-Literal in doppelten Anführungszeichen (auch gegen </script> und Zeilenenden). */
        internal fun jsString(s: String): String = buildString {
            append('"')
            for (c in s) when {
                c == '\\' -> append("\\\\")
                c == '"' -> append("\\\"")
                c == '<' -> append("\\u003c")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\u2028' -> append("\\u2028")
                c == '\u2029' -> append("\\u2029")
                else -> append(c)
            }
            append('"')
        }

        /** JS, das eine blob:/data:-Adresse holt und Base64 an `AbdBlob.save` übergibt. */
        internal fun blobFetchJs(url: String, name: String, mime: String): String =
            "(function(){var n=${jsString(name)},m=${jsString(mime)};" +
                "fetch(${jsString(url)}).then(function(r){return r.blob()}).then(function(b){" +
                "var f=new FileReader();f.onloadend=function(){var s=String(f.result);" +
                "AbdBlob.save(s.substring(s.indexOf(',')+1),n,b.type||m)};f.readAsDataURL(b)})" +
                ".catch(function(){});})();"

        /** Eigene Fehlerseite mit „Erneut versuchen“ (Link auf die fehlgeschlagene Adresse). */
        internal fun errorPageHtml(url: String, description: String, title: String = "Seite nicht erreichbar"): String {
            val u = htmlEscape(url)
            val t = htmlEscape(title)
            return "<!DOCTYPE html><html lang=\"de\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<meta name=\"color-scheme\" content=\"light dark\"><title>$t</title></head>" +
                "<body style=\"font-family:sans-serif;margin:24px;line-height:1.5\">" +
                "<h2>$t</h2><p>${htmlEscape(description)}</p>" +
                "<p style=\"word-break:break-all;opacity:.75\">$u</p>" +
                "<p><a href=\"$u\" style=\"display:inline-block;padding:14px 20px;border:1px solid #888;" +
                "border-radius:8px;text-decoration:none\">Erneut versuchen</a></p></body></html>"
        }

        private val PROBE_POOL = Executors.newFixedThreadPool(2)

        /** Medien-Elemente fragen meist mit Range-Kopf oder Accept video/audio an. */
        internal fun looksLikeMediaRequest(headers: Map<String, String>?): Boolean {
            if (headers == null) return false
            val accept = headers.entries.firstOrNull { it.key.equals("Accept", true) }?.value?.lowercase() ?: ""
            val hasRange = headers.keys.any { it.equals("Range", true) }
            return hasRange || accept.startsWith("video/") || accept.startsWith("audio/")
        }

        /** Content-Type einer Antwort ist Video/Audio oder ein bekannter Stream-Typ. */
        internal fun isMediaContentType(type: String?): Boolean {
            val t = type?.substringBefore(';')?.trim()?.lowercase() ?: return false
            return t.startsWith("video/") || t.startsWith("audio/") ||
                t == "application/vnd.apple.mpegurl" || t == "application/x-mpegurl" ||
                t == "application/dash+xml" || t == "application/ogg"
        }

        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Safari/537.36"

        private val MEDIA_REGEX = Regex(
            """\.(mp4|m3u8|mpd|webm|mkv|mp3|m4a|aac|ogg|opus|flac|wav|mov)(\?|#|$)""",
            RegexOption.IGNORE_CASE,
        )

        /** Dunkle Ansicht: Seite invertieren, Bilder und Videos wieder zurück. */
        private const val DARK_JS = """(function(){if(document.getElementById('orb-dark'))return;var s=document.createElement('style');s.id='orb-dark';s.textContent='html{filter:invert(1) hue-rotate(180deg)!important;background:#fff}img,video,picture,canvas,iframe{filter:invert(1) hue-rotate(180deg)!important}';(document.head||document.documentElement).appendChild(s);})();"""
    }
}
