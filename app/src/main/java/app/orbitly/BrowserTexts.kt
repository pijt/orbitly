package app.orbitly

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Alltagssprachliche Texte für Browser und Downloads (reine Logik, ohne Android, testbar). */
object BrowserTexts {
    /** Überschrift und Erklärung einer Fehlerseite. */
    data class ErrorPage(val title: String, val hint: String)

    // Entsprechen WebViewClient.ERROR_*; als Zahlen, damit Tests ohne Android laufen.
    private const val HOST_LOOKUP = -2
    private const val CONNECT = -6
    private const val IO = -7
    private const val TIMEOUT = -8
    private const val REDIRECT_LOOP = -9
    private const val SSL_HANDSHAKE = -11
    private const val BAD_URL = -12

    /** Fehlerseite zu einem Ladefehler. [description] ist der technische Text der WebView und wird nie angezeigt. */
    fun errorPage(code: Int, description: String?): ErrorPage {
        val d = description.orEmpty().uppercase()
        return when {
            "INTERNET_DISCONNECTED" in d || "ADDRESS_UNREACHABLE" in d -> ErrorPage(
                "Keine Internetverbindung",
                "Prüfe WLAN oder mobile Daten und versuche es dann erneut.",
            )
            code == HOST_LOOKUP || "NAME_NOT_RESOLVED" in d -> ErrorPage(
                "Adresse nicht gefunden",
                "Prüfe, ob die Adresse richtig geschrieben ist. Wenn sie stimmt, prüfe die Internetverbindung.",
            )
            code == SSL_HANDSHAKE || "ERR_SSL" in d || "ERR_CERT" in d -> ErrorPage(
                "Keine sichere Verbindung",
                "Die Seite konnte keine sichere Verbindung aufbauen und wurde deshalb nicht geöffnet. Versuche es später erneut.",
            )
            code == TIMEOUT || "TIMED_OUT" in d -> ErrorPage(
                "Die Seite antwortet nicht",
                "Das Laden hat zu lange gedauert. Versuche es gleich noch einmal.",
            )
            code == REDIRECT_LOOP -> ErrorPage(
                "Die Seite leitet im Kreis weiter",
                "Es kann helfen, unter „Browserdaten löschen“ die Cookies zu löschen.",
            )
            code == BAD_URL -> ErrorPage("Ungültige Adresse", "Prüfe, ob die Adresse richtig geschrieben ist.")
            code == CONNECT || code == IO -> ErrorPage(
                "Keine Verbindung zur Seite",
                "Die Seite ist gerade nicht erreichbar, oder die Verbindung wurde unterbrochen. Versuche es erneut.",
            )
            else -> ErrorPage("Seite konnte nicht geladen werden", "Versuche es erneut oder öffne eine andere Adresse.")
        }
    }

    /** Fehlerseite zu einem Zertifikatsproblem; [primary] entspricht SslError.getPrimaryError(). */
    fun certificatePage(primary: Int): ErrorPage {
        val why = when (primary) {
            0 -> "Der Sicherheitsnachweis der Seite gilt noch nicht. Prüfe Datum und Uhrzeit deines Geräts."
            1 -> "Der Sicherheitsnachweis der Seite ist abgelaufen. Prüfe auch Datum und Uhrzeit deines Geräts."
            2 -> "Der Sicherheitsnachweis gehört zu einer anderen Adresse. Prüfe, ob die Adresse richtig geschrieben ist."
            3 -> "Der Sicherheitsnachweis der Seite stammt von keiner vertrauenswürdigen Stelle."
            else -> "Der Sicherheitsnachweis der Seite ist ungültig."
        }
        return ErrorPage("Verbindung nicht sicher", "$why Zu deinem Schutz wurde die Seite nicht geöffnet.")
    }

    /** Seite, die beim Anzeigen wiederholt abgestürzt ist. */
    fun crashPage(): ErrorPage = ErrorPage(
        "Die Seite wurde unerwartet beendet",
        "Das ist gerade mehrmals passiert. Schließe andere Tabs oder Apps und versuche es dann erneut.",
    )

    /** Rechnername ohne Port, klein geschrieben; leer, wenn keiner erkennbar ist. */
    private fun hostOf(url: String?): String {
        val authority = url.orEmpty().substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        return host.lowercase()
    }

