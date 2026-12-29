package app.orbitly

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.URLEncoder

enum class SearchEngine(val label: String, val template: String, val home: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s", "https://duckduckgo.com"),
    GOOGLE("Google", "https://www.google.com/search?q=%s", "https://www.google.com"),
    BING("Bing", "https://www.bing.com/search?q=%s", "https://www.bing.com"),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=%s", "https://www.startpage.com"),
}

/** Einstellungen, die pro Webseite (Host) abweichen können. */
data class SiteSettings(val adblock: Boolean, val javascript: Boolean, val desktop: Boolean, val dark: Boolean = false)

object BrowserSettings {
    private const val PREFS = "orbitly_browser"
    private var prefs: SharedPreferences? = null

    var engine by mutableStateOf(SearchEngine.DUCKDUCKGO)
        private set
    var homepage by mutableStateOf("")
        private set
    var adblockDefault by mutableStateOf(true)
        private set
    var thirdPartyCookies by mutableStateOf(false)
        private set
    var desktopDefault by mutableStateOf(false)
        private set
    var textZoom by mutableIntStateOf(100)
        private set
    var translateLang by mutableStateOf("de")
        private set

    /** Eigene Suchmaschine, zum Beispiel https://suche.example/?q=%s. Leer = eingebaute Suchmaschine. */
    var customSearch by mutableStateOf("")
        private set

    // Leisten & Platz (Paket 1 liest diese Werte); Schlüssel = Feldname
    var compact by mutableStateOf(true)
        private set
    var autohideBars by mutableStateOf(true)
        private set
    var fullscreenReading by mutableStateOf(false)
        private set
    var tabsAlways by mutableStateOf(false)
        private set

    /** Download-Ordner (absoluter Pfad); leer = Standard (Downloads/Orbitly). */
    var downloadDir by mutableStateOf("")
        private set
    /** Vor jedem Download Dateiname und Ordner abfragen. */
    var askBeforeDownload by mutableStateOf(false)
        private set
    /** Zuletzt im Download-Dialog gewählter Ordner (leer = keiner). */
    var lastDownloadDir by mutableStateOf("")
        private set

    fun browserCompact(): Boolean = compact
    fun browserAutohideBars(): Boolean = autohideBars
    fun browserFullscreenReading(): Boolean = fullscreenReading
    fun browserTabsAlways(): Boolean = tabsAlways

    fun load(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        engine = runCatching { SearchEngine.valueOf(p.getString("engine", "") ?: "") }
            .getOrDefault(SearchEngine.DUCKDUCKGO)
        homepage = p.getString("homepage", "") ?: ""
        adblockDefault = p.getBoolean("adblock", true)
        thirdPartyCookies = p.getBoolean("third_party_cookies", false)
        desktopDefault = p.getBoolean("desktop", false)
        textZoom = p.getInt("text_zoom", 100)
        translateLang = p.getString("translate_lang", "de") ?: "de"
        customSearch = p.getString("custom_search", "") ?: ""
        compact = p.getBoolean("browser_compact", true)
        autohideBars = p.getBoolean("browser_autohide_bars", true)
        fullscreenReading = p.getBoolean("browser_fullscreen_reading", false)
        tabsAlways = p.getBoolean("browser_tabs_always", false)
        downloadDir = p.getString("download_dir", "") ?: ""
        askBeforeDownload = p.getBoolean("download_ask", false)
        lastDownloadDir = p.getString("download_last_dir", "") ?: ""
    }

    /** Speichert den Download-Ordner; leer = Standard. Ungültige Pfade (nicht absolut) werden nicht übernommen. */
    fun updateDownloadDir(value: String): Boolean {
        val v = value.trim()
        val clean = if (v.isEmpty()) "" else DownloadTargetLogic.cleanDir(v) ?: return false
        downloadDir = clean
        prefs?.edit()?.putString("download_dir", clean)?.apply()
        return true
    }

    fun updateAskBeforeDownload(value: Boolean) {
        askBeforeDownload = value
        prefs?.edit()?.putBoolean("download_ask", value)?.apply()
    }

    fun updateLastDownloadDir(value: String) {
        val clean = DownloadTargetLogic.cleanDir(value) ?: return
        // Im Privat-Modus gewählte Ordner nicht für später merken.
        if (PrivateMode.active) return
        lastDownloadDir = clean
        prefs?.edit()?.putString("download_last_dir", clean)?.apply()
    }

