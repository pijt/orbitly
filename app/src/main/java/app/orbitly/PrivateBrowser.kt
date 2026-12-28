package app.orbitly

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Privater Browser: Im Privat-Modus bekommt jeder Tab ein eigenes WebView-Profil mit eigenen Cookies und
 * eigenem Speicher, ohne Cache und ohne gemerkte Formulare. Das Profil wird beim Beenden des Privat-Modus gelöscht.
 */
object PrivateBrowser {
    const val PROFILE = "orbitly_private"

    private var warned = false

    fun supportsProfiles(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Vor dem ersten Laden aufrufen. Ohne aktiven Privat-Modus passiert nichts. */
    fun apply(webView: WebView, context: Context) {
        if (!PrivateMode.active) return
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

    /** Löscht Cookies und Speicher des privaten Profils; offene Tabs behalten es, bis sie geschlossen sind. */
    fun wipe() {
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