    /** Gehört der anmeldende Server [server] zur Adresse der Seite [pageUrl]? */
    fun authSameHost(server: String, pageUrl: String?): Boolean =
        server.isNotBlank() && server.lowercase() == hostOf(pageUrl)

    /**
     * Ginge das Passwort unverschlüsselt über das Netz? Die WebView nennt nur den Rechnernamen. Für den Server der Seite
     * zählt deshalb deren Adresse, sonst die letzte Anfrage an ihn ([lastWasHttp], null = keine gesehen).
     * Im Zweifel entscheidet die Seite: nur https gilt als verschlüsselt.
     */
    fun authInsecure(server: String, pageUrl: String?, lastWasHttp: Boolean?): Boolean {
        val pageSecure = pageUrl.orEmpty().startsWith("https://", ignoreCase = true)
        return if (authSameHost(server, pageUrl)) !pageSecure else lastWasHttp ?: !pageSecure
    }

    fun authText(server: String, pageUrl: String?): String =
        "Der Server „$server“ verlangt Benutzername und Passwort.\nSeite: ${siteName(pageUrl.orEmpty())}"

    const val AUTH_FOREIGN = "Der Server gehört nicht zur Adresse der Seite. Melde dich nur an, wenn du ihn kennst."
    const val AUTH_INSECURE =
        "Achtung: Die Verbindung ist nicht verschlüsselt. Andere im selben Netz können Benutzername und Passwort mitlesen."
    const val AUTH_REJECTED = "Benutzername oder Passwort wurde nicht angenommen."
    const val AUTH_NOT_SAVED = "Orbitly speichert die Zugangsdaten nicht."

    /** Gleiche Adresse, ohne auf http/https, Anker und Schrägstrich am Ende zu achten. */
    fun sameAddress(a: String?, b: String?): Boolean {
        fun norm(s: String) = s.substringAfter("://").substringBefore('#').trimEnd('/')
        return !a.isNullOrBlank() && !b.isNullOrBlank() && norm(a).equals(norm(b), ignoreCase = true)
    }

    /** Name einer Seite für Rückfragen: „https://“ entfällt, „http://“ bleibt als Hinweis sichtbar. */
    fun siteName(origin: String): String {
        val insecure = origin.startsWith("http://", ignoreCase = true)
        val host = origin.substringAfter("://").substringBefore('/')
        return if (host.isBlank()) "Diese Seite" else if (insecure) "http://$host" else host
    }

    fun permissionText(origin: String, what: List<String>): String {
        val things = what.map {
            when (it) {
                "Kamera" -> "deine Kamera"
                "Mikrofon" -> "dein Mikrofon"
                "Standort" -> "deinen Standort"
                else -> it
            }
        }
        val list = if (things.size < 2) things.joinToString() else things.dropLast(1).joinToString(", ") + " und " + things.last()
        return "${siteName(origin)} möchte auf $list zugreifen."
    }

    /** Klartext zu einer abgelehnten Server-Antwort. */
    fun httpFailure(code: Int): String = when (code) {
        401, 403 -> "Der Server erlaubt diesen Download nicht. Vielleicht musst du dich auf der Seite anmelden."
        404, 410 -> "Die Datei gibt es unter dieser Adresse nicht mehr."
        in 500..599 -> "Der Server hat gerade ein Problem. Versuche es später erneut."
        else -> "Der Server hat den Download abgelehnt (Fehler $code)."
    }

    /** Klartext zu einem Verbindungs- oder Schreibfehler. */
    fun downloadFailure(e: IOException): String {
        val m = e.message.orEmpty()
        return when {
            "ENOSPC" in m || "No space left" in m -> "Der Speicher ist voll. Schaffe Platz und versuche es erneut."
            e is UnknownHostException -> "Der Server wurde nicht gefunden. Prüfe die Internetverbindung und versuche es erneut."
            e is SocketTimeoutException -> "Der Server antwortet nicht. Versuche es später erneut."
            e is SSLException -> "Zum Server war keine sichere Verbindung möglich."
            else -> "Die Verbindung wurde unterbrochen. Versuche es erneut."
        }
    }
}