    fun updateCompact(value: Boolean) {
        compact = value
        prefs?.edit()?.putBoolean("browser_compact", value)?.apply()
    }

    fun updateAutohideBars(value: Boolean) {
        autohideBars = value
        prefs?.edit()?.putBoolean("browser_autohide_bars", value)?.apply()
    }

    fun updateFullscreenReading(value: Boolean) {
        fullscreenReading = value
        prefs?.edit()?.putBoolean("browser_fullscreen_reading", value)?.apply()
    }

    fun updateTabsAlways(value: Boolean) {
        tabsAlways = value
        prefs?.edit()?.putBoolean("browser_tabs_always", value)?.apply()
    }

    fun updateEngine(value: SearchEngine) {
        engine = value
        prefs?.edit()?.putString("engine", value.name)?.apply()
    }

    fun updateHomepage(value: String) {
        homepage = value
        prefs?.edit()?.putString("homepage", value)?.apply()
    }

    fun updateAdblockDefault(value: Boolean) {
        adblockDefault = value
        prefs?.edit()?.putBoolean("adblock", value)?.apply()
    }

    fun updateThirdPartyCookies(value: Boolean) {
        thirdPartyCookies = value
        prefs?.edit()?.putBoolean("third_party_cookies", value)?.apply()
    }

    fun updateDesktopDefault(value: Boolean) {
        desktopDefault = value
        prefs?.edit()?.putBoolean("desktop", value)?.apply()
    }

    fun updateTextZoom(value: Int) {
        textZoom = value
        prefs?.edit()?.putInt("text_zoom", value)?.apply()
    }

    /** Speichert die eigene Suchvorlage; ungültige Werte (ohne %s oder ohne http/https) werden nicht übernommen. */
    fun updateCustomSearch(value: String): Boolean {
        val v = value.trim()
        if (v.isNotEmpty() && !isValidSearchTemplate(v)) return false
        customSearch = v
        prefs?.edit()?.putString("custom_search", v)?.apply()
        return true
    }

    /** Gültige Vorlage: http(s)-Adresse mit genau dem Platzhalter %s. */
    fun isValidSearchTemplate(t: String): Boolean =
        (t.startsWith("https://") || t.startsWith("http://")) && t.length > 9 && t.contains("%s") && !t.contains(' ')

    fun searchTemplate(): String = if (isValidSearchTemplate(customSearch)) customSearch else engine.template

    fun updateTranslateLang(value: String) {
        translateLang = value
        prefs?.edit()?.putString("translate_lang", value)?.apply()
    }

    /** Einstellungen für diesen Host; ohne eigene Einstellung gelten die Standardwerte. */
    fun siteFor(host: String): SiteSettings {
        val raw = prefs?.getString("site_$host", null)
        if (raw != null) {
            val p = raw.split(",")
            if (p.size >= 3) return SiteSettings(p[0] == "1", p[1] == "1", p[2] == "1", p.getOrNull(3) == "1")
        }
        return SiteSettings(adblockDefault, true, desktopDefault)
    }

    fun setSite(host: String, value: SiteSettings) {
        if (host.isBlank()) return
        fun b(v: Boolean) = if (v) "1" else "0"
        prefs?.edit()?.putString("site_$host", "${b(value.adblock)},${b(value.javascript)},${b(value.desktop)},${b(value.dark)}")?.apply()
    }

    fun resetSite(host: String) {
        prefs?.edit()?.remove("site_$host")?.apply()
    }

    fun startUrl(): String = homepage.ifBlank { engine.home }

    /** Macht aus einer Eingabe eine Adresse oder eine Suche. */
    fun resolveInput(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return startUrl()
        if (t.contains("://") || t.startsWith("about:")) return t
        val looksLikeHost = !t.contains(' ') && (t.contains('.') || t.startsWith("localhost") || t.contains(':'))
        if (looksLikeHost) {
            val authority = t.substringBefore('/')
            val hostPart = authority.substringBefore(':')
            val local = hostPart == "localhost" ||
                hostPart.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) ||
                hostPart.endsWith(".local") ||
                hostPart.endsWith(".lan") ||
                authority.contains(':')
            return (if (local) "http://" else "https://") + t
        }
        return searchTemplate().replace("%s", URLEncoder.encode(t, "UTF-8"))
    }
}
