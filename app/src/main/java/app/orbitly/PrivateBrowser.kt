package app.orbitly

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Privater Browser: Jeder private Tab bekommt ein eigenes WebView-Profil mit eigenen Cookies und
 * eigenem Speicher, ohne Cache und ohne gemerkte Formulare. Das Profil wird beim Beenden des Privat-Modus gelöscht.
 */
object PrivateBrowser {
    const val PROFILE = "orbitly_private"

    private var warned = false

    fun supportsProfiles(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    /** Vor dem ersten Laden aufrufen. Bei normalen Tabs ([isPrivate] = false) passiert nichts. */
    fun apply(webView: WebView, context: Context, isPrivate: Boolean) {
        if (!isPrivate) return
        webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        @Suppress("DEPRECATION")
        webView.settings.saveFormData = false
        val separated = supportsProfiles() && runCatching { WebViewCompat.setProfile(webView, PROFILE) }.isSuccess
        if (!separated && !warned) {
            warned = true
            Toast.makeText(
                context,
                "Cookies lassen sich auf diesem Gerät nicht trennen: Anmeldungen auf Webseiten bleiben auch nach dem Privat-Modus bestehen. Der Verlauf ist getrennt.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /** Cookies, mit denen [webView] arbeitet. Auf dem Hauptthread holen; danach von jedem Thread nutzbar. */
    fun cookiesOf(webView: WebView, isPrivate: Boolean): CookieManager {
        val own = if (isPrivate && supportsProfiles()) {
            runCatching { WebViewCompat.getProfile(webView).cookieManager }.getOrNull()
        } else {
            null
        }
        return own ?: CookieManager.getInstance()
    }

    /**
     * Cookies für einen Download. Ein privater Download bekommt nie die normalen Cookies, solange das Gerät trennen kann;
     * gibt es das private Profil nicht (mehr), geht er ohne Cookies hinaus. Nur auf dem Hauptthread aufrufen.
     */
    fun cookieFor(url: String, isPrivate: Boolean): String? = when {
        isPrivate && supportsProfiles() ->
            runCatching { ProfileStore.getInstance().getProfile(PROFILE)?.cookieManager?.getCookie(url) }.getOrNull()
        else -> CookieManager.getInstance().getCookie(url)
    }

    /** Speicher der Seiten (localStorage usw.) des Modus. Nur auf dem Hauptthread aufrufen. */
    fun webStorageOf(webView: WebView, isPrivate: Boolean): WebStorage {
        val own = if (isPrivate && supportsProfiles()) {
            runCatching { WebViewCompat.getProfile(webView).webStorage }.getOrNull()
        } else {
            null
        }
        return own ?: WebStorage.getInstance()
    }

    /** Seiteneinstellungen aus privaten Tabs: nur im Speicher, denn gespeichert würden sie den Namen der Seite verraten. */
    private val sites = HashMap<String, SiteSettings>()

    fun siteFor(host: String, isPrivate: Boolean): SiteSettings =
        (if (isPrivate) sites[host] else null) ?: BrowserSettings.siteFor(host)

    fun setSite(host: String, value: SiteSettings, isPrivate: Boolean) {
        if (isPrivate) sites[host] = value else BrowserSettings.setSite(host, value)
    }

    fun resetSite(host: String, isPrivate: Boolean) {
        if (isPrivate) sites[host] = SiteSettings(BrowserSettings.adblockDefault, true, BrowserSettings.desktopDefault)
        else BrowserSettings.resetSite(host)
    }

    /** Löscht Cookies und Speicher des privaten Profils; offene Tabs behalten es, bis sie geschlossen sind. */
    fun wipe() {
        sites.clear()
        if (!supportsProfiles()) return
        runCatching {
            val store = ProfileStore.getInstance()
            store.getProfile(PROFILE)?.let { profile ->
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
            }
        }
        runCatching { ProfileStore.getInstance().deleteProfile(PROFILE) }
    }
}
